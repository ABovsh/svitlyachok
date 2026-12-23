package ua.abovsh.svitlo;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What is known of the sources of a region: when each last answered, whether the schedule stopped being
 * renewed and why, and at what hours tomorrow's one usually comes.
 */
final class Sources {
    private Sources() {}

    /** The source looked at the site at `at`, answered the app at `heard`, and answers now or fails. */
    record Answer(long at, long heard, boolean answers) {
        static final Answer NONE = new Answer(0, 0, true);

        String text() {
            return at + "|" + heard + "|" + (answers ? 1 : 0);
        }

        static Answer of(String text) {
            return text.matches("\\d{1,12}\\|\\d{1,12}\\|[01]") ? read(text.split("\\|")) : NONE;
        }

        private static Answer read(String[] parts) {
            return new Answer(Long.parseLong(parts[0]), Long.parseLong(parts[1]), "1".equals(parts[2]));
        }
    }

    private static final String STALE = "stale";  // the kind of a fact about what fails, see Logic.helpFacts

    /** The schedule is not renewed since `since`: the phone gets no data, or the sources give none. */
    record Stale(boolean phone, long since) {}

    /** A failure of the sources this old says nothing of why the checks fail now. */
    private static final long FAULT_S = 3600L;
    /** The twin is asked at every check while the first archive stands: an older answer means it fails. */
    private static final long TWIN_HEARD_S = 2 * 3600L;

    /** `fault`: when no source answered over a working network; `twin`: the second archive of DTEK. */
    static Stale stale(Logic.Data d, Logic.Region r, long checked, long fault, Answer twin, long now) {
        if (d == null || r == null || checked <= 0) return null;
        if (now - checked > Logic.STALE_S) return new Stale(fault <= checked || now - fault > FAULT_S, checked);
        if (d.sourceTime <= 0 || now - d.sourceTime < Logic.STALE_S) return null;
        return !d.sourceOk || silenceIsAFault(r, twin, now) ? new Stale(false, d.sourceTime) : null;
    }

    /** An archive written only with a change may rest for a day; one renewed all the time may not. */
    private static boolean silenceIsAFault(Logic.Region r, Answer twin, long now) {
        if (r.twins()) return twin.answers() && twin.heard() > 0 && now - twin.heard() < TWIN_HEARD_S;
        return r.steady();
    }

    /** "не оновлюється з 10:00 ›": beside «ГРАФІК» in place of the times of the last check. */
    static String line(Stale s, long now) {
        return "не оновлюється з " + since(s.since, now) + " ›";
    }

    /** "10:00" today, "21.12" before. */
    private static String since(long t, long now) {
        return Logic.dayDiff(t, now) == 0 ? Logic.hm(t) : Logic.shortDate(Logic.today(t));
    }

    /** "о 09:48", "вчора о 20:10". */
    private static String when(long t, long now) {
        return (Logic.dayDiff(t, now) == 0 ? "" : Logic.dayWord(t, now) + " ") + "о " + Logic.hm(t);
    }

    private static String received(Logic.Data d, Stale s, long now) {
        return when(d.updated > 0 ? d.updated : s.since, now);
    }

    /** The line of the help on a power cut. */
    static String[] helpFact(Stale s, Logic.Data d, long now) {
        return new String[] {STALE, "Графік не оновлюється з " + since(s.since, now), "останній отримано " + received(d, s, now)};
    }

    /** The facts of the panel behind the line: {kind, title, detail}, as in Logic.helpFacts. `tried`: the last check. */
    static List<String[]> facts(Stale s, Logic.Region r, Logic.Data d, List<Answer> answers, long tried, long now) {
        List<String[]> out = new ArrayList<>();
        String last = "Останній графік отримано " + received(d, s, now);
        if (s.phone) {
            out.add(new String[] {STALE, "Телефон не отримує даних з " + since(s.since, now), "перевірте інтернет"});
            out.add(new String[] {"none", last, ""});
            return out;
        }
        for (int i = 0; i < r.urls.length; i++) {
            String[] fact = fact(s, r, d, i, answers.get(i), now);
            if (fact.length > 0) out.add(fact);
        }
        out.add(new String[] {"none", last, "застосунок перевіряв джерела " + when(Math.max(tried, s.since), now)});
        return out;
    }

