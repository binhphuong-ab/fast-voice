package com.binhphuongab.fastvoice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records into a pending MediaStore row (Recordings/Fast Voice/…m4a) from a microphone foreground
 * service, so recording carries on with the screen off. Stop publishes the row (IS_PENDING=0);
 * failure or cancel deletes it. The UI polls the static state below.
 */
public class RecorderService extends Service {
    static final String ACTION_START = "com.binhphuongab.fastvoice.START",
            ACTION_PAUSE = "com.binhphuongab.fastvoice.PAUSE",
            ACTION_RESUME = "com.binhphuongab.fastvoice.RESUME",
            ACTION_STOP = "com.binhphuongab.fastvoice.STOP",
            ACTION_CANCEL = "com.binhphuongab.fastvoice.CANCEL";

    static final int IDLE = 0, RECORDING = 1, PAUSED = 2;
    private static final String TAG = "FastVoice", CHANNEL = "rec";
    private static final int NOTIF_ID = 1;

    /** Where recordings live. "Recordings/" only exists as a standard folder from Android 12. */
    static final String REL_PATH = Build.VERSION.SDK_INT >= 31 ? "Recordings/Fast Voice/" : "Music/Fast Voice/";

    // ── state read by the UI (main thread only) ──────────────────────────────────────────────
    private static int state = IDLE;
    private static long accumulated, segmentStart;
    private static String currentName;
    private static RecorderService instance;
    /** Called on the main thread whenever recording starts, pauses, resumes or ends. */
    static Runnable listener;

    static int state() { return state; }
    static String currentName() { return currentName; }
    static long elapsed() {
        return accumulated + (state == RECORDING ? SystemClock.elapsedRealtime() - segmentStart : 0);
    }
    /** 0…1 loudness since the last call, for the level ring. */
    static float level() {
        RecorderService s = instance;
        if (s == null || s.recorder == null || state != RECORDING) return 0;
        try { return Math.min(1f, s.recorder.getMaxAmplitude() / 20000f); } catch (Exception e) { return 0; }
    }

    static void send(Context c, String action) {
        Intent i = new Intent(c, RecorderService.class).setAction(action);
        if (ACTION_START.equals(action)) c.startForegroundService(i); else c.startService(i);
    }

