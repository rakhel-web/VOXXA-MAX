package com.voxxa.max;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Point;
import android.os.IBinder;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * Central Shizuku & Native Touch Engine controller for VOXXA MAX.
 */
public final class VoxxaEngineBridge {

    private static final int CONTROL_PORT = 28210;
    private static final String TARGET_BIN = "/data/local/tmp/voxxa_engine";
    private static final String TARGET_LOG = "/data/local/tmp/voxxa_engine.log";

    private static VoxxaEngineBridge sInstance;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile IVoxxaShellService shellService;
    private volatile boolean binding = false;

    private boolean enabled = false;
    private boolean adaptive = false;
    private int sensiX = 0;
    private int sensiY = 0;
    private int dampPercent = 0;
    private int area = 0;
    private int rotationDeg = 0;
    private int screenW = 1080;
    private int screenH = 2400;

    private VoxxaEngineBridge() {}

    public static synchronized VoxxaEngineBridge getInstance() {
        if (sInstance == null) {
            sInstance = new VoxxaEngineBridge();
        }
        return sInstance;
    }

    public static float computeScale(int level, int dampPercent) {
        float step = (level >= 0) ? 0.20f : 0.08f;
        float base = 1.0f + (level * step);
        float damp = Math.max(0.5f, 1.0f - (dampPercent / 200.0f));
        float total = base * damp;
        return Math.max(0.20f, Math.min(8.00f, total));
    }

    public boolean isShizukuReady() {
        return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
    }

    public void bindShizukuIfReady(Context ctx, Runnable onConnected) {
        if (shellService != null || binding) return;
        if (!isShizukuReady()) return;

        binding = true;
        Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
                new ComponentName(ctx.getPackageName(), VoxxaShellService.class.getName()))
                .daemon(false)
                .processNameSuffix("shell")
                .debuggable(false)
                .version(1);

