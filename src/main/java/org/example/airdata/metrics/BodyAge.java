package org.example.airdata.metrics;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Body age: your age, shifted by what the last 30 days say about four habits and signs that large studies
 * link to mortality. A hazard ratio becomes years through the Gompertz rule that adult mortality doubles
 * about every 8 years: years = 8 * log2(HR).
 * <ul>
 *   <li>Resting heart rate: RR 1.09 per 10 bpm (Zhang 2016, CMAJ)</li>
 *   <li>Steps: HR 1 / 0.60 / 0.55 / 0.47 at 3553 / 5801 / 7842 / 10901 a day (Paluch 2022, Lancet Public Health)</li>
 *   <li>Exercise: HR 1 / 0.80 / 0.69 / 0.63 / 0.61 by weekly MET-hours (Arem 2015, JAMA Intern Med)</li>
 *   <li>Sleep under 7 h: RR 1.06 per hour (Yin 2017, JAHA). Long sleep is not penalised: it often reflects illness.</li>
 * </ul>
 * The reference points and the overlap discount are our own choices. A motivating estimate, not a medical one.
 */
public final class BodyAge {

    static final int WINDOW_DAYS = 30, MIN_DAYS = 7, MIN_WORN_MINUTES = 600;
    static final double YEARS_PER_LOG_HR = 8 / Math.log(2);
    static final double REF_RHR = 65, REF_STEPS = 7000, REF_MET_HOURS = 7.5, SLEEP_FLOOR = 7;
    /** Steps and exercise largely measure the same movement, so each counts only in part. */
    static final double OVERLAP = 0.6;
    static final double MAX_SHIFT = 12;

    private static final double[] STEP_X = {3553, 5801, 7842, 10901}, STEP_HR = {1, 0.60, 0.55, 0.47};
    private static final double[] MET_X = {0, 3.75, 11.25, 18.75, 30}, MET_HR = {1, 0.80, 0.69, 0.63, 0.61};

    /** @param years shift caused by this part; negative = younger */
    public record Part(String key, double value, double years) {}

    /** @param age null until there are enough days; days = usable days so far */
    public record Result(Double age, int actualAge, Double shift, int days, int daysNeeded, List<Part> parts) {}

    private BodyAge() {}

    /** Uses the full days before {@code date}, so a day still in progress doesn't distort it. */
    static Result compute(LocalDate date, List<DayMetrics> history, int actualAge) {
        List<DayMetrics> worn = history.stream()
                .filter(d -> d.date().isBefore(date) && !d.date().isBefore(date.minusDays(WINDOW_DAYS)) && d.heartRateMinutes() >= MIN_WORN_MINUTES)
                .toList();
        List<Part> parts = new ArrayList<>();
        Double rhr = mean(worn, DayMetrics::restingHr);
        if (rhr != null) parts.add(part("restingHr", rhr, Math.log(1.09) / 10 * (rhr - REF_RHR)));
        Double steps = mean(worn, d -> d.steps() == null ? null : d.steps().doubleValue());
        if (steps != null) parts.add(part("steps", steps, OVERLAP * (logHr(STEP_X, STEP_HR, steps) - logHr(STEP_X, STEP_HR, REF_STEPS))));
        Double met = mean(worn, d -> metHours(d.zoneMinutes()));
        if (met != null) parts.add(part("exercise", met * 7, OVERLAP * (logHr(MET_X, MET_HR, met * 7) - logHr(MET_X, MET_HR, REF_MET_HOURS))));
        Double sleep = mean(worn, DayMetrics::sleepHours);
        if (sleep != null) parts.add(part("sleep", sleep, Math.log(1.06) * Math.max(0, SLEEP_FLOOR - sleep)));

        if (actualAge < 18 || rhr == null || parts.size() < 3) return new Result(null, actualAge, null, worn.size(), MIN_DAYS, List.of());
        double shift = MetricsEngine.clamp(parts.stream().mapToDouble(Part::years).sum(), -MAX_SHIFT, MAX_SHIFT);
        double age = Math.max(18, actualAge + shift);
        return new Result(round1(age), actualAge, round1(age - actualAge), worn.size(), MIN_DAYS, parts);
    }

    /** Zones 2-3 count as moderate (3 MET), 4-5 as vigorous (6 MET), as in 150 or 75 minutes = 7.5 MET-hours. */
    private static double metHours(int[] zones) {
        return ((zones[1] + zones[2]) * 3 + (zones[3] + zones[4]) * 6) / 60.0;
    }

    private static Part part(String key, double value, double logHr) {
        return new Part(key, round1(value), round1(YEARS_PER_LOG_HR * logHr));
    }

    /** ln(HR), interpolated between the published points and flat beyond them. */
    private static double logHr(double[] x, double[] hr, double v) {
        if (v <= x[0]) return Math.log(hr[0]);
        for (int i = 1; i < x.length; i++) {
            if (v <= x[i]) {
                double t = (v - x[i - 1]) / (x[i] - x[i - 1]);
                return Math.log(hr[i - 1]) * (1 - t) + Math.log(hr[i]) * t;
            }
        }
        return Math.log(hr[hr.length - 1]);
    }

    private static Double mean(List<DayMetrics> days, Function<DayMetrics, Double> f) {
        double sum = 0;
        int n = 0;
        for (DayMetrics d : days) {
            Double v = f.apply(d);
            if (v != null) { sum += v; n++; }
        }
        return n < MIN_DAYS ? null : sum / n;
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
