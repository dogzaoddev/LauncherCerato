package br.com.cerato.launcher;

import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.time.*;
import java.util.*;
import org.json.*;

public class MapOverlay extends Service {
  static final String MAPS = "com.google.android.apps.maps", WAZE = "com.waze";
  private final Handler handler = new Handler(Looper.getMainLooper());
  private WindowManager windows;
  private final List<View> layers = new ArrayList<>();
  private TextView speed, oil, today, climate, title, artist, pause, street;
  private ImageView art;
  private ProgressBar progress;
  private boolean hidden, seen;
  private long started, eventCursor;
  private String target, lastForeground = "", lastCover = "";
  private int width, height, col, gap;

  static boolean usageAllowed(Context c) {
    AppOpsManager ops = c.getSystemService(AppOpsManager.class);
    return ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.getPackageName())
        == AppOpsManager.MODE_ALLOWED;
  }

  public int onStartCommand(Intent i, int flags, int id) {
    startForeground(
        11,
        DriveService.notice(
            this,
            "map",
            "Painel de navegação",
            "Cartões do Cerato sobre o mapa",
            NotificationManager.IMPORTANCE_LOW));
    if (i == null || !Settings.canDrawOverlays(this) || !usageAllowed(this)) {
      stopSelf();
      return START_NOT_STICKY;
    }
    target = i.getStringExtra("package");
    windows = getSystemService(WindowManager.class);
    started = System.currentTimeMillis();
    eventCursor = started - 1500;
    seen = false;
    hidden = false;
    lastForeground = "";
    clear();
    handler.removeCallbacks(tick);
    handler.post(tick);
    return START_NOT_STICKY;
  }

  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!Settings.canDrawOverlays(MapOverlay.this) || !usageAllowed(MapOverlay.this)) {
            stopSelf();
            return;
          }
          long now = System.currentTimeMillis();
          UsageEvents events =
              getSystemService(UsageStatsManager.class).queryEvents(eventCursor, now);
          eventCursor = now;
          UsageEvents.Event event = new UsageEvents.Event();
          if (events != null)
            while (events.hasNextEvent()) {
              events.getNextEvent(event);
              if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND)
                lastForeground = event.getPackageName();
            }
          if (target != null && target.equals(lastForeground)) {
            seen = true;
            try {
              if (layers.isEmpty()) layout();
              refresh();
            } catch (WindowManager.BadTokenException | SecurityException e) {
              stopSelf();
              return;
            }
          } else if (seen || now - started > 8000) {
            stopSelf();
            return;
          }
          handler.postDelayed(this, 500);
        }
      };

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
    speed = label("", hidden ? 21 : 38);
    if (hidden) {
      LinearLayout tab = card(true);
      weighted(tab, speed);
      weighted(tab, label("◉\nMostrar", 16));
      add(tab, Math.max(66, width / 17), height / 5, 0, height * 2 / 5, true, 1);
      tab.setOnClickListener(
          v -> {
            hidden = false;
            layout();
            refresh();
          });
      return;
    }
    View shade = new View(this);
    shade.setBackground(
        new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[] {0xff08090c, 0xe008090c, 0x0008090c}));
    float opacity = Conditions.prefs(this).getInt("shade", 70) / 100f;
    if (Build.VERSION.SDK_INT >= 31)
      opacity =
          Math.min(
              opacity,
              getSystemService(android.hardware.input.InputManager.class)
                  .getMaximumObscuringOpacityForTouch());
    add(shade, width * 58 / 100, height, 0, 0, false, opacity);
    LinearLayout top = card(false);
    weighted(top, speed);
    street = label("", 15);
    weighted(top, street);
    add(top, col, height * 14 / 100, gap, gap, true, 1);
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
    add(player, col, height * 39 / 100, gap, height * 18 / 100, true, 1);
    oil = label("", 18);
    today = label("", 18);
    climate = label("", 18);
    int chip = (col - gap) / 3, x = gap;
    for (TextView t : new TextView[] {oil, today, climate}) {
      t.setBackground(bg(0xef111218));
      add(t, chip, height / 10, x, height * 60 / 100, true, 1);
      x += chip + gap / 2;
    }
    TextView hide = label("◉    Esconder (só mapa)", 18);
    hide.setBackground(bg(0xf5111217));
    add(hide, col, height / 13, gap, height * 72 / 100, true, 1);
    hide.setOnClickListener(
        v -> {
          hidden = true;
          layout();
          refresh();
        });
    LinearLayout footer = card(false);
    TextView home = label("⌂   Cerato", 17), exit = label("×   Sair do modo", 17);
    weighted(footer, home);
    weighted(footer, exit);
    add(footer, col, height / 12, gap, height - height / 12 - gap, true, 1);
    exit.setOnClickListener(v -> stopSelf());
    home.setOnClickListener(
        v -> {
          startActivity(
              new Intent(this, MainActivity.class)
                  .putExtra("dashboard", true)
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
          stopSelf();
        });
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
    for (View v : layers) windows.removeViewImmediate(v);
    layers.clear();
    lastCover = "";
  }

  public void onDestroy() {
    handler.removeCallbacks(tick);
    clear();
    super.onDestroy();
  }

  public IBinder onBind(Intent i) {
    return null;
  }
}
