package com.binhphuongab.fastvoice;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The whole app on one screen: big record button with timer, pause/resume, stop = save, and
 * underneath the recordings (newest first) with an inline player. Long-press a recording to
 * rename, share or delete it.
 */
public class MainActivity extends Activity implements Player.Listener {
    private static final int REQ_PERMS = 1, REQ_WRITE = 2, REQ_DELETE = 3;

    private static final class Rec {
        final long id; final Uri uri; final String name; final long added; final long duration; final long size;
        Rec(long id, String name, long added, long duration, long size) {
            this.id = id; this.name = name; this.added = added; this.duration = duration; this.size = size;
            this.uri = ContentUris.withAppendedId(table(), id);
        }
    }

    static Uri table() { return MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY); }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Rec> recs = new ArrayList<>();
    private final RecAdapter adapter = new RecAdapter();
    private Player player;

    private TextView timer, status, countView, emptyView;
    private RecordButton recordButton;
    private ImageView pauseButton, cancelButton;
    private int lastState = -1;

    /** Rename/delete waiting for the system's "allow Fast Voice to modify…" answer. */
    private Runnable pendingWrite;

    // ── lifecycle ────────────────────────────────────────────────────────────────────────────
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        player = new Player(this, this);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        RecorderService.listener = this::onRecorderChanged;
        onRecorderChanged();
        load();
    }

    @Override protected void onPause() {
        RecorderService.listener = null;
        main.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        player.release();
        io.shutdownNow();
        super.onDestroy();
    }

    // ── UI ───────────────────────────────────────────────────────────────────────────────────
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        // Android 15+ draws edge to edge: keep content clear of status bar, nav bar and keyboard.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets b = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsets.CONSUMED;
        });

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(14), dp(18), dp(0));
        TextView title = Ui.text(this, "Fast Voice", 24, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(header);

        // Recorder panel.
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(16), dp(18), dp(16), dp(14));
        timer = Ui.text(this, "00:00", 60, Ui.MUTED);
        timer.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        timer.setFontFeatureSettings("tnum");
        panel.addView(timer, new LinearLayout.LayoutParams(-2, -2));
        status = Ui.text(this, "", 14, Ui.MUTED);
        status.setGravity(Gravity.CENTER);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        panel.addView(status, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        pauseButton = Ui.iconButton(this, R.drawable.ic_pause, Ui.SURFACE_2, 56, 15);
        pauseButton.setContentDescription("Tạm dừng / tiếp tục");
        pauseButton.setOnClickListener(v -> RecorderService.send(this,
                RecorderService.state() == RecorderService.PAUSED ? RecorderService.ACTION_RESUME : RecorderService.ACTION_PAUSE));
        cancelButton = Ui.iconButton(this, R.drawable.ic_close, Ui.SURFACE_2, 56, 16);
        cancelButton.setContentDescription("Huỷ bản ghi");
        cancelButton.setOnClickListener(v -> confirmCancel());
        recordButton = new RecordButton(this);
        recordButton.setContentDescription("Ghi âm / dừng và lưu");
        recordButton.setOnClickListener(v -> onRecordTap());
        controls.addView(pauseButton, new LinearLayout.LayoutParams(dp(56), dp(56)));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(136), dp(136));
        rlp.setMargins(dp(14), dp(6), dp(14), dp(0));
        controls.addView(recordButton, rlp);
        controls.addView(cancelButton, new LinearLayout.LayoutParams(dp(56), dp(56)));
        panel.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        root.addView(panel);

        LinearLayout listHeader = new LinearLayout(this);
        listHeader.setPadding(dp(18), dp(6), dp(18), dp(4));
        TextView lh = Ui.text(this, "Bản ghi", 13, Ui.ACCENT_TEXT);
        lh.setTypeface(Typeface.DEFAULT_BOLD);
        listHeader.addView(lh, new LinearLayout.LayoutParams(0, -2, 1));
        countView = Ui.text(this, "", 13, Ui.MUTED);
        listHeader.addView(countView);
        root.addView(listHeader);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> onRecTap(recs.get(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> { showActions(recs.get(pos)); return true; });
        emptyView = Ui.text(this, "", 15, Ui.MUTED);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(30), dp(36), dp(30), dp(36));
        FrameLayout frame = new FrameLayout(this);
        frame.addView(list, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(emptyView, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        list.setEmptyView(emptyView);
        root.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));

        setContentView(root);
    }

    // ── recorder ─────────────────────────────────────────────────────────────────────────────
    private void onRecordTap() {
        if (RecorderService.state() != RecorderService.IDLE) {
            RecorderService.send(this, RecorderService.ACTION_STOP);
            return;
        }
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && !getSharedPreferences("ui", MODE_PRIVATE).getBoolean("askedNotif", false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (need.isEmpty()) startRecording();
        else requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code != REQ_PERMS) return;
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("askedNotif", true).apply();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startRecording();
        } else {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Cần quyền micro")
                    .setMessage("Fast Voice cần quyền dùng micro để ghi âm.")
                    .setPositiveButton("Mở cài đặt", (d, w) -> startActivity(new Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("Để sau", null)
                    .show();
        }
    }

    private void startRecording() {
        player.pause();
        RecorderService.send(this, RecorderService.ACTION_START);
    }

    private void confirmCancel() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Huỷ bản ghi này?")
                .setMessage("Phần đã ghi sẽ bị xoá, không lưu lại.")
                .setPositiveButton("Huỷ bản ghi", (d, w) -> RecorderService.send(this, RecorderService.ACTION_CANCEL))
                .setNegativeButton("Ghi tiếp", null)
                .show();
    }

    private void onRecorderChanged() {
        int s = RecorderService.state();
        boolean idle = s == RecorderService.IDLE;
        pauseButton.setVisibility(idle ? View.INVISIBLE : View.VISIBLE);
        cancelButton.setVisibility(idle ? View.INVISIBLE : View.VISIBLE);
        pauseButton.setImageResource(s == RecorderService.PAUSED ? R.drawable.ic_mic : R.drawable.ic_pause);
        recordButton.setRecording(!idle);
        timer.setTextColor(s == RecorderService.RECORDING ? Ui.TEXT : s == RecorderService.PAUSED ? Ui.ACCENT_TEXT : Ui.MUTED);
        status.setText(idle ? "Chạm để ghi âm"
                : s == RecorderService.PAUSED ? "Đã tạm dừng – chạm micro để ghi tiếp"
                : "Đang ghi · " + Ui.stripExt(RecorderService.currentName()));
        updateTimer();
        if (lastState > 0 && idle) load();                   // just saved (or discarded)
        lastState = s;
        main.removeCallbacks(tick);
        if (!idle) main.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateTimer();
            recordButton.setLevel(RecorderService.level());
            if (RecorderService.state() != RecorderService.IDLE) main.postDelayed(this, 80);
        }
    };

    private void updateTimer() {
        timer.setText(Ui.timer(RecorderService.state() == RecorderService.IDLE ? 0 : RecorderService.elapsed()));
    }

    // ── recordings list ──────────────────────────────────────────────────────────────────────
    private int generation;

    private void load() {
        final int gen = ++generation;
        io.execute(() -> {
            List<Rec> found = query();
            runOnUiThread(() -> {
                if (gen != generation || isFinishing()) return;
                recs.clear();
                recs.addAll(found);
                countView.setText(recs.isEmpty() ? "" : String.valueOf(recs.size()));
                emptyView.setText("Chưa có bản ghi nào.\nChạm nút micro để bắt đầu.");
                if (player.uri() != null && indexOf(player.uri()) < 0) player.release();   // deleted elsewhere
                adapter.notifyDataSetChanged();
            });
        });
    }

    /** Our own rows only (no storage permission needed for files this app created). */
    private List<Rec> query() {
        List<Rec> out = new ArrayList<>();
        String[] proj = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.SIZE};
        try (Cursor c = getContentResolver().query(table(), proj,
                MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[]{RecorderService.REL_PATH + "%"},
                MediaStore.MediaColumns.DATE_ADDED + " DESC, " + MediaStore.MediaColumns._ID + " DESC")) {
            while (c != null && c.moveToNext()) {
                out.add(new Rec(c.getLong(0), c.getString(1), c.getLong(2) * 1000L, c.getLong(3), c.getLong(4)));
            }
        } catch (RuntimeException e) {
            runOnUiThread(() -> Toast.makeText(this, "Lỗi đọc danh sách: " + e.getMessage(), Toast.LENGTH_LONG).show());
        }
        return out;
    }

    private int indexOf(Uri u) {
        for (int i = 0; i < recs.size(); i++) if (recs.get(i).uri.equals(u)) return i;
        return -1;
    }

    private void onRecTap(Rec r) {
        if (RecorderService.state() != RecorderService.IDLE) {
            Toast.makeText(this, "Đang ghi âm – dừng ghi trước khi nghe", Toast.LENGTH_SHORT).show();
            return;
        }
        if (r.uri.equals(player.uri())) player.toggle();
        else player.open(r.uri, true);
        adapter.notifyDataSetChanged();
    }

    // Player.Listener
    @Override public void onPlayerUpdate() { bindPlayingRow(); }
    @Override public void onPlayerError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        adapter.notifyDataSetChanged();
    }

    // ── long-press actions ───────────────────────────────────────────────────────────────────
    private void showActions(Rec r) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(Ui.stripExt(r.name))
                .setItems(new String[]{"Đổi tên", "Chia sẻ…", "Xoá"}, (d, which) -> {
                    if (which == 0) rename(r);
                    else if (which == 1) share(r);
                    else confirmDelete(r);
                }).show();
    }

    private void rename(Rec r) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(Ui.TEXT);
        input.setText(Ui.stripExt(r.name));
        input.selectAll();
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(22), dp(8), dp(22), 0);
        wrap.addView(input);
        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Đổi tên")
                .setView(wrap)
                .setPositiveButton("Lưu", (d, w) -> {
                    String n = input.getText().toString().trim().replaceAll("[/\\\\:*?\"<>|]", "-");
                    if (n.isEmpty() || n.equals(Ui.stripExt(r.name))) return;
                    if (!n.toLowerCase(Locale.ROOT).endsWith(".m4a")) n += ".m4a";
                    final String newName = n;
                    runWrite(r.uri, () -> {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.MediaColumns.DISPLAY_NAME, newName);
                        getContentResolver().update(r.uri, v, null, null);
                        load();
                    });
                })
                .setNegativeButton("Thôi", null)
                .create();
        dlg.setOnShowListener(d -> {
            input.requestFocus();
            input.postDelayed(() -> ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT), 150);
        });
        dlg.show();
    }

    private void share(Rec r) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("audio/mp4")
                .putExtra(Intent.EXTRA_STREAM, r.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(android.content.ClipData.newRawUri(r.name, r.uri));
        startActivity(Intent.createChooser(send, "Chia sẻ bản ghi"));
    }

    private void confirmDelete(Rec r) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Xoá bản ghi?")
                .setMessage("\"" + Ui.stripExt(r.name) + "\" sẽ bị xoá vĩnh viễn.")
                .setPositiveButton("Xoá", (d, w) -> delete(r))
                .setNegativeButton("Thôi", null)
                .show();
    }

    private void delete(Rec r) {
        if (r.uri.equals(player.uri())) player.release();
        try {
            getContentResolver().delete(r.uri, null, null);
            load();
        } catch (SecurityException e) {
            // Not ours any more (e.g. after reinstall): let the system ask the user.
            PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(r.uri));
            launch(pi.getIntentSender(), REQ_DELETE);
        }
    }

    /** Runs a MediaStore write; if the system says the file isn't ours, asks for consent and retries. */
    private void runWrite(Uri uri, Runnable write) {
        try {
            write.run();
        } catch (SecurityException e) {
            IntentSender sender = e instanceof RecoverableSecurityException
                    ? ((RecoverableSecurityException) e).getUserAction().getActionIntent().getIntentSender()
                    : MediaStore.createWriteRequest(getContentResolver(), Collections.singletonList(uri)).getIntentSender();
            pendingWrite = write;
            launch(sender, REQ_WRITE);
        } catch (RuntimeException e) {
            Toast.makeText(this, "Không đổi được tên: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void launch(IntentSender sender, int code) {
        try {
            startIntentSenderForResult(sender, code, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException e) {
            Toast.makeText(this, "Không thực hiện được: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == REQ_WRITE && result == RESULT_OK && pendingWrite != null) {
            try { pendingWrite.run(); } catch (RuntimeException e) {
                Toast.makeText(this, "Không thực hiện được: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
        pendingWrite = null;
        if (code == REQ_DELETE || code == REQ_WRITE) load();
    }

    // ── list rows ────────────────────────────────────────────────────────────────────────────
    private View playingRow;           // the visible row of the item loaded in the player, if any

    private final class RecAdapter extends BaseAdapter {
        @Override public int getCount() { return recs.size(); }
        @Override public Object getItem(int i) { return recs.get(i); }
        @Override public long getItemId(int i) { return recs.get(i).id; }

        @Override public View getView(int pos, View convert, ViewGroup parent) {
            Rec r = recs.get(pos);
            LinearLayout row = convert instanceof LinearLayout ? (LinearLayout) convert : recRow();
            row.setTag(r.uri);
            Holder h = (Holder) row.getTag(R.id.holder);
            h.name.setText(Ui.stripExt(r.name));
            h.sub.setText(dateLabel(r.added) + "  ·  " + sizeLabel(r.size));
            h.dur.setText(r.duration > 0 ? Ui.clock(r.duration) : "");
            boolean current = r.uri.equals(player.uri());
            if (current) playingRow = row; else if (playingRow == row) playingRow = null;
            h.strip.setVisibility(current ? View.VISIBLE : View.GONE);
            h.icon.setImageResource(current && player.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
            h.icon.setBackground(Ui.oval(current ? Ui.ACCENT : Ui.SURFACE_2));
            h.icon.setImageTintList(ColorStateList.valueOf(current ? 0xFFFFFFFF : Ui.ACCENT_TEXT));
            if (current) bindStrip(h);
            return row;
        }
    }

    private static final class Holder {
        ImageView icon; TextView name, sub, dur, pos; SeekBar seek; View strip; boolean dragging;
    }

    private void bindPlayingRow() {
        View row = playingRow;
        if (row == null || player.uri() == null || !player.uri().equals(row.getTag())) return;
        Holder h = (Holder) row.getTag(R.id.holder);
        h.icon.setImageResource(player.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
        bindStrip(h);
    }

    private void bindStrip(Holder h) {
        int d = player.duration();
        h.seek.setMax(Math.max(1, d));
        if (!h.dragging) h.seek.setProgress(player.position());
        h.pos.setText(Ui.clock(h.dragging ? h.seek.getProgress() : player.position()) + " / " + Ui.clock(d));
    }

    private LinearLayout recRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(14), dp(9), dp(16), dp(9));
        row.setBackground(getDrawable(android.R.drawable.list_selector_background));
        // A focusable child (the SeekBar) would make ListView drop item clicks and long-presses.
        row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        Holder h = new Holder();

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        h.icon = Ui.iconButton(this, R.drawable.ic_play, Ui.SURFACE_2, 40, 10);
        h.icon.setClickable(false);
        top.addView(h.icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), 0, dp(8), 0);
        h.name = Ui.text(this, "", 15, Ui.TEXT);
        h.name.setSingleLine(true);
        h.name.setEllipsize(TextUtils.TruncateAt.END);
        h.sub = Ui.text(this, "", 12, Ui.MUTED);
        h.sub.setSingleLine(true);
        col.addView(h.name);
        col.addView(h.sub);
        top.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        h.dur = Ui.text(this, "", 13, Ui.MUTED);
        h.dur.setFontFeatureSettings("tnum");
        top.addView(h.dur);
        row.addView(top);

        LinearLayout strip = new LinearLayout(this);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(dp(40), dp(2), 0, 0);
        h.seek = new SeekBar(this);
        h.seek.setFocusable(false);
        Ui.tintSeek(h.seek);
        h.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) h.pos.setText(Ui.clock(p) + " / " + Ui.clock(player.duration()));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { h.dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                h.dragging = false;
                player.seekTo(s.getProgress());
            }
        });
        strip.addView(h.seek, new LinearLayout.LayoutParams(0, -2, 1));
        h.pos = Ui.text(this, "", 12, Ui.MUTED);
        h.pos.setFontFeatureSettings("tnum");
        strip.addView(h.pos);
        h.strip = strip;
        strip.setVisibility(View.GONE);
        row.addView(strip, new LinearLayout.LayoutParams(-1, -2));

        row.setTag(R.id.holder, h);
        return row;
    }

    // ── formatting ───────────────────────────────────────────────────────────────────────────
    private static String dateLabel(long t) {
        Calendar now = Calendar.getInstance(), c = Calendar.getInstance();
        c.setTimeInMillis(t);
        String hm = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(t));
        if (c.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
            int dd = now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR);
            if (dd == 0) return "Hôm nay " + hm;
            if (dd == 1) return "Hôm qua " + hm;
        }
        return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT).format(new Date(t));
    }

    private static String sizeLabel(long b) {
        if (b < 1024 * 1024) return String.format(Locale.ROOT, "%d KB", Math.max(1, b / 1024));
        return String.format(Locale.ROOT, "%.1f MB", b / 1048576.0);
    }

    private int dp(float v) { return Ui.dp(this, v); }

    // ── record button ────────────────────────────────────────────────────────────────────────
    /** Big disc: green with a mic when idle, red with a stop square while recording; a soft ring
     *  around it breathes with the input level. */
    private static final class RecordButton extends View {
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG), halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable mic, stop;
        private boolean recording;
        private float level;

        RecordButton(Context c) {
            super(c);
            mic = c.getDrawable(R.drawable.ic_mic).mutate();
            stop = c.getDrawable(R.drawable.ic_stop).mutate();
            mic.setTint(0xFFFFFFFF);
            stop.setTint(0xFFFFFFFF);
            setClickable(true);
            setFocusable(true);
        }

        void setRecording(boolean r) { recording = r; if (!r) level = 0; invalidate(); }

        void setLevel(float l) {
            level = Math.max(l, level * 0.82f);     // fast attack, slow decay
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy) * 0.70f;
            int color = recording ? Ui.RED : Ui.ACCENT;
            if (recording) {
                halo.setColor((color & 0x00FFFFFF) | 0x38000000);
                canvas.drawCircle(cx, cy, r + (Math.min(cx, cy) - r) * (0.25f + 0.75f * level), halo);
            }
            disc.setColor(isPressed() ? (recording ? 0xFFA6382F : 0xFF185839) : color);
            canvas.drawCircle(cx, cy, r, disc);
            Drawable d = recording ? stop : mic;
            int s = Math.round(r * (recording ? 0.85f : 0.95f));
            d.setBounds(Math.round(cx - s / 2f), Math.round(cy - s / 2f), Math.round(cx + s / 2f), Math.round(cy + s / 2f));
            d.draw(canvas);
        }

        @Override protected void drawableStateChanged() { super.drawableStateChanged(); invalidate(); }
    }
}
