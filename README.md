# VOXXA MAX

Suite utilitas gaming Android (`com.voxxa.max`) bertema dark ijo-cyan (`#00F0C8`) dengan logo **VX**, dibuat dari nol dengan Java + C++ NDK dan siap di-compile lewat **GitHub Actions** dari HP.

## Fitur Utama
1. **Dashboard & Quick Boost (`MainActivity`, `VoxxaEngineBridge`)**
   - Telemetri RAM, baterai, dan suhu real-time.
   - Quick Boost (bersihkan background apps, `pm trim-caches`, `cmd power set-fixed-performance-mode-enabled true`, `pointer_speed 7`).
2. **Sensitivity X / Y Engine (`voxxa_touch_engine.cpp`)**
   - Engine native C++ (`evdev` + `/dev/uinput`) dengan frame-to-frame delta accumulation, EMA smoothing (`alpha=0.75`), direction-reversal reset, dan Adaptive EMA Smoothing.
   - Kontrol live via TCP `127.0.0.1:28210` (`ROTATE`, `SCREEN_SIZE`, `ADAPTIVE`, `MULT`, `SENSI_ON`/`SENSI_OFF`).
3. **Display & System Tweaks (Shizuku)**
   - Refresh rate (`Auto / 90Hz / 120Hz`), DPI (`wm density` & `Reset`), serta Animation Scale (`0.5x` / `1.0x`).
4. **Game Space & Overlays**
   - Daftar aplikasi/game terinstal — tap untuk auto-boost, buka Floating Panel, dan jalankan game dengan `cmd game set --mode 2` + `--input-latency high`.
   - `VoxxaPanelService` (floating bubble berlogo `VX` + panel cepat Sensi X/Y, Boost, Crosshair), `MonitorOverlayService` (FPS/RAM/Temp overlay), dan `CrosshairOverlayService` (bidikan Plus/Dot/Circle).
5. **VOXXA Music (`VoxxaMusicService`)**
   - Pemutar audio lokal dari `MediaStore` dengan kontrol Play/Pause, Next, dan Prev.

## Cara Build di GitHub dari HP
1. Buat repository baru di GitHub.
2. Upload seluruh isi folder `VoxxaMax/` (termasuk `.github/workflows/build.yml`).
3. Buka tab **Actions** → jalankan **Build VOXXA MAX APK** → unduh artifact `VoxxaMax-debug-apk`.
