package com.voxxa.max;

import android.Manifest;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import rikka.shizuku.Shizuku;

public class MainActivity extends AppCompatActivity {

    public static final String PREFS_NAME = "voxxa_max_prefs";
    private static final int REQ_SHIZUKU = 1001;
    private static final int REQ_AUDIO = 1002;

    private View pageHome, pageLabs, pageGames, pageMusic;
    private Button navHome, navLabs, navGames, navMusic;
    private TextView tvStatus, tvTelemetry, tvSensiX, tvSensiY, tvDamp, tvNowPlaying;
    private SwitchCompat switchSensi, switchAdaptive;
    private SeekBar sbSensiX, sbSensiY, sbDamp;
    private RadioGroup rgArea;
    private EditText etDpi;
    private ListView lvGames, lvMusic;

    private SharedPreferences prefs;
    private boolean updatingUi = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final List<String> gamePackages = new ArrayList<>();
    private final List<String> gameLabels = new ArrayList<>();
    private final List<VoxxaMusicService.Track> tracks = new ArrayList<>();
    private VoxxaMusicService musicService;

    private final ServiceConnection musicConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            musicService = ((VoxxaMusicService.LocalBinder) service).getService();
            updateNowPlaying();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            musicService = null;
        }
    };

    private final Shizuku.OnRequestPermissionResultListener shizukuListener = (code, grantResult) -> {
        if (code == REQ_SHIZUKU && grantResult == PackageManager.PERMISSION_GRANTED) {
            VoxxaEngineBridge.getInstance().bindShizukuIfReady(this, this::refreshStatus);
        }
        refreshStatus();
    };

    private final Runnable telemetryTick = new Runnable() {
        @Override
        public void run() {
            updateTelemetry();
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        bindViews();
        if (!VoxxaGuard.verifyApp(this)) {
            finish();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1003);
        }
        Shizuku.addRequestPermissionResultListener(shizukuListener);
        VoxxaEngineBridge.getInstance().bindShizukuIfReady(this, this::refreshStatus);

        Intent mi = new Intent(this, VoxxaMusicService.class);
        bindService(mi, musicConn, BIND_AUTO_CREATE);

        loadSensiPrefs();
        loadInstalledApps();
        loadLocalMusic();
        refreshStatus();
        handler.post(telemetryTick);
    }

    private void bindViews() {
        pageHome = findViewById(R.id.pageHome);
        pageLabs = findViewById(R.id.pageLabs);
        pageGames = findViewById(R.id.pageGames);
        pageMusic = findViewById(R.id.pageMusic);

        navHome = findViewById(R.id.navHome);
        navLabs = findViewById(R.id.navLabs);
        navGames = findViewById(R.id.navGames);
        navMusic = findViewById(R.id.navMusic);

        tvStatus = findViewById(R.id.tvStatus);
        tvTelemetry = findViewById(R.id.tvTelemetry);
        tvSensiX = findViewById(R.id.tvSensiX);
        tvSensiY = findViewById(R.id.tvSensiY);
        tvDamp = findViewById(R.id.tvDamp);
        tvNowPlaying = findViewById(R.id.tvNowPlaying);

        switchSensi = findViewById(R.id.switchSensi);
        switchAdaptive = findViewById(R.id.switchAdaptive);
        sbSensiX = findViewById(R.id.sbSensiX);
        sbSensiY = findViewById(R.id.sbSensiY);
        sbDamp = findViewById(R.id.sbDamp);
        rgArea = findViewById(R.id.rgArea);
        etDpi = findViewById(R.id.etDpi);
        lvGames = findViewById(R.id.lvGames);
        lvMusic = findViewById(R.id.lvMusic);

        navHome.setOnClickListener(v -> showTab(0));
        navLabs.setOnClickListener(v -> showTab(1));
        navGames.setOnClickListener(v -> showTab(2));
        navMusic.setOnClickListener(v -> showTab(3));

        findViewById(R.id.btnShizuku).setOnClickListener(v -> requestShizuku());
        findViewById(R.id.btnQuickBoost).setOnClickListener(v ->
                VoxxaEngineBridge.getInstance().boostDevice(this, null, () ->
                        runOnUiThread(() -> Toast.makeText(this, "Boost selesai", Toast.LENGTH_SHORT).show())));

        findViewById(R.id.btnOverlayPanel).setOnClickListener(v -> toggleOverlayService(VoxxaPanelService.class, VoxxaPanelService.isRunning()));
        findViewById(R.id.btnOverlayMonitor).setOnClickListener(v -> toggleOverlayService(MonitorOverlayService.class, MonitorOverlayService.isRunning()));
        findViewById(R.id.btnOverlayCrosshair).setOnClickListener(v -> toggleOverlayService(CrosshairOverlayService.class, CrosshairOverlayService.isRunning()));

        switchSensi.setOnCheckedChangeListener((b, isChecked) -> {
            if (updatingUi) return;
            if (isChecked && !VoxxaEngineBridge.getInstance().isShizukuReady()) {
                Toast.makeText(this, "Aktifkan & izinkan Shizuku dulu", Toast.LENGTH_SHORT).show();
                updatingUi = true;
                switchSensi.setChecked(false);
                updatingUi = false;
                return;
            }
            saveAndSyncSensi();
        });

        SeekBar.OnSeekBarChangeListener seekListener = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                updateSensiLabels();
                if (fromUser && switchSensi.isChecked()) saveAndSyncSensi();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { saveAndSyncSensi(); }
        };
        sbSensiX.setOnSeekBarChangeListener(seekListener);
        sbSensiY.setOnSeekBarChangeListener(seekListener);
        sbDamp.setOnSeekBarChangeListener(seekListener);
        rgArea.setOnCheckedChangeListener((g, id) -> { if (!updatingUi) saveAndSyncSensi(); });
        switchAdaptive.setOnCheckedChangeListener((b, c) -> { if (!updatingUi) saveAndSyncSensi(); });

        findViewById(R.id.btnHzDefault).setOnClickListener(v -> applyHz(0));
        findViewById(R.id.btnHz90).setOnClickListener(v -> applyHz(90));
        findViewById(R.id.btnHz120).setOnClickListener(v -> applyHz(120));
        findViewById(R.id.btnApplyDpi).setOnClickListener(v -> {
            String txt = etDpi.getText().toString().trim();
            if (txt.isEmpty()) return;
            try {
                int dpi = Integer.parseInt(txt);
                if (dpi < 160 || dpi > 960) {
                    Toast.makeText(this, "DPI harus 160..960", Toast.LENGTH_SHORT).show();
                    return;
                }
                VoxxaEngineBridge.getInstance().applyDpi(dpi, () ->
                        runOnUiThread(() -> Toast.makeText(this, "DPI diset: " + dpi, Toast.LENGTH_SHORT).show()));
            } catch (NumberFormatException ignored) {}
        });
        findViewById(R.id.btnResetDpi).setOnClickListener(v ->
                VoxxaEngineBridge.getInstance().applyDpi(0, () ->
                        runOnUiThread(() -> Toast.makeText(this, "DPI di-reset", Toast.LENGTH_SHORT).show())));
        findViewById(R.id.btnAnimFast).setOnClickListener(v ->
                VoxxaEngineBridge.getInstance().applyAnimationScale(0.5f, () ->
                        runOnUiThread(() -> Toast.makeText(this, "Animasi 0.5x", Toast.LENGTH_SHORT).show())));
        findViewById(R.id.btnAnimNormal).setOnClickListener(v ->
                VoxxaEngineBridge.getInstance().applyAnimationScale(1.0f, () ->
                        runOnUiThread(() -> Toast.makeText(this, "Animasi 1.0x", Toast.LENGTH_SHORT).show())));

        findViewById(R.id.btnMusicPlay).setOnClickListener(v -> {
            if (musicService != null) {
                musicService.togglePlayPause();
                updateNowPlaying();
            }
        });
        findViewById(R.id.btnMusicNext).setOnClickListener(v -> {
            if (musicService != null) {
                musicService.next();
                updateNowPlaying();
            }
        });
        findViewById(R.id.btnMusicPrev).setOnClickListener(v -> {
            if (musicService != null) {
                musicService.prev();
                updateNowPlaying();
            }
        });
    }

    private void showTab(int tab) {
        pageHome.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        pageLabs.setVisibility(tab == 1 ? View.VISIBLE : View.GONE);
        pageGames.setVisibility(tab == 2 ? View.VISIBLE : View.GONE);
        pageMusic.setVisibility(tab == 3 ? View.VISIBLE : View.GONE);

        int active = Color.parseColor("#00F0C8");
        int muted = Color.parseColor("#7FA3A0");
        navHome.setTextColor(tab == 0 ? active : muted);
        navLabs.setTextColor(tab == 1 ? active : muted);
        navGames.setTextColor(tab == 2 ? active : muted);
        navMusic.setTextColor(tab == 3 ? active : muted);
    }

    private void applyHz(int hz) {
        if (!VoxxaEngineBridge.getInstance().isShizukuReady()) {
            Toast.makeText(this, "Butuh Shizuku aktif", Toast.LENGTH_SHORT).show();
            return;
        }
        VoxxaEngineBridge.getInstance().applyRefreshRate(hz, () ->
                runOnUiThread(() -> Toast.makeText(this, hz == 0 ? "Refresh rate: Auto" : ("Refresh rate: " + hz + "Hz"), Toast.LENGTH_SHORT).show()));
    }

    private void toggleOverlayService(Class<?> cls, boolean running) {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            return;
        }
        Intent i = new Intent(this, cls);
        if (running) stopService(i);
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
    }

    private void loadSensiPrefs() {
        updatingUi = true;
        switchSensi.setChecked(prefs.getBoolean("enabled", false));
        switchAdaptive.setChecked(prefs.getBoolean("adaptive", false));
        sbSensiX.setProgress(Math.max(0, Math.min(45, prefs.getInt("sensi_x", 0) + 10)));
        sbSensiY.setProgress(Math.max(0, Math.min(45, prefs.getInt("sensi_y", 0) + 10)));
        sbDamp.setProgress(Math.max(0, Math.min(100, prefs.getInt("damp", 0))));
        int area = prefs.getInt("area", 0);
        if (area == 1) rgArea.check(R.id.rbLeft);
        else if (area == 2) rgArea.check(R.id.rbRight);
        else rgArea.check(R.id.rbAll);
        updateSensiLabels();
        updatingUi = false;
    }

    private void updateSensiLabels() {
        int x = sbSensiX.getProgress() - 10;
        int y = sbSensiY.getProgress() - 10;
        int damp = sbDamp.getProgress();
        tvSensiX.setText(String.format(Locale.US, "%.2fx (%d / 35)", VoxxaEngineBridge.computeScale(x, damp), x));
        tvSensiY.setText(String.format(Locale.US, "%.2fx (%d / 35)", VoxxaEngineBridge.computeScale(y, damp), y));
        tvDamp.setText(damp + "%");
    }

    private void saveAndSyncSensi() {
        boolean en = switchSensi.isChecked();
        boolean ad = switchAdaptive.isChecked();
        int x = sbSensiX.getProgress() - 10;
        int y = sbSensiY.getProgress() - 10;
        int damp = sbDamp.getProgress();
        int id = rgArea.getCheckedRadioButtonId();
        int area = (id == R.id.rbLeft) ? 1 : (id == R.id.rbRight) ? 2 : 0;

        prefs.edit()
                .putBoolean("enabled", en)
                .putBoolean("adaptive", ad)
                .putInt("sensi_x", x)
                .putInt("sensi_y", y)
                .putInt("damp", damp)
                .putInt("area", area)
                .apply();
        VoxxaEngineBridge.getInstance().updateSensi(this, en, x, y, damp, area, ad);
        refreshStatus();
    }

    private void loadInstalledApps() {
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        List<String[]> rows = new ArrayList<>();
        String self = getPackageName();
        for (ApplicationInfo app : apps) {
            if ((app.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            if (self.equals(app.packageName)) continue;
            if (pm.getLaunchIntentForPackage(app.packageName) == null) continue;
            rows.add(new String[]{app.loadLabel(pm).toString(), app.packageName});
        }
        Collections.sort(rows, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        gameLabels.clear();
        gamePackages.clear();
        for (String[] r : rows) {
            gameLabels.add(r[0] + " (" + r[1] + ")");
            gamePackages.add(r[1]);
        }
        lvGames.setAdapter(new ArrayAdapter<>(this, R.layout.item_voxxa_list, gameLabels));
        lvGames.setOnItemClickListener((parent, view, pos, id) -> {
            String pkg = gamePackages.get(pos);
            if (Settings.canDrawOverlays(this) && !VoxxaPanelService.isRunning()) {
                toggleOverlayService(VoxxaPanelService.class, false);
            }
            VoxxaEngineBridge.getInstance().boostDevice(this, pkg, () -> runOnUiThread(() -> {
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch != null) startActivity(launch);
            }));
        });
    }

    private void loadLocalMusic() {
        String perm = (Build.VERSION.SDK_INT >= 33)
                ? Manifest.permission.READ_MEDIA_AUDIO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_AUDIO);
            return;
        }
        tracks.clear();
        List<String> titles = new ArrayList<>();
        try (Cursor c = getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST},
                MediaStore.Audio.Media.IS_MUSIC + "!=0", null,
                MediaStore.Audio.Media.TITLE + " ASC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String title = c.getString(1);
                    String artist = c.getString(2);
                    Uri uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, String.valueOf(id));
                    tracks.add(new VoxxaMusicService.Track(title, artist == null ? "Unknown" : artist, uri));
                    titles.add(title + " — " + (artist == null ? "Unknown" : artist));
                }
            }
        } catch (Throwable ignored) {}

        lvMusic.setAdapter(new ArrayAdapter<>(this, R.layout.item_voxxa_list, titles));
        lvMusic.setOnItemClickListener((p, v, pos, id) -> {
            if (musicService != null) {
                musicService.setPlaylistAndPlay(tracks, pos);
                updateNowPlaying();
            }
        });
    }

    private void updateNowPlaying() {
        if (musicService == null) return;
        VoxxaMusicService.Track t = musicService.getCurrentTrack();
        tvNowPlaying.setText(t == null ? "VOXXA Music — Tap lagu di bawah" : ("Playing: " + t.title + " - " + t.artist));
    }

    private void updateTelemetry() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        long usedMb = 0, totalMb = 0;
        if (am != null) {
            am.getMemoryInfo(mi);
            totalMb = mi.totalMem / (1024 * 1024);
            usedMb = (mi.totalMem - mi.availMem) / (1024 * 1024);
        }
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int lvl = (bat != null) ? bat.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) : 0;
        float temp = ((bat != null) ? bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) : 0) / 10f;
        tvTelemetry.setText(String.format(Locale.US,
                "RAM: %d / %d MB   |   Battery: %d%%   |   Temp: %.1f°C", usedMb, totalMb, lvl, temp));
    }

    private void requestShizuku() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(this, "Shizuku belum aktif", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            VoxxaEngineBridge.getInstance().bindShizukuIfReady(this, this::refreshStatus);
            Toast.makeText(this, "Shizuku siap", Toast.LENGTH_SHORT).show();
        } else {
            Shizuku.requestPermission(REQ_SHIZUKU);
        }
    }

    private void refreshStatus() {
        runOnUiThread(() -> {
            boolean alive = Shizuku.pingBinder();
            boolean granted = alive && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
            String eng = switchSensi.isChecked() ? "ACTIVE" : "Standby";
            String shz = !alive ? "Shizuku: Off" : (granted ? "Shizuku: Ready" : "Shizuku: Need Perm");
            tvStatus.setText("Engine: " + eng + "  |  " + shz);
        });
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_AUDIO && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            loadLocalMusic();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        Shizuku.removeRequestPermissionResultListener(shizukuListener);
        try { unbindService(musicConn); } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
