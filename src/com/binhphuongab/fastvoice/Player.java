package com.binhphuongab.fastvoice;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

/**
 * One MediaPlayer with audio focus and a ~5 Hz tick, used by the inline player in the list and by
 * the floating PlayerActivity. All callbacks arrive on the main thread.
 */
final class Player {
    interface Listener {
        /** Playing / paused / position changed. */
        void onPlayerUpdate();
        /** File could not be opened or playback failed. */
        void onPlayerError(String message);
    }

    private final Context ctx;
    private final Listener listener;
    private final AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final AudioFocusRequest focus;
    private MediaPlayer mp;
    private Uri uri;
    private int duration;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            listener.onPlayerUpdate();
            if (isPlaying()) main.postDelayed(this, 200);
        }
    };

    Player(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        this.audio = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        this.focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(change -> {
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause();
                }, main)
                .build();
    }

    Uri uri() { return uri; }

    /** Loads {@code u} (releasing whatever was loaded) and optionally starts it. */
    boolean open(Uri u, boolean autoplay) {
        release();
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(attrs);
            p.setDataSource(ctx, u);
            p.prepare();
        } catch (Exception e) {
            p.release();
            listener.onPlayerError("Không mở được file: " + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? " – " + e.getMessage() : ""));
            return false;
        }
        p.setOnCompletionListener(x -> {
            x.seekTo(0);
            audio.abandonAudioFocusRequest(focus);
            main.removeCallbacks(tick);
            listener.onPlayerUpdate();
        });
        p.setOnErrorListener((x, what, extra) -> {
            listener.onPlayerError("Lỗi phát (" + what + "/" + extra + ")");
            release();
            listener.onPlayerUpdate();
            return true;
        });
        mp = p;
        uri = u;
        duration = Math.max(0, p.getDuration());
        if (autoplay) play(); else listener.onPlayerUpdate();
        return true;
    }

    void play() {
        if (mp == null) return;
        if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_FAILED) return;
        mp.start();
        main.removeCallbacks(tick);
        main.post(tick);
    }

    void pause() {
        if (mp == null) return;
        if (mp.isPlaying()) mp.pause();
        audio.abandonAudioFocusRequest(focus);
        main.removeCallbacks(tick);
        listener.onPlayerUpdate();
    }

    void toggle() { if (isPlaying()) pause(); else play(); }

    void seekTo(int ms) {
        if (mp == null) return;
        mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
        listener.onPlayerUpdate();
    }

    boolean isPlaying() {
        try { return mp != null && mp.isPlaying(); } catch (IllegalStateException e) { return false; }
    }

    int position() {
        try { return mp == null ? 0 : mp.getCurrentPosition(); } catch (IllegalStateException e) { return 0; }
    }

    int duration() { return duration; }

    void release() {
        main.removeCallbacks(tick);
        if (mp != null) {
            try { mp.release(); } catch (Exception ignored) {}
            mp = null;
            audio.abandonAudioFocusRequest(focus);
        }
        uri = null;
        duration = 0;
    }
}