    /** One source that fails; empty for a reserve that was never asked. */
    private static String[] fact(Stale s, Logic.Region r, Logic.Data d, int i, Answer a, long now) {
        if (i > 0 && a.heard() <= 0 && a.answers()) return new String[0];
        String owner = r.twins() ? "ДТЕК" : "обленерго";
        String name = i == 0 ? "Архів графіків " + owner : "Резервний архів";
        if (r.urls[i].equals(RegionalFeed.API)) name = "Сайт обленерго";
        long at = i == 0 ? s.since : a.at();
        String what = " не оновлюється";
        if (!a.answers()) {
            what = " не відповідає";
            at = a.heard();
        } else if (i == 0 && !d.sourceOk) {
            name = "Сайт " + owner;
            what = " не віддає графік";
        }
        return new String[] {STALE, name + what, address(r.urls[i]) + (at > 0 ? " · з " + since(at, now) : "")};
    }

    /** "outage-data-ua на GitHub": the archive a person can look at. */
    static String address(String url) {
        String[] parts = url.split("/");
        return "raw.githubusercontent.com".equals(parts[2]) ? parts[4] + " на GitHub" : parts[2];
    }

    static String why(Stale s) {
        return "Показано останній отриманий графік, відтоді він міг змінитися. "
                + (s.phone ? "Щойно з'явиться інтернет, графік оновиться сам." : "Щойно джерело запрацює, графік оновиться сам.");
    }

    // ---- when tomorrow usually comes ---------------------------------------------------

    private static final int KEPT_DAYS = 14;
    private static final int ENOUGH_DAYS = 5;
    private static final int TRIMMED_FROM = 7;  // from this many days on, the earliest and the latest are left out
    private static final int WIDEST_H = 4;

    /**
     * `known` with today's time added when this file is the first to bring tomorrow: "2026-12-22=1265", the
     * minute of the day, a line per day. The oblenergo's own time counts, else the time the app saw it.
     */
    static String withPublication(String known, Logic.Data before, Logic.Data after, long checkedBefore, long now) {
        LocalDate today = Logic.today(now);
        LocalDate tomorrow = today.plusDays(1);
        if (before == null || after == null || Logic.tells(before, tomorrow) || !Logic.tells(after, tomorrow)) return known;
        boolean dated = after.updated > 0 && Logic.today(after.updated).equals(today);
        if (!dated && now - checkedBefore > 2 * Logic.POLL_S) return known;  // it may have come hours ago
        java.time.ZonedDateTime at = Logic.z(dated ? Math.min(now, after.updated) : now);
        Map<LocalDate, Integer> days = publications(known);
        days.putIfAbsent(today, at.getHour() * 60 + at.getMinute());  // taken back and published again: the first time
        List<String> out = new ArrayList<>();
        for (Map.Entry<LocalDate, Integer> e : days.entrySet()) {
            if (e.getKey().isAfter(today.minusDays(KEPT_DAYS))) out.add(e.getKey() + "=" + e.getValue());
        }
        return String.join("\n", out);
    }

    private static Map<LocalDate, Integer> publications(String known) {
        Map<LocalDate, Integer> out = new TreeMap<>();
        for (String line : known.split("\n")) {
            if (line.matches("\\d{4}-\\d{2}-\\d{2}=\\d{1,4}")) out.put(LocalDate.parse(line.substring(0, 10)), Integer.parseInt(line.substring(11)));
        }
        return out;
    }

    /** "20–22": the hours tomorrow's schedule usually comes at; empty when too few days say so, they differ too much, or the hours are over. */
    static String usualHours(String known, long now) {
        LocalDate oldest = Logic.today(now).minusDays(KEPT_DAYS);
        List<Integer> minutes = new ArrayList<>();
        for (Map.Entry<LocalDate, Integer> e : publications(known).entrySet()) {
            if (e.getKey().isAfter(oldest)) minutes.add(e.getValue());
        }
        if (minutes.size() < ENOUGH_DAYS) return "";
        Collections.sort(minutes);
        if (minutes.size() >= TRIMMED_FROM) minutes = minutes.subList(1, minutes.size() - 1);
        int from = minutes.get(0) / 60;
        int to = Math.max(from + 1, (minutes.get(minutes.size() - 1) + 59) / 60);
        boolean over = Logic.z(now).getHour() >= to;
        return over || to - from > WIDEST_H ? "" : from + "–" + to;
    }

    /** What stands beside a tomorrow without a schedule. */
    static String tomorrow(String known, long now) {
        String hours = usualHours(known, now);
        return hours.isEmpty() ? "графік ще не опубліковано" : "графік зазвичай о " + hours + " год";
    }
}
