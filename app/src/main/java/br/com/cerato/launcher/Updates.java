package br.com.cerato.launcher;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.*;

final class Updates {
  private static final String REPOSITORY = "dogzaoddev/LauncherCerato";
  private static final String DOWNLOADS =
      "https://raw.githubusercontent.com/" + REPOSITORY + "/updates/";
  private static final long MAX_APK = 64L * 1024 * 1024;
  private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
  private final MainActivity activity;
  private boolean busy;

  Updates(MainActivity activity) {
    this.activity = activity;
  }

  void check() {
    if (busy) return;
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
    HttpURLConnection connection = connect(new URL(DOWNLOADS + "latest.json?t=" + System.currentTimeMillis()));
    try {
      if (connection.getResponseCode() != 200) throw new IOException("Manifesto de atualização indisponível");
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      try (InputStream stream = connection.getInputStream()) {
        copy(stream, data, 1024 * 1024);
      }
      JSONObject json = new JSONObject(data.toString(StandardCharsets.UTF_8.name()));
      long code = json.getLong("versionCode");
      if (code <= installed || code > Integer.MAX_VALUE) return null;
      long size = json.getLong("size");
      if (size <= 0 || size > MAX_APK) throw new IOException("Tamanho");
      String version = json.getString("versionName");
      if (!version.matches("[0-9]+[.][0-9]+[.][0-9]+")) throw new IOException("Versão");
      URL apk = new URL(DOWNLOADS + "LauncherCerato-" + code + ".apk");
      return new Release(version, code, apk, size);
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
            File apk = new File(directory, "LauncherCerato-" + release.code + ".apk");
            if (!apk.isFile() || apk.length() != release.size) {
              partial = File.createTempFile("cerato-", ".apk", directory);
              HttpURLConnection connection = connect(release.url);
              try (InputStream stream = connection.getInputStream();
                  FileOutputStream output = new FileOutputStream(partial)) {
                if (copy(stream, output, release.size) != release.size)
                  throw new IOException("Tamanho");
              } finally {
                connection.disconnect();
              }
              if (!partial.renameTo(apk)) throw new IOException("Salvar");
            }
            String problem = incompatibility(apk, release);
            if (problem != null) {
              apk.delete();
              finish(
                  () ->
                      new AlertDialog.Builder(activity)
                          .setTitle("Atualização não instalada")
                          .setMessage(problem)
                          .setPositiveButton("OK", null)
                          .show());
              return;
            }
            finish(() -> install(apk));
          } catch (Exception error) {
            android.util.Log.w("CeratoUpdate", "Falha ao preparar o APK", error);
            finish(() -> activity.toast("Não foi possível preparar o APK. Tente novamente."));
          } finally {
            if (partial != null) partial.delete();
          }
        });
  }

  private PackageInfo installed() throws PackageManager.NameNotFoundException {
    return activity.getPackageManager().getPackageInfo(activity.getPackageName(), signatureFlags());
  }

  private static int signatureFlags() {
    return PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES;
  }

  private static Signature[] signers(PackageInfo info) {
    return info.signingInfo != null ? info.signingInfo.getApkContentsSigners() : info.signatures;
  }

  private String incompatibility(File apk, Release release)
      throws PackageManager.NameNotFoundException {
    PackageManager manager = activity.getPackageManager();
    PackageInfo current = installed();
    PackageInfo next = manager.getPackageArchiveInfo(apk.getAbsolutePath(), signatureFlags());
    // Some firmware can read the manifest even when it omits signing metadata.
    // PackageInstaller validates the signature against the installed app when committing.
    if (next == null) next = manager.getPackageArchiveInfo(apk.getAbsolutePath(), 0);
    if (next == null) return "A central não conseguiu ler o APK baixado.";
    if (!current.packageName.equals(next.packageName) || next.getLongVersionCode() != release.code)
      return "O APK baixado não corresponde à versão publicada do Cerato.";
    if (next.getLongVersionCode() <= current.getLongVersionCode())
      return "O Cerato já está nesta versão ou em uma versão mais recente.";
    Signature[] nextSigners = signers(next);
    Signature[] installedSigners = signers(current);
    if (nextSigners != null
        && nextSigners.length > 0
        && installedSigners != null
        && installedSigners.length > 0
        && !Arrays.equals(nextSigners, installedSigners))
      return "A assinatura do APK difere da instalação atual. Atualizar sem perder os dados exige"
                 + " um APK assinado com a mesma chave da sua instalação.";
    return null;
  }

  private void install(File apk) {
    if (!activity.getPackageManager().canRequestPackageInstalls()) {
      new AlertDialog.Builder(activity)
          .setTitle("Permitir instalação do Cerato")
          .setMessage(
              "Autorize esta fonte. Ao voltar, toque em Verificar atualizações para usar o APK já"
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
    if (busy) return;
    busy = true;
    WORKER.execute(
        () -> {
          PackageInstaller installer = activity.getPackageManager().getPackageInstaller();
          int sessionId = -1;
          boolean committed = false;
          try {
            PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(activity.getPackageName());
            params.setSize(apk.length());
            if (Build.VERSION.SDK_INT >= 31) {
              params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
            }
            sessionId = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(sessionId)) {
              try (InputStream input = new FileInputStream(apk);
                  OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
                copy(input, output, apk.length());
                session.fsync(output);
              }
              Intent result = new Intent(activity, UpdateInstallReceiver.class);
              PendingIntent callback =
                  PendingIntent.getBroadcast(
                      activity,
                      sessionId,
                      result,
                      PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
              session.commit(callback.getIntentSender());
              committed = true;
            }
          } catch (IOException | RuntimeException error) {
            android.util.Log.w("CeratoUpdate", "Falha ao iniciar a sessão de instalação", error);
            finish(() -> activity.toast("Não foi possível iniciar o instalador do Android."));
          } finally {
            if (committed) finish(() -> {});
            else if (sessionId >= 0) {
              try {
                installer.abandonSession(sessionId);
              } catch (RuntimeException ignored) {
              }
            }
          }
        });
  }

  private void finish(Runnable callback) {
    activity.runOnUiThread(
        () -> {
          busy = false;
          if (!activity.isFinishing() && !activity.isDestroyed()) {
            callback.run();
          }
        });
  }

  private static HttpURLConnection connect(URL url) throws IOException {
    for (int redirects = 0; redirects < 6; redirects++) {
      String host = url.getHost();
      if (!"https".equals(url.getProtocol())
          || !(host.equals("raw.githubusercontent.com")
              || host.equals("github.com")
              || host.equals("release-assets.githubusercontent.com")
              || host.equals("objects.githubusercontent.com"))) throw new IOException("Origem");
      HttpURLConnection connection = (HttpURLConnection) url.openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(12000);
      connection.setReadTimeout(20000);
      connection.setRequestProperty("User-Agent", "LauncherCerato");
      connection.setUseCaches(false);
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
