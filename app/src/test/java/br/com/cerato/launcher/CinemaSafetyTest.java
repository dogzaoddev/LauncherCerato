package br.com.cerato.launcher;
import org.junit.Test;
import static org.junit.Assert.*;
public class CinemaSafetyTest {
  @Test public void validLinksAndStrictHost() {
    assertEquals("video:AbCdEfGhI12", CinemaSafety.parse("https://youtu.be/AbCdEfGhI12"));
    assertEquals("list:PLexample_123456", CinemaSafety.parse("https://www.youtube.com/playlist?list=PLexample_123456"));
    assertEquals("", CinemaSafety.parse("https://evil.youtube.com/watch?v=AbCdEfGhI12"));
    assertEquals("", CinemaSafety.parse("https://youtube.com.evil.test/watch?v=AbCdEfGhI12"));
    assertEquals("", CinemaSafety.parse("https://youtube.com@evil.test/watch?v=AbCdEfGhI12"));
    assertEquals("", CinemaSafety.parse("https://youtube.com/watch?v=AbCdEfGhI12%26fake=1"));
    assertEquals("", CinemaSafety.parse("http://youtube.com/watch?v=AbCdEfGhI12"));
    assertEquals("", CinemaSafety.embed("video:AbCdEfGhI12&evil=true"));
    assertTrue(CinemaSafety.embed("list:PLexample_123456").contains("autoplay=0"));
  }
  @Test public void staleUncertainAndMovingFixesFailClosed() {
    assertTrue(CinemaSafety.reliable(1000,5,true,0,false,Float.NaN));
    assertTrue(CinemaSafety.reliable(1000,5,true,0.28f,false,Float.NaN));
    assertFalse(CinemaSafety.reliable(1000,5,true,0.5f,false,Float.NaN));
    assertTrue(CinemaSafety.withinStationaryDrift(4,5,5));
    assertFalse(CinemaSafety.withinStationaryDrift(20,15,15));
    assertFalse(CinemaSafety.reliable(3000,5,true,0,false,Float.NaN));
    assertFalse(CinemaSafety.reliable(1000,30,true,0,false,Float.NaN));
    assertFalse(CinemaSafety.reliable(1000,5,false,0,false,Float.NaN));
    assertFalse(CinemaSafety.reliable(1000,5,true,1,false,Float.NaN));
    assertFalse(CinemaSafety.reliable(1000,Float.NaN,true,0,false,Float.NaN));
  }
  @Test public void lowPositionAccuracyRequiresPreciseSpeedAndStillBlocksMotion() {
    assertTrue(CinemaSafety.reliable(1000,35,true,0.05f,true,0.2f));
    assertFalse(CinemaSafety.reliable(1000,35,true,0.05f,false,Float.NaN));
    assertFalse(CinemaSafety.reliable(1000,35,true,0.2f,true,0.4f));
    assertFalse(CinemaSafety.reliable(1000,35,true,2f,true,0.1f));
    assertFalse(CinemaSafety.reliable(3000,35,true,0f,true,0.2f));
    assertFalse(CinemaSafety.reliable(1000,5,true,0f,true,Float.NaN));
    assertFalse(CinemaSafety.motionFromPositions(12,35,35));
    assertTrue(CinemaSafety.motionFromPositions(90,35,35));
  }
  @Test public void localSelectionRejectsRemoteOrUnselectedPaths() {
    assertTrue(CinemaSafety.isLocalContentUri("content://com.android.externalstorage.documents/document/USB%3AMovies%2Fclip.mp4"));
    assertFalse(CinemaSafety.isLocalContentUri("https://example.invalid/video.mp4"));
    assertFalse(CinemaSafety.isLocalContentUri("file:///sdcard/Movies/clip.mp4"));
    assertFalse(CinemaSafety.isLocalContentUri("content:///clip.mp4"));
    assertFalse(CinemaSafety.isLocalContentUri(""));
  }
}
