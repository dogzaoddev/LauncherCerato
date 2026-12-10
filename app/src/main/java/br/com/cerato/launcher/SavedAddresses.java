package br.com.cerato.launcher;

import android.content.SharedPreferences;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class SavedAddresses {
  private static final String KEY = "other_addresses";
  private static final String OLD_SHOP = "favorite_shop";

  private final SharedPreferences prefs;

  SavedAddresses(SharedPreferences prefs) {
    this.prefs = prefs;
  }

  JSONArray list() throws JSONException {
    JSONArray entries = new JSONArray(prefs.getString(KEY, "[]"));
    String oldShop = prefs.getString(OLD_SHOP, "").trim();
    if (!oldShop.isEmpty()) entries.put(entry("legacy-shop", "Oficina", oldShop));
    return entries;
  }

  String address(String id) throws JSONException {
    JSONArray entries = list();
    int index = find(entries, id);
    return index < 0 ? "" : entries.getJSONObject(index).getString("address");
  }

  void save(JSONObject data) throws JSONException {
    String id = data.optString("id");
    String name = data.getString("name").trim();
    String address = data.getString("address").trim();
    if (name.isEmpty() || address.isEmpty() || name.length() > 60 || address.length() > 240) {
      throw new IllegalArgumentException(
          "Informe um nome de até 60 caracteres e um endereço de até 240.");
    }
    JSONArray entries = list();
    if (id.isEmpty()) {
      entries.put(entry(UUID.randomUUID().toString(), name, address));
    } else {
      int index = find(entries, id);
      if (index < 0) throw new IllegalArgumentException("Endereço não encontrado.");
      entries.put(index, entry(id, name, address));
    }
    persist(entries);
  }

  void remove(String id) throws JSONException {
    JSONArray entries = list();
    int index = find(entries, id);
    if (index < 0) return;
    entries.remove(index);
    persist(entries);
  }

  private void persist(JSONArray entries) {
    prefs.edit().putString(KEY, entries.toString()).remove(OLD_SHOP).apply();
  }

  private static int find(JSONArray entries, String id) throws JSONException {
    for (int i = 0; i < entries.length(); i++) {
      if (entries.getJSONObject(i).getString("id").equals(id)) return i;
    }
    return -1;
  }

  private static JSONObject entry(String id, String name, String address) throws JSONException {
    return new JSONObject().put("id", id).put("name", name).put("address", address);
  }
}
