package br.com.cerato.launcher;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.util.Log;
import android.webkit.WebResourceResponse;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

final class OfflineMap {
  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
  private static final String[] ENDPOINTS = {
    "https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter"
  };
  static final String GEOFABRIK_SUL =
      "https://download.geofabrik.de/south-america/brazil/sul-latest.osm.pbf";
  private static final String HIGHWAYS =
      "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|track|road|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link";
  private static volatile MapRegion activeRegion;
  private static volatile MapRegion failedRegion;
  private static volatile String errorMessage = "";
  private static volatile String progress = "";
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

  String progress(MapRegion region) {
    return activeRegion == region ? progress : "";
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
    return "https://www.openstreetmap.org/#map=12/" + region.lat + "/" + region.lon;
  }

  File[] downloadedFiles() {
    File folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    File[] files = folder.listFiles(file -> file.isFile() && isMapName(file.getName()));
    if (files == null) return new File[0];
    Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
    return files;
  }

  private static boolean isMapName(String name) {
    String file = name.toLowerCase(Locale.ROOT);
    return file.endsWith(".pbf")
        || file.endsWith(".osm")
        || file.endsWith(".osm.gz")
        || file.endsWith(".json")
        || file.endsWith(".geojson");
  }

  File availableSouth() {
    for (File file : downloadedFiles()) {
      String name = file.getName().toLowerCase(Locale.ROOT);
      if (name.startsWith("sul-") && name.endsWith(".osm.pbf") && file.canRead()) return file;
    }
    File cached = cachedSouth();
    return cached.isFile() ? cached : null;
  }

  private File cachedSouth() {
    return new File(context.getFilesDir(), "geofabrik-sul.osm.pbf");
  }

  boolean download(MapRegion region) {
    return start(
        region,
        "Consultando ruas da região…",
        "O servidor de recortes falhou. Use Importar arquivo ou Baixar e importar Sul.",
        () -> {
          JSONArray segments = new JSONArray();
          String[] areas = region.downloadAreas();
          for (int index = 0; index < areas.length; index++) {
            progress = "Baixando recorte " + (index + 1) + " de " + areas.length + "…";
            JSONArray pack = fetch(areas[index]);
            for (int i = 0; i < pack.length(); i++) segments.put(pack.get(i));
          }
          return segments;
        });
  }

  boolean downloadSouth(MapRegion region) {
    File local = availableSouth();
    if (local != null) return importFile(region, Uri.fromFile(local));
    File cached = cachedSouth();
    return start(
        region,
        "Conectando à Geofabrik…",
        "Falha ao baixar ou ler o arquivo Sul. Confira a conexão e o espaço livre.",
        () -> {
          File partial = new File(context.getFilesDir(), cached.getName() + ".part");
          try {
            fetchSouth(partial);
            progress = "Lendo as ruas do arquivo Sul…";
            JSONArray map;
            try (InputStream input = new FileInputStream(partial)) {
              map = MapFile.forRegion(MapFile.read(input, region), region);
            }
            if (!partial.renameTo(cached)) throw new IOException("Falha ao guardar o arquivo Sul.");
            return map;
          } finally {
            if (partial.exists()) partial.delete();
          }
        });
  }

  boolean importFile(MapRegion region, Uri uri) {
    return start(
        region,
        "Lendo o arquivo de mapa na central…",
        "Falha ao importar. Confira se o download terminou e se o arquivo contém a região"
            + " escolhida.",
        () -> {
          try (InputStream input =
              "file".equals(uri.getScheme())
                  ? new FileInputStream(uri.getPath())
                  : context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Arquivo indisponível.");
            return MapFile.read(input, region);
          }
        });
  }

  private static void fetchSouth(File partial) throws IOException {
    HttpURLConnection connection = (HttpURLConnection) new URL(GEOFABRIK_SUL).openConnection();
    try {
      connection.setConnectTimeout(12000);
      connection.setReadTimeout(35000);
      connection.setRequestProperty(
          "User-Agent", "LauncherCerato (github.com/dogzaoddev/LauncherCerato)");
      int code = connection.getResponseCode();
      if (code != HttpURLConnection.HTTP_OK) throw new HttpStatus(code);
      long total = connection.getContentLengthLong();
      if (total > partial.getParentFile().getUsableSpace())
        throw new IOException("Espaço insuficiente na central.");
      long downloaded = 0;
      try (InputStream input = connection.getInputStream();
          OutputStream output = new FileOutputStream(partial)) {
        byte[] buffer = new byte[65536];
        for (int count; (count = input.read(buffer)) != -1; ) {
          output.write(buffer, 0, count);
          downloaded += count;
          progress =
              "Baixando Sul · "
                  + downloaded / 1048576
                  + " MB"
                  + (total > 0 ? " de " + total / 1048576 + " MB" : "");
        }
      }
      if (total > 0 && downloaded != total) throw new IOException("Arquivo Sul incompleto.");
    } finally {
      connection.disconnect();
    }
  }

  private interface Reader {
    JSONArray read() throws Exception;
  }

  private boolean start(MapRegion region, String initial, String failure, Reader reader) {
    synchronized (OfflineMap.class) {
      if (activeRegion != null) return false;
      progress = initial;
      activeRegion = region;
      failedRegion = null;
    }
    WORKER.execute(
        () -> {
          try {
            JSONArray features = MapFile.forRegion(reader.read(), region);
            progress = "Salvando o mapa na central…";
            save(region, new JSONObject().put("elements", features));
          } catch (Exception error) {
            Log.w("CeratoMap", "Erro no mapa de " + region.id, error);
            Throwable detail = error.getCause() == null ? error : error.getCause();
            errorMessage =
                detail instanceof HttpStatus
                    ? "HTTP " + ((HttpStatus) detail).code + " · " + failure
                    : failure;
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
    String query = query(bounds);
    for (String endpoint : ENDPOINTS) {
      try {
        return request(endpoint, query, false);
      } catch (HttpStatus error) {
        last = error;
        if (error.code == 400 || error.code == 405 || error.code == 406 || error.code == 414) {
          try {
            return request(endpoint, query, true);
          } catch (Exception postError) {
            last = postError;
          }
        }
      } catch (Exception error) {
        last = error;
      }
      Log.w("CeratoMap", "Servidor Overpass " + endpoint, last);
    }
    throw new IOException("Nenhum servidor entregou o mapa.", last);
  }

  private static final class HttpStatus extends IOException {
    final int code;

    HttpStatus(int code) {
      super("HTTP " + code);
      this.code = code;
    }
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
      connection.setRequestProperty("Accept", "*/*");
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
      if (code != HttpURLConnection.HTTP_OK) throw new HttpStatus(code);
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
