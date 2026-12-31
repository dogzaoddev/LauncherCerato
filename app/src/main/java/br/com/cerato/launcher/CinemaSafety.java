package br.com.cerato.launcher;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Pure URL validation and GPS gate. No video retrieval or external navigation. */
final class CinemaSafety {
  private static final Pattern VIDEO = Pattern.compile("[A-Za-z0-9_-]{11}");
  private static final Pattern LIST = Pattern.compile("[A-Za-z0-9_-]{10,80}");
  static String parse(String input) {
    if (input == null || input.length() > 2000) return "";
    try {
      URI u = new URI(input.trim());
      String host = u.getHost();
      if (!"https".equalsIgnoreCase(u.getScheme()) || host == null || u.getUserInfo() != null
          || u.getPort() != -1 && u.getPort() != 443) return "";
      host = host.toLowerCase(java.util.Locale.ROOT);
      if (!java.util.Arrays.asList("www.youtube.com","m.youtube.com","youtube.com","youtu.be").contains(host)) return "";
      String path = u.getPath();
      String list = "", video = "";
      String query = u.getRawQuery();
      if (query != null) for (String item : query.split("&")) {
        String[] pair = item.split("=", 2);
        if (pair.length != 2) continue;
        String val = URLDecoder.decode(pair[1], StandardCharsets.UTF_8.name());
        if ("list".equals(pair[0])) list = val;
        if ("v".equals(pair[0])) video = val;
      }
      if (host.equals("youtu.be") && path.matches("/[A-Za-z0-9_-]{11}")) video = path.substring(1);
      else if ("/playlist".equals(path) || "/watch".equals(path)) { /* query IDs */ }
      else if (path.matches("/(shorts|live|embed)/[A-Za-z0-9_-]{11}")) video = path.substring(path.lastIndexOf('/')+1);
      else return "";
      if (LIST.matcher(list).matches()) return "list:" + list;
      return VIDEO.matcher(video).matches() ? "video:" + video : "";
    } catch (Exception error) { return ""; }
  }
  static String embed(String item) {
    if (item == null) return "";
    if (item.startsWith("list:") && LIST.matcher(item.substring(5)).matches())
      return "https://www.youtube.com/embed/videoseries?list=" + item.substring(5) + "&autoplay=0&controls=1&playsinline=1";
    if (item.startsWith("video:") && VIDEO.matcher(item.substring(6)).matches())
      return "https://www.youtube.com/embed/" + item.substring(6) + "?autoplay=0&controls=1&playsinline=1";
    return "";
  }
  // Reject significant displacement from the first reliable position in a parked window.
  static boolean withinStationaryDrift(float meters, float firstAccuracy, float currentAccuracy) {
    return Float.isFinite(meters) && meters >= 0 && Float.isFinite(firstAccuracy) && Float.isFinite(currentAccuracy)
        && meters <= Math.max(8f, Math.min(15f, Math.max(firstAccuracy, currentAccuracy)));
  }
  static boolean isLocalContentUri(String input) {
    if (input == null || input.length() > 4096) return false;
    try {
      URI uri = new URI(input);
      return "content".equals(uri.getScheme()) && uri.getRawAuthority() != null &&
          !uri.getRawAuthority().isEmpty() && uri.getUserInfo() == null &&
          uri.getRawPath() != null && !uri.getRawPath().isEmpty();
    } catch (Exception error) { return false; }
  }
  // Position accuracy describes the coordinates, not necessarily GNSS Doppler speed.
  // When the coordinates are noisy, accept ONLY an explicitly precise speed estimate.
  static boolean reliable(long ageMs, float accuracy, boolean hasSpeed, float speed,
                          boolean hasSpeedAccuracy, float speedAccuracy) {
    if (ageMs < 0 || ageMs > 2500 || !hasSpeed || !Float.isFinite(speed)
        || speed < 0 || speed > 0.45f) return false;
    if (hasSpeedAccuracy && (!Float.isFinite(speedAccuracy) || speedAccuracy < 0
        || speedAccuracy > 0.75f)) return false;
    if (Float.isFinite(accuracy) && accuracy > 0 && accuracy <= 15f) return true;
    return hasSpeedAccuracy && speedAccuracy > 0 && speed + speedAccuracy <= 0.45f;
  }
  static boolean motionFromPositions(float meters, float firstAccuracy, float currentAccuracy) {
    if (!Float.isFinite(meters) || meters < 0 || !Float.isFinite(firstAccuracy)
        || !Float.isFinite(currentAccuracy) || firstAccuracy <= 0 || currentAccuracy <= 0) return false;
    if (firstAccuracy <= 15f && currentAccuracy <= 15f)
      return !withinStationaryDrift(meters, firstAccuracy, currentAccuracy);
    return meters > Math.max(15f, firstAccuracy + currentAccuracy);
  }
}
