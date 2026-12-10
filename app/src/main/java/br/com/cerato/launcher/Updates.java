package br.com.cerato.launcher;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.*;

final class Updates {
  private static final String REPOSITORY = "dogzaoddev/LauncherCerato";
  private static final String LATEST =
      "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
  private static final String ASSET = "LauncherCerato-";
  private static final long MAX_APK = 64L * 1024 * 1024;
  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
  private final MainActivity activity;
  private boolean busy;
  private File pendingInstall;

  Updates(MainActivity activity) {
    this.activity = activity;
  }

  void check() {
    if (busy) return;
    if (pendingInstall != null && activity.getPackageManager().canRequestPackageInstalls()) {
      install(pendingInstall);
      return;
    }
    busy = true;
    activity.toast("Consultando atualizações…");
    WORKER.execute(
        () -> {
          try {
            long installed = installed().getLongVersionCode();
            Release release = latest(installed);
            finish(
                () -> {
                  if (release == null) {
                    activity.toast("Nenhuma atualização disponível.");
                  } else {
                    new AlertDialog.Builder(activity)
                        .setTitle("Nova versão do Cerato")
                        .setMessage(release.tag + " está disponível no GitHub.")
                        .setPositiveButton(
                            "Baixar e instalar", (dialog, which) -> download(release))
                        .setNegativeButton("Agora não", null)
                        .show();
                  }
                });
          } catch (Exception error) {
            finish(
                () ->
                    activity.toast(
                        "Falha ao consultar o GitHub. Confira a conexão e tente novamente."));
          }
        });
  }

  private static Release latest(long installed) throws IOException, JSONException {
    HttpURLConnection connection = connect(new URL(LATEST));
    try {
      if (connection.getResponseCode() == 404) return null;
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      try (InputStream stream = connection.getInputStream()) {
        copy(stream, data, 1024 * 1024);
      }
      JSONObject json = new JSONObject(data.toString(StandardCharsets.UTF_8.name()));
      JSONArray assets = json.getJSONArray("assets");
      for (int i = 0; i < assets.length(); i++) {
        JSONObject asset = assets.getJSONObject(i);
        String name = asset.getString("name");
        if (!name.matches("LauncherCerato-[1-9][0-9]{0,8}\\.apk")) continue;
        long code = Long.parseLong(name.substring(ASSET.length(), name.length() - 4));
        if (code <= installed) continue;
        String url = asset.getString("browser_download_url");
        if (!url.startsWith("https://github.com/" + REPOSITORY + "/releases/download/")
            || !url.endsWith("/" + name)) continue;
        long size = asset.getLong("size");
        if (size <= 0 || size > MAX_APK) continue;
        return new Release(json.getString("tag_name"), code, new URL(url), size);
      }
      return null;
    } finally {
      connection.disconnect();
    }
  }

  private void download(Release release) {
    if (busy) return;
    busy = true;
    activity.toast("Baixando atualização…");
    WORKER.execute(
        () -> {
          File partial = null;
          try {
            File directory = new File(activity.getCacheDir(), "updates");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Diretório");
            partial = File.createTempFile("cerato-", ".apk", directory);
            HttpURLConnection connection = connect(release.url);
            try (InputStream stream = connection.getInputStream();
                FileOutputStream output = new FileOutputStream(partial)) {
              if (copy(stream, output, release.size) != release.size)
                throw new IOException("Tamanho");
            } finally {
              connection.disconnect();
            }
            PackageInfo current = installed();
            PackageInfo next =
                activity
                    .getPackageManager()
                    .getPackageArchiveInfo(
                        partial.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (next == null
                || !current.packageName.equals(next.packageName)
                || next.getLongVersionCode() != release.code
                || next.getLongVersionCode() <= current.getLongVersionCode()
                || next.signingInfo == null
                || current.signingInfo == null
                || !Arrays.equals(
                    next.signingInfo.getApkContentsSigners(),
                    current.signingInfo.getApkContentsSigners())) {
              finish(() -> activity.toast("APK incompatível com esta instalação do Cerato."));
              return;
            }
            File apk = new File(directory, "LauncherCerato.apk");
            if (!partial.renameTo(apk)) throw new IOException("Salvar");
            finish(() -> install(apk));
          } catch (Exception error) {
            finish(() -> activity.toast("Não foi possível baixar o APK. Tente novamente."));
          } finally {
            if (partial != null) partial.delete();
          }
        });
  }

  private PackageInfo installed() throws PackageManager.NameNotFoundException {
    return activity
        .getPackageManager()
        .getPackageInfo(activity.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
  }

  private void install(File apk) {
    if (!activity.getPackageManager().canRequestPackageInstalls()) {
      pendingInstall = apk;
      new AlertDialog.Builder(activity)
          .setTitle("Permitir instalação do Cerato")
          .setMessage(
              "Autorize esta fonte. Ao voltar, toque em Verificar atualizações para instalar o APK"
                  + " baixado.")
          .setPositiveButton(
              "Abrir configurações",
              (dialog, which) -> {
                try {
                  activity.startActivity(
                      new Intent(
                          Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                          Uri.parse("package:" + activity.getPackageName())));
                } catch (android.content.ActivityNotFoundException | SecurityException error) {
                  activity.toast("Abra a autorização de instalação nas configurações do Android.");
                }
              })
          .setNegativeButton("Cancelar", null)
          .show();
      return;
    }
    pendingInstall = null;
    if (!apk.isFile()) {
      activity.toast("O APK saiu do cache. Verifique as atualizações novamente.");
      return;
    }
    Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", apk);
    try {
      activity.startActivity(
          new Intent(Intent.ACTION_VIEW)
              .setDataAndType(uri, "application/vnd.android.package-archive")
              .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    } catch (android.content.ActivityNotFoundException | SecurityException error) {
      activity.toast("O instalador do Android está indisponível.");
    }
  }

  private void finish(Runnable callback) {
    activity.runOnUiThread(
        () -> {
          busy = false;
          if (!activity.isFinishing() && !activity.isDestroyed() && activity.hasWindowFocus()) {
            callback.run();
          }
        });
  }

  private static HttpURLConnection connect(URL url) throws IOException {
    for (int redirects = 0; redirects < 6; redirects++) {
      String host = url.getHost();
      if (!"https".equals(url.getProtocol())
          || !(host.equals("api.github.com")
              || host.equals("github.com")
              || host.equals("release-assets.githubusercontent.com")
              || host.equals("objects.githubusercontent.com"))) throw new IOException("Origem");
      HttpURLConnection connection = (HttpURLConnection) url.openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(12000);
      connection.setReadTimeout(20000);
      connection.setRequestProperty("User-Agent", "LauncherCerato");
      int status = connection.getResponseCode();
      if (status < 300 || status >= 400) return connection;
      String next = connection.getHeaderField("Location");
      connection.disconnect();
      if (next == null) throw new IOException("Redirecionamento");
      url = new URL(url, next);
    }
    throw new IOException("Redirecionamentos");
  }

  private static long copy(InputStream source, OutputStream target, long max) throws IOException {
    byte[] buffer = new byte[32768];
    long total = 0;
    for (int count; (count = source.read(buffer)) != -1; ) {
      total += count;
      if (total > max) throw new IOException("Limite do arquivo");
      target.write(buffer, 0, count);
    }
    return total;
  }

  private static final class Release {
    final String tag;
    final long code, size;
    final URL url;

    Release(String tag, long code, URL url, long size) {
      this.tag = tag;
      this.code = code;
      this.url = url;
      this.size = size;
    }
  }
}
