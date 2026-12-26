package org.example.airdata.metrics;

import org.example.airdata.model.DayRecord;
import org.example.airdata.model.SleepSession;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class BodyAgeTest {

    private static BodyAge.Result last(int n, double rhr, long steps, int exerciseMinutes, int asleep, int age) {
        TreeMap<LocalDate, DayRecord> t = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            LocalDate d = LocalDate.of(2026, 11, 1).plusDays(i);
            DayRecord r = new DayRecord(d);
            r.restingHeartRate = rhr;
            r.steps = steps;
            for (int m = 0; m < 1440; m++) r.hrByMinute[m] = m >= 1000 && m < 1000 + exerciseMinutes ? 130 : 65;
            r.sleep.add(new SleepSession(d.minusDays(1).atTime(23, 0), d.atTime(7, 0), true, false, 480, asleep, 480 - asleep, 5, Map.of()));
            t.put(d, r);
        }
        var out = new MetricsEngine(new Profile(age, 0, "male", 8)).compute(t);
        return out.get(out.size() - 1).bodyAge();
    }

    @Test
    void needsAWeekOfFullDays() {
        assertNull(last(7, 60, 8000, 20, 440, 30).age());
        assertNotNull(last(8, 60, 8000, 20, 440, 30).age());
    }

    @Test
    void fitIsYoungerAndInactiveIsOlder() {
        assertTrue(last(20, 52, 12000, 45, 450, 40).shift() < -2);
        assertTrue(last(20, 80, 3000, 0, 330, 40).shift() > 4);
    }

    @Test
    void referencePersonIsTheirOwnAge() {
        assertEquals(0.0, last(20, 65, 7000, 21, 450, 40).shift(), 0.4);
    }

    @Test
    void partsAddUp() {
        BodyAge.Result r = last(20, 58, 9000, 10, 400, 40);
        assertEquals(4, r.parts().size());
        assertEquals(r.shift(), r.parts().stream().mapToDouble(BodyAge.Part::years).sum(), 0.11);
    }

    @Test
    void notShownForMinors() {
        assertNull(last(20, 60, 8000, 20, 440, 16).age());
    }
}
