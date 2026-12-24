package ua.abovsh.svitlo;

import static org.robolectric.Shadows.shadowOf;

import android.app.Dialog;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.robolectric.Robolectric;
import org.robolectric.shadows.ShadowDialog;

/** What stands behind the main screen: the help, the hours of a day and the statistics tell the same schedule. */
final class SimScreens {
    private static final int SLOTS = 48;
    private static final String NOW = "Зараз, ";
    /** The statistics are a screen of their own: every such opening of the app looks into them. */
    private static final int STATISTICS = 3;
    private static final int ALERTS = 2;
    private static final long HOUR = 3600;

    private final SimLife life;
    private final SimRules rules;
    private int opened;

    SimScreens(SimLife life, SimRules rules) {
        this.life = life;
        this.rules = rules;
    }

    /** `days`: what is known of the chosen place; `past`: every day as it was last known while it went on. */
    void look(MainActivity screen, Map<LocalDate, String> days, SimTruth truth, Map<LocalDate, String> past) {
        View root = screen.findViewById(android.R.id.content);
        fits("main", root);
        read("main", root);
        if (kept != null && kept.isShowing() && screen == life.phone.held()) {
            kept(days, truth);
            return;
        }
        for (TextView link : ViewGeometry.visible(root, TextView.class, text -> text.getText().toString().endsWith("? ›"))) {
            panel(link, "help", panel -> help(panel, truth));
        }
        LocalDate today = Logic.today(SimPhone.now());
        for (DayHeader head : ViewGeometry.visible(root, DayHeader.class, View::hasOnClickListeners)) {
            LocalDate day = (LocalDate) head.getTag();
            panel(head, "hours", panel -> {
                hours(panel, days.get(day), day.equals(today) ? truth : null);
                if (day.equals(today)) beyond(panel, days.get(day), days.get(day.plusDays(1)));
                other(panel, day.equals(today) ? today.plusDays(1) : today, days, truth);
            });
        }
        if (opened % ALERTS == 0) {
            for (ActionButton alerts : ViewGeometry.visible(root, ActionButton.class, button -> button.getText().toString().startsWith("Сповіщення"))) panel(alerts, "alerts", this::alerts);
        }
        if (opened++ % STATISTICS == 0) statistics(past);
    }

    private Dialog kept;
    private String keptName = "";
    private LocalDate keptDay;

    /** The app was closed, and its panels with it. */
    void closed() { kept = null; }

    /** Leaves one panel open, as a person who reads it or has put the phone down. */
    void keep(MainActivity screen, String name) {
        View root = screen.findViewById(android.R.id.content);
        View link = switch (name) {
            case "help" -> first(ViewGeometry.visible(root, TextView.class, text -> text.getText().toString().endsWith("? ›")));
            case "hours" -> first(ViewGeometry.visible(root, DayHeader.class, View::hasOnClickListeners));
            case "alerts" -> first(ViewGeometry.visible(root, ActionButton.class, button -> button.getText().toString().startsWith("Сповіщення")));
            default -> null;
        };
        kept = link == null ? null : open(link, name);
        keptName = name;
        keptDay = link instanceof DayHeader ? (LocalDate) link.getTag() : null;
    }

    private static View first(List<? extends View> found) { return found.isEmpty() ? null : found.get(0); }

    /** The panel left open says what it would say if it were opened now. */
    private void kept(Map<LocalDate, String> days, SimTruth truth) {
        View panel = kept.findViewById(android.R.id.content);
        fits(keptName, panel);
        read(keptName, panel);
        if (keptName.equals("help")) help(panel, truth);
        else if (keptName.equals("hours")) keptHours(panel, days, truth);
        else alerts(panel);
    }

    private void keptHours(View panel, Map<LocalDate, String> days, SimTruth truth) {
        LocalDate today = Logic.today(SimPhone.now());
        if (days.get(keptDay) != null && !keptDay.isBefore(today)) hours(panel, days.get(keptDay), keptDay.equals(today) ? truth : null);
    }

