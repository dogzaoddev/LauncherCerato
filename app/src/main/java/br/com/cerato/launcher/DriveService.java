package br.com.cerato.launcher;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import java.time.*;
import org.json.*;

public class DriveService extends Service implements LocationListener {
  static final int OIL_ALERT_ID = 12;
  static Location fix;
  private Location anchor;
  private long trip, lastMovement;
  private LocationManager manager;

  static boolean allowed(Context c) {
    return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        == PackageManager.PERMISSION_GRANTED;
  }

  static void createSilentChannel(Context context, String id, String label) {
    NotificationChannel channel =
        new NotificationChannel(id, label, NotificationManager.IMPORTANCE_LOW);
    channel.setSound(null, null);
    channel.enableVibration(false);
    context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
  }

  private static Notification notice(Context c, String channel, String label, String message) {
    createSilentChannel(c, channel, label);
    PendingIntent open =
        PendingIntent.getActivity(
            c,
            1,
            new Intent(c, MainActivity.class).putExtra("dashboard", true),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Builder(c, channel)
        .setSmallIcon(R.drawable.cerato)
        .setContentTitle(label)
        .setContentText(message)
        .setContentIntent(open)
        .setOnlyAlertOnce(true)
        .build();
  }

  public int onStartCommand(Intent intent, int flags, int id) {
    if (!allowed(this)) {
      stopSelf();
      return START_NOT_STICKY;
    }
    startForeground(
        10, notice(this, "trip_silent", "Viagem Cerato", "GPS ativo · registrando distância"));
    signalHandler.removeCallbacks(signalCheck);
    signalHandler.post(signalCheck);
    if (manager == null) {
      manager = getSystemService(LocationManager.class);
      try {
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
      } catch (IllegalArgumentException | SecurityException e) {
        stopSelf();
      }
    }
    return START_NOT_STICKY;
  }

  public void onLocationChanged(Location point) {
    if (!point.hasAccuracy()
        || point.getAccuracy() > 50
        || SystemClock.elapsedRealtime() - point.getElapsedRealtimeNanos() / 1000000 > 15000)
      return;
    fix = new Location(point);
    Conditions.update(this, point);
    if (anchor == null) {
      anchor = point;
      return;
    }
    long elapsed = (point.getElapsedRealtimeNanos() - anchor.getElapsedRealtimeNanos()) / 1000000;
    long wall = point.getTime() - anchor.getTime();
    if (elapsed <= 0) return;
    if (elapsed > 90000 || wall <= 0 || Math.abs(wall - elapsed) > 5000) {
      anchor = point;
      return;
    }
    double meters = anchor.distanceTo(point);
    if (meters > elapsed * 0.085) {
      anchor = point;
      return;
    }
    if (meters < Math.max(5, (anchor.getAccuracy() + point.getAccuracy()) * 0.5)) return;
    if (point.hasSpeed() && point.getSpeed() < 0.65) {
      anchor = point;
      return;
    }
    if (trip == 0 || point.getTime() - lastMovement > 300000) trip = point.getTime();
    Garage.of(this).record(anchor.getTime(), point.getTime(), meters, trip);
    lastMovement = point.getTime();
    anchor = point;
    checkOil(this);
  }

  static void checkOil(Context c) {
    try {
      Garage garage = Garage.of(c);
      JSONObject oil = garage.oil();
      if (!oil.has("id")) return;
      double left = oil.getDouble("remaining");
      int level = left <= 0 ? 2 : left <= oil.getDouble("warn") ? 1 : 0;
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (level <= oil.getInt("alerted") || !nm.areNotificationsEnabled()) return;
      String msg =
          level == 2 ? "Troca de óleo vencida" : "Faltam " + Math.round(left) + " km para a troca";
      nm.notify(OIL_ALERT_ID, notice(c, "oil_silent", "Troca de óleo", msg));
      garage
          .getWritableDatabase()
          .execSQL("UPDATE oil SET alerted=? WHERE id=?", new Object[] {level, oil.getLong("id")});
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private final Handler signalHandler = new Handler(Looper.getMainLooper());
  private boolean signalConnected;
  private final Runnable signalCheck =
      new Runnable() {
        @Override
        public void run() {
          boolean connected = fresh();
          if (connected != signalConnected) {
            signalConnected = connected;
            android.widget.Toast.makeText(
                    DriveService.this,
                    connected ? "GPS conectado" : "Sinal de GPS perdido",
                    android.widget.Toast.LENGTH_SHORT)
                .show();
          }
          signalHandler.postDelayed(this, 1000);
        }
      };

  static boolean fresh() {
    return fix != null
        && SystemClock.elapsedRealtime() - fix.getElapsedRealtimeNanos() / 1000000 < 15000;
  }

  public void onProviderDisabled(String name) {
    fix = null;
    anchor = null;
  }

  public void onProviderEnabled(String name) {}

  public void onStatusChanged(String p, int s, Bundle b) {}

  public IBinder onBind(Intent i) {
    return null;
  }

  public void onDestroy() {
    signalHandler.removeCallbacks(signalCheck);
    if (manager != null) {
      manager.removeUpdates(this);
    }
    fix = null;
    super.onDestroy();
  }
}
