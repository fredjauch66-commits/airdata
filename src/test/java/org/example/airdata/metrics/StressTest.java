package org.example.airdata.metrics;

import org.example.airdata.model.DayRecord;
import org.example.airdata.model.SleepSession;
import org.example.airdata.model.Workout;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class StressTest {

    private static final LocalDate START = LocalDate.of(2026, 12, 1);

    private static DayRecord day(LocalDate d) {
        DayRecord r = new DayRecord(d);
        r.restingHeartRate = 55.0;
        r.sleep.add(new SleepSession(d.minusDays(1).atTime(23, 0), d.atTime(7, 0), true, false, 480, 450, 30, 5, Map.of()));
        for (int m = 0; m < 1440; m++) r.hrByMinute[m] = m < 420 ? 52 : 66 + m % 9;
        return r;
    }

    private static TreeMap<LocalDate, DayRecord> days(int n) {
        TreeMap<LocalDate, DayRecord> t = new TreeMap<>();
        for (int i = 0; i < n; i++) t.put(START.plusDays(i), day(START.plusDays(i)));
        return t;
    }

    private static Stress.Day last(TreeMap<LocalDate, DayRecord> t) {
        var out = new MetricsEngine(Profile.DEFAULT).compute(t);
        return out.get(out.size() - 1).stress();
    }

    @Test
    void needsThreeDaysOfHistory() {
        assertNull(last(days(3)).current());
        assertNotNull(last(days(4)).current());
    }

    @Test
    void ordinaryDayIsNeverHighAndSleepIsNotScored() {
        Stress.Day s = last(days(8));
        assertEquals(0, s.highMinutes());
        assertEquals('s', s.kinds().charAt(10));
        assertNull(s.slots()[10]);
        assertEquals(144, s.kinds().length());
    }

    @Test
    void raisedRestingPulseIsHigh() {
        var t = days(8);
        for (int m = 840; m < 900; m++) t.lastEntry().getValue().hrByMinute[m] = 88;
        assertTrue(last(t).slots()[86] >= Stress.HIGH_FROM);
    }

    @Test
    void workoutAndCooldownDoNotCount() {
        var t = days(8);
        DayRecord d = t.lastEntry().getValue();
        for (int m = 1020; m < 1110; m++) d.hrByMinute[m] = m < 1080 ? 150 : 95;
        d.workouts.add(new Workout(d.date.atTime(17, 0), d.date.atTime(18, 0), "BOXING", "Boxen", 150, null, null, null));
        Stress.Day s = last(t);
        for (int i = 102; i < 111; i++) assertEquals('a', s.kinds().charAt(i), "slot " + i);
        assertEquals(0, s.highMinutes());
    }

    @Test
    void missingReadingsStayEmpty() {
        var t = days(8);
        for (int m = 1000; m < 1440; m++) t.lastEntry().getValue().hrByMinute[m] = 0;
        Stress.Day s = last(t);
        assertEquals("16:40", s.currentAt());
        assertEquals('.', s.kinds().charAt(143));
    }
}
