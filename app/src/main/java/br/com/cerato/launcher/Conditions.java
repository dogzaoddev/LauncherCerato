package br.com.cerato.launcher;

import android.content.*;
import android.location.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

final class Conditions {
  private static final ExecutorService worker = Executors.newSingleThreadExecutor();
  private static long weatherAttempt, addressAttempt;
  private static Location previousStreet;

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("cerato", Context.MODE_PRIVATE);
  }

  static void update(Context c, Location loc) {
    SharedPreferences p = prefs(c);
    long now = System.currentTimeMillis();
    if (now - weatherAttempt > 120000 && now - p.getLong("weatherTime", 0) > 1800000) {
      weatherAttempt = now;
      worker.execute(() -> weather(p, loc));
    }
    if (now - addressAttempt > 60000
        && (previousStreet == null || previousStreet.distanceTo(loc) > 300)) {
      addressAttempt = now;
      previousStreet = new Location(loc);
      worker.execute(
          () -> {
            try {
              List<Address> found =
                  new Geocoder(c, Locale.forLanguageTag("pt-BR"))
                      .getFromLocation(loc.getLatitude(), loc.getLongitude(), 1);
              if (found != null && !found.isEmpty()) {
                Address a = found.get(0);
                String street = a.getThoroughfare(), town = a.getSubAdminArea();
                p.edit()
                    .putString(
                        "street",
                        String.join(
                            " · ",
                            java.util.stream.Stream.of(street, town)
                                .filter(Objects::nonNull)
                                .toArray(String[]::new)))
                    .putLong("streetTime", System.currentTimeMillis())
                    .apply();
              }
            } catch (IOException | RuntimeException ignored) {
            }
          });
    }
  }

  private static void weather(SharedPreferences p, Location loc) {
    HttpURLConnection connection = null;
    try {
      String endpoint =
          String.format(
              Locale.ROOT,
              "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1",
              loc.getLatitude(),
              loc.getLongitude());
      connection = (HttpURLConnection) new URL(endpoint).openConnection();
      connection.setConnectTimeout(8000);
      connection.setReadTimeout(8000);
      StringBuilder json = new StringBuilder();
      try (BufferedReader reader =
          new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"))) {
        String line;
        while ((line = reader.readLine()) != null) json.append(line);
      }
      JSONObject result = new JSONObject(json.toString()), day = result.getJSONObject("daily");
      JSONObject current = result.getJSONObject("current");
      SharedPreferences.Editor update =
          p.edit()
              .putInt("temp", (int) Math.round(current.getDouble("temperature_2m")))
              .putInt("high", (int) Math.round(day.getJSONArray("temperature_2m_max").getDouble(0)))
              .putInt("low", (int) Math.round(day.getJSONArray("temperature_2m_min").getDouble(0)))
              .putLong("weatherTime", System.currentTimeMillis());
      int code = current.optInt("weather_code", -1);
      if (code >= 0) update.putInt("weatherCode", code);
      else update.remove("weatherCode");
      if (current.has("is_day")) update.putBoolean("weatherDay", current.optInt("is_day", 1) == 1);
      else update.remove("weatherDay");
      update.apply();
    } catch (IOException | JSONException ignored) {
    } finally {
      if (connection != null) connection.disconnect();
    }
  }
}
