package br.com.cerato.launcher;

import android.content.*;
import android.graphics.*;
import android.media.*;
import android.media.session.*;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.util.Base64;
import java.io.*;
import org.json.*;

public class MediaAccess extends NotificationListenerService {
  static final String SPOTIFY = "com.spotify.music";

  static MediaController controller(Context c) {
    try {
      for (MediaController player :
          c.getSystemService(MediaSessionManager.class)
              .getActiveSessions(new ComponentName(c, MediaAccess.class)))
        if (SPOTIFY.equals(player.getPackageName())) return player;
    } catch (SecurityException ignored) {
    }
    return null;
  }

  private static final java.util.concurrent.ExecutorService artworkWorker =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  private static String artworkKey;
  private static volatile String cover = "";

  private static String encode(Bitmap art) {
    if (art == null || art.isRecycled()) return "";
    int size = Math.min(360, Math.max(art.getWidth(), art.getHeight()));
    double scale = (double) size / Math.max(art.getWidth(), art.getHeight());
    Bitmap thumb =
        Bitmap.createScaledBitmap(
            art,
            Math.max(1, (int) (art.getWidth() * scale)),
            Math.max(1, (int) (art.getHeight() * scale)),
            true);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    thumb.compress(Bitmap.CompressFormat.JPEG, 82, bytes);
    return "data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
  }

  private static synchronized void artwork(Context context, MediaMetadata meta) {
    android.media.MediaDescription description = meta.getDescription();
    Bitmap bitmap = description.getIconBitmap();
    android.net.Uri uri = description.getIconUri();
    String key =
        description.getMediaId()
            + "|"
            + description.getTitle()
            + "|"
            + description.getSubtitle()
            + "|"
            + uri
            + "|"
            + (bitmap != null);
    if (key.equals(artworkKey)) return;
    artworkKey = key;
    cover = "";
    if (bitmap == null && (uri == null || !"content".equals(uri.getScheme()))) return;
    android.content.ContentResolver resolver = context.getContentResolver();
    artworkWorker.execute(
        () -> {
          try {
            Bitmap img = bitmap;
            if (img == null && android.os.Build.VERSION.SDK_INT >= 29) {
              img = resolver.loadThumbnail(uri, new android.util.Size(360, 360), null);
            }
            String result = encode(img);
            synchronized (MediaAccess.class) {
              if (key.equals(artworkKey)) cover = result;
            }
          } catch (IOException | RuntimeException ignored) {
          }
        });
  }

  static JSONObject snapshot(Context c) throws JSONException {
    MediaController player = controller(c);
    JSONObject o = new JSONObject();
    if (player == null) return o;
    MediaMetadata meta = player.getMetadata();
    PlaybackState playback = player.getPlaybackState();
    if (meta == null) return o;
    o.put("title", meta.getString(MediaMetadata.METADATA_KEY_TITLE))
        .put("artist", meta.getString(MediaMetadata.METADATA_KEY_ARTIST))
        .put("album", meta.getString(MediaMetadata.METADATA_KEY_ALBUM))
        .put("duration", meta.getLong(MediaMetadata.METADATA_KEY_DURATION));
    artwork(c, meta);
    o.put("cover", cover);
    if (playback != null) {
      boolean playing = playback.getState() == PlaybackState.STATE_PLAYING;
      long delta =
          playing && playback.getLastPositionUpdateTime() > 0
              ? (long)
                  ((SystemClock.elapsedRealtime() - playback.getLastPositionUpdateTime())
                      * playback.getPlaybackSpeed())
              : 0;
      o.put("playing", playing).put("position", Math.max(0, playback.getPosition() + delta));
      JSONArray extras = new JSONArray();
      for (PlaybackState.CustomAction a : playback.getCustomActions())
        extras.put(new JSONObject().put("id", a.getAction()).put("name", a.getName().toString()));
      o.put("actions", extras);
    }
    return o;
  }

  static void command(Context c, String action) {
    MediaController p = controller(c);
    if (p == null) return;
    MediaController.TransportControls t = p.getTransportControls();
    switch (action) {
      case "prev":
        t.skipToPrevious();
        break;
      case "next":
        t.skipToNext();
        break;
      case "play":
        t.play();
        break;
      case "pause":
        t.pause();
        break;
      default:
        if (p.getPlaybackState() != null)
          for (PlaybackState.CustomAction a : p.getPlaybackState().getCustomActions())
            if (a.getAction().equals(action)) t.sendCustomAction(a, null);
    }
  }
}
