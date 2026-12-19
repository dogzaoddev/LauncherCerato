package br.com.cerato.launcher;

import org.json.JSONException;
import org.json.JSONObject;

enum MapRegion {
  VALE("paranhana", "Vale do Paranhana", -29.675, -50.885, -29.465, -50.715, -29.518, -50.778),
  TRES_COROAS("tres-coroas", "Três Coroas", -29.558, -50.831, -29.481, -50.731, -29.518, -50.778),
  IGREJINHA("igrejinha", "Igrejinha", -29.612, -50.853, -29.541, -50.730, -29.574, -50.793),
  TAQUARA("taquara", "Taquara", -29.675, -50.828, -29.610, -50.725, -29.650, -50.782);
  final String id, title;
  final double south, west, north, east, lat, lon;

  MapRegion(
      String id,
      String title,
      double south,
      double west,
      double north,
      double east,
      double lat,
      double lon) {
    this.id = id;
    this.title = title;
    this.south = south;
    this.west = west;
    this.north = north;
    this.east = east;
    this.lat = lat;
    this.lon = lon;
  }

  static MapRegion find(String id) {
    for (MapRegion region : values()) if (region.id.equals(id)) return region;
    return null;
  }

  boolean includes(double latitude, double longitude) {
    return latitude >= south && latitude <= north && longitude >= west && longitude <= east;
  }

  String[] downloadAreas() {
    if (this != VALE) return new String[] {bounds(south, north)};
    double middle = (south + north) / 2;
    return new String[] {bounds(south, middle), bounds(middle, north)};
  }

  String bounds(double bottom, double top) {
    return bottom + "," + west + "," + top + "," + east;
  }

  JSONObject metadata() throws JSONException {
    return new JSONObject()
        .put("id", id)
        .put("name", title)
        .put("south", south)
        .put("west", west)
        .put("north", north)
        .put("east", east)
        .put("lat", lat)
        .put("lon", lon);
  }
}
