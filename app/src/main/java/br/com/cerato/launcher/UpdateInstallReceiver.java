package br.com.cerato.launcher;

import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

public final class UpdateInstallReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent result) {
    int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
    if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      Intent confirmation = result.getParcelableExtra(Intent.EXTRA_INTENT);
      if (confirmation != null) {
        try {
          context.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
          return;
        } catch (ActivityNotFoundException | SecurityException error) {
          android.util.Log.w("CeratoUpdate", "Falha ao abrir a confirmação", error);
        }
      }
      show(context, "Abra o Cerato e tente instalar novamente.");
      return;
    }
    if (status == PackageInstaller.STATUS_SUCCESS
        || status == PackageInstaller.STATUS_FAILURE_ABORTED) {
      return;
    }
    String systemMessage = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
    android.util.Log.w("CeratoUpdate", "Status " + status + ": " + systemMessage);
    show(context, failureMessage(status, systemMessage));
  }

  static String failureMessage(int status, String detail) {
    if (detail != null && detail.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE")) {
      return "A assinatura do APK difere da instalação atual. Use um APK da mesma origem.";
    }
    if (detail != null && detail.contains("INSTALL_FAILED_VERSION_DOWNGRADE")) {
      return "O Android já tem uma versão mais recente do Cerato.";
    }
    switch (status) {
      case PackageInstaller.STATUS_FAILURE_CONFLICT:
        return "O Android encontrou um conflito com o Cerato instalado.";
      case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
        return "O Android informou que o APK não é compatível com esta central.";
      case PackageInstaller.STATUS_FAILURE_BLOCKED:
        return "A central bloqueou a instalação. Confira a autorização da fonte Cerato.";
      case PackageInstaller.STATUS_FAILURE_STORAGE:
        return "Espaço insuficiente para atualizar o Cerato.";
      case PackageInstaller.STATUS_FAILURE_INVALID:
        return "O Android recusou o arquivo APK como inválido.";
      default:
        return "O Android não concluiu a atualização (código " + status + ").";
    }
  }

  private static void show(Context context, String message) {
    Toast.makeText(context, message, Toast.LENGTH_LONG).show();
  }
}