    private Dialog open(View link, String name) {
        Dialog before = ShadowDialog.getLatestDialog();
        link.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        Dialog shown = ShadowDialog.getLatestDialog();
        if (shown != null && shown != before) return shown;
        life.broke("PANEL", name + " did not open");
        return null;
    }

    private void panel(View link, String name, Consumer<View> look) {
        Dialog shown = open(link, name);
        if (shown == null) return;
        View panel = shown.findViewById(android.R.id.content);
        fits(name, panel);
        read(name, panel);
        look.accept(panel);
        shown.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void read(String name, View root) {
        List<String> words = new ArrayList<>();
        for (View view : ViewGeometry.visible(root, View.class, v -> true)) {
            if (view.getContentDescription() != null) words.add(view.getContentDescription().toString());
            else if (view instanceof TextView text) words.add(text.getText().toString());
        }
        life.see(name, String.join(" | ", words));
    }

    /** Nothing is cut off or lies over something else. */
    private void fits(String name, View root) {
        if (!life.measured) return;
        var screen = life.phone.context.getResources().getDisplayMetrics();
        ViewGeometry.layout(root, screen.widthPixels, screen.heightPixels, View.MeasureSpec.EXACTLY);
        List<String> failures = new ArrayList<>();
        ViewGeometry.inspect(root, failures);
        if (!failures.isEmpty()) life.broke("FITS", name + ": " + failures);
    }

    // ---- the help ----------------------------------------------------------------------------

    private void help(View panel, SimTruth truth) {
        String fact = "";
        StringBuilder all = new StringBuilder();
        for (TextView text : ViewGeometry.visible(panel, TextView.class, view -> true)) {
            String words = text.getText().toString();
            all.append(words).append('\n');
            if (fact.isEmpty() && words.startsWith("За графіком ")) fact = "за графіком " + words.substring(12, 13).toUpperCase(Locale.ROOT) + words.substring(13);
        }
        rules.agrees("HELP", fact, truth);
        rules.dated("HELP", all.toString(), truth);
        String title = switch (truth.state(SimPhone.now())) {
            case '1' -> "Світла немає, хоча за графіком є";
            case '0' -> "Світло є, хоча за графіком немає";
            default -> "Немає світла";
        };
        if (all.indexOf(title + "\n") < 0) life.broke("HELP", "no «" + title + "» in " + all);
        rest(all.toString(), truth);
    }

    /** The other lines of the help: what the oblenergo says, and whether the schedule is being renewed. */
    private void rest(String words, SimTruth truth) {
        String region = Prefs.place(life.phone.context, Prefs.current(life.phone.context)).region;
        boolean dark = truth.state(SimPhone.now()) == '0';
        if (words.contains("будь-коли") != dark) life.broke("HELP", "the last line is of another state: " + words);
        boolean stale = Store.stale(life.phone.context, region, SimPhone.now()) != null;
        if (words.contains("Графік свіжий") && stale) life.broke("HELP", "nothing is renewed, but it says: " + words);
        Logic.Data data = Store.data(life.phone.context, region);
        boolean urgent = data != null && data.notice.contains("Застосовано екстрені");
        if (words.contains("Діють екстрені") != urgent) life.broke("HELP", "emergency outages now: " + urgent + ", it says: " + words);
    }

    /** The panel behind «не оновлюється» names what is wrong: no answer, or an archive that itself gets nothing from the site. */
    void cause(String region) {
        String trouble = life.world.trouble(region, SimPhone.now(), HOUR);
        boolean blind = SimWorld.BLIND.equals(trouble) && SimWorld.TWINS.contains(region);
        Sources.Stale stale = Store.stale(life.phone.context, region, SimPhone.now());
        if (stale == null || !blind && !SimWorld.DOWN.equals(trouble)) return;
        String real = blind ? "не віддає графік" : "не відповідає";
        List<Sources.Answer> answers = List.of(Store.answer(life.phone.context, region, 0), Store.answer(life.phone.context, region, 1));
        List<String> said = Sources.facts(stale, Logic.region(region), Store.data(life.phone.context, region), answers, Store.tried(life.phone.context, region), SimPhone.now())
                .stream().map(fact -> fact[1]).toList();
        if (said.stream().noneMatch(title -> title.contains(real))) life.broke("CAUSE", "every source " + real + ", but it says: " + said);
    }

    /** The settings of the notifications name what the phone does not let through, as the main screen does. */
    private void alerts(View panel) {
        rules.blocked(panel);
        for (TextView text : ViewGeometry.visible(panel, TextView.class, view -> view.getText().toString().startsWith("Наступне сповіщення"))) rules.next(text.getText().toString());
    }

    // ---- the hours of a day ------------------------------------------------------------------

    private record Row(String time, String words) {}

    /** `truth`: of now, for the day that goes on. */
    private void hours(View panel, String slots, SimTruth truth) {
        List<Row> rows = new ArrayList<>();
        for (View view : ViewGeometry.visible(panel, View.class, view -> view.getContentDescription() != null)) {
            String words = view.getContentDescription().toString();
            if (words.matches("(?s)\\d{2}:\\d{2}–\\d{2}:\\d{2}\\. .*")) rows.add(new Row(words.substring(0, 11), words.substring(13)));
        }
        int at = 0;
        for (int from = 0; from < SLOTS; at++) {
            int to = from;
            while (to < SLOTS && slots.charAt(to) == slots.charAt(from)) to++;
            String time = clock(from) + "–" + clock(to);
            if (at >= rows.size() || !rows.get(at).time.equals(time) || !rows.get(at).words.startsWith(title(slots.charAt(from)))) {
                life.broke("HOURS", "no " + time + " " + title(slots.charAt(from)) + " in " + rows);
                return;
            }
            from = to;
        }
        if (at != rows.size()) life.broke("HOURS", rows + " for " + slots);
        int dark = SimWords.stretches(slots, '0').size();
        String count = dark > 0 ? "вимкнень: " + dark : slots.indexOf('3') >= 0 ? "лише можливі вимкнення" : "без вимкнень";
        if (slots.indexOf(SimTruth.UNKNOWN) < 0 && ViewGeometry.visible(panel, TextView.class, text -> text.getText().toString().endsWith("· " + count)).isEmpty()) life.broke("HOURS", "no «" + count + "» for " + slots);
        running(rows, truth);
    }

    /** The switch above the hours leads to the other day, with its date and its hours. */
    private void other(View panel, LocalDate day, Map<LocalDate, String> days, SimTruth truth) {
        View choice = first(ViewGeometry.visible(panel, View.class, view -> String.valueOf(view.getContentDescription()).endsWith(", показати")));
        if (choice == null) return;
        choice.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        String date = day.getDayOfMonth() + " " + Ui.MONTHS[day.getMonthValue() - 1];
        if (ViewGeometry.visible(panel, TextView.class, text -> text.getText().toString().startsWith(date + " ·")).isEmpty()) life.broke("HOURS", "after the switch nothing is of " + date);
        hours(panel, days.get(day), day.equals(Logic.today(SimPhone.now())) ? truth : null);
    }

    /** Light or an outage that goes on past midnight: the last hours of today say till when. */
    private void beyond(View panel, String slots, String next) {
        char last = slots.charAt(SLOTS - 1);
        boolean goes = next != null && (last == '0' || last == '1') && next.charAt(0) == last;
        List<String> said = ViewGeometry.visible(panel, TextView.class, view -> true).stream().map(view -> view.getText().toString()).filter(words -> words.startsWith("світло є ") || words.startsWith("світла немає ")).toList();
        int end = 0;
        while (goes && end < SLOTS && next.charAt(end) == last) end++;
        String till = (last == '1' ? "світло є " : "світла немає ") + (end == SLOTS ? "і весь завтрашній день" : "до " + clock(end) + " завтра");
        if (!said.equals(goes ? List.of(till) : List.of())) life.broke("HOURS", "after midnight: " + said + (goes ? " instead of " + till : ", but the last hours end there"));
    }

    /** One row is going on, and says how long it still lasts: tomorrow's hours count too. */
    private void running(List<Row> rows, SimTruth truth) {
        List<Row> going = rows.stream().filter(row -> row.words.contains(NOW)).toList();
        if (going.size() != (truth == null ? 0 : 1)) {
            life.broke("HOURS", going.size() + " rows are going on: " + rows);
        } else if (truth != null && truth.state(SimPhone.now()) != SimTruth.UNKNOWN) {
            long minutes = (truth.at(SimPhone.now()).to() - SimPhone.now() + 59) / 60;
            String left = "ще " + SimRules.lasting(minutes);
            if (!going.get(0).words.endsWith(NOW + left)) life.broke("HOURS", left + ", but the row says " + going.get(0));
        }
    }

    static String clock(int slot) { return String.format(Locale.ROOT, "%02d:%02d", slot / 2, slot % 2 * 30); }

    private static String title(char state) {
        return switch (state) {
            case '1' -> "Світло є";
            case '0' -> "Світла немає";
            case '3' -> "Можлив";
            default -> "Даних немає";
        };
    }

    // ---- the statistics ----------------------------------------------------------------------

    private void statistics(Map<LocalDate, String> past) {
        try (var host = Robolectric.buildActivity(StatsActivity.class).setup()) {
            shadowOf(Looper.getMainLooper()).idle();
            View root = host.get().findViewById(android.R.id.content);
            fits("statistics", root);
            read("statistics", root);
            for (StatsChart chart : ViewGeometry.visible(root, StatsChart.class, view -> true)) {
                chart(String.valueOf(chart.getContentDescription()), past);
            }
            week(root, SimRules.week(past));
        }
    }

    /** The words under the chart: the same share as on the main screen, and how many days it is of. */
    private void week(View root, List<SimTruth> days) {
        List<String> words = ViewGeometry.visible(root, TextView.class, view -> true).stream().map(view -> view.getText().toString()).toList();
        String share = SimRules.share(days);
        long possible = days.stream().mapToLong(day -> day.minutes('3')).sum();
        boolean average = words.stream().anyMatch(line -> line.startsWith("┄ у середньому ") && line.endsWith("· " + share + " зі світлом"));
        boolean counted = words.stream().anyMatch(line -> line.startsWith("Днів із графіком на всі 24 години: " + days.size() + " із 7."));
        boolean maybe = words.stream().anyMatch(line -> line.startsWith("Можливе вимкнення · "));
        if (average == share.isEmpty()) life.broke("STATS", "an average of " + share + " in " + words);
        if (counted != days.size() < 7) life.broke("STATS", days.size() + " whole days in " + words);
        if (maybe != possible > 0) life.broke("STATS", possible + " minutes of possible outages in " + words);
    }

    private void chart(String words, Map<LocalDate, String> past) {
        LocalDate today = Logic.today(SimPhone.now());
        for (int back = 0; back < 7; back++) {
            LocalDate day = today.minusDays(back);
            String slots = past.get(day);
            if (slots == null || slots.indexOf(SimTruth.UNKNOWN) >= 0) continue;
            SimTruth truth = new SimTruth(d -> slots, day, day);
            String wanted = SimRules.date(day) + ": зі світлом " + SimRules.lasting(truth.minutes('1')) + ", без світла " + SimRules.lasting(truth.minutes('0'));
            if (!words.contains(wanted)) life.broke("CHART", "no «" + wanted + "» in " + words);
        }
    }
}