        Shizuku.bindUserService(args, new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder binder) {
                shellService = IVoxxaShellService.Stub.asInterface(binder);
                binding = false;
                if (onConnected != null) onConnected.run();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                shellService = null;
                binding = false;
            }
        });
    }

    public void runShellAsync(String command, Runnable onDone) {
        executor.execute(() -> {
            IVoxxaShellService svc = shellService;
            if (svc != null) {
                try {
                    svc.exec(command);
                } catch (Throwable ignored) {}
            }
            if (onDone != null) onDone.run();
        });
    }

    public synchronized void updateScreen(Context ctx) {
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;
        Display d = wm.getDefaultDisplay();
        if (d == null) return;
        int rot = d.getRotation();
        rotationDeg = (rot == Surface.ROTATION_90) ? 90
                : (rot == Surface.ROTATION_180) ? 180
                : (rot == Surface.ROTATION_270) ? 270 : 0;
        Point p = new Point();
        d.getRealSize(p);
        screenW = Math.max(1, p.x);
        screenH = Math.max(1, p.y);
    }

    public synchronized void updateSensi(Context ctx, boolean enabled, int sensiX, int sensiY, int dampPercent, int area, boolean adaptive) {
        this.enabled = enabled;
        this.adaptive = adaptive;
        this.sensiX = sensiX;
        this.sensiY = sensiY;
        this.dampPercent = dampPercent;
        this.area = area;
        updateScreen(ctx);

        final boolean en = this.enabled;
        final boolean ad = this.adaptive;
        final float sx = computeScale(this.sensiX, this.dampPercent);
        final float sy = computeScale(this.sensiY, this.dampPercent);
        final String areaStr = (area == 1) ? "left" : (area == 2) ? "right" : "all";
        final int rot = this.rotationDeg;
        final int w = this.screenW;
        final int h = this.screenH;
        final String binPath = ctx.getApplicationInfo().nativeLibraryDir + "/libvoxxa_engine.so";

        executor.execute(() -> {
            if (en && !pingEngine()) {
                launchEngineLocked(binPath);
            }
            String payload = String.format(Locale.US,
                    "ROTATE %d\nSCREEN_SIZE %d %d\nADAPTIVE %d\nMULT %.3f %.3f %s\n%s\n",
                    rot, w, h, ad ? 1 : 0, sx, sy, areaStr, en ? "SENSI_ON" : "SENSI_OFF");
            sendCommand(payload);
        });
    }

    public void boostDevice(Context ctx, String targetPkg, Runnable onDone) {
        executor.execute(() -> {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            PackageManager pm = ctx.getPackageManager();
            if (am != null && pm != null) {
                List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                String self = ctx.getPackageName();
                for (ApplicationInfo app : apps) {
                    if ((app.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
                    if (self.equals(app.packageName)) continue;
                    if (targetPkg != null && targetPkg.equals(app.packageName)) continue;
                    try {
                        am.killBackgroundProcesses(app.packageName);
                    } catch (Throwable ignored) {}
                }
            }
            IVoxxaShellService svc = shellService;
            if (svc != null) {
                StringBuilder cmd = new StringBuilder();
                cmd.append("pm trim-caches 512M >/dev/null 2>&1; ");
                cmd.append("cmd power set-fixed-performance-mode-enabled true >/dev/null 2>&1; ");
                cmd.append("settings put system pointer_speed 7 >/dev/null 2>&1; ");
                if (targetPkg != null && !targetPkg.isEmpty()) {
                    cmd.append("cmd game set --mode 2 ").append(targetPkg).append(" >/dev/null 2>&1; ");
                    cmd.append("cmd game set --input-latency high ").append(targetPkg).append(" >/dev/null 2>&1; ");
                    cmd.append("cmd game set --memory-priority high ").append(targetPkg).append(" >/dev/null 2>&1; ");
                }
                try {
                    svc.exec(cmd.toString());
                } catch (Throwable ignored) {}
            }
            if (onDone != null) onDone.run();
        });
    }

    public void applyRefreshRate(int hz, Runnable onDone) {
        String cmd = (hz <= 0)
                ? "settings delete system min_refresh_rate >/dev/null 2>&1; settings delete system peak_refresh_rate >/dev/null 2>&1"
                : "settings put system min_refresh_rate " + hz + ".0 >/dev/null 2>&1; settings put system peak_refresh_rate " + hz + ".0 >/dev/null 2>&1";
        runShellAsync(cmd, onDone);
    }

    public void applyDpi(int dpi, Runnable onDone) {
        String cmd = (dpi <= 0) ? "wm density reset" : ("wm density " + dpi);
        runShellAsync(cmd, onDone);
    }

    public void applyAnimationScale(float scale, Runnable onDone) {
        String s = String.format(Locale.US, "%.1f", scale);
        String cmd = "settings put global window_animation_scale " + s
                + " && settings put global transition_animation_scale " + s
                + " && settings put global animator_duration_scale " + s;
        runShellAsync(cmd, onDone);
    }

    public void stopEngine() {
        executor.execute(() -> {
            sendCommand("SENSI_OFF\n");
            IVoxxaShellService svc = shellService;
            if (svc != null) {
                try {
                    svc.exec("pkill -15 -x voxxa_engine 2>/dev/null; sleep 0.2; pkill -9 -x voxxa_engine 2>/dev/null");
                } catch (Throwable ignored) {}
            }
        });
    }

    private void launchEngineLocked(String srcLibPath) {
        IVoxxaShellService svc = shellService;
        if (svc == null) return;
        String cmd = "cp -f '" + srcLibPath + "' " + TARGET_BIN + ".tmp && "
                + "chmod 755 " + TARGET_BIN + ".tmp && "
                + "mv -f " + TARGET_BIN + ".tmp " + TARGET_BIN + " && "
                + "pkill -9 -x voxxa_engine 2>/dev/null; "
                + "nohup " + TARGET_BIN + " </dev/null >" + TARGET_LOG + " 2>&1 & "
                + "sleep 0.3";
        try {
            svc.exec(cmd);
        } catch (Throwable ignored) {}
    }

    private boolean pingEngine() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", CONTROL_PORT), 250);
            s.setSoTimeout(300);
            s.getOutputStream().write("PING\n".getBytes(StandardCharsets.UTF_8));
            BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream()));
            return "PONG".equals(br.readLine());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void sendCommand(String payload) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", CONTROL_PORT), 350);
            OutputStream os = s.getOutputStream();
            os.write(payload.getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (Throwable ignored) {}
    }
}
