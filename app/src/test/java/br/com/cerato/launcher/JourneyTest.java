package br.com.cerato.launcher;

import static org.junit.Assert.*;

import java.time.*;
import java.util.*;
import org.junit.Test;

public class JourneyTest {
  @Test
  public void oilTracksDistanceUsedAndRemaining() {
    assertEquals(3600, Journey.remaining(85000, 81400), 0);
    assertEquals(0, Journey.percentUsed(80000, 85000, 79900));
    assertEquals(0, Journey.percentUsed(80000, 85000, 80000));
    assertEquals(20, Journey.percentUsed(80000, 85000, 81000));
    assertEquals(28, Journey.percentUsed(80000, 85000, 81400));
    assertEquals(99, Journey.percentUsed(80000, 85000, 84999.5));
    assertEquals(100, Journey.percentUsed(80000, 85000, 85000));
    assertEquals(100, Journey.percentUsed(80000, 85000, 85100));
  }

  @Test
  public void midnightSplitsDistanceInLocalZone() {
    ZoneId zone = ZoneId.of("America/Sao_Paulo");
    long midnight = LocalDate.of(2026, 12, 10).atStartOfDay(zone).toInstant().toEpochMilli();
    Map<String, Double> days = new TreeMap<>();
    Journey.split(midnight - 30000, midnight + 10000, 400, zone, days::put);
    assertEquals(2, days.size());
    assertEquals(300, days.get("2026-12-09"), 0.01);
    assertEquals(100, days.get("2026-12-10"), 0.01);
  }

  @Test
  public void boundaryEndsPreviousDay() {
    long end = Instant.parse("2026-12-10T00:00:00Z").toEpochMilli();
    Map<String, Double> days = new HashMap<>();
    Journey.split(end - 12000, end, 103, ZoneOffset.UTC, days::put);
    assertEquals(Collections.singletonMap("2026-12-09", 103d), days);
  }

  @Test
  public void invalidTimeCannotAccumulateMileage() {
    Journey.split(2800, 2000, 40, ZoneOffset.UTC, (day, meters) -> fail());
  }
}
