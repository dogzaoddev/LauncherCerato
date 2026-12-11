package br.com.cerato.launcher;

import android.animation.*;
import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;
import java.time.*;
import java.util.*;
import org.json.*;

public class MapOverlay extends Service {
  static final String MAPS = "com.google.android.apps.maps", WAZE = "com.waze";
  static final String MAPS_RIGHT = "mapsOverlayRight", WAZE_RIGHT = "wazeOverlayRight";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private static final int PANEL_MOTION_MS = 190;
  private WindowManager windows;
  private AnimatorSet panelMotion;
  private View shadeLayer;
  private final List<View> layers = new ArrayList<>();
  private TextView speed, oil, today, climate, title, artist, pause, street;
  private ImageView art;
  private ProgressBar progress;
  private boolean hidden, seen;
  private long foreignSince;
  private long eventCursor;
  private String target, lastCover = "";
  private int width, height, col, gap;

  static boolean panelOnRight(SharedPreferences prefs, String navigator) {
    return MAPS.equals(navigator)
        ? prefs.getBoolean(MAPS_RIGHT, true)
        : prefs.getBoolean(WAZE_RIGHT, false);
  }

  static boolean usageAllowed(Context c) {
    AppOpsManager ops = c.getSystemService(AppOpsManager.class);
    return ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.getPackageName())
        == AppOpsManager.MODE_ALLOWED;
  }

  private final BroadcastReceiver screenOff =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          stopSelf();
        }
      };

  @Override
  public void onCreate() {
    super.onCreate();
    registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
  }

  public int onStartCommand(Intent i, int flags, int id) {
    PendingIntent dashboard =
        PendingIntent.getActivity(this, 0, dashboardIntent(), PendingIntent.FLAG_IMMUTABLE);
    String channel = "map_silent";
    DriveService.createSilentChannel(this, channel, "Painel de navegação");
    startForeground(
        11,
        new Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.cerato)
            .setContentTitle("Painel de navegação ativo")
            .addAction(new Notification.Action.Builder(null, "Sair do modo", dashboard).build())
            .setOngoing(true)
            .build());
    if (i == null || !Settings.canDrawOverlays(this)) {
      stopSelf();
      return START_NOT_STICKY;
    }
    target = i.getStringExtra("package");
    if (!WAZE.equals(target) && !MAPS.equals(target)) {
      stopSelf();
      return START_NOT_STICKY;
    }
    windows = getSystemService(WindowManager.class);
    eventCursor = System.currentTimeMillis() - 1000;
    foreignSince = 0;
    seen = false;
    hidden = false;
    clear();
    handler.removeCallbacks(tick);
    handler.post(tick);
    return START_NOT_STICKY;
  }

  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!Settings.canDrawOverlays(MapOverlay.this)) {
            stopSelf();
            return;
          }
          if (usageAllowed(MapOverlay.this)) {
            try {
              updateForeground();
            } catch (SecurityException error) {
              // The firmware can deny event queries even when the permission is enabled.
              foreignSince = 0;
            }
          }
          if (foreignSince != 0 && SystemClock.elapsedRealtime() - foreignSince >= 1500) {
            stopSelf();
            return;
          }
          try {
            if (layers.isEmpty()) layout();
            refresh();
          } catch (WindowManager.BadTokenException
              | WindowManager.InvalidDisplayException
              | SecurityException e) {
            android.util.Log.w("CeratoOverlay", "O Android recusou a janela dos cartões", e);
            Toast.makeText(
                    MapOverlay.this,
                    "A central bloqueou os cartões sobre o mapa.",
                    Toast.LENGTH_SHORT)
                .show();
            stopSelf();
            return;
          }
          handler.postDelayed(this, 500);
        }
      };

  // Usage data only closes a session after the navigator has actually been observed.
  // Some head-unit firmwares delay or omit these events.
  private void updateForeground() {
    long now = System.currentTimeMillis();
    if (now < eventCursor) eventCursor = now - 1000;
    UsageEvents events = getSystemService(UsageStatsManager.class).queryEvents(eventCursor, now);
    eventCursor = now;
    if (events == null) return;
    UsageEvents.Event event = new UsageEvents.Event();
    while (events.hasNextEvent()) {
      events.getNextEvent(event);
      if (event.getEventType() != UsageEvents.Event.ACTIVITY_RESUMED) continue;
      String foreground = event.getPackageName();
      if (target.equals(foreground)) seen = true;
      if (target.equals(foreground) || "com.android.systemui".equals(foreground)) {
        foreignSince = 0;
      } else if (seen && foreignSince == 0) {
        foreignSince = SystemClock.elapsedRealtime();
      }
    }
  }

  private void add(View v, int w, int h, int x, int y, boolean interactive, float alpha) {
    int flags =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
    if (!interactive) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
    WindowManager.LayoutParams lp =
        new WindowManager.LayoutParams(
            w,
            h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT);
    lp.gravity = Gravity.TOP | Gravity.LEFT;
    lp.x = x;
    lp.y = y;
    lp.alpha = alpha;
    windows.addView(v, lp);
    layers.add(v);
  }

  private GradientDrawable bg(int color) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(gap);
    return d;
  }

  private TextView label(String text, int size) {
    TextView t = new TextView(this);
    t.setText(text);
    t.setTextColor(-1);
    t.setGravity(Gravity.CENTER);
    t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(12, height * size / 720f));
    return t;
  }

  private LinearLayout card(boolean vertical) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER);
    l.setPadding(gap / 2, 0, gap / 2, 0);
    l.setBackground(bg(0xf5101118));
    return l;
  }

  private void weighted(LinearLayout l, View v) {
    boolean row = l.getOrientation() == LinearLayout.HORIZONTAL;
    l.addView(v, new LinearLayout.LayoutParams(row ? 0 : -1, row ? -1 : 0, 1));
  }

  private void layout() {
    clear();
    android.util.DisplayMetrics m = new android.util.DisplayMetrics();
    windows.getDefaultDisplay().getMetrics(m);
    width = m.widthPixels;
    height = m.heightPixels;
    gap = Math.max(8, width / 80);
    col = width * 26 / 100;
    boolean onRight = panelOnRight(Conditions.prefs(this), target);
    int cardX = onRight ? width - col - gap : gap;
    speed = label("", hidden ? 21 : 38);
    if (hidden) {
      LinearLayout tab = card(true);
      weighted(tab, speed);
      weighted(tab, label("◉\nMostrar", 16));
      int tabWidth = Math.max(66, width / 17);
      add(tab, tabWidth, height / 5, onRight ? width - tabWidth : 0, height * 2 / 5, true, 1);
      tab.setOnClickListener(v -> changePanel(false));
      return;
    }
    View shade = new View(this);
    shadeLayer = shade;
    shade.setBackground(
        new GradientDrawable(
            onRight
                ? GradientDrawable.Orientation.RIGHT_LEFT
                : GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] {0xff08090c, 0xe008090c, 0x0008090c}));
    float opacity = Conditions.prefs(this).getInt("shade", 70) / 100f;
    if (Build.VERSION.SDK_INT >= 31)
      opacity =
          Math.min(
              opacity,
              getSystemService(android.hardware.input.InputManager.class)
                  .getMaximumObscuringOpacityForTouch());
    int shadeWidth = width * 66 / 100;
    add(shade, shadeWidth, height, onRight ? width - shadeWidth : 0, 0, false, opacity);
    LinearLayout top = card(false);
    weighted(top, speed);
    street = label("", 15);
    weighted(top, street);
    add(top, col, height * 14 / 100, cardX, gap, true, 1);
    LinearLayout player = card(true);
    GradientDrawable tint =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[] {0xff74352f, 0xff2a1625, 0xff09090e});
    tint.setCornerRadius(gap);
    player.setBackground(tint);
    LinearLayout song = new LinearLayout(this);
    song.setGravity(Gravity.CENTER_VERTICAL);
    art = new ImageView(this);
    art.setImageResource(R.drawable.album);
    art.setScaleType(ImageView.ScaleType.CENTER_CROP);
    song.addView(art, col / 3, col / 3);
    LinearLayout info = new LinearLayout(this);
    info.setGravity(Gravity.CENTER_VERTICAL);
    info.setOrientation(LinearLayout.VERTICAL);
    info.addView(label("●  SPOTIFY", 13));
    title = label("", 21);
    title.setMaxLines(2);
    info.addView(title);
    artist = label("", 15);
    info.addView(artist);
    weighted(song, info);
    player.addView(song, new LinearLayout.LayoutParams(-1, 0, 2));
    progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    progress.setMax(1000);
    progress.setProgressTintList(android.content.res.ColorStateList.valueOf(0xffef2946));
    player.addView(progress, -1, gap / 2);
    LinearLayout controls = new LinearLayout(this);
    for (String action : new String[] {"prev", "toggle", "next"}) {
      TextView button = label(action.equals("prev") ? "◀" : action.equals("next") ? "▶" : "Ⅱ", 28);
      if (action.equals("toggle")) {
        pause = button;
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Color.WHITE);
        button.setBackground(circle);
        button.setTextColor(Color.BLACK);
        FrameLayout center = new FrameLayout(this);
        int diameter = height / 11;
        center.addView(button, new FrameLayout.LayoutParams(diameter, diameter, Gravity.CENTER));
        weighted(controls, center);
      } else weighted(controls, button);
      button.setContentDescription(
          action.equals("prev")
              ? "Anterior"
              : action.equals("next") ? "Próxima" : "Reproduzir ou pausar");
      button.setOnClickListener(
          v ->
              MediaAccess.command(
                  this,
                  action.equals("toggle")
                      ? (pause.getText().equals("Ⅱ") ? "pause" : "play")
                      : action));
    }
    player.addView(controls, new LinearLayout.LayoutParams(-1, 0, 1));
    add(player, col, height * 39 / 100, cardX, height * 18 / 100, true, 1);
    oil = label("", 18);
    today = label("", 18);
    climate = label("", 18);
    int chip = (col - gap) / 3, x = cardX;
    for (TextView t : new TextView[] {oil, today, climate}) {
      t.setBackground(bg(0xef111218));
      add(t, chip, height / 10, x, height * 60 / 100, true, 1);
      x += chip + gap / 2;
    }
    TextView hide = label("◉    Esconder (só mapa)", 18);
    hide.setBackground(bg(0xf5111217));
    add(hide, col, height / 13, cardX, height * 72 / 100, true, 1);
    hide.setOnClickListener(v -> changePanel(true));
    LinearLayout footer = card(false);
    TextView home = label("⌂   Cerato", 17), exit = label("×   Sair do modo", 17);
    weighted(footer, home);
    weighted(footer, exit);
    add(footer, col, height / 12, cardX, height - height / 12 - gap, true, 1);
    exit.setOnClickListener(v -> returnToDashboard());
    home.setOnClickListener(v -> returnToDashboard());
  }

  private void changePanel(boolean collapse) {
    if (panelMotion != null || hidden == collapse) return;
    boolean animate =
        ValueAnimator.areAnimatorsEnabled()
            && !Conditions.prefs(this).getBoolean("reducedMotion", false);
    if (animate && collapse) {
      animatePanel(false, () -> displayPanel(true, true));
    } else {
      displayPanel(collapse, animate);
    }
  }

  private void displayPanel(boolean collapse, boolean animate) {
    hidden = collapse;
    try {
      layout();
      refresh();
      if (animate) animatePanel(true, null);
    } catch (WindowManager.BadTokenException
        | WindowManager.InvalidDisplayException
        | SecurityException error) {
      android.util.Log.w("CeratoOverlay", "Não foi possível atualizar os cartões", error);
      stopSelf();
    }
  }

  private void animatePanel(boolean entering, Runnable finished) {
    boolean right = panelOnRight(Conditions.prefs(this), target);
    float offset = (right ? 1 : -1) * col * 0.18f;
    List<Animator> animations = new ArrayList<>();
    for (View layer : layers) {
      // Animate the drawing inside each existing window so the map outside the cards stays
      // touchable.
      if (!hidden && layer != shadeLayer) {
        animations.add(
            ObjectAnimator.ofFloat(
                layer, View.TRANSLATION_X, entering ? offset : 0f, entering ? 0f : offset));
      }
      if (entering) layer.setAlpha(0f);
      animations.add(ObjectAnimator.ofFloat(layer, View.ALPHA, entering ? 1f : 0f));
    }
    AnimatorSet motion = new AnimatorSet();
    panelMotion = motion;
    motion.playTogether(animations);
    motion.setDuration(hidden ? 95 : PANEL_MOTION_MS);
    motion.setInterpolator(
        entering
            ? new PathInterpolator(.2f, 0f, 0f, 1f)
            : new PathInterpolator(.3f, 0f, .8f, .15f));
    motion.addListener(
        new AnimatorListenerAdapter() {
          @Override
          public void onAnimationEnd(Animator animation) {
            if (panelMotion != motion) return;
            panelMotion = null;
            if (finished != null) finished.run();
          }
        });
    motion.start();
  }

  private Intent dashboardIntent() {
    return new Intent(this, MainActivity.class)
        .putExtra("dashboard", true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
  }

  private void returnToDashboard() {
    startActivity(dashboardIntent());
    stopSelf();
  }

  private void refresh() {
    String value =
        DriveService.fresh() && DriveService.fix.hasSpeed()
            ? String.valueOf(Math.round(DriveService.fix.getSpeed() * 3.6))
            : "—";
    speed.setText(
        hidden && !Conditions.prefs(this).getBoolean("tabSpeed", true)
            ? "Cerato"
            : value + " km/h");
    if (hidden) return;
    try {
      SharedPreferences p = Conditions.prefs(this);
      street.setText(
          System.currentTimeMillis() - p.getLong("streetTime", 0) < 300000
              ? p.getString("street", "GPS")
              : "GPS");
      Garage db = Garage.of(this);
      JSONObject o = db.oil();
      oil.setText("ÓLEO\n" + (o.has("id") ? o.getInt("percent") + "%" : "—"));
      today.setText(
          String.format(
              Locale.forLanguageTag("pt-BR"),
              "HOJE\n%.1f km",
              db.number(
                  "SELECT SUM(meters)/1000 FROM trips WHERE day=?", LocalDate.now().toString())));
      climate.setText("CLIMA\n" + (p.contains("temp") ? p.getInt("temp", 0) + "°" : "—"));
      JSONObject media = MediaAccess.snapshot(this);
      title.setText(media.optString("title", "Spotify"));
      artist.setText(media.optString("artist", "Aguardando reprodução"));
      pause.setText(media.optBoolean("playing") ? "Ⅱ" : "▶");
      progress.setProgress(
          (int) (1000d * media.optLong("position") / Math.max(1, media.optLong("duration"))));
      String cover = media.optString("cover");
      if (!cover.equals(lastCover)) {
        lastCover = cover;
        if (cover.isEmpty()) art.setImageResource(R.drawable.album);
        else {
          byte[] bytes = android.util.Base64.decode(cover.substring(cover.indexOf(',') + 1), 0);
          art.setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.length));
        }
      }
    } catch (JSONException ignored) {
    }
  }

  private void clear() {
    if (panelMotion != null) {
      AnimatorSet motion = panelMotion;
      panelMotion = null;
      motion.cancel();
    }
    shadeLayer = null;
    for (View v : layers) windows.removeViewImmediate(v);
    layers.clear();
    lastCover = "";
  }

  public void onDestroy() {
    handler.removeCallbacks(tick);
    unregisterReceiver(screenOff);
    clear();
    super.onDestroy();
  }

  public IBinder onBind(Intent i) {
    return null;
  }
}
