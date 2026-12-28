package com.voxxa.max;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * Non-touchable center Crosshair overlay (Plus / Dot / Circle).
 */
public class CrosshairOverlayService extends Service {

    private static volatile boolean sRunning = false;

    private WindowManager wm;
    private CrosshairView view;

    public static boolean isRunning() {
        return sRunning;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sRunning = true;
        startForegroundCompat();

        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        SharedPreferences prefs = getSharedPreferences("voxxa_max_prefs", MODE_PRIVATE);
        int style = prefs.getInt("cross_style", 0); // 0=Plus, 1=Dot, 2=Circle
        int color = prefs.getInt("cross_color", Color.parseColor("#00F0C8"));

        view = new CrosshairView(this, style, color);
        int type = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        int sz = dp(36);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                sz, sz, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        wm.addView(view, lp);
    }

    private void startForegroundCompat() {
        String chId = "voxxa_crosshair_ch";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(chId, "VOXXA Crosshair", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, chId)
                : new Notification.Builder(this);
        startForeground(103, nb.setContentTitle("VOXXA MAX Crosshair")
                .setContentText("Crosshair aktif")
                .setSmallIcon(R.mipmap.ic_launcher)
                .build());
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        if (wm != null && view != null) wm.removeView(view);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static final class CrosshairView extends View {
        private final int style;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CrosshairView(Context ctx, int style, int color) {
            super(ctx);
            this.style = style;
            paint.setColor(color);
            paint.setStrokeWidth(ctx.getResources().getDisplayMetrics().density * 2f);
            paint.setStyle(Paint.Style.STROKE);
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = Math.min(cx, cy) * 0.65f;
            if (style == 1) {
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy, r * 0.28f, paint);
            } else if (style == 2) {
                paint.setStyle(Paint.Style.STROKE);
                c.drawCircle(cx, cy, r * 0.7f, paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy, r * 0.14f, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                float gap = r * 0.25f;
                c.drawLine(cx - r, cy, cx - gap, cy, paint);
                c.drawLine(cx + gap, cy, cx + r, cy, paint);
                c.drawLine(cx, cy - r, cx, cy - gap, paint);
                c.drawLine(cx, cy + gap, cx, cy + r, paint);
            }
        }
    }
}
