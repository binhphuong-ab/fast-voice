package com.binhphuongab.fastvoice;

import android.app.Activity;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * Floating player card for ACTION_VIEW audio/* from other apps (Recent Files, file managers…):
 * name, play/pause, seek bar and time. Starts playing straight away; closing the card stops it.
 */
public class PlayerActivity extends Activity implements Player.Listener {
    private Player player;
    private ImageView playButton;
    private SeekBar seek;
    private TextView pos, dur;
    private boolean dragging;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getData();
        if (uri == null) { finish(); return; }
        player = new Player(this, this);
        buildUi(displayName(uri));
        if (!player.open(uri, true)) finish();
    }

    @Override protected void onDestroy() {
        if (player != null) player.release();
        super.onDestroy();
    }

    private void buildUi(String name) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(Ui.SURFACE, dp(22)));
        card.setPadding(dp(20), dp(18), dp(20), dp(16));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView badge = Ui.iconButton(this, R.drawable.ic_mic, Ui.SURFACE_2, 32, 7);
        badge.setClickable(false);
        badge.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT_TEXT));
        head.addView(badge, new LinearLayout.LayoutParams(dp(32), dp(32)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), 0, 0, 0);
        TextView title = Ui.text(this, Ui.stripExt(name), 17, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(title);
        col.addView(Ui.text(this, "Fast Voice", 12, Ui.MUTED));
        head.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(head);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(0, dp(16), 0, 0);
        playButton = Ui.iconButton(this, R.drawable.ic_pause, Ui.ACCENT, 56, 15);
        playButton.setContentDescription("Phát / tạm dừng");
        playButton.setOnClickListener(v -> player.toggle());
        controls.addView(playButton, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(4), 0, 0, 0);
        seek = new SeekBar(this);
        Ui.tintSeek(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) { if (fromUser) pos.setText(Ui.clock(p)); }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { dragging = false; player.seekTo(s.getProgress()); }
        });
        right.addView(seek, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout times = new LinearLayout(this);
        int sp = seek.getPaddingLeft();
        times.setPadding(sp, dp(2), sp, 0);
        pos = Ui.text(this, "0:00", 12, Ui.MUTED);
        pos.setFontFeatureSettings("tnum");
        dur = Ui.text(this, "", 12, Ui.MUTED);
        dur.setFontFeatureSettings("tnum");
        times.addView(pos, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(dur);
        right.addView(times);
        controls.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(controls);

        setContentView(card);
        int screen = getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(Math.min(screen - dp(32), dp(440)), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override public void onPlayerUpdate() {
        int d = player.duration();
        seek.setMax(Math.max(1, d));
        if (!dragging) {
            seek.setProgress(player.position());
            pos.setText(Ui.clock(player.position()));
        }
        dur.setText(Ui.clock(d));
        playButton.setImageResource(player.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    @Override public void onPlayerError(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    /** OpenableColumns name for content:// (MediaStore and generic providers), file name for file://. */
    private String displayName(Uri uri) {
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) return new File(uri.getPath()).getName();
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last != null ? last : "Âm thanh";
    }

    private int dp(float v) { return Ui.dp(this, v); }
}
