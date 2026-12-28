/**
 * Voxxa Pro Native Touch Engine (voxxa_touch_engine.cpp)
 *
 * Captures physical touchscreen input via Linux evdev (EVIOCGRAB),
 * applies frame-to-frame delta scaling with Exponential Moving Average (EMA)
 * smoothing, direction-reversal reset, and optional adaptive alpha,
 * and emits scaled multitouch events through /dev/uinput ("voxxa_vtouch").
 * Controlled live over TCP 127.0.0.1:28210.
 */

#include <algorithm>
#include <arpa/inet.h>
#include <atomic>
#include <cerrno>
#include <cmath>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <mutex>
#include <netinet/in.h>
#include <poll.h>
#include <sstream>
#include <string>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <thread>
#include <unistd.h>
#include <vector>

namespace {

constexpr int kControlPort = 28210;
constexpr int kMaxSlots = 10;
constexpr float kMinMult = 0.20f;
constexpr float kMaxMult = 8.00f;
constexpr float kBaseAlpha = 0.75f;

enum class FocusArea { All = 0, Left = 1, Right = 2 };

struct AxisBounds {
    int32_t min_val = 0;
    int32_t max_val = 0;
};

struct AxisFilterState {
    bool initialized = false;
    int32_t last_raw = 0;
    double virtual_pos = 0.0;
    float ema_delta = 0.0f;

