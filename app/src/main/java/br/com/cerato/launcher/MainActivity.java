package br.com.cerato.launcher;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.*;
import android.app.role.RoleManager;
import android.content.*;
import android.content.pm.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.location.Location;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.VolumeProvider;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.util.Base64;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import androidx.webkit.WebViewAssetLoader;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.util.*;
import org.json.*;

public class MainActivity extends Activity {
  private static final List<String> FAVORITES = Arrays.asList("home", "work");

  private static final String[] YOUTUBE_PACKAGES = {
    "com.google.android.youtube", "com.google.android.youtube.tv"
  };
  private WebView web;
  private final Updates updates = new Updates(this);
  private SharedPreferences prefs;
  private SavedAddresses addresses;
  private OfflineMap offlineMap;
  private boolean active, loaded, autoNav;
  private final Runnable checkDashboard =
      () -> {
        if (!loaded && web != null && !isFinishing()) showRecovery();
      };
  private final Handler handler = new Handler(Looper.getMainLooper());
  private Runnable volumeCheck;
  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (active) {
            sendState();
            handler.postDelayed(this, 1000);
          }
        }
      };

  public void onCreate(Bundle state) {
    super.onCreate(state);
    prefs = Conditions.prefs(this);
    if (!prefs.getBoolean("mapsDefaultApplied", false)) {
      prefs.edit().putBoolean("maps", true).putBoolean("mapsDefaultApplied", true).apply();
    }
    addresses = new SavedAddresses(prefs);
    offlineMap = new OfflineMap(this);
    autoNav =
        state == null
            && prefs.getBoolean("autoNav", false)
            && !getIntent().getBooleanExtra("dashboard", false);
    immersive();
    web = new WebView(this);
    web.setBackgroundColor(0xff07070a);
    web.setDefaultFocusHighlightEnabled(false);
    getWindow().getDecorView().setDefaultFocusHighlightEnabled(false);
    setContentView(web);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setUseWideViewPort(true);
    web.getSettings().setTextZoom(100);
    web.getSettings().setAllowContentAccess(false);
    web.getSettings().setAllowFileAccess(false);
    WebViewAssetLoader assets =
        new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/offline-map/", offlineMap::response)
            .build();
    web.setWebViewClient(
        new WebViewClient() {
          public WebResourceResponse shouldInterceptRequest(
              WebView view, WebResourceRequest request) {
            if ("data".equals(request.getUrl().getScheme())) return null;
            WebResourceResponse local = assets.shouldInterceptRequest(request.getUrl());
            return local != null
                ? local
                : new WebResourceResponse(
                    "text/plain", "UTF-8", 404, "Not Found", Collections.emptyMap(), null);
          }

          public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            return true;
          }

          public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            showRecovery();
            return true;
          }
        });
    web.addJavascriptInterface(new Commands(), "Cerato");
    web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    handler.postDelayed(checkDashboard, 7000);
  }

  private void immersive() {
    getWindow().getDecorView().setSystemUiVisibility(5894);
  }

  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (focus) immersive();
  }

  public void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    autoNav = false;
    if (web != null) web.evaluateJavascript("if (window.openPage) window.openPage('dash')", null);
  }

  public void onResume() {
    super.onResume();
    active = true;
    sendShortcutIcons();
    stopService(new Intent(this, MapOverlay.class));
    startTracking();
    DriveService.checkOil(this);
    handler.removeCallbacks(tick);
    handler.post(tick);
    if (autoNav) {
      autoNav = false;
      handler.post(
          () -> {
            if (active && web != null) navigate(gpsApp());
          });
    }
  }

  public void onPause() {
    active = false;
    handler.removeCallbacks(tick);
    if (volumeCheck != null) handler.removeCallbacks(volumeCheck);
    super.onPause();
  }

  public void onDestroy() {
    handler.removeCallbacks(checkDashboard);
    if (web != null) {
      web.removeJavascriptInterface("Cerato");
      web.destroy();
    }
    super.onDestroy();
  }

  @Override
  public void onBackPressed() {
    if (web == null) {
      super.onBackPressed();
      return;
    }
    web.evaluateJavascript(
        "window.backPage()",
        result -> {
          if ("false".equals(result)) super.onBackPressed();
        });
  }

  private void startTracking() {
    if (DriveService.allowed(this) && prefs.getBoolean("tracking", true))
      startForegroundService(new Intent(this, DriveService.class));
  }

  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    if (active) startTracking();
    DriveService.checkOil(this);
    sendState();
  }

  void toast(String msg) {
    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
  }

  String gpsApp() {
    return prefs.getBoolean("maps", true) ? MapOverlay.MAPS : MapOverlay.WAZE;
  }

  void launch(String pkg) {
    Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
    if (i == null) {
      toast("Aplicativo não instalado na central.");
      return;
    }
    startActivity(i);
  }

  void navigate(String pkg) {
    navigate(pkg, getPackageManager().getLaunchIntentForPackage(pkg));
  }

  private void navigate(String pkg, Intent i) {
    if (i == null || i.resolveActivity(getPackageManager()) == null) {
      toast("Instale o navegador escolhido ou selecione outro em Configurações.");
      return;
    }
    if (!Settings.canDrawOverlays(this)) {
      new AlertDialog.Builder(this)
          .setTitle("Cartões sobre o mapa")
          .setMessage(
              "Ative “Exibir sobre outros apps” para o Cerato nas configurações do Android.")
          .setPositiveButton(
              "Configurar", (d, w) -> web.evaluateJavascript("openPage('settings')", null))
          .setNegativeButton("Só mapa", (d, w) -> startActivity(i))
          .show();
      return;
    }
    startForegroundService(new Intent(this, MapOverlay.class).putExtra("package", pkg));
    try {
      startActivity(i);
    } catch (ActivityNotFoundException | SecurityException error) {
      stopService(new Intent(this, MapOverlay.class));
      throw error;
    }
  }

  private void sendState() {
    if (!loaded || !active) return;
    try {
      JSONObject s = new JSONObject();
      JSONObject favorites = new JSONObject();
      for (String key : FAVORITES) favorites.put(key, prefs.getString("favorite_" + key, ""));
      s.put("favorites", favorites).put("addresses", addresses.list());
      Garage db = Garage.of(this);
      String day = LocalDate.now().toString();
      s.put("km", db.km())
          .put("oil", db.oil())
          .put("today", db.number("SELECT SUM(meters)/1000 FROM trips WHERE day=?", day))
          .put("trips", db.number("SELECT COUNT(*) FROM trips WHERE day=?", day))
          .put("media", MediaAccess.snapshot(this));
      s.put("offlineMap", offlineMap.status());
      Location l = DriveService.fix;
      if (DriveService.fresh()) {
        JSONObject position =
            new JSONObject()
                .put("lat", l.getLatitude())
                .put("lon", l.getLongitude())
                .put("accuracy", l.getAccuracy())
                .put("fix", l.getElapsedRealtimeNanos() / 1_000_000);
        if (l.hasBearing()) position.put("bearing", l.getBearing());
        if (l.hasSpeed()) position.put("speed", l.getSpeed());
        s.put("mapPosition", position);
        if (l.hasSpeed()) s.put("speed", Math.round(l.getSpeed() * 3.6));
        if (System.currentTimeMillis() - prefs.getLong("streetTime", 0) < 300000)
          s.put("street", prefs.getString("street", ""));
      }
      for (String key : new String[] {"maps", "autoNav", "tabSpeed", "tracking"})
        s.put(key, prefs.getBoolean(key, !key.equals("autoNav")));
      s.put(MapOverlay.MAPS_RIGHT, MapOverlay.panelOnRight(prefs, MapOverlay.MAPS))
          .put(MapOverlay.WAZE_RIGHT, MapOverlay.panelOnRight(prefs, MapOverlay.WAZE));
      for (String key : new String[] {"temp", "high", "low"})
        if (prefs.contains(key)) s.put(key, prefs.getInt(key, 0));
      s.put("weatherTime", prefs.getLong("weatherTime", 0))
          .put("shade", prefs.getInt("shade", 70))
          .put("car", prefs.getString("car", "Cerato 2012"));
      s.put("homeDefault", isDefaultHome());
      s.put("reducedMotion", prefs.getBoolean("reducedMotion", false));
      s.put("systemReducedMotion", !ValueAnimator.areAnimatorsEnabled());
      s.put("overlay", Settings.canDrawOverlays(this))
          .put("usage", MapOverlay.usageAllowed(this))
          .put("gps", DriveService.allowed(this))
          .put(
              "notifications",
              getSystemService(NotificationManager.class).areNotificationsEnabled())
          .put(
              "mediaAccess",
              getSystemService(NotificationManager.class)
                  .isNotificationListenerAccessGranted(new ComponentName(this, MediaAccess.class)));
      AudioManager audio = getSystemService(AudioManager.class);
      MediaController remote = remoteSpotify();
      MediaController.PlaybackInfo remoteVolume = remote == null ? null : remote.getPlaybackInfo();
      if (remoteVolume != null) {
        s.put("volume", remoteVolume.getCurrentVolume())
            .put("volumeMin", 0)
            .put("volumeMax", remoteVolume.getMaxVolume())
            .put(
                "volumeFixed",
                remoteVolume.getVolumeControl() == VolumeProvider.VOLUME_CONTROL_FIXED);
      } else {
        int stream = AudioManager.STREAM_MUSIC;
        int min = audio.getStreamMinVolume(stream);
        int max = audio.getStreamMaxVolume(stream);
        s.put("volume", audio.getStreamVolume(stream))
            .put("volumeMin", min)
            .put("volumeMax", max)
            .put("volumeFixed", audio.isVolumeFixed() || max <= min);
      }
      boolean bluetooth =
          Arrays.stream(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
              .anyMatch(
                  device ->
                      device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                          || device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
      s.put("bluetooth", bluetooth);
      ConnectivityManager cm = getSystemService(ConnectivityManager.class);
      NetworkCapabilities n = cm.getNetworkCapabilities(cm.getActiveNetwork());
      s.put(
          "network",
          n == null
              ? "Offline"
              : n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                  ? "Wi-Fi"
                  : n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                      ? "Rede móvel"
                      : "Conectado");
      web.evaluateJavascript("if (window.update) window.update(" + s + ")", null);
    } catch (JSONException ignored) {
    }
  }

  class Commands {
    @JavascriptInterface
    public void action(String type, String value) {
      runOnUiThread(
          () -> {
            try {
              handle(type, value);
            } catch (ActivityNotFoundException | SecurityException e) {
              toast("Opção indisponível nesta central.");
            } catch (JSONException | IllegalArgumentException e) {
              toast(e.getMessage());
            }
          });
    }
  }

  private void handle(String type, String value) throws JSONException {
    switch (type) {
      case "ready":
        if (web == null) return;
        loaded = true;
        handler.removeCallbacks(checkDashboard);
        sendShortcutIcons();
        break;
      case "navigate":
        navigate(gpsApp());
        break;
      case "saveFavorites":
        JSONObject favorites = new JSONObject(value);
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : FAVORITES) {
          String address = favorites.getString(key).trim();
          if (address.length() > 240)
            throw new IllegalArgumentException("Use até 240 caracteres por endereço.");
          if (address.isEmpty()) editor.remove("favorite_" + key);
          else editor.putString("favorite_" + key, address);
        }
        editor.apply();
        toast("Destinos salvos");
        web.evaluateJavascript("openPage('dash')", null);
        break;
      case "downloadLocalMap":
        offlineMap.download("replace".equals(value));
        break;
      case "offlineMaps":
        new AlertDialog.Builder(this)
            .setTitle("Mapas offline")
            .setMessage(
                "No Google Maps, toque na foto do perfil, em Mapas offline e em Selecionar seu"
                    + " próprio mapa. Com internet, baixe uma área que cubra todo o trajeto.")
            .setPositiveButton("Abrir Google Maps", (dialog, which) -> launch(MapOverlay.MAPS))
            .setNegativeButton("Voltar", null)
            .show();
        break;
      case "routeFavorite":
        if (!FAVORITES.contains(value)) break;
        String address = prefs.getString("favorite_" + value, "");
        navigateTo(address);
        break;
      case "routeAddress":
        navigateTo(addresses.address(value));
        break;
      case "saveAddress":
        addresses.save(new JSONObject(value));
        showAddresses();
        break;
      case "removeAddress":
        addresses.remove(value);
        showAddresses();
        break;
      case "open":
        if (MapOverlay.WAZE.equals(value) || MapOverlay.MAPS.equals(value)) {
          navigate(value);
          break;
        }
        if ("com.google.android.youtube".equals(value)) openYouTube();
        else if (MediaAccess.SPOTIFY.equals(value)) launch(value);
        break;
      case "media":
        MediaAccess.command(this, value);
        break;
      case "pref":
        {
          JSONObject j = new JSONObject(value);
          String key = j.getString("key");
          if (key.equals("shade"))
            prefs.edit().putInt(key, Math.min(80, Math.max(0, j.getInt("value")))).apply();
          else if (key.equals("car"))
            prefs.edit().putString(key, j.getString("value").trim()).apply();
          else if (Arrays.asList(
                  "maps",
                  "autoNav",
                  "tabSpeed",
                  "tracking",
                  "reducedMotion",
                  MapOverlay.MAPS_RIGHT,
                  MapOverlay.WAZE_RIGHT)
              .contains(key)) {
            prefs.edit().putBoolean(key, j.getBoolean("value")).apply();
            if (key.equals("tracking")) {
              if (j.getBoolean("value")) startTracking();
              else stopService(new Intent(this, DriveService.class));
            }
          }
          break;
        }
      case "oil":
        {
          JSONObject j = new JSONObject(value);
          Garage.of(this)
              .saveOil(
                  j.getDouble("last"),
                  j.getDouble("current"),
                  j.getDouble("next"),
                  j.getDouble("warn"),
                  j.getBoolean("newChange"));
          getSystemService(NotificationManager.class).cancel(DriveService.OIL_ALERT_ID);
          DriveService.checkOil(this);
          toast("Manutenção salva");
          web.evaluateJavascript("openPage('dash')", null);
          break;
        }
      case "updates":
        updates.check();
        break;
      case "history":
        web.evaluateJavascript("showHistory(" + Garage.of(this).history() + ")", null);
        break;
      case "permission":
        permission(value);
        break;
      case "volume":
        if ("+".equals(value) || "-".equals(value)) changeMediaVolume("+".equals(value) ? 1 : -1);
        break;
      case "brightness":
        {
          WindowManager.LayoutParams params = getWindow().getAttributes();
          params.screenBrightness = params.screenBrightness == 0.25f ? -1f : 0.25f;
          getWindow().setAttributes(params);
          break;
        }
      case "apps":
        apps();
        break;
    }
    sendState();
  }

  private void navigateTo(String address) {
    if (address.isEmpty()) return;
    String navigator = gpsApp();
    Uri route =
        MapOverlay.WAZE.equals(navigator)
            ? Uri.parse("https://waze.com/ul")
                .buildUpon()
                .appendQueryParameter("q", address)
                .appendQueryParameter("navigate", "yes")
                .build()
            : Uri.parse("google.navigation:q=" + Uri.encode(address));
    navigate(navigator, new Intent(Intent.ACTION_VIEW, route).setPackage(navigator));
  }

  private MediaController remoteSpotify() {
    MediaController session = MediaAccess.controller(this);
    if (session == null) return null;
    MediaController.PlaybackInfo info = session.getPlaybackInfo();
    PlaybackState playback = session.getPlaybackState();
    return info != null
            && info.getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE
            && playback != null
            && playback.getState() == PlaybackState.STATE_PLAYING
        ? session
        : null;
  }

  private void changeMediaVolume(int direction) {
    if (volumeCheck != null) handler.removeCallbacks(volumeCheck);
    AudioManager audio = getSystemService(AudioManager.class);
    MediaController remote = remoteSpotify();
    MediaController.PlaybackInfo remoteVolume = remote == null ? null : remote.getPlaybackInfo();
    int adjustment = direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
    try {
      if (remoteVolume != null) {
        if (remoteVolume.getVolumeControl() == VolumeProvider.VOLUME_CONTROL_FIXED) {
          toast("Ajuste o volume no dispositivo que está reproduzindo o Spotify.");
          return;
        }
        remote.adjustVolume(adjustment, 0);
        return;
      }
      int stream = AudioManager.STREAM_MUSIC;
      int min = audio.getStreamMinVolume(stream);
      int max = audio.getStreamMaxVolume(stream);
      if (audio.isVolumeFixed() || max <= min) {
        openVolumePanel();
        return;
      }
      int current = audio.getStreamVolume(stream);
      int next = Math.max(min, Math.min(max, current + direction));
      if (next == current) return;
      audio.setStreamVolume(stream, next, 0);

      volumeCheck =
          () -> {
            if (!active) return;
            sendState();
            if (audio.getStreamVolume(stream) == current && remoteSpotify() == null) {
              // Some head-unit firmwares expose the media level but only accept changes in system
              // UI.
              openVolumePanel();
            }
          };
      handler.postDelayed(volumeCheck, 400);
    } catch (SecurityException error) {
      openVolumePanel();
    }
  }

  private void openVolumePanel() {
    if (Build.VERSION.SDK_INT >= 29) {
      try {
        startActivity(new Intent(Settings.Panel.ACTION_VOLUME));
        return;
      } catch (ActivityNotFoundException | SecurityException ignored) {
        // Older or customized firmware may only expose standard sound settings.
      }
    }
    try {
      startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS));
    } catch (ActivityNotFoundException | SecurityException error) {
      toast("Esta saída usa o controle de volume da central.");
    }
  }

  private void showAddresses() {
    sendState();
    web.evaluateJavascript("openPage('addresses')", null);
  }

  private void apps() {
    Intent filter = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
    List<ResolveInfo> list = getPackageManager().queryIntentActivities(filter, 0);
    list.sort(new ResolveInfo.DisplayNameComparator(getPackageManager()));
    String[] names =
        list.stream().map(r -> r.loadLabel(getPackageManager()).toString()).toArray(String[]::new);
    new AlertDialog.Builder(this)
        .setTitle("Aplicativos")
        .setItems(names, (d, i) -> launch(list.get(i).activityInfo.packageName))
        .show();
  }

  private boolean isDefaultHome() {
    Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
    ResolveInfo selected =
        getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
    return selected != null && getPackageName().equals(selected.activityInfo.packageName);
  }

  private void chooseHome() {
    if (Build.VERSION.SDK_INT >= 29 && !isDefaultHome()) {
      RoleManager roles = getSystemService(RoleManager.class);
      if (roles != null
          && roles.isRoleAvailable(RoleManager.ROLE_HOME)
          && !roles.isRoleHeld(RoleManager.ROLE_HOME)) {
        try {
          startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 20);
          return;
        } catch (ActivityNotFoundException | SecurityException ignored) {
          // Some head units expose only the system Home picker.
        }
      }
    }
    try {
      startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
    } catch (ActivityNotFoundException | SecurityException ignored) {
      toast("Abra Aplicativos padrão → Tela inicial e selecione Cerato.");
      startActivity(new Intent(Settings.ACTION_SETTINGS));
    }
  }

  private void sendShortcutIcons() {
    if (!loaded || !active || web == null) return;
    JSONObject icons = new JSONObject();
    try {
      icons.put("waze", shortcutIcon(MapOverlay.WAZE));
      icons.put("maps", shortcutIcon(MapOverlay.MAPS));
      icons.put("spotify", shortcutIcon(MediaAccess.SPOTIFY));
      for (String pkg : YOUTUBE_PACKAGES) {
        String icon = shortcutIcon(pkg);
        if (icon == null) continue;
        icons.put("youtube", icon);
        break;
      }
      web.evaluateJavascript("window.setShortcutIcons(" + icons + ")", null);
    } catch (JSONException e) {
      android.util.Log.w("Cerato", "Não foi possível enviar os ícones dos atalhos", e);
    }
  }

  private String shortcutIcon(String pkg) {
    try {
      Drawable icon = getPackageManager().getApplicationIcon(pkg);
      Bitmap bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
      icon.setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
      icon.draw(new Canvas(bitmap));
      ByteArrayOutputStream encoded = new ByteArrayOutputStream();
      bitmap.compress(Bitmap.CompressFormat.PNG, 100, encoded);
      return "data:image/png;base64,"
          + Base64.encodeToString(encoded.toByteArray(), Base64.NO_WRAP);
    } catch (PackageManager.NameNotFoundException | RuntimeException e) {
      return null;
    }
  }

  private void openYouTube() {
    for (String pkg : YOUTUBE_PACKAGES) {
      Intent app = getPackageManager().getLaunchIntentForPackage(pkg);
      if (app == null) app = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
      if (app != null) {
        startActivity(app);
        return;
      }
    }
    try {
      startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://m.youtube.com/")));
    } catch (ActivityNotFoundException | SecurityException error) {
      toast("Instale o YouTube ou um navegador para abrir o atalho.");
    }
  }

  private void showRecovery() {
    if (web == null) return;
    WebView failed = web;
    web = null;
    loaded = false;
    handler.removeCallbacks(checkDashboard);
    LinearLayout menu = new LinearLayout(this);
    menu.setOrientation(LinearLayout.VERTICAL);
    int margin = (int) (20 * getResources().getDisplayMetrics().density);
    menu.setPadding(margin, margin, margin, margin);
    TextView explanation = new TextView(this);
    explanation.setText("O painel não abriu. Use estes controles para recuperar o Cerato.");
    menu.addView(explanation);
    addRecoveryButton(menu, "Usar como tela inicial", this::chooseHome);
    addRecoveryButton(menu, "Verificar atualizações", updates::check);
    addRecoveryButton(menu, "Abrir Google Maps", () -> launch(MapOverlay.MAPS));
    addRecoveryButton(menu, "Tentar carregar o painel", this::recreate);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(menu);
    setContentView(scroll);
    failed.destroy();
  }

  private void addRecoveryButton(LinearLayout menu, String label, Runnable action) {
    Button button = new Button(this);
    button.setText(label);
    button.setOnClickListener(view -> action.run());
    menu.addView(button);
  }

  private void permission(String name) {
    switch (name) {
      case "gps":
        requestPermissions(
            new String[] {
              Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
            },
            2);
        break;
      case "overlay":
        startActivity(
            new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
        break;
      case "usage":
        startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        break;
      case "media":
        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        break;
      case "home":
        chooseHome();
        break;
      case "sound":
        startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS));
        break;
      case "navigationNotifications":
        String navigator = gpsApp();
        if (getPackageManager().getLaunchIntentForPackage(navigator) == null) {
          toast("O navegador selecionado não está instalado.");
          break;
        }
        startActivity(
            new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, navigator));
        break;
      case "notifications":
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED)
          requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 3);
        else
          startActivity(
              new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                  .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        break;
    }
  }
}
