package ua.abovsh.svitlo;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * What a schedule means, worked out from its half hours and the calendar alone. None of the app's own
 * arithmetic is used here: it is what the app is judged by.
 */
final class SimTruth {
    static final char UNKNOWN = '2';
    private static final long HALF = 1800;

    /** One stretch of the same state in real time; the last one may be cut by the end of what is known. */
    record Run(long from, long to, char state) {}

    final List<Run> runs = new ArrayList<>();

    /** `days`: the 48 half hours of a date, or null while it is unknown; the clock of a day may skip or repeat an hour. */
    SimTruth(Function<LocalDate, String> days, LocalDate first, LocalDate last) {
        long at = first.atStartOfDay(Logic.KYIV).toEpochSecond();
        long end = last.plusDays(1).atStartOfDay(Logic.KYIV).toEpochSecond();
        LocalDate day = null;
        String slots = null;
        for (; at < end; at += HALF) {
            ZonedDateTime local = java.time.Instant.ofEpochSecond(at).atZone(Logic.KYIV);
            if (!local.toLocalDate().equals(day)) {
                day = local.toLocalDate();
                slots = days.apply(day);
            }
            add(at, slots == null ? UNKNOWN : slots.charAt(local.getHour() * 2 + local.getMinute() / 30));
        }
    }

    private void add(long at, char state) {
        Run last = runs.isEmpty() ? null : runs.get(runs.size() - 1);
        if (last != null && last.state == state) runs.set(runs.size() - 1, new Run(last.from, at + HALF, state));
        else runs.add(new Run(at, at + HALF, state));
    }

    Run at(long time) {
        for (Run run : runs) if (run.from <= time && time < run.to) return run;
        return new Run(time, time, UNKNOWN);
    }

    char state(long time) { return at(time).state; }

    /** The moments the state changes, both sides known. */
    List<Long> changes() {
        List<Long> out = new ArrayList<>();
        for (int i = 1; i < runs.size(); i++) {
            if (runs.get(i - 1).state != UNKNOWN && runs.get(i).state != UNKNOWN) out.add(runs.get(i).from);
        }
        return out;
    }

    boolean changesAt(long time) { return changes().contains(time); }

    /** Whether power comes with this change; a possible outage after an outage can only bring it. */
    boolean brings(long change) {
        char next = state(change);
        return next == '1' || next == '3' && state(change - 1) == '0';
    }

    long minutes(char state) {
        long sum = 0;
        for (Run run : runs) if (run.state == state) sum += run.to - run.from;
        return sum / 60;
    }

    /** Till when what began with this change goes on: a possible end of an outage is still the outage. */
    long lasts(long change) {
        long to = at(change).to;
        while (state(change) == '0' && (state(to) == '0' || state(to) == '3')) to = at(to).to;
        return to;
    }

    /** "18:30", and the midnight that ends a day as "24:00". */
    static String clock(long time) {
        String text = time(time);
        return "00:00".equals(text) ? "24:00" : text;
    }

    static String time(long time) {
        return java.time.Instant.ofEpochSecond(time).atZone(Logic.KYIV).toLocalTime().truncatedTo(ChronoUnit.MINUTES).toString();
    }
}
