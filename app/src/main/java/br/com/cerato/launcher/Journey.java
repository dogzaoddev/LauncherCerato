package br.com.cerato.launcher;

import java.time.*;

final class Journey {
  interface DayPart {
    void add(String date, double meters);
  }

  static void split(long from, long to, double meters, ZoneId zone, DayPart out) {
    if (to <= from || meters <= 0) return;
    long cursor = from;
    while (cursor < to) {
      LocalDate day = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate();
      long midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
      long end = Math.min(midnight, to);
      out.add(day.toString(), meters * (end - cursor) / (to - from));
      cursor = end;
    }
  }

  static double remaining(double next, double current) {
    return next - current;
  }

  static int percent(double last, double next, double current) {
    return (int)
        Math.round(Math.max(0, Math.min(100, 100 * remaining(next, current) / (next - last))));
  }
}