    void reset() {
        initialized = false;
        last_raw = 0;
        virtual_pos = 0.0;
        ema_delta = 0.0f;
    }
};

struct TouchSlot {
    bool active = false;
    bool just_down = false;
    bool scaled = false;
    int32_t tracking_id = -1;
    int32_t raw_x = 0;
    int32_t raw_y = 0;
    int32_t major = 0;
    int32_t pressure = 0;
    bool dirty_pos = false;
    AxisFilterState state_x;
    AxisFilterState state_y;
};

struct EngineConfig {
    bool enabled = false;
    bool adaptive = false;
    float mult_x = 1.0f;
    float mult_y = 1.0f;
    FocusArea area = FocusArea::All;
    int rotation = 0; // 0, 90, 180, 270
    int screen_w = 1080;
    int screen_h = 2400;
};

std::atomic_bool g_running{true};
std::mutex g_cfg_mutex;
EngineConfig g_cfg;

void handle_signal(int) {
    g_running.store(false);
}

float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

int32_t clampi(int32_t v, int32_t lo, int32_t hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

double clampd(double v, double lo, double hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

bool has_bit(const uint8_t* bits, size_t bit) {
    return (bits[bit / 8] & (1u << (bit % 8))) != 0;
}

/**
 * Computes adaptive smoothing alpha from normalized per-frame delta.
 * Slow micro-movements get lower alpha (smoother aim); fast flicks get higher alpha.
 */
float compute_adaptive_alpha(double norm_delta) {
    double mag = std::fabs(norm_delta);
    // Map normalized speed [0.001 .. 0.04] smoothly to [0.45 .. 0.92]
    double t = clampd((mag - 0.001) / 0.039, 0.0, 1.0);
    return static_cast<float>(0.45 + t * 0.47);
}

/**
 * Frame-to-frame delta accumulator with EMA smoothing and direction-reversal reset.
 */
int32_t scale_axis(float scale, AxisFilterState& st, int32_t raw_pos,
                   const AxisBounds& bounds, bool adaptive) {
    int32_t clamped = clampi(raw_pos, bounds.min_val, bounds.max_val);
    double vpos = static_cast<double>(clamped);

    if (!st.initialized) {
        st.ema_delta = 0.0f;
        st.initialized = true;
    } else {
        double delta = vpos - static_cast<double>(st.last_raw);
        if (scale == 1.0f) {
            st.ema_delta = 0.0f;
            vpos = st.virtual_pos + delta;
        } else {
            float alpha = kBaseAlpha;
            if (adaptive) {
                double span = static_cast<double>(bounds.max_val - bounds.min_val);
                if (span <= 1.0) span = 1.0;
                alpha = compute_adaptive_alpha(delta / span);
            }

            float scaled = scale * static_cast<float>(delta);
            float ema = 0.0f;
            if (scaled != 0.0f) {
                bool reversed = (st.ema_delta == 0.0f) ||
                                ((st.ema_delta < 0.0f) != (scaled < 0.0f));
                if (reversed) {
                    ema = (alpha < kBaseAlpha) ? (scaled * alpha) : scaled;
                } else {
                    ema = scaled * alpha + st.ema_delta * (1.0f - alpha);
                }
            }
            st.ema_delta = ema;
            vpos = st.virtual_pos + static_cast<double>(ema);
        }
    }

    st.last_raw = clamped;
    vpos = clampd(vpos, static_cast<double>(bounds.min_val), static_cast<double>(bounds.max_val));
    st.virtual_pos = vpos;
    return clampi(static_cast<int32_t>(std::llround(vpos)), bounds.min_val, bounds.max_val);
}

bool probe_touchscreen(std::string& out_path, AxisBounds& out_x, AxisBounds& out_y) {
    const char* env_dev = std::getenv("VOXXA_TOUCH_DEV");
    std::vector<std::string> candidates;
    if (env_dev && env_dev[0] != '\0') {
        candidates.emplace_back(env_dev);
    }
    for (int i = 0; i < 32; ++i) {
        candidates.emplace_back("/dev/input/event" + std::to_string(i));
    }

    for (const auto& path : candidates) {
        int fd = open(path.c_str(), O_RDONLY | O_NONBLOCK);
        if (fd < 0) continue;

        uint8_t ev_bits[(EV_MAX + 7) / 8]{};
        uint8_t abs_bits[(ABS_MAX + 7) / 8]{};
        if (ioctl(fd, EVIOCGBIT(0, sizeof(ev_bits)), ev_bits) >= 0 &&
            has_bit(ev_bits, EV_ABS) &&
            ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(abs_bits)), abs_bits) >= 0 &&
            has_bit(abs_bits, ABS_MT_POSITION_X) &&
            has_bit(abs_bits, ABS_MT_POSITION_Y)) {

            struct input_absinfo ax{}, ay{};
            if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &ax) >= 0 &&
                ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &ay) >= 0 &&
                ax.maximum > ax.minimum && ay.maximum > ay.minimum) {
                out_path = path;
                out_x = {ax.minimum, ax.maximum};
                out_y = {ay.minimum, ay.maximum};
                close(fd);
                return true;
            }
        }
        close(fd);
    }
    return false;
}

