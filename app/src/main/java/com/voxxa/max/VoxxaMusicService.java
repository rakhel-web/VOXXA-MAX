package com.voxxa.max;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;

import java.util.ArrayList;
import java.util.List;

/**
 * Local Music Playback Foreground Service for VOXXA MAX.
 */
public class VoxxaMusicService extends Service {

    public static final class Track {
        public final String title;
        public final String artist;
        public final Uri uri;

        public Track(String title, String artist, Uri uri) {
            this.title = title;
            this.artist = artist;
            this.uri = uri;
        }
    }

    public final class LocalBinder extends Binder {
        public VoxxaMusicService getService() {
            return VoxxaMusicService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private MediaPlayer player;
    private final List<Track> playlist = new ArrayList<>();
    private int currentIndex = -1;

    @Override
    public void onCreate() {
        super.onCreate();
        startForegroundCompat("VOXXA Music Ready");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    public void setPlaylistAndPlay(List<Track> tracks, int index) {
        playlist.clear();
        playlist.addAll(tracks);
        playAt(index);
    }

    public void playAt(int index) {
        if (playlist.isEmpty() || index < 0 || index >= playlist.size()) return;
        currentIndex = index;
        Track t = playlist.get(index);
        try {
            if (player != null) {
                player.release();
            }
            player = new MediaPlayer();
            player.setDataSource(this, t.uri);
            player.setOnCompletionListener(mp -> next());
            player.prepare();
            player.start();
            startForegroundCompat(t.title + " - " + t.artist);
        } catch (Throwable ignored) {}
    }

    public void togglePlayPause() {
        if (player == null) return;
        if (player.isPlaying()) player.pause();
        else player.start();
    }

    public void next() {
        if (playlist.isEmpty()) return;
        playAt((currentIndex + 1) % playlist.size());
    }

    public void prev() {
        if (playlist.isEmpty()) return;
        playAt((currentIndex - 1 + playlist.size()) % playlist.size());
    }

    public boolean isPlaying() {
        return player != null && player.isPlaying();
    }

    public Track getCurrentTrack() {
        if (currentIndex >= 0 && currentIndex < playlist.size()) return playlist.get(currentIndex);
        return null;
    }

    private void startForegroundCompat(String text) {
        String chId = "voxxa_music_ch";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(chId, "VOXXA Music", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, chId)
                : new Notification.Builder(this);
        startForeground(104, nb.setContentTitle("VOXXA MAX Music")
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .build());
    }

    @Override
    public void onDestroy() {
        if (player != null) {
            player.release();
            player = null;
        }
        super.onDestroy();
    }
}
