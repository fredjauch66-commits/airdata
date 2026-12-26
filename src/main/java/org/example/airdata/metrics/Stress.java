package org.example.airdata.metrics;

import org.example.airdata.model.DayRecord;
import org.example.airdata.model.SleepSession;
import org.example.airdata.model.Workout;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;

/**
 * Stress estimate, 0-3, for every 10 minutes of the day.
 * <p>
 * Compares heart rate while awake and at rest with your own last 14 days, nudged by last night's HRV.
 * Sleep, workouts, the half hour after them and clear physical effort are left out. Google Health has no
 * daytime HRV, so this is an estimate from heart rate: coffee, heat, illness or a slow walk raise it too.
 */
public final class Stress {

    static final int SLOT_MINUTES = 10, SLOTS = 1440 / SLOT_MINUTES;
    static final int BASELINE_DAYS = 14, MIN_BASELINE_DAYS = 3, MIN_REST_MINUTES = 120;
    /** Above this share of heart-rate reserve a minute counts as physical effort. */
    static final double EFFORT_HRR = 0.40;
    static final int COOLDOWN_MINUTES = 30;
    /** Score of your typical resting minute, and score points per standard spread. */
    static final double CENTER = 1.1, PER_SPREAD = 0.75;
    static final double MEDIUM_FROM = 1.0, HIGH_FROM = 2.0;

    /**
     * @param slots one value per 10 minutes, null where there is no score
     * @param kinds one character per slot: v = scored, s = asleep, a = active, . = no reading
     */
    public record Day(Double current, String currentAt, Double average,
                      int calmMinutes, int mediumMinutes, int highMinutes, Double[] slots, String kinds) {}

    private final NavigableMap<LocalDate, DayRecord> days;
    private final int maxHr;
    /** Heart-rate histogram of each day's resting minutes, so the baseline stays cheap over long histories. */
    private final Map<LocalDate, int[]> restCache = new HashMap<>();

    Stress(NavigableMap<LocalDate, DayRecord> days, int maxHr) {
        this.days = days;
        this.maxHr = maxHr;
    }

    /** @param hrvZ last night's HRV against your baseline, in standard deviations; null if unknown */
    Day compute(DayRecord day, double restingHr, Double hrvZ) {
        byte[] state = states(day, restingHr);
        int[] base = new int[256];
        int baseDays = 0;
        for (DayRecord d : days.subMap(day.date.minusDays(BASELINE_DAYS), true, day.date, false).values()) {
            int[] h = restCache.computeIfAbsent(d.date, k -> histogram(d, states(d, d.restingHeartRate != null ? d.restingHeartRate : restingHr)));
            if (total(h) < MIN_REST_MINUTES) continue;
            for (int i = 0; i < 256; i++) base[i] += h[i];
            baseDays++;
        }
        boolean ready = baseDays >= MIN_BASELINE_DAYS;
        double typical = percentile(base, 0.5);
        double spread = Math.max(5, (percentile(base, 0.84) - percentile(base, 0.16)) / 2);
        double nudge = hrvZ == null ? 0 : MetricsEngine.clamp(-0.25 * hrvZ, -0.3, 0.4);

        Double[] slots = new Double[SLOTS];
        StringBuilder kinds = new StringBuilder(SLOTS);
        int calm = 0, medium = 0, high = 0, n = 0;
        double sum = 0;
        Double current = null;
        String at = null;
        for (int s = 0; s < SLOTS; s++) {
            int asleep = 0, active = 0, rest = 0, hr = 0;
            for (int m = s * SLOT_MINUTES; m < (s + 1) * SLOT_MINUTES; m++) {
                switch (state[m]) {
                    case 's' -> asleep++;
                    case 'a' -> active++;
                    case 'r' -> { rest++; hr += day.hrByMinute[m]; }
                    default -> { }
                }
            }
            char kind = asleep >= SLOT_MINUTES / 2 ? 's' : rest >= 4 && ready ? 'v' : active > 0 ? 'a' : '.';
            kinds.append(kind);
            if (kind != 'v') continue;
            double v = MetricsEngine.clamp(CENTER + PER_SPREAD * ((double) hr / rest - typical) / spread + nudge, 0, 3);
            slots[s] = Math.round(v * 10) / 10.0;
            if (slots[s] >= HIGH_FROM) high += SLOT_MINUTES;
            else if (slots[s] >= MEDIUM_FROM) medium += SLOT_MINUTES;
            else calm += SLOT_MINUTES;
            sum += v;
            n++;
            current = slots[s];
            int end = (s + 1) * SLOT_MINUTES % 1440;
            at = "%02d:%02d".formatted(end / 60, end % 60);
        }
        return new Day(current, at, n == 0 ? null : Math.round(sum / n * 10) / 10.0, calm, medium, high, slots, kinds.toString());
    }

    /** For each minute: s = asleep, a = workout, cooldown or effort, r = awake at rest, 0 = no reading. */
    private byte[] states(DayRecord day, double restingHr) {
        byte[] out = new byte[1440];
        double effort = restingHr + EFFORT_HRR * Math.max(1, maxHr - restingHr);
        for (int m = 0; m < 1440; m++) {
            int hr = day.hrByMinute[m];
            if (hr > 0) out[m] = (byte) (hr >= effort ? 'a' : 'r');
        }
        for (Workout w : day.workouts) mark(out, day.date, w.start(), w.end().plusMinutes(COOLDOWN_MINUTES), 'a');
        for (SleepSession s : day.sleep) mark(out, day.date, s.start(), s.end(), 's');
        // Tonight's sleep is stored with the day it ends on.
        DayRecord next = days.get(day.date.plusDays(1));
        if (next != null) for (SleepSession s : next.sleep) mark(out, day.date, s.start(), s.end(), 's');
        return out;
    }

    private static void mark(byte[] out, LocalDate date, LocalDateTime from, LocalDateTime to, char state) {
        LocalDateTime midnight = date.atStartOfDay();
        long a = Math.max(0, Duration.between(midnight, from).toMinutes());
        long b = Math.min(1440, Duration.between(midnight, to).toMinutes());
        for (long m = a; m < b; m++) out[(int) m] = (byte) state;
    }

    private static int[] histogram(DayRecord day, byte[] state) {
        int[] h = new int[256];
        for (int m = 0; m < 1440; m++) if (state[m] == 'r') h[Math.min(255, day.hrByMinute[m])]++;
        return h;
    }

    private static int total(int[] h) {
        int n = 0;
        for (int v : h) n += v;
        return n;
    }

    private static double percentile(int[] h, double p) {
        double target = p * total(h);
        int seen = 0;
        for (int i = 0; i < h.length; i++) {
            seen += h[i];
            if (seen > 0 && seen >= target) return i;
        }
        return 0;
    }
}
