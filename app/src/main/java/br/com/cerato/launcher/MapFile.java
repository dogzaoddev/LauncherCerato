package br.com.cerato.launcher;

import android.util.Xml;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;

final class MapFile {
  private static final int LIMIT = 16 * 1024 * 1024;

  static JSONArray read(InputStream source, MapRegion region) throws Exception {
    BufferedInputStream input = new BufferedInputStream(source);
    input.mark(2);
    int first = input.read();
    boolean gzip = first == 0x1f && input.read() == 0x8b;
    input.reset();
    if (first == 0 && region != null) return PbfMap.read(input, region);
    InputStream content = gzip ? new GZIPInputStream(input) : input;
    ByteArrayOutputStream data = new ByteArrayOutputStream();
    byte[] buffer = new byte[16384];
    for (int count; (count = content.read(buffer)) != -1; ) {
      if (data.size() + count > LIMIT) throw new IOException("Arquivo de mapa muito grande.");
      data.write(buffer, 0, count);
    }
    String text = data.toString(StandardCharsets.UTF_8.name()).trim();
    if (text.startsWith("\ufeff")) text = text.substring(1).trim();
    if (text.startsWith("<")) return osm(text);
    JSONObject json = new JSONObject(text);
    if (json.has("remark")) throw new IOException("O servidor devolveu um recorte incompleto.");
    if ("FeatureCollection".equals(json.optString("type")))
      return geoJson(json.getJSONArray("features"));
    return json.getJSONArray("elements");
  }

  private static JSONArray osm(String text) throws Exception {
    XmlPullParser parser = Xml.newPullParser();
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
    parser.setInput(new StringReader(text));
    Map<String, JSONObject> nodes = new HashMap<>();
    List<OsmWay> ways = new ArrayList<>();
    OsmWay way = null;
    for (int event = parser.next(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
      if (event == XmlPullParser.START_TAG) {
        switch (parser.getName()) {
          case "node":
            nodes.put(
                parser.getAttributeValue(null, "id"),
                point(
                    Double.parseDouble(parser.getAttributeValue(null, "lat")),
                    Double.parseDouble(parser.getAttributeValue(null, "lon"))));
            break;
          case "way":
            way = new OsmWay();
            break;
          case "nd":
            if (way != null) way.nodes.add(parser.getAttributeValue(null, "ref"));
            break;
          case "tag":
            if (way != null)
              way.tags.put(
                  parser.getAttributeValue(null, "k"), parser.getAttributeValue(null, "v"));
            break;
        }
      } else if (event == XmlPullParser.END_TAG && "way".equals(parser.getName()) && way != null) {
        if (isRoadOrRiver(way.tags)) ways.add(way);
        way = null;
      }
    }
    JSONArray result = new JSONArray();
    for (OsmWay item : ways) {
      JSONArray geometry = new JSONArray();
      for (String id : item.nodes) {
        JSONObject value = nodes.get(id);
        geometry.put(value == null ? JSONObject.NULL : value);
      }
      result.put(feature(item.tags, geometry));
    }
    return result;
  }

  private static JSONArray geoJson(JSONArray features) throws JSONException {
    JSONArray result = new JSONArray();
    for (int i = 0; i < features.length(); i++) {
      JSONObject record = features.optJSONObject(i);
      if (record == null) continue;
      JSONObject tags = record.optJSONObject("properties");
      JSONObject geometry = record.optJSONObject("geometry");
      if (!isRoadOrRiver(tags) || geometry == null) continue;
      JSONArray coordinates = geometry.optJSONArray("coordinates");
      if (coordinates == null) continue;
      if ("LineString".equals(geometry.optString("type"))) {
        result.put(feature(tags, line(coordinates)));
      } else if ("MultiLineString".equals(geometry.optString("type"))) {
        for (int j = 0; j < coordinates.length(); j++) {
          JSONArray path = coordinates.optJSONArray(j);
          if (path != null) result.put(feature(tags, line(path)));
        }
      }
    }
    return result;
  }

  private static JSONArray line(JSONArray coordinates) throws JSONException {
    JSONArray path = new JSONArray();
    for (int i = 0; i < coordinates.length(); i++) {
      JSONArray position = coordinates.optJSONArray(i);
      if (position != null && position.length() >= 2) {
        path.put(point(position.getDouble(1), position.getDouble(0)));
      }
    }
    return path;
  }

  static JSONArray forRegion(JSONArray input, MapRegion region) throws JSONException {
    JSONArray result = new JSONArray();
    boolean roads = false;
    for (int i = 0; i < input.length(); i++) {
      JSONObject record = input.optJSONObject(i);
      if (record == null) continue;
      JSONObject tags = record.optJSONObject("tags");
      JSONArray geometry = record.optJSONArray("geometry");
      if (!isRoadOrRiver(tags) || geometry == null || !containsRoadSegment(geometry, region))
        continue;
      JSONObject labels = new JSONObject();
      for (String key : new String[] {"highway", "waterway", "name", "ref"}) {
        if (tags.has(key)) labels.put(key, tags.optString(key));
      }
      result.put(feature(labels, geometry));
      roads = roads || tags.has("highway");
    }
    if (!roads) throw new JSONException("O arquivo não contém ruas da região selecionada.");
    return result;
  }

  private static boolean containsRoadSegment(JSONArray geometry, MapRegion region) {
    boolean previousPoint = false, previousInside = false;
    for (int i = 0; i < geometry.length(); i++) {
      JSONObject point = geometry.optJSONObject(i);
      boolean valid =
          point != null
              && Double.isFinite(point.optDouble("lat"))
              && Double.isFinite(point.optDouble("lon"));
      boolean inside = valid && region.includes(point.optDouble("lat"), point.optDouble("lon"));
      if (valid && previousPoint && (inside || previousInside)) return true;
      previousPoint = valid;
      previousInside = inside;
    }
    return false;
  }

  private static boolean isRoadOrRiver(JSONObject tags) {
    return tags != null && (tags.has("highway") || "river".equals(tags.optString("waterway")));
  }

  private static JSONObject point(double lat, double lon) throws JSONException {
    return new JSONObject().put("lat", lat).put("lon", lon);
  }

  private static JSONObject feature(JSONObject tags, JSONArray geometry) throws JSONException {
    return new JSONObject().put("tags", tags).put("geometry", geometry);
  }

  private static final class OsmWay {
    final List<String> nodes = new ArrayList<>();
    final JSONObject tags = new JSONObject();
  }
}
