package com.voxxa.max;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import java.util.Locale;

/**
 * Floating real-time FPS, RAM, and Battery/Temperature monitor pill.
 */
public class MonitorOverlayService extends Service {

    private static volatile boolean sRunning = false;

    private WindowManager wm;
    private TextView tvMonitor;
    private WindowManager.LayoutParams params;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int frameCount = 0;
    private long lastFpsNs = 0L;
    private int currentFps = 0;

    private final Choreographer.FrameCallback frameCb = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!sRunning) return;
            if (lastFpsNs == 0L) lastFpsNs = frameTimeNanos;
            frameCount++;
            long diff = frameTimeNanos - lastFpsNs;
            if (diff >= 1_000_000_000L) {
                currentFps = Math.round((frameCount * 1_000_000_000f) / diff);
                frameCount = 0;
                lastFpsNs = frameTimeNanos;
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Runnable statsUpdater = new Runnable() {
        @Override
        public void run() {
            if (!sRunning) return;
            updateStats();
            handler.postDelayed(this, 1000);
        }
    };

    public static boolean isRunning() {
        return sRunning;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sRunning = true;
        startForegroundCompat();

        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        tvMonitor = new TextView(this);
        tvMonitor.setTextColor(Color.parseColor("#00F0C8"));
        tvMonitor.setTextSize(11);
        int padH = dp(10);
        int padV = dp(6);
        tvMonitor.setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#CC142830"), Color.parseColor("#B80A151B")});
        bg.setStroke(dp(1), Color.parseColor("#8000F0C8"));
        bg.setCornerRadius(dp(14));
        tvMonitor.setBackground(bg);

        int type = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = dp(16);
        params.y = dp(48);

        tvMonitor.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = params.x;
                        initY = params.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = initX + Math.round(e.getRawX() - downX);
                        params.y = initY + Math.round(e.getRawY() - downY);
                        wm.updateViewLayout(tvMonitor, params);
                        return true;
                }
                return false;
            }
        });

        wm.addView(tvMonitor, params);
        Choreographer.getInstance().postFrameCallback(frameCb);
        handler.post(statsUpdater);
    }

    private void updateStats() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        long ramPct = 0;
        if (am != null) {
            am.getMemoryInfo(mi);
            if (mi.totalMem > 0) {
                ramPct = Math.round(((mi.totalMem - mi.availMem) * 100.0) / mi.totalMem);
            }
        }
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int tempTenths = (bat != null) ? bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) : 0;
        int level = (bat != null) ? bat.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) : 0;
        float tempC = tempTenths / 10f;

        tvMonitor.setText(String.format(Locale.US,
                "VX  FPS %d  |  RAM %d%%  |  %.1f°C (%d%%)",
                currentFps, ramPct, tempC, level));
    }

    private void startForegroundCompat() {
        String chId = "voxxa_monitor_ch";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(chId, "VOXXA Monitor", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, chId)
                : new Notification.Builder(this);
        startForeground(102, nb.setContentTitle("VOXXA MAX Monitor")
                .setContentText("Overlay monitor aktif")
                .setSmallIcon(R.mipmap.ic_launcher)
                .build());
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        handler.removeCallbacksAndMessages(null);
        Choreographer.getInstance().removeFrameCallback(frameCb);
        if (wm != null && tvMonitor != null) wm.removeView(tvMonitor);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
