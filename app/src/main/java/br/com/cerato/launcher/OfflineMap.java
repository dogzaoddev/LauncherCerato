package br.com.cerato.launcher;

import android.content.Context;
import android.util.Log;
import android.webkit.WebResourceResponse;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

final class OfflineMap {
  private static final ExecutorService DOWNLOADS = Executors.newSingleThreadExecutor();
  private static final long MAX_BYTES = 16L * 1024 * 1024;
  // Três Coroas, Igrejinha and Taquara in the Vale do Paranhana.
  private static final String AREA = "-29.675,-50.885,-29.465,-50.715";
  private static final String QUERY =
      "[out:json][timeout:35][bbox:"
          + AREA
          + "];(way[highway~\"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$\"];way[waterway=river];);out"
          + " geom("
          + AREA
          + ");";
  private static volatile String downloadStatus = "";
  private final File mapFile;

  OfflineMap(Context context) {
    mapFile = new File(context.getFilesDir(), "paranhana-osm-v1.json");
  }

  String status() {
    if ("downloading".equals(downloadStatus)) return downloadStatus;
    if (mapFile.isFile()) return "ready";
    return downloadStatus.isEmpty() ? "missing" : downloadStatus;
  }

  WebResourceResponse response(String path) {
    if (!"paranhana.json".equals(path)) return null;
    try {
      return new WebResourceResponse("application/json", "utf-8", new FileInputStream(mapFile));
    } catch (FileNotFoundException ignored) {
      return null;
    }
  }

  void download(boolean replace) {
    synchronized (OfflineMap.class) {
      if ((mapFile.isFile() && !replace) || "downloading".equals(downloadStatus)) return;
      downloadStatus = "downloading";
    }
    DOWNLOADS.execute(this::fetch);
  }

  private void fetch() {
    File partial = new File(mapFile.getParentFile(), mapFile.getName() + ".part");
    HttpURLConnection connection = null;
    try {
      String request =
          "https://overpass-api.de/api/interpreter?data="
              + URLEncoder.encode(QUERY, StandardCharsets.UTF_8.name());
      connection = (HttpURLConnection) new URL(request).openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(15000);
      connection.setReadTimeout(60000);
      connection.setRequestProperty(
          "User-Agent", "LauncherCerato (github.com/dogzaoddev/LauncherCerato)");
      connection.setRequestProperty("Accept", "application/json");
      if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
        throw new IOException("Overpass HTTP " + connection.getResponseCode());
      }
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      try (InputStream input = connection.getInputStream()) {
        byte[] buffer = new byte[16384];
        for (int count; (count = input.read(buffer)) != -1; ) {
          if (data.size() + count > MAX_BYTES) throw new IOException("Recorte excedeu o limite");
          data.write(buffer, 0, count);
        }
      }
      JSONObject result = new JSONObject(data.toString(StandardCharsets.UTF_8.name()));
      JSONArray features = result.getJSONArray("elements");
      if (result.has("remark") || !hasRoadGeometry(features)) {
        throw new IOException("Recorte vazio ou incompleto");
      }
      try (FileOutputStream output = new FileOutputStream(partial)) {
        data.writeTo(output);
        output.getFD().sync();
      }
      if (!partial.renameTo(mapFile)) throw new IOException("Não foi possível salvar o recorte");
      downloadStatus = "";
    } catch (Exception error) {
      Log.w("CeratoMap", "Não foi possível baixar o mapa do Paranhana", error);
      downloadStatus = "error";
    } finally {
      if (connection != null) connection.disconnect();
      if (partial.exists()) partial.delete();
    }
  }

  private static boolean hasRoadGeometry(JSONArray features) {
    for (int i = 0; i < features.length(); i++) {
      JSONObject way = features.optJSONObject(i);
      if (way == null) continue;
      JSONObject tags = way.optJSONObject("tags");
      JSONArray geometry = way.optJSONArray("geometry");
      if (tags == null || !tags.has("highway") || geometry == null) continue;
      for (int j = 1; j < geometry.length(); j++) {
        if (geometry.optJSONObject(j - 1) != null && geometry.optJSONObject(j) != null) return true;
      }
    }
    return false;
  }
}
