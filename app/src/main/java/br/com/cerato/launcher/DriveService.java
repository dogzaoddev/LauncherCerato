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
  private boolean satelliteStatusRegistered;
  private static long searchStarted = -1;
  private static long firstFixSeconds = -1;
  private static Location latestReading;
  // Live GNSS reading, including position fixes with separately accurate Doppler speed.
  static Location latestMotionReading() { return latestReading; }
  // Last known position is a UI-only hint; never seed fix or trip anchor from it.
  private static Location lastKnownPosition;
  private static int satellitesVisible = -1, satellitesUsed = -1;
  private final GnssStatus.Callback satelliteStatus =
      new GnssStatus.Callback() {
        @Override
        public void onSatelliteStatusChanged(GnssStatus status) {
          satellitesVisible = status.getSatelliteCount();
          satellitesUsed = 0;
          for (int i = 0; i < satellitesVisible; i++) {
            if (status.usedInFix(i)) satellitesUsed++;
          }
        }
      };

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
    if (manager == null) {
      manager = getSystemService(LocationManager.class);
      try {
        if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
          beginSearch();
          lastKnownPosition = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
        }
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this);
      } catch (IllegalArgumentException | SecurityException e) {
        stopSelf();
        return START_NOT_STICKY;
      }
      try {
        satelliteStatusRegistered =
            manager.registerGnssStatusCallback(
                satelliteStatus, new Handler(Looper.getMainLooper()));
      } catch (SecurityException | UnsupportedOperationException ignored) {
        // Some head units supply positions without exposing satellite status.
      }
    }
    // Let Android restore an active tracking session after reclaiming the process.
    return START_STICKY;
  }

  public void onLocationChanged(Location point) {
    if (!recent(point)) return;
    if (searchStarted < 0) beginSearch();
    latestReading = new Location(point);
    if (!point.hasAccuracy() || point.getAccuracy() > 50) return;
    if (firstFixSeconds < 0)
      firstFixSeconds = (SystemClock.elapsedRealtime() - searchStarted) / 1000;
    fix = latestReading;
    lastKnownPosition = new Location(latestReading);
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

  private static void beginSearch() {
    searchStarted = SystemClock.elapsedRealtime();
    firstFixSeconds = -1;
  }

  static JSONObject diagnostics(Context context, boolean tracking) throws JSONException {
    LocationManager locations = context.getSystemService(LocationManager.class);
    boolean gpsEnabled =
        locations != null && locations.isProviderEnabled(LocationManager.GPS_PROVIDER);
    boolean reading = recent(latestReading);
    boolean connected = fresh();
    String status;
    if (!allowed(context)) status = "Localização precisa pendente";
    else if (!tracking) status = "Registro pelo GPS desligado";
    else if (!gpsEnabled) status = "GPS desativado no Android";
    else if (connected) status = "GPS ao vivo";
    else if (reading) status = "Melhorando a precisão";
    else status = "Buscando satélites";

    JSONObject result = new JSONObject().put("status", status);
    if (!tracking || !gpsEnabled || !allowed(context)) return result;
    if (reading && latestReading.hasAccuracy())
      result.put("accuracy", Math.round(latestReading.getAccuracy()));
    if (satellitesVisible >= 0)
      result.put("visible", satellitesVisible).put("used", satellitesUsed);
    if (firstFixSeconds >= 0) result.put("firstFixSeconds", firstFixSeconds);
    else if (searchStarted >= 0)
      result.put("elapsedSeconds", (SystemClock.elapsedRealtime() - searchStarted) / 1000);
    return result;
  }

  private static boolean recent(Location location) {
    return location != null
        && SystemClock.elapsedRealtime() - location.getElapsedRealtimeNanos() / 1000000 < 15000;
  }

  static boolean fresh() {
    return recent(fix);
  }

  static Location cachedPosition() {
    Location cached = lastKnownPosition;
    if (searchStarted < 0 || cached == null || !cached.hasAccuracy() || cached.getAccuracy() > 50) return null;
    long age = SystemClock.elapsedRealtime() - cached.getElapsedRealtimeNanos() / 1_000_000;
    return age >= 0 && age <= 120_000 ? new Location(cached) : null;
  }

  public void onProviderDisabled(String name) {
    fix = null;
    latestReading = null;
    anchor = null;
    searchStarted = firstFixSeconds = -1;
    satellitesVisible = satellitesUsed = -1;
  }

  public void onProviderEnabled(String name) {
    if (LocationManager.GPS_PROVIDER.equals(name)) beginSearch();
  }

  public void onStatusChanged(String p, int s, Bundle b) {}

  public IBinder onBind(Intent i) {
    return null;
  }

  public void onDestroy() {
    if (manager != null) {
      manager.removeUpdates(this);
      if (satelliteStatusRegistered) manager.unregisterGnssStatusCallback(satelliteStatus);
    }
    onProviderDisabled(LocationManager.GPS_PROVIDER);
    super.onDestroy();
  }
}
