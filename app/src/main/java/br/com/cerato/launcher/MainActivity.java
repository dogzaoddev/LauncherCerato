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
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.util.Base64;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import androidx.webkit.WebViewAssetLoader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.time.*;
import java.util.*;
import org.json.*;

public class MainActivity extends Activity {
  private static final int IMPORT_MAP = 27;
  private static final int PICK_CINEMA_VIDEO = 28;
  private static final List<String> FAVORITES = Arrays.asList("home", "work");

  private static final String[] YOUTUBE_PACKAGES = {
    "com.google.android.youtube", "com.google.android.youtube.tv"
  };
  private WebView web;
  private FrameLayout dashboardRoot;
  private WebView cinemaWeb;
  private CinemaLocalPlayer cinemaLocal;
  private String cinemaSource = "", cinemaError = "";
  private final float[] cinemaRect = new float[4];
  private boolean cinemaVisible, cinemaConfirmed;
  private long cinemaStationarySince = -1;
  private Location cinemaStationaryAnchor;
  private final Runnable cinemaGuard = new Runnable() {
    public void run() {
      if (active) {
        checkCinema();
        handler.postDelayed(this, 250);
      }
    }
  };
  private final Updates updates = new Updates(this);
  private SharedPreferences prefs;
  private SavedAddresses addresses;
  private OfflineMap offlineMap;
  private MapRegion importRegion;
  private MapRegion storageImportRegion;
  private boolean active, loaded, autoNav;
  private final Runnable checkDashboard =
      () -> {
        if (!loaded && web != null && !isFinishing()) showRecovery();
      };
  private final Handler handler = new Handler(Looper.getMainLooper());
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
    if (state != null) {
      importRegion = MapRegion.find(state.getString("importMapRegion"));
      storageImportRegion = MapRegion.find(state.getString("storageImportRegion"));
    }
    autoNav =
        state == null && !Intent.ACTION_SEND.equals(getIntent().getAction())
            && prefs.getBoolean("autoNav", false)
            && !getIntent().getBooleanExtra("dashboard", false);
    immersive();
    web = new WebView(this);
    web.setBackgroundColor(0xff07070a);
    web.setDefaultFocusHighlightEnabled(false);
    getWindow().getDecorView().setDefaultFocusHighlightEnabled(false);
    dashboardRoot = new FrameLayout(this);
    dashboardRoot.addView(web, new FrameLayout.LayoutParams(-1, -1));
    setContentView(dashboardRoot);
    importCinemaShare(getIntent());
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
    else if (cinemaPlayerOpen()) stopCinema();
  }

  public void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    autoNav = false;
    stopCinema();
    importCinemaShare(i);
    if (web != null) web.evaluateJavascript("if (window.openPage) window.openPage('dash')", null);
  }

  public void onResume() {
    super.onResume();
    active = true;
    if (storageImportRegion != null) {
      MapRegion region = storageImportRegion;
      storageImportRegion = null;
      if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
        if (!showDownloadedMaps(region)) showMapImportOptions(region);
      }
    }
    sendShortcutIcons();
    stopService(new Intent(this, MapOverlay.class));
    startTracking();
    DriveService.checkOil(this);
    handler.removeCallbacks(tick);
    handler.post(tick);
    handler.removeCallbacks(cinemaGuard);
    handler.post(cinemaGuard);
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
    handler.removeCallbacks(cinemaGuard);
    cinemaStationarySince = -1;
    cinemaStationaryAnchor = null;
    stopCinema();
    super.onPause();
  }

  public void onDestroy() {
    handler.removeCallbacks(checkDashboard);
    handler.removeCallbacks(cinemaGuard);
    stopCinema();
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

  private String dashboardTheme() {
    String fallback = prefs.getBoolean("spotifyOnRight", false) ? "mirrored" : "classic";
    String theme = prefs.getString("dashboardTheme", fallback);
    return validTheme(theme) ? theme : fallback;
  }

  private static boolean validTheme(String theme) {
    return "classic".equals(theme) || "mirrored".equals(theme) || "gryffindor".equals(theme)
        || "horizonte".equals(theme) || "navigation".equals(theme) || "cinema".equals(theme);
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
      MapRegion region = mapRegion();
      JSONArray regions = new JSONArray();
      for (MapRegion item : MapRegion.values()) {
        regions.put(item.metadata().put("status", offlineMap.status(item)));
      }
      s.put("mapRegions", regions)
          .put("mapRegion", region.metadata())
          .put("offlineMap", offlineMap.status(region))
          .put("offlineMapRevision", offlineMap.revision(region))
          .put("offlineMapError", offlineMap.error(region))
          .put("offlineMapProgress", offlineMap.progress(region));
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
      } else {
        Location cached = DriveService.cachedPosition();
        if (cached != null) s.put("cachedMapPosition", new JSONObject().put("lat", cached.getLatitude()).put("lon", cached.getLongitude()).put("accuracy", cached.getAccuracy()).put("fix", cached.getElapsedRealtimeNanos() / 1_000_000));
      }
      for (String key : new String[] {"maps", "autoNav", "tabSpeed", "tracking"})
        s.put(key, prefs.getBoolean(key, !key.equals("autoNav")));
      s.put("dashboardTheme", dashboardTheme());
      s.put("cinemaSelected", cinemaHasSelection())
          .put("cinemaSourceKind", cinemaSourceKind())
          .put("cinemaStationary", cinemaStationary())
          .put("cinemaPlaying", cinemaPlayerOpen())
          .put("cinemaError", cinemaError)
          .put("cinemaGateReason", cinemaGateReason());
      s.put("gpsDiagnostics", DriveService.diagnostics(this, prefs.getBoolean("tracking", true)));
      s.put(MapOverlay.MAPS_RIGHT, MapOverlay.panelOnRight(prefs, MapOverlay.MAPS))
          .put(MapOverlay.WAZE_RIGHT, MapOverlay.panelOnRight(prefs, MapOverlay.WAZE));
      for (String key : new String[] {"temp", "high", "low", "weatherCode"})
        if (prefs.contains(key)) s.put(key, prefs.getInt(key, 0));
      s.put("weatherDay", prefs.getBoolean("weatherDay", true));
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
      case "dashboardTheme":
        if (!"cinema".equals(value)) stopCinema();
        if (validTheme(value)) prefs.edit().putString("dashboardTheme", value).apply();
        break;
      case "cinemaRect":
        setCinemaRect(value);
        return; // Geometry is a notification, not a new dashboard state.
      case "cinemaChoose":
        chooseCinema();
        break;
      case "cinemaPark":
        confirmCinema();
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
      case "mapRegion":
        MapRegion selected = MapRegion.find(value);
        if (selected != null) prefs.edit().putString("mapRegion", selected.id).apply();
        break;
      case "downloadLocalMap":
        MapRegion region = mapRegion();
        File downloaded = offlineMap.revision(region) == 0 ? offlineMap.availableSouth() : null;
        if (downloaded != null) {
          importMap(region, Uri.fromFile(downloaded));
        } else if (!offlineMap.download(region)) {
          toast("Já há um mapa sendo preparado.");
        }
        break;
      case "downloadGeofabrik":
        if (!offlineMap.downloadSouth(mapRegion())) toast("Já há um mapa sendo preparado.");
        break;
      case "viewGeofabrik":
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(OfflineMap.GEOFABRIK_SUL)));
        break;
      case "viewLocalMapSource":
        startActivity(
            new Intent(Intent.ACTION_VIEW, Uri.parse(OfflineMap.browserUrl(mapRegion()))));
        break;
      case "importFromDownloads":
        if (!showDownloadedMaps(mapRegion())) showMapImportOptions(mapRegion());
        break;
      case "importLocalMap":
        chooseMap(mapRegion());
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
                  j.isNull("current") ? null : j.getDouble("current"),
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

  private MapRegion mapRegion() {
    MapRegion region = MapRegion.find(prefs.getString("mapRegion", ""));
    return region == null ? MapRegion.VALE : region;
  }

  private void chooseMap(MapRegion region) {
    if (showDownloadedMaps(region)) return;
    importRegion = region;
    for (String action : new String[] {Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT}) {
      try {
        startActivityForResult(
            new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT_MAP);
        return;
      } catch (ActivityNotFoundException | SecurityException ignored) {
        // Some head units ship without DocumentsUI or a compatible file manager.
      }
    }
    importRegion = null;
    showMapImportOptions(region);
  }

  private boolean showDownloadedMaps(MapRegion region) {
    File[] files = offlineMap.downloadedFiles();
    if (files.length == 0) return false;
    String[] names = Arrays.stream(files).map(File::getName).toArray(String[]::new);
    new AlertDialog.Builder(this)
        .setTitle("Mapas em Downloads")
        .setItems(names, (dialog, which) -> importMap(region, Uri.fromFile(files[which])))
        .setNegativeButton("Cancelar", null)
        .show();
    return true;
  }

  private void showMapImportOptions(MapRegion region) {
    AlertDialog.Builder options =
        new AlertDialog.Builder(this)
            .setTitle("Arquivo de mapa")
            .setMessage("Para usar o arquivo que você baixou, abra a pasta Downloads pelo Cerato.")
            .setNeutralButton(
                "Baixar pelo Cerato",
                (dialog, which) -> {
                  if (!offlineMap.downloadSouth(region)) toast("Já há um mapa sendo preparado.");
                  sendState();
                })
            .setNegativeButton("Voltar", null);
    if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
      options
          .setMessage(
              "O Android exige acesso a todos os arquivos para o Cerato abrir a pasta Downloads sem"
                  + " o seletor. Você também pode baixar o mapa pelo Cerato.")
          .setPositiveButton("Abrir permissões", (dialog, which) -> requestMapStorage(region));
    } else {
      options.setMessage(
          "Nenhum arquivo de mapa foi encontrado em Downloads. Você também pode baixar e importar"
              + " pelo Cerato.");
    }
    options.show();
  }

  private void requestMapStorage(MapRegion region) {
    storageImportRegion = region;
    try {
      startActivity(
          new Intent(
              Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
              Uri.parse("package:" + getPackageName())));
    } catch (ActivityNotFoundException | SecurityException error) {
      try {
        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
      } catch (ActivityNotFoundException | SecurityException ignored) {
        storageImportRegion = null;
        toast("Esta central não abre as permissões. Use Baixar e importar Sul.");
      }
    }
  }

  private void importMap(MapRegion region, Uri uri) {
    if (!offlineMap.importFile(region, uri)) toast("Já há um mapa sendo preparado.");
    sendState();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    if (importRegion != null) state.putString("importMapRegion", importRegion.id);
    if (storageImportRegion != null) state.putString("storageImportRegion", storageImportRegion.id);
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent result) {
    super.onActivityResult(requestCode, resultCode, result);
    if (requestCode == PICK_CINEMA_VIDEO) {
      if (resultCode == RESULT_OK && result != null && result.getData() != null)
        selectCinemaLocal(result.getData(), result.getFlags());
      return;
    }
    if (requestCode != IMPORT_MAP) return;
    MapRegion region = importRegion == null ? mapRegion() : importRegion;
    importRegion = null;
    if (resultCode == RESULT_OK && result != null && result.getData() != null) {
      importMap(region, result.getData());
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

  private void importCinemaShare(Intent i) {
    if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return;
    String type = i.getType();
    if (type != null && type.startsWith("video/")) {
      Uri selected = i.getParcelableExtra(Intent.EXTRA_STREAM);
      if (selected == null && i.getClipData() != null && i.getClipData().getItemCount() == 1)
        selected = i.getClipData().getItemAt(0).getUri();
      if (selected != null) selectCinemaLocal(selected, i.getFlags());
      else toast("Selecione um arquivo de vídeo no gerenciador de arquivos.");
      return;
    }
    CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
    if (text == null || text.length() > 3000) return;
    java.util.regex.Matcher match = java.util.regex.Pattern.compile("https://[^\\s<>]+").matcher(text);
    while (match.find()) {
      String item = CinemaSafety.parse(match.group());
      if (!item.isEmpty()) {
        stopCinema();
        cinemaError = "";
        prefs.edit().putString("cinemaItem", item).putString("cinemaSourceKind", "youtube").putString("dashboardTheme", "cinema").apply();
        toast("Playlist recebida. Confirme estacionamento para reproduzir.");
        return;
      }
    }
    toast("Compartilhe um link de vídeo ou playlist do YouTube.");
  }

  private String cinemaGateReason() {
    Location l = DriveService.fix;
    if (!DriveService.allowed(this) || !prefs.getBoolean("tracking", true))
      return "Ative a localização precisa e o GPS do Cerato para reproduzir vídeos.";
    if (l == null || !"gps".equalsIgnoreCase(l.getProvider()))
      return "GPS sem posição atual. Playlist disponível; aguarde o GPS.";
    long age = SystemClock.elapsedRealtime() - l.getElapsedRealtimeNanos() / 1_000_000;
    if (age < 0 || age > 2500) return "GPS desatualizado. Aguarde uma nova posição.";
    if (!l.hasAccuracy() || l.getAccuracy() <= 0 || l.getAccuracy() > 15)
      return "GPS com baixa precisão. Aguarde uma posição mais precisa.";
    if (!l.hasSpeed()) return "GPS sem informação de velocidade. Aguarde o sinal.";
    if (!CinemaSafety.reliable(age, l.getAccuracy(), true, l.getSpeed()))
      return "Movimento detectado ou GPS incerto. Vídeo indisponível.";
    if (l.hasSpeedAccuracy() && l.getSpeedAccuracyMetersPerSecond() > 0.75f)
      return "Velocidade GPS imprecisa. Aguarde uma medição confiável.";
    if (!cinemaStationary()) return "Aguarde 5 segundos com o veículo estacionado.";
    return "Confirme que está estacionado em local seguro para assistir.";
  }

  private boolean cinemaFixReliable() {
    Location l = DriveService.fix;
    if (!active || !hasWindowFocus() || !DriveService.allowed(this) || !prefs.getBoolean("tracking", true)
        || l == null || !"gps".equalsIgnoreCase(l.getProvider())) return false;
    long age = SystemClock.elapsedRealtime() - l.getElapsedRealtimeNanos() / 1_000_000;
    return CinemaSafety.reliable(age, l.hasAccuracy() ? l.getAccuracy() : Float.NaN,
        l.hasSpeed(), l.hasSpeed() ? l.getSpeed() : Float.NaN)
        && (!l.hasSpeedAccuracy() || l.getSpeedAccuracyMetersPerSecond() <= 0.75f);
  }

  private boolean cinemaStationary() {
    return cinemaFixReliable() && cinemaStationarySince >= 0
        && SystemClock.elapsedRealtime() - cinemaStationarySince >= 5000;
  }

  private void checkCinema() {
    if (!cinemaFixReliable()) {
      cinemaStationarySince = -1;
      cinemaStationaryAnchor = null;
      if (cinemaConfirmed || cinemaPlayerOpen()) stopCinema();
      return;
    }
    Location current = DriveService.fix;
    if (current == null) return;
    if (cinemaStationaryAnchor != null &&
        !CinemaSafety.withinStationaryDrift(cinemaStationaryAnchor.distanceTo(current),
            cinemaStationaryAnchor.getAccuracy(), current.getAccuracy())) {
      cinemaStationarySince = -1;
      cinemaStationaryAnchor = null;
      if (cinemaConfirmed || cinemaPlayerOpen()) stopCinema();
      return;
    }
    if (cinemaStationarySince < 0) {
      cinemaStationarySince = SystemClock.elapsedRealtime();
      cinemaStationaryAnchor = new Location(current);
    }
    if (!cinemaVisible || !"cinema".equals(dashboardTheme()) || web == null || !loaded) {
      if (cinemaConfirmed || cinemaPlayerOpen()) stopCinema();
      return;
    }
    if (cinemaConfirmed && cinemaStationary()) showCinema();
  }

  private void setCinemaRect(String value) throws JSONException {
    if (value.isEmpty()) {
      cinemaVisible = false;
      stopCinema();
      return;
    }
    JSONObject r = new JSONObject(value);
    double x = r.getDouble("left"), y = r.getDouble("top"),
        w = r.getDouble("width"), h = r.getDouble("height");
    if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(w) || !Double.isFinite(h)
        || x < 0 || y < 0 || w < .15 || h < .15 || x + w > 1.005 || y + h > 1.005) {
      cinemaVisible = false;
      stopCinema();
      return;
    }
    cinemaRect[0] = (float)x; cinemaRect[1] = (float)y;
    cinemaRect[2] = (float)w; cinemaRect[3] = (float)h;
    cinemaVisible = true;
    if (cinemaPlayerOpen()) layoutCinema();
  }

  private String cinemaSourceKind() {
    return prefs.getString("cinemaSourceKind", "youtube");
  }

  private boolean cinemaHasSelection() {
    return "local".equals(cinemaSourceKind())
        ? CinemaSafety.isLocalContentUri(prefs.getString("cinemaLocalUri", ""))
        : !CinemaSafety.embed(prefs.getString("cinemaItem", "")).isEmpty();
  }

  private boolean cinemaPlayerOpen() { return cinemaWeb != null || cinemaLocal != null; }

  private void chooseCinema() {
    stopCinema();
    new AlertDialog.Builder(this).setTitle("Fonte do Cinema")
        .setItems(new String[]{"YouTube — vídeo ou playlist", "Arquivo local — multimídia ou pendrive"}, (d,w) -> {
          if (w == 0) chooseCinemaYouTube(); else chooseCinemaFile();
        }).setNegativeButton("Cancelar", null).show();
  }

  private void chooseCinemaFile() {
    stopCinema();
    for (String action : new String[]{Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT}) {
      Intent pick = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
          .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      if (Intent.ACTION_OPEN_DOCUMENT.equals(action)) pick.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
      try { startActivityForResult(pick, PICK_CINEMA_VIDEO); return; }
      catch (ActivityNotFoundException | SecurityException ignored) {}
    }
    toast("Sem seletor de arquivos. Abra o vídeo no gerenciador da central e use Compartilhar → Cerato.");
  }

  private void selectCinemaLocal(Uri uri, int flags) {
    if (uri == null || !CinemaSafety.isLocalContentUri(uri.toString())) {
      toast("Selecione um vídeo local pelo gerenciador de arquivos.");
      return;
    }
    String mime = null;
    try { mime = getContentResolver().getType(uri); }
    catch (RuntimeException ignored) {}
    if (mime != null && !mime.startsWith("video/") && !"application/octet-stream".equals(mime)) {
      toast("Selecione um arquivo de vídeo válido.");
      return;
    }
    stopCinema();
    // Persist only the explicit single-file read grant, if the picker offers it.
    try {
      if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    } catch (SecurityException | IllegalArgumentException ignored) {}
    prefs.edit().putString("cinemaLocalUri", uri.toString()).putString("cinemaSourceKind", "local")
        .putString("dashboardTheme", "cinema").apply();
    cinemaError = "";
    toast("Vídeo local selecionado. Disponível offline se o arquivo estiver acessível.");
    sendState();
  }

  private void chooseCinemaYouTube() {
    EditText field = new EditText(this);
    field.setSingleLine(true);
    field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
    field.setHint("https://www.youtube.com/playlist?list=...");
    new AlertDialog.Builder(this).setTitle("Playlist do YouTube")
        .setMessage("Escolha ou compartilhe a playlist com Cerato, ou cole o link. A seleção não inicia reprodução. Use o YouTube somente estacionado.")
        .setView(field)
        .setNeutralButton("Abrir YouTube", (d,w) -> openYouTube())
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Salvar", (d,w) -> {
          String item = CinemaSafety.parse(field.getText().toString());
          if (item.isEmpty()) { toast("Link do YouTube inválido."); return; }
          prefs.edit().putString("cinemaItem", item).putString("cinemaSourceKind", "youtube").apply();
          cinemaError = "";
          sendState();
        }).show();
  }

  private void confirmCinema() {
    if (!cinemaVisible || !"cinema".equals(dashboardTheme())) return;
    if (!cinemaHasSelection()) { chooseCinema(); return; }
    if (!cinemaStationary()) { toast(cinemaGateReason()); return; }
    // User explicitly confirms parked. GPS alone cannot distinguish a traffic stop.
    new AlertDialog.Builder(this).setTitle("Veículo estacionado?")
        .setMessage("Confirme apenas quando estiver estacionado em local seguro. O vídeo será interrompido se o veículo se mover ou o GPS ficar incerto.")
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Estou estacionado", (d,w) -> handler.postDelayed(() -> {
          if (cinemaVisible && cinemaFixReliable() && "cinema".equals(dashboardTheme())) {
            cinemaConfirmed = true; cinemaError = "";
            cinemaStationarySince = -1;
            cinemaStationaryAnchor = null;
            checkCinema();
          }
        }, 250)).show();
  }

  private void layoutCinema() {
    if (!cinemaPlayerOpen() || dashboardRoot == null) return;
    int w = dashboardRoot.getWidth(), h = dashboardRoot.getHeight();
    if (w <= 0 || h <= 0) return;
    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
        Math.round(w * cinemaRect[2]), Math.round(h * cinemaRect[3]));
    lp.leftMargin = Math.round(w * cinemaRect[0]); lp.topMargin = Math.round(h * cinemaRect[1]);
    if (cinemaWeb != null) cinemaWeb.setLayoutParams(lp);
    if (cinemaLocal != null) cinemaLocal.setLayoutParams(lp);
  }

  private void showCinema() {
    if (cinemaPlayerOpen() || dashboardRoot == null || !cinemaStationary() || !cinemaConfirmed) return;
    if ("local".equals(cinemaSourceKind())) { showCinemaLocal(); return; }
    String url = CinemaSafety.embed(prefs.getString("cinemaItem", ""));
    if (url.isEmpty()) { stopCinema(); return; }
    cinemaWeb = new WebView(this);
    cinemaWeb.setBackgroundColor(0xff08090d);
    WebSettings settings = cinemaWeb.getSettings();
    settings.setJavaScriptEnabled(true);
    settings.setDomStorageEnabled(true);
    settings.setAllowFileAccess(false);
    settings.setAllowContentAccess(false);
    settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    settings.setMediaPlaybackRequiresUserGesture(true);
    settings.setSupportMultipleWindows(false);
    // Isolated player: never register Cerato or any other Javascript bridge here.
    cinemaWeb.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
        if (!req.isForMainFrame()) return false;
        String target = req.getUrl().toString();
        return !url.equals(target);
      }
      @Override public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
        if (req.isForMainFrame()) cinemaFailed();
      }
      @Override public void onReceivedHttpError(WebView view, WebResourceRequest req, WebResourceResponse res) {
        if (req.isForMainFrame()) cinemaFailed();
      }
      @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        cinemaFailed();
        return true;
      }
    });
    dashboardRoot.addView(cinemaWeb, new FrameLayout.LayoutParams(1,1));
    layoutCinema();
    cinemaWeb.loadUrl(url, Collections.singletonMap("Referer", "https://" + getPackageName() + "/"));
  }

  private void showCinemaLocal() {
    String selected = prefs.getString("cinemaLocalUri", "");
    if (!CinemaSafety.isLocalContentUri(selected)) { stopCinema(); return; }
    cinemaLocal = new CinemaLocalPlayer(this,
        () -> cinemaVisible && active && cinemaConfirmed && cinemaStationary() && "cinema".equals(dashboardTheme()),
        () -> {
          if (cinemaStationary()) cinemaError = "Arquivo indisponível ou formato incompatível. Confira o pendrive e selecione o vídeo novamente.";
          stopCinema();
        });
    dashboardRoot.addView(cinemaLocal, new FrameLayout.LayoutParams(1,1));
    layoutCinema();
    try { cinemaLocal.open(Uri.parse(selected)); }
    catch (RuntimeException error) {
      cinemaError = "Não foi possível abrir o vídeo. Selecione novamente.";
      stopCinema();
    }
  }

  private void cinemaFailed() {
    cinemaError = "Player indisponível. Use Playlist para abrir o YouTube oficial.";
    stopCinema();
  }

  private void stopCinema() {
    cinemaConfirmed = false;
    if (cinemaLocal != null) {
      CinemaLocalPlayer local = cinemaLocal; cinemaLocal = null;
      local.release();
      if (dashboardRoot != null) dashboardRoot.removeView(local);
    }
    if (cinemaWeb != null) {
      WebView old = cinemaWeb; cinemaWeb = null;
      if (dashboardRoot != null) dashboardRoot.removeView(old);
      try { old.stopLoading(); old.onPause(); } catch (RuntimeException ignored) {}
      old.destroy();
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
    stopCinema();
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
