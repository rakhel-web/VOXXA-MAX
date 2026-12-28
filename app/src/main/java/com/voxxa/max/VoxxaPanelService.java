package com.voxxa.max;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.SwitchCompat;

import java.util.Locale;

/**
 * Floating VOXXA MAX Game Panel with VX Logo Bubble.
 */
public class VoxxaPanelService extends Service {

    private static volatile boolean sRunning = false;

    private WindowManager wm;
    private ImageView bubbleView;
    private WindowManager.LayoutParams bubbleParams;
    private LinearLayout panelView;
    private WindowManager.LayoutParams panelParams;
    private boolean panelOpen = false;

    public static boolean isRunning() {
        return sRunning;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sRunning = true;
        startForegroundCompat();

        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        createBubble();
        createPanel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        if (wm != null) {
            if (bubbleView != null) wm.removeView(bubbleView);
            if (panelView != null && panelOpen) wm.removeView(panelView);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundCompat() {
        String channelId = "voxxa_max_panel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    channelId, "VOXXA MAX Panel", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);
        startForeground(101, nb.setContentTitle("VOXXA MAX")
                .setContentText("Floating Game Panel aktif")
                .setSmallIcon(R.mipmap.ic_launcher)
                .build());
    }

    private int overlayType() {
        return (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void createBubble() {
        bubbleView = new ImageView(this);
        bubbleView.setImageResource(R.drawable.voxxa_logo);
        bubbleView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable border = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#CC142830"), Color.parseColor("#B0091419")});
        border.setStroke(dp(2), Color.parseColor("#9900F0C8"));
        border.setCornerRadius(dp(16));
        bubbleView.setBackground(border);
        int pad = dp(2);
        bubbleView.setPadding(pad, pad, pad, pad);

        bubbleParams = new WindowManager.LayoutParams(
                dp(48), dp(48),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        bubbleParams.gravity = Gravity.TOP | Gravity.START;
        bubbleParams.x = dp(16);
        bubbleParams.y = dp(160);

        bubbleView.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downX, downY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = bubbleParams.x;
                        initY = bubbleParams.y;
                        downX = e.getRawX();
                        downY = e.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(e.getRawX() - downX);
                        int dy = Math.round(e.getRawY() - downY);
                        if (Math.abs(dx) > 8 || Math.abs(dy) > 8) moved = true;
                        bubbleParams.x = initX + dx;
                        bubbleParams.y = initY + dy;
                        wm.updateViewLayout(bubbleView, bubbleParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) togglePanel();
                        return true;
                }
                return false;
            }
        });
        wm.addView(bubbleView, bubbleParams);
    }

    private void createPanel() {
        SharedPreferences prefs = getSharedPreferences("voxxa_max_prefs", MODE_PRIVATE);

        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        int p = dp(14);
        panelView.setPadding(p, p, p, p);

        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#D9142A32"), Color.parseColor("#CC0A161C")});
        bg.setStroke(dp(1), Color.parseColor("#8000F0C8"));
        bg.setCornerRadius(dp(20));
        panelView.setBackground(bg);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.voxxa_logo);
        hdr.addView(logo, new LinearLayout.LayoutParams(dp(28), dp(28)));

        TextView title = new TextView(this);
        title.setText("  VOXXA MAX");
        title.setTextColor(Color.parseColor("#00F0C8"));
        title.setTextSize(14);
        hdr.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        SwitchCompat sw = new SwitchCompat(new ContextThemeWrapper(this, R.style.Theme_VoxxaMax));
        sw.setChecked(prefs.getBoolean("enabled", false));
        hdr.addView(sw);
        panelView.addView(hdr);

        TextView tvX = new TextView(this);
        tvX.setTextColor(Color.parseColor("#E6F7F4"));
        tvX.setTextSize(12);
        SeekBar sbX = new SeekBar(this);
        sbX.setMax(45);
        sbX.setProgress(Math.max(0, Math.min(45, prefs.getInt("sensi_x", 0) + 10)));

        TextView tvY = new TextView(this);
        tvY.setTextColor(Color.parseColor("#E6F7F4"));
        tvY.setTextSize(12);
        SeekBar sbY = new SeekBar(this);
        sbY.setMax(45);
        sbY.setProgress(Math.max(0, Math.min(45, prefs.getInt("sensi_y", 0) + 10)));

        panelView.addView(tvX);
        panelView.addView(sbX);
        panelView.addView(tvY);
        panelView.addView(sbY);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button btnBoost = new Button(this);
        btnBoost.setText("Boost");
        btnBoost.setTextSize(11);
        btnBoost.setTextColor(Color.parseColor("#00F0C8"));
        btnBoost.setOnClickListener(v -> {
            VoxxaEngineBridge.getInstance().boostDevice(this, null, () ->
                    btnBoost.post(() -> Toast.makeText(this, "RAM & Game Boost OK", Toast.LENGTH_SHORT).show()));
        });

        Button btnCross = new Button(this);
        btnCross.setText("Crosshair");
        btnCross.setTextSize(11);
        btnCross.setTextColor(Color.parseColor("#00F0C8"));
        btnCross.setOnClickListener(v -> {
            Intent ci = new Intent(this, CrosshairOverlayService.class);
            if (CrosshairOverlayService.isRunning()) stopService(ci);
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(ci);
            else startService(ci);
        });

        row.addView(btnBoost, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(btnCross, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        panelView.addView(row);

        Runnable sync = () -> {
            int x = sbX.getProgress() - 10;
            int y = sbY.getProgress() - 10;
            int damp = prefs.getInt("damp", 0);
            int area = prefs.getInt("area", 0);
            boolean adaptive = prefs.getBoolean("adaptive", false);
            boolean en = sw.isChecked();
            tvX.setText(String.format(Locale.US, "X: %.2fx (%d/35)", VoxxaEngineBridge.computeScale(x, damp), x));
            tvY.setText(String.format(Locale.US, "Y: %.2fx (%d/35)", VoxxaEngineBridge.computeScale(y, damp), y));
            prefs.edit().putBoolean("enabled", en).putInt("sensi_x", x).putInt("sensi_y", y).apply();
            VoxxaEngineBridge.getInstance().updateSensi(this, en, x, y, damp, area, adaptive);
        };
        sync.run();

        sw.setOnCheckedChangeListener((b, c) -> sync.run());
        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int pr, boolean u) { if (u) sync.run(); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { sync.run(); }
        };
        sbX.setOnSeekBarChangeListener(l);
        sbY.setOnSeekBarChangeListener(l);

        panelParams = new WindowManager.LayoutParams(
                dp(250), WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.x = dp(72);
        panelParams.y = dp(160);
    }

    private void togglePanel() {
        if (panelOpen) {
            wm.removeView(panelView);
            panelOpen = false;
        } else {
            wm.addView(panelView, panelParams);
            panelOpen = true;
        }
    }
}
