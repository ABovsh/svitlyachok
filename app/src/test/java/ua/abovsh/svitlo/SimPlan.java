package ua.abovsh.svitlo;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * One life of a phone as a list of dated steps: what the oblenergo, the archives, the network, the phone and
 * the person did. The app is not in it, so the same life can be lived by any version.
 *
 * <pre>
 * # what this life shows
 * start 2026-11-20
 * 0 07:00 publish lviv GPV1.1 0 111100001111…
 * 0 07:05 place home lviv GPV1.1
 * 1 18:30:20 net off
 * end 3
 * </pre>
 */
final class SimPlan {
    record Step(int day, LocalTime time, String verb, List<String> args) {
        String arg(int i) { return args.get(i); }

        int number(int i) { return Integer.parseInt(args.get(i)); }

        String text() { return day + " " + time + " " + verb + (args.isEmpty() ? "" : " " + String.join(" ", args)); }
    }

    LocalDate start = LocalDate.of(2026, 11, 20);
    int days = 3;
    String about = "";
    final List<Step> steps = new ArrayList<>();

    /** The moment of a step; the hour an autumn clock repeats is the first of the two. */
    long at(Step step) { return at(step.day, step.time); }

    long at(int day, LocalTime time) {
        return start.plusDays(day).atTime(time).atZone(Logic.KYIV).withEarlierOffsetAtOverlap().toEpochSecond();
    }

    long end() { return at(days, LocalTime.MIDNIGHT); }

    void add(long at, String verb, Object... args) {
        List<String> words = new ArrayList<>();
        for (Object arg : args) words.add(String.valueOf(arg));
        var local = Logic.z(at).toLocalDateTime();
        steps.add(new Step((int) (local.toLocalDate().toEpochDay() - start.toEpochDay()), local.toLocalTime(), verb, words));
    }

    static SimPlan read(String text) {
        SimPlan plan = new SimPlan();
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("#")) plan.about = (plan.about + " " + line.substring(1).trim()).trim();
            else if (!line.isEmpty()) plan.readLine(line.split("\\s+"));
        }
        return plan;
    }

    private void readLine(String[] words) {
        if ("start".equals(words[0])) start = LocalDate.parse(words[1]);
        else if ("end".equals(words[0])) days = Integer.parseInt(words[1]);
        else steps.add(new Step(Integer.parseInt(words[0]), LocalTime.parse(words[1]), words[2], List.of(words).subList(3, words.length)));
    }

    String text() {
        StringBuilder out = new StringBuilder();
        if (!about.isEmpty()) out.append("# ").append(about).append('\n');
        out.append("start ").append(start).append('\n');
        for (Step step : steps) out.append(step.text()).append('\n');
        return out.append("end ").append(days).append('\n').toString();
    }
}
