package br.com.cerato.launcher;

import android.content.Context;
import android.net.Uri;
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
  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
  private static final String[] ENDPOINTS = {
    "https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter"
  };
  private static final String HIGHWAYS =
      "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|track|road|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link";
  private static volatile MapRegion activeRegion;
  private static volatile MapRegion failedRegion;
  private static volatile String errorMessage = "";
  private final Context context;

  OfflineMap(Context context) {
    this.context = context.getApplicationContext();
  }

  private File file(MapRegion region) {
    return new File(context.getFilesDir(), region.id + "-osm-v1.json");
  }

  String status(MapRegion region) {
    if (activeRegion == region) return "downloading";
    if (file(region).isFile()) return "ready";
    return failedRegion == region ? "error" : "missing";
  }

  String error(MapRegion region) {
    return failedRegion == region ? errorMessage : "";
  }

  long revision(MapRegion region) {
    return file(region).lastModified();
  }

  WebResourceResponse response(String path) {
    if (!path.endsWith(".json")) return null;
    MapRegion region = MapRegion.find(path.substring(0, path.length() - 5));
    if (region == null) return null;
    try {
      return new WebResourceResponse(
          "application/json", "utf-8", new FileInputStream(file(region)));
    } catch (FileNotFoundException ignored) {
      return null;
    }
  }

  static String browserUrl(MapRegion region) {
    return ENDPOINTS[0] + "?data=" + Uri.encode(query(region.bounds(region.south, region.north)));
  }

  boolean download(MapRegion region) {
    return start(
        region,
        () -> {
          JSONArray segments = new JSONArray();
          for (String bounds : region.downloadAreas()) {
            JSONArray pack = fetch(bounds);
            for (int i = 0; i < pack.length(); i++) segments.put(pack.get(i));
          }
          return segments;
        },
        false);
  }

  boolean importFile(MapRegion region, Uri uri) {
    return start(
        region,
        () -> {
          try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Arquivo indisponível.");
            return MapFile.read(input, region);
          }
        },
        true);
  }

  private interface Reader {
    JSONArray read() throws Exception;
  }

  private boolean start(MapRegion region, Reader reader, boolean imported) {
    synchronized (OfflineMap.class) {
      if (activeRegion != null) return false;
      activeRegion = region;
      failedRegion = null;
    }
    WORKER.execute(
        () -> {
          try {
            JSONArray features = MapFile.forRegion(reader.read(), region);
            save(region, new JSONObject().put("elements", features));
          } catch (Exception error) {
            Log.w("CeratoMap", "Erro no mapa de " + region.id, error);
            errorMessage =
                imported
                    ? "Confira o formato e se o arquivo contém ruas da região escolhida."
                    : "Servidor indisponível ou recorte incompleto. Tente novamente ou importe um"
                          + " arquivo.";
            failedRegion = region;
          } finally {
            activeRegion = null;
          }
        });
    return true;
  }

  private void save(MapRegion region, JSONObject map) throws IOException {
    File destination = file(region);
    File partial = new File(context.getFilesDir(), destination.getName() + ".part");
    try {
      try (FileOutputStream output = new FileOutputStream(partial)) {
        output.write(map.toString().getBytes(StandardCharsets.UTF_8));
        output.getFD().sync();
      }
      if (!partial.renameTo(destination)) throw new IOException("Não foi possível salvar o mapa.");
    } finally {
      if (partial.exists()) partial.delete();
    }
  }

  private static String query(String bounds) {
    return "[out:json][timeout:25];(way[highway~\"^("
        + HIGHWAYS
        + ")$\"]("
        + bounds
        + ");way[waterway=river]("
        + bounds
        + "););out geom("
        + bounds
        + ");";
  }

  private static JSONArray fetch(String bounds) throws Exception {
    Exception last = null;
    for (int i = 0; i < ENDPOINTS.length; i++) {
      try {
        return request(ENDPOINTS[i], query(bounds), i == 0);
      } catch (Exception error) {
        Log.w("CeratoMap", "Servidor Overpass " + ENDPOINTS[i], error);
        last = error;
      }
    }
    throw new IOException("Nenhum servidor entregou o mapa.", last);
  }

  private static JSONArray request(String endpoint, String query, boolean post) throws Exception {
    String form = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name());
    URL url = new URL(post ? endpoint : endpoint + "?" + form);
    HttpURLConnection connection = (HttpURLConnection) url.openConnection();
    try {
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(9000);
      connection.setReadTimeout(35000);
      connection.setRequestProperty(
          "User-Agent", "LauncherCerato (github.com/dogzaoddev/LauncherCerato)");
      connection.setRequestProperty("Accept", "application/json");
      if (post) {
        byte[] body = form.getBytes(StandardCharsets.UTF_8);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty(
            "Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream output = connection.getOutputStream()) {
          output.write(body);
        }
      }
      int code = connection.getResponseCode();
      if (code != HttpURLConnection.HTTP_OK) throw new IOException("Overpass HTTP " + code);
      try (InputStream input = connection.getInputStream()) {
        JSONArray map = MapFile.read(input, null);
        if (map.length() == 0) throw new IOException("Recorte vazio.");
        return map;
      }
    } finally {
      connection.disconnect();
    }
  }
}