    // ── recording ────────────────────────────────────────────────────────────────────────────
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaRecorder recorder;
    private ParcelFileDescriptor pfd;
    private Uri uri;
    private PowerManager.WakeLock wake;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Đang ghi âm", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        if (ACTION_START.equals(a)) {
            // startForegroundService() requires startForeground() promptly, even if we bail out.
            try {
                startForeground(NOTIF_ID, buildNotification("Đang chuẩn bị…"),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } catch (RuntimeException e) {          // no RECORD_AUDIO, or started from background
                Log.e(TAG, "startForeground failed", e);
                toast("Không ghi âm được: " + e.getMessage());
                stopSelf();
                return START_NOT_STICKY;
            }
            if (state == IDLE) start(); else updateNotification();
        } else if (ACTION_PAUSE.equals(a)) {
            pauseRec();
        } else if (ACTION_RESUME.equals(a)) {
            resumeRec();
        } else if (ACTION_STOP.equals(a)) {
            finish(true);
        } else if (ACTION_CANCEL.equals(a)) {
            finish(false);
        } else if (state == IDLE) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void start() {
        ContentResolver cr = getContentResolver();
        deleteStalePending(cr);
        String name = new SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.ROOT).format(new Date()) + ".m4a";
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, REL_PATH);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (uri == null) throw new IllegalStateException("MediaStore insert returned null");
            pfd = cr.openFileDescriptor(uri, "w");
            if (pfd == null) throw new IllegalStateException("openFileDescriptor returned null");

            MediaRecorder r = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioSamplingRate(48000);
            r.setAudioChannels(1);
            r.setAudioEncodingBitRate(128000);
            r.setOutputFile(pfd.getFileDescriptor());
            r.setOnErrorListener((mr, what, extra) -> {
                Log.e(TAG, "MediaRecorder error " + what + "/" + extra);
                main.post(() -> finish(true));
            });
            recorder = r;
            r.prepare();
            r.start();
        } catch (Exception e) {
            Log.e(TAG, "start failed", e);
            toast("Không ghi âm được: " + e.getMessage());
            cleanup(false);
            return;
        }
        currentName = queryName(uri, name);
        accumulated = 0;
        segmentStart = SystemClock.elapsedRealtime();
        state = RECORDING;
        PowerManager pm = getSystemService(PowerManager.class);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FastVoice:recording");
        wake.acquire(12 * 60 * 60 * 1000L);
        updateNotification();
        notifyUi();
    }

    private void pauseRec() {
        if (state != RECORDING || recorder == null) return;
        try { recorder.pause(); } catch (Exception e) { Log.e(TAG, "pause", e); return; }
        accumulated += SystemClock.elapsedRealtime() - segmentStart;
        state = PAUSED;
        updateNotification();
        notifyUi();
    }

    private void resumeRec() {
        if (state != PAUSED || recorder == null) return;
        try { recorder.resume(); } catch (Exception e) { Log.e(TAG, "resume", e); return; }
        segmentStart = SystemClock.elapsedRealtime();
        state = RECORDING;
        updateNotification();
        notifyUi();
    }

    /** Stops recording; {@code save} publishes the file, otherwise (or on failure) it is deleted. */
    private void finish(boolean save) {
        if (recorder == null) { cleanup(false); return; }
        boolean ok = true;
        try {
            recorder.stop();                 // throws if nothing was captured
        } catch (RuntimeException e) {
            Log.e(TAG, "stop failed", e);
            ok = false;
        }
        boolean saved = save && ok;
        String name = currentName;
        cleanup(saved);
        if (saved) toast("Đã lưu " + Ui.stripExt(name));
        else if (save) toast("Bản ghi quá ngắn hoặc bị lỗi – đã bỏ");
        else toast("Đã huỷ bản ghi");
    }

    /** Releases everything, publishes or deletes the row, leaves the foreground and stops. */
    private void cleanup(boolean publish) {
        if (recorder != null) { try { recorder.release(); } catch (Exception ignored) {} recorder = null; }
        if (pfd != null) { try { pfd.close(); } catch (Exception ignored) {} pfd = null; }
        if (uri != null) {
            ContentResolver cr = getContentResolver();
            try {
                if (publish) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    cr.update(uri, v, null, null);
                } else {
                    cr.delete(uri, null, null);
                }
            } catch (Exception e) {
                Log.e(TAG, "finalize row failed", e);
            }
            uri = null;
        }
        if (wake != null && wake.isHeld()) wake.release();
        wake = null;
        state = IDLE;
        accumulated = 0;
        currentName = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        notifyUi();
    }

    @Override public void onDestroy() {
        if (recorder != null) finish(true);        // killed mid-recording: keep what we have
        instance = null;
        super.onDestroy();
    }

    /** Pending rows left by a crash or a kill mid-recording have no moov atom: unplayable, drop them. */
    private void deleteStalePending(ContentResolver cr) {
        Uri table = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        Bundle q = new Bundle();
        q.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY);
        q.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MediaStore.MediaColumns.RELATIVE_PATH + " = ?");
        q.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[]{REL_PATH});
        try (Cursor c = cr.query(table, new String[]{MediaStore.MediaColumns._ID}, q, null)) {
            while (c != null && c.moveToNext()) cr.delete(ContentUris.withAppendedId(table, c.getLong(0)), null, null);
        } catch (Exception e) {
            Log.w(TAG, "stale pending cleanup", e);
        }
    }

    /** MediaStore may have renamed the file ("… (1).m4a") if the minute was already taken. */
    private String queryName(Uri u, String fallback) {
        Bundle q = new Bundle();
        q.putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE);
        try (Cursor c = getContentResolver().query(u, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, q, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {}
        return fallback;
    }

    // ── notification ─────────────────────────────────────────────────────────────────────────
    private void updateNotification() {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, buildNotification(null));
    }

    private Notification buildNotification(String override) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setColor(Ui.ACCENT)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(open);
        if (override != null) return b.setContentTitle(override).build();
        boolean paused = state == PAUSED;
        b.setContentTitle(paused ? "Đã tạm dừng · " + Ui.timer(elapsed()) : "Đang ghi âm")
         .setContentText(currentName != null ? Ui.stripExt(currentName) : null);
        if (!paused) {
            b.setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis() - elapsed());
        } else {
            b.setShowWhen(false);
        }
        b.addAction(new Notification.Action.Builder(null, paused ? "Tiếp tục" : "Tạm dừng",
                service(paused ? ACTION_RESUME : ACTION_PAUSE, 1)).build());
        b.addAction(new Notification.Action.Builder(null, "Dừng & lưu", service(ACTION_STOP, 2)).build());
        return b.build();
    }

    private PendingIntent service(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, RecorderService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void notifyUi() {
        Runnable l = listener;
        if (l != null) main.post(l);
    }

    private void toast(String s) { main.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show()); }
}
