package br.com.cerato.launcher;

import android.content.Context;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.*;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Local, user-selected content URI only. Native controls, no WebView or network retrieval. */
final class CinemaLocalPlayer extends FrameLayout {
  private final VideoView video;
  private final Button toggle;
  private final SeekBar seek;
  private final TextView timing;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final BooleanSupplier allowed;
  private final Runnable onUnavailable;
  private boolean ready, closed, dragging;
  private final Runnable ticker = new Runnable() {
    @Override public void run() {
      if (closed) return;
      if (!allowed.getAsBoolean()) {
        onUnavailable.run();
        return;
      }
      if (ready && !dragging) refresh();
      handler.postDelayed(this, 300);
    }
  };

  CinemaLocalPlayer(Context context, BooleanSupplier allowed, Runnable onUnavailable) {
    super(context);
    this.allowed = allowed;
    this.onUnavailable = onUnavailable;
    setBackgroundColor(Color.BLACK);
    video = new VideoView(context);
    FrameLayout.LayoutParams movie = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
    addView(video, movie);
    LinearLayout bar = new LinearLayout(context);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setBackgroundColor(0xdd09090d);
    bar.setPadding(dp(8), dp(3), dp(8), dp(3));
    toggle = new Button(context);
    toggle.setText("▶");
    toggle.setContentDescription("Reproduzir vídeo");
    toggle.setTextColor(Color.WHITE);
    toggle.setBackgroundColor(0xff27272c);
    toggle.setEnabled(false);
    bar.addView(toggle, new LinearLayout.LayoutParams(dp(48), dp(42)));
    seek = new SeekBar(context);
    seek.setMax(1000);
    seek.setEnabled(false);
    bar.addView(seek, new LinearLayout.LayoutParams(0, dp(42), 1));
    timing = new TextView(context);
    timing.setTextColor(Color.WHITE);
    timing.setText("0:00 / 0:00");
    timing.setTextSize(13);
    bar.addView(timing);
    addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        dp(48), Gravity.BOTTOM));
    toggle.setOnClickListener(v -> {
      if (!ready || closed) return;
      if (!allowed.getAsBoolean()) { onUnavailable.run(); return; }
      if (video.isPlaying()) video.pause(); else video.start();
      refresh();
    });
    seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onProgressChanged(SeekBar bar, int pos, boolean fromUser) {
        if (fromUser && ready && video.getDuration() > 0)
          timing.setText(format((int)((long)video.getDuration()*pos/1000))+" / "+format(video.getDuration()));
      }
      public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
      public void onStopTrackingTouch(SeekBar bar) {
        dragging = false;
        if (!ready || closed) return;
        if (!allowed.getAsBoolean()) { onUnavailable.run(); return; }
        int duration = video.getDuration();
        if (duration > 0) video.seekTo((int)((long)duration*bar.getProgress()/1000));
        refresh();
      }
    });
    video.setOnPreparedListener(player -> {
      if (closed) return;
      if (!allowed.getAsBoolean()) { onUnavailable.run(); return; }
      ready = true;
      toggle.setEnabled(true); seek.setEnabled(true);
      // The user's preceding play and parked confirmation are explicit.
      video.start();
      refresh();
    });
    video.setOnCompletionListener(player -> { if (!closed) refresh(); });
    video.setOnErrorListener((player, what, extra) -> {
      if (!closed) onUnavailable.run();
      return true;
    });
  }

  void open(Uri selected) {
    if (closed || !allowed.getAsBoolean()) { onUnavailable.run(); return; }
    video.setVideoURI(selected);
    handler.removeCallbacks(ticker);
    handler.post(ticker);
  }

  private void refresh() {
    if (!ready || closed) return;
    int duration = Math.max(0, video.getDuration());
    int position = Math.max(0, video.getCurrentPosition());
    seek.setProgress(duration > 0 ? (int)(1000L*position/duration) : 0);
    timing.setText(format(position)+" / "+format(duration));
    boolean playing = video.isPlaying();
    toggle.setText(playing ? "Ⅱ" : "▶");
    toggle.setContentDescription(playing ? "Pausar vídeo" : "Reproduzir vídeo");
  }

  private int dp(int value) {
    return Math.round(value * getResources().getDisplayMetrics().density);
  }

  private static String format(int millis) {
    int seconds = Math.max(0, millis / 1000);
    return String.format(Locale.ROOT, "%d:%02d", seconds/60, seconds%60);
  }

  void release() {
    if (closed) return;
    closed = true;
    handler.removeCallbacks(ticker);
    video.setOnPreparedListener(null);
    video.setOnCompletionListener(null);
    video.setOnErrorListener(null);
    try { video.stopPlayback(); } catch (RuntimeException ignored) {}
  }
}