int create_uinput_touch(const AxisBounds& ax, const AxisBounds& ay) {
    int ufd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (ufd < 0) {
        ufd = open("/dev/input/uinput", O_WRONLY | O_NONBLOCK);
    }
    if (ufd < 0) return -1;

    ioctl(ufd, UI_SET_EVBIT, EV_SYN);
    ioctl(ufd, UI_SET_EVBIT, EV_KEY);
    ioctl(ufd, UI_SET_EVBIT, EV_ABS);
    ioctl(ufd, UI_SET_KEYBIT, BTN_TOUCH);

    ioctl(ufd, UI_SET_ABSBIT, ABS_MT_SLOT);
    ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TOUCH_MAJOR);
    ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_X);
    ioctl(ufd, UI_SET_ABSBIT, ABS_MT_POSITION_Y);
    ioctl(ufd, UI_SET_ABSBIT, ABS_MT_TRACKING_ID);
    ioctl(ufd, UI_SET_ABSBIT, ABS_MT_PRESSURE);
    ioctl(ufd, UI_SET_PROPBIT, INPUT_PROP_DIRECT);

    struct uinput_user_dev udev{};
    std::snprintf(udev.name, UINPUT_MAX_NAME_SIZE, "voxxa_vtouch");
    udev.id.bustype = BUS_VIRTUAL;
    udev.id.vendor = 0x1338;
    udev.id.product = 0x0101;
    udev.id.version = 1;

    udev.absmin[ABS_MT_SLOT] = 0;
    udev.absmax[ABS_MT_SLOT] = kMaxSlots - 1;
    udev.absmin[ABS_MT_TRACKING_ID] = 0;
    udev.absmax[ABS_MT_TRACKING_ID] = 65535;
    udev.absmin[ABS_MT_POSITION_X] = ax.min_val;
    udev.absmax[ABS_MT_POSITION_X] = ax.max_val;
    udev.absmin[ABS_MT_POSITION_Y] = ay.min_val;
    udev.absmax[ABS_MT_POSITION_Y] = ay.max_val;
    udev.absmin[ABS_MT_TOUCH_MAJOR] = 0;
    udev.absmax[ABS_MT_TOUCH_MAJOR] = 255;
    udev.absmin[ABS_MT_PRESSURE] = 0;
    udev.absmax[ABS_MT_PRESSURE] = 255;

    if (write(ufd, &udev, sizeof(udev)) < 0 || ioctl(ufd, UI_DEV_CREATE) < 0) {
        close(ufd);
        return -1;
    }
    return ufd;
}

void emit_event(int ufd, uint16_t type, uint16_t code, int32_t value) {
    struct input_event ev{};
    ev.type = type;
    ev.code = code;
    ev.value = value;
    (void)write(ufd, &ev, sizeof(ev));
}

bool in_focus_area(int32_t raw_x, int32_t raw_y,
                   const AxisBounds& ax, const AxisBounds& ay,
                   const EngineConfig& cfg) {
    if (cfg.area == FocusArea::All) return true;
    float nx = static_cast<float>(raw_x - ax.min_val) /
               static_cast<float>(std::max(1, ax.max_val - ax.min_val));
    float ny = static_cast<float>(raw_y - ay.min_val) /
               static_cast<float>(std::max(1, ay.max_val - ay.min_val));
    nx = clampf(nx, 0.0f, 1.0f);
    ny = clampf(ny, 0.0f, 1.0f);

    float logical_x = nx;
    if (cfg.rotation == 90) {
        logical_x = ny;
    } else if (cfg.rotation == 180) {
        logical_x = 1.0f - nx;
    } else if (cfg.rotation == 270) {
        logical_x = 1.0f - ny;
    }

    if (cfg.area == FocusArea::Left) return logical_x < 0.5f;
    return logical_x >= 0.5f;
}

void process_command_line(const std::string& line, int client_fd) {
    std::istringstream iss(line);
    std::string cmd;
    iss >> cmd;
    if (cmd.empty()) return;

    if (cmd == "PING") {
        const char* pong = "PONG\n";
        (void)write(client_fd, pong, std::strlen(pong));
        return;
    }

    std::lock_guard<std::mutex> lock(g_cfg_mutex);
    if (cmd == "SENSI_ON") {
        g_cfg.enabled = true;
    } else if (cmd == "SENSI_OFF") {
        g_cfg.enabled = false;
    } else if (cmd == "ADAPTIVE") {
        int val = 0;
        if (iss >> val) g_cfg.adaptive = (val != 0);
    } else if (cmd == "ROTATE") {
        int deg = 0;
        if (iss >> deg) g_cfg.rotation = deg;
    } else if (cmd == "SCREEN_SIZE") {
        int w = 0, h = 0;
        if (iss >> w >> h && w > 0 && h > 0) {
            g_cfg.screen_w = w;
            g_cfg.screen_h = h;
        }
    } else if (cmd == "MULT") {
        float sx = 1.0f, sy = 1.0f;
        std::string area_str;
        if (iss >> sx >> sy) {
            g_cfg.mult_x = clampf(sx, kMinMult, kMaxMult);
            g_cfg.mult_y = clampf(sy, kMinMult, kMaxMult);
            if (iss >> area_str) {
                if (area_str == "left") g_cfg.area = FocusArea::Left;
                else if (area_str == "right") g_cfg.area = FocusArea::Right;
                else g_cfg.area = FocusArea::All;
            }
        }
    }
    const char* ok = "OK\n";
    (void)write(client_fd, ok, std::strlen(ok));
}

