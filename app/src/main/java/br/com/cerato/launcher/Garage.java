package br.com.cerato.launcher;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.time.*;
import org.json.*;

final class Garage extends SQLiteOpenHelper {
  private static Garage instance;

  static synchronized Garage of(Context c) {
    if (instance == null) instance = new Garage(c.getApplicationContext());
    return instance;
  }

  private Garage(Context c) {
    super(c, "cerato.db", null, 1);
  }

  public void onCreate(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE mileage(id INTEGER PRIMARY KEY, km REAL NOT NULL)");
    db.execSQL("INSERT INTO mileage VALUES(1,0)");
    db.execSQL(
        "CREATE TABLE trips(day TEXT, trip INTEGER, meters REAL NOT NULL, PRIMARY KEY(day,trip))");
    db.execSQL(
        "CREATE TABLE oil(id INTEGER PRIMARY KEY, day TEXT, last REAL, next REAL, warn REAL,"
            + " alerted INTEGER DEFAULT 0)");
  }

  public void onUpgrade(SQLiteDatabase db, int old, int version) {
    throw new IllegalStateException("Versão desconhecida");
  }

  double number(String sql, String... args) {
    try (Cursor c = getReadableDatabase().rawQuery(sql, args)) {
      return c.moveToFirst() ? c.getDouble(0) : 0;
    }
  }

  double km() {
    return number("SELECT km FROM mileage");
  }

  void record(long from, long to, double meters, long trip) {
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      Journey.split(
          from,
          to,
          meters,
          ZoneId.systemDefault(),
          (day, part) -> {
            db.execSQL("INSERT OR IGNORE INTO trips VALUES(?,?,0)", new Object[] {day, trip});
            db.execSQL(
                "UPDATE trips SET meters=meters+? WHERE day=? AND trip=?",
                new Object[] {part, day, trip});
          });
      db.execSQL("UPDATE mileage SET km=km+?", new Object[] {meters / 1000});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  void saveOil(double last, Double enteredKm, double next, double warn, boolean newChange) {
    if (!(last >= 0
        && next > last
        && warn >= 0
        && next <= 10000000
        && warn <= next - last
        && last == Math.rint(last)
        && next == Math.rint(next)
        && warn == Math.rint(warn)
        && (enteredKm == null || enteredKm == Math.rint(enteredKm))))
      throw new IllegalArgumentException("Confira as quilometragens inteiras e a antecedência.");
    SQLiteDatabase db = getWritableDatabase();
    db.beginTransaction();
    try {
      double current = enteredKm == null ? km() : enteredKm;
      if (!(current >= last && current <= 10000000))
        throw new IllegalArgumentException("Confira o km atual do painel.");
      if (enteredKm != null)
        db.execSQL("UPDATE mileage SET km=? WHERE id=1", new Object[] {current});
      if (newChange || number("SELECT COUNT(*) FROM oil") == 0)
        db.execSQL(
            "INSERT INTO oil(day,last,next,warn) VALUES(?,?,?,?)",
            new Object[] {LocalDate.now().toString(), last, next, warn});
      else
        db.execSQL(
            "UPDATE oil SET last=?,next=?,warn=?,alerted=0 WHERE id=(SELECT MAX(id) FROM oil)",
            new Object[] {last, next, warn});
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  JSONObject oil() throws JSONException {
    JSONObject o = new JSONObject();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT id,last,next,warn,alerted FROM oil ORDER BY id DESC LIMIT 1", null)) {
      if (c.moveToFirst()) {
        double last = c.getDouble(1), next = c.getDouble(2), current = km();
        o.put("id", c.getLong(0))
            .put("last", last)
            .put("next", next)
            .put("warn", c.getDouble(3))
            .put("alerted", c.getInt(4))
            .put("remaining", Journey.remaining(next, current))
            .put("percent", Journey.percentUsed(last, next, current));
      }
    }
    return o;
  }

  JSONObject history() throws JSONException {
    JSONArray days = new JSONArray(), changes = new JSONArray();
    try (Cursor c =
        getReadableDatabase()
            .rawQuery(
                "SELECT day,SUM(meters)/1000,COUNT(*) FROM trips GROUP BY day ORDER BY day DESC",
                null)) {
      while (c.moveToNext())
        days.put(new JSONArray().put(c.getString(0)).put(c.getDouble(1)).put(c.getInt(2)));
    }
    try (Cursor c =
        getReadableDatabase().rawQuery("SELECT day,last,next FROM oil ORDER BY id DESC", null)) {
      while (c.moveToNext())
        changes.put(new JSONArray().put(c.getString(0)).put(c.getDouble(1)).put(c.getDouble(2)));
    }
    return new JSONObject().put("days", days).put("changes", changes);
  }
}
