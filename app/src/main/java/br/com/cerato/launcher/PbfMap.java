package br.com.cerato.launcher;

import crosby.binary.Fileformat;
import crosby.binary.Osmformat;
import java.io.*;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.InflaterInputStream;
import org.json.*;

final class PbfMap {
  private static final int MAX_HEADER = 64 * 1024;
  private static final int MAX_BLOCK = 32 * 1024 * 1024;

  private final MapRegion region;
  private final Map<Long, JSONObject> nodes = new HashMap<>();
  private final JSONArray ways = new JSONArray();

  private PbfMap(MapRegion region) {
    this.region = region;
  }

  static JSONArray read(InputStream source, MapRegion region) throws IOException, JSONException {
    PbfMap map = new PbfMap(region);
    DataInputStream input = new DataInputStream(source);
    boolean headerSeen = false;
    for (int high; (high = input.read()) != -1; ) {
      int headerLength =
          high << 24
              | input.readUnsignedByte() << 16
              | input.readUnsignedByte() << 8
              | input.readUnsignedByte();
      if (headerLength <= 0 || headerLength >= MAX_HEADER)
        throw new IOException("Cabeçalho PBF inválido.");
      byte[] bytes = new byte[headerLength];
      input.readFully(bytes);
      Fileformat.BlobHeader header = Fileformat.BlobHeader.parseFrom(bytes);
      if (header.getDatasize() <= 0 || header.getDatasize() >= MAX_BLOCK)
        throw new IOException("Bloco PBF inválido.");
      bytes = new byte[header.getDatasize()];
      input.readFully(bytes);
      if ("OSMHeader".equals(header.getType())) {
        Osmformat.HeaderBlock osm = Osmformat.HeaderBlock.parseFrom(payload(bytes));
        for (String feature : osm.getRequiredFeaturesList()) {
          if (!"OsmSchema-V0.6".equals(feature) && !"DenseNodes".equals(feature))
            throw new IOException("Recurso do PBF não suportado.");
        }
        headerSeen = true;
      } else if ("OSMData".equals(header.getType()) && headerSeen) {
        map.block(Osmformat.PrimitiveBlock.parseFrom(payload(bytes)));
      }
    }
    if (!headerSeen) throw new IOException("Arquivo OSM PBF inválido.");
    return map.ways;
  }

  private static byte[] payload(byte[] encoded) throws IOException {
    Fileformat.Blob blob = Fileformat.Blob.parseFrom(encoded);
    if (blob.hasRaw()) return blob.getRaw().toByteArray();
    int size = blob.getRawSize();
    if (!blob.hasZlibData() || size <= 0 || size >= MAX_BLOCK) {
      throw new IOException("Compressão PBF não suportada ou tamanho inválido.");
    }
    byte[] data = new byte[size];
    try (DataInputStream input =
        new DataInputStream(new InflaterInputStream(blob.getZlibData().newInput()))) {
      input.readFully(data);
      if (input.read() != -1) throw new IOException("Tamanho do bloco PBF não confere.");
    }
    return data;
  }

  private void block(Osmformat.PrimitiveBlock block) throws JSONException {
    for (Osmformat.PrimitiveGroup group : block.getPrimitivegroupList()) {
      for (Osmformat.Node node : group.getNodesList()) {
        node(block, node.getId(), node.getLat(), node.getLon());
      }
      if (group.hasDense()) {
        Osmformat.DenseNodes dense = group.getDense();
        long id = 0, lat = 0, lon = 0;
        for (int i = 0; i < dense.getIdCount(); i++) {
          id += dense.getId(i);
          lat += dense.getLat(i);
          lon += dense.getLon(i);
          node(block, id, lat, lon);
        }
      }
      for (Osmformat.Way way : group.getWaysList()) way(block.getStringtable(), way);
    }
  }

  private void node(Osmformat.PrimitiveBlock block, long id, long rawLat, long rawLon)
      throws JSONException {
    double lat = (block.getLatOffset() + (long) block.getGranularity() * rawLat) * 1e-9;
    double lon = (block.getLonOffset() + (long) block.getGranularity() * rawLon) * 1e-9;
    if (region.south - .005 <= lat
        && lat <= region.north + .005
        && region.west - .005 <= lon
        && lon <= region.east + .005) {
      nodes.put(id, new JSONObject().put("lat", lat).put("lon", lon));
    }
  }

  private void way(Osmformat.StringTable table, Osmformat.Way way) throws JSONException {
    long id = 0;
    boolean nearby = false;
    for (long delta : way.getRefsList()) {
      id += delta;
      if (nodes.containsKey(id)) {
        nearby = true;
        break;
      }
    }
    if (!nearby) return;

    JSONObject tags = new JSONObject();
    for (int i = 0; i < way.getKeysCount(); i++) {
      String key = table.getS(way.getKeys(i)).toStringUtf8();
      if ("highway".equals(key)
          || "waterway".equals(key)
          || "name".equals(key)
          || "ref".equals(key)) tags.put(key, table.getS(way.getVals(i)).toStringUtf8());
    }
    if (!tags.has("highway") && !"river".equals(tags.optString("waterway"))) return;
    JSONArray geometry = new JSONArray();
    id = 0;
    for (long delta : way.getRefsList()) {
      id += delta;
      JSONObject node = nodes.get(id);
      geometry.put(node == null ? JSONObject.NULL : node);
    }
    ways.put(new JSONObject().put("tags", tags).put("geometry", geometry));
  }
}