void control_server_thread() {
    int srv = socket(AF_INET, SOCK_STREAM, 0);
    if (srv < 0) return;

    int opt = 1;
    setsockopt(srv, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons(kControlPort);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    if (bind(srv, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0 ||
        listen(srv, 8) < 0) {
        close(srv);
        return;
    }

    std::printf("[+] Voxxa control server listening on 127.0.0.1:%d\n", kControlPort);
    std::fflush(stdout);

    struct pollfd pfd{srv, POLLIN, 0};
    while (g_running.load()) {
        int r = poll(&pfd, 1, 200);
        if (r <= 0) continue;

        int cli = accept(srv, nullptr, nullptr);
        if (cli < 0) continue;

        char buf[1024];
        ssize_t n = read(cli, buf, sizeof(buf) - 1);
        if (n > 0) {
            buf[n] = '\0';
            std::istringstream stream(buf);
            std::string line;
            while (std::getline(stream, line)) {
                if (!line.empty() && line.back() == '\r') line.pop_back();
                process_command_line(line, cli);
            }
        }
        close(cli);
    }
    close(srv);
}

} // namespace

int main() {
    std::signal(SIGINT, handle_signal);
    std::signal(SIGTERM, handle_signal);
    std::signal(SIGPIPE, SIG_IGN);

    std::string touch_path;
    AxisBounds ax{}, ay{};
    if (!probe_touchscreen(touch_path, ax, ay)) {
        std::fprintf(stderr, "[-] No touchscreen evdev device found\n");
        return 1;
    }
    std::printf("[+] Touchscreen: %s (X:%d..%d Y:%d..%d)\n",
                touch_path.c_str(), ax.min_val, ax.max_val, ay.min_val, ay.max_val);

    int ufd = create_uinput_touch(ax, ay);
    if (ufd < 0) {
        std::fprintf(stderr, "[-] Failed to open/create /dev/uinput (%s)\n", std::strerror(errno));
        return 1;
    }

    int tfd = open(touch_path.c_str(), O_RDONLY | O_NONBLOCK);
    if (tfd < 0 || ioctl(tfd, EVIOCGRAB, 1) < 0) {
        std::fprintf(stderr, "[-] Failed to grab %s (%s)\n", touch_path.c_str(), std::strerror(errno));
        if (tfd >= 0) close(tfd);
        ioctl(ufd, UI_DEV_DESTROY);
        close(ufd);
        return 1;
    }

    std::thread srv_thread(control_server_thread);

    TouchSlot slots[kMaxSlots]{};
    int current_slot = 0;
    int last_uinput_slot = -1;

    struct pollfd pfd{tfd, POLLIN, 0};
    struct input_event events[64];

    while (g_running.load()) {
        int pr = poll(&pfd, 1, 50);
        if (pr <= 0) continue;

        ssize_t bytes = read(tfd, events, sizeof(events));
        if (bytes < static_cast<ssize_t>(sizeof(struct input_event))) continue;

        size_t count = static_cast<size_t>(bytes) / sizeof(struct input_event);
        for (size_t i = 0; i < count; ++i) {
            const auto& ev = events[i];

            if (ev.type == EV_ABS) {
                if (ev.code == ABS_MT_SLOT) {
                    current_slot = clampi(ev.value, 0, kMaxSlots - 1);
                } else if (ev.code == ABS_MT_TRACKING_ID) {
                    if (ev.value >= 0) {
                        slots[current_slot].active = true;
                        slots[current_slot].just_down = true;
                        slots[current_slot].tracking_id = ev.value;
                        slots[current_slot].state_x.reset();
                        slots[current_slot].state_y.reset();
                    } else {
                        slots[current_slot].active = false;
                        slots[current_slot].tracking_id = -1;
                        slots[current_slot].state_x.reset();
                        slots[current_slot].state_y.reset();
                        if (last_uinput_slot != current_slot) {
                            emit_event(ufd, EV_ABS, ABS_MT_SLOT, current_slot);
                            last_uinput_slot = current_slot;
                        }
                        emit_event(ufd, EV_ABS, ABS_MT_TRACKING_ID, -1);
                    }
                } else if (ev.code == ABS_MT_POSITION_X) {
                    slots[current_slot].raw_x = ev.value;
                    slots[current_slot].dirty_pos = true;
                } else if (ev.code == ABS_MT_POSITION_Y) {
                    slots[current_slot].raw_y = ev.value;
                    slots[current_slot].dirty_pos = true;
                } else if (ev.code == ABS_MT_TOUCH_MAJOR) {
                    slots[current_slot].major = ev.value;
                } else if (ev.code == ABS_MT_PRESSURE) {
                    slots[current_slot].pressure = ev.value;
                }
            } else if (ev.type == EV_KEY && ev.code == BTN_TOUCH) {
                emit_event(ufd, EV_KEY, BTN_TOUCH, ev.value);
            } else if (ev.type == EV_SYN && ev.code == SYN_REPORT) {
                EngineConfig cfg;
                {
                    std::lock_guard<std::mutex> lock(g_cfg_mutex);
                    cfg = g_cfg;
                }

                for (int s = 0; s < kMaxSlots; ++s) {
                    auto& slot = slots[s];
                    if (!slot.active) continue;

                    if (slot.just_down) {
                        slot.just_down = false;
                        slot.scaled = cfg.enabled && in_focus_area(slot.raw_x, slot.raw_y, ax, ay, cfg);
                        if (last_uinput_slot != s) {
                            emit_event(ufd, EV_ABS, ABS_MT_SLOT, s);
                            last_uinput_slot = s;
                        }
                        emit_event(ufd, EV_ABS, ABS_MT_TRACKING_ID, slot.tracking_id);
                        slot.dirty_pos = true;
                    }

                    if (slot.dirty_pos) {
                        slot.dirty_pos = false;
                        float mx = 1.0f;
                        float my = 1.0f;
                        if (cfg.enabled && slot.scaled) {
                            mx = cfg.mult_x;
                            my = cfg.mult_y;
                            if (cfg.rotation == 90 || cfg.rotation == 270) {
                                std::swap(mx, my);
                            }
                        }

                        int32_t out_x = scale_axis(mx, slot.state_x, slot.raw_x, ax, cfg.adaptive);
                        int32_t out_y = scale_axis(my, slot.state_y, slot.raw_y, ay, cfg.adaptive);

                        if (last_uinput_slot != s) {
                            emit_event(ufd, EV_ABS, ABS_MT_SLOT, s);
                            last_uinput_slot = s;
                        }
                        emit_event(ufd, EV_ABS, ABS_MT_POSITION_X, out_x);
                        emit_event(ufd, EV_ABS, ABS_MT_POSITION_Y, out_y);
                        if (slot.major > 0) emit_event(ufd, EV_ABS, ABS_MT_TOUCH_MAJOR, slot.major);
                        if (slot.pressure > 0) emit_event(ufd, EV_ABS, ABS_MT_PRESSURE, slot.pressure);
                    }
                }
                emit_event(ufd, EV_SYN, SYN_REPORT, 0);
            }
        }
    }

    g_running.store(false);
    if (srv_thread.joinable()) srv_thread.join();
    ioctl(tfd, EVIOCGRAB, 0);
    close(tfd);
    ioctl(ufd, UI_DEV_DESTROY);
    close(ufd);
    return 0;
}
