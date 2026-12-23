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
        for (TextView link : ViewGeometry.visible(root, TextView.class, text -> text.getText().toString().endsWith("? ›"))) {
            panel(link, "help", panel -> help(panel, truth));
        }
        LocalDate today = Logic.today(SimPhone.now());
        for (DayHeader head : ViewGeometry.visible(root, DayHeader.class, View::hasOnClickListeners)) {
            LocalDate day = (LocalDate) head.getTag();
            panel(head, "hours", panel -> hours(panel, days.get(day), day.equals(today) ? truth : null));
        }
        if (opened++ % STATISTICS == 0) statistics(past);
    }

    private void panel(View link, String name, Consumer<View> look) {
        Dialog before = ShadowDialog.getLatestDialog();
        link.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        Dialog shown = ShadowDialog.getLatestDialog();
        if (shown == null || shown == before) {
            life.broke("PANEL", name + " did not open");
            return;
        }
        View panel = shown.findViewById(android.R.id.content);
        fits(name, panel);
        look.accept(panel);
        shown.dismiss();
        shadowOf(Looper.getMainLooper()).idle();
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
        days(all.toString(), truth);
        String title = switch (truth.state(SimPhone.now())) {
            case '1' -> "Світла немає, хоча за графіком є";
            case '0' -> "Світло є, хоча за графіком немає";
            default -> "Немає світла";
        };
        if (!(all.indexOf(title + "\n") >= 0)) life.broke("HELP", "no «" + title + "» in " + all);
    }

    /** An hour of tomorrow is told as one, in every line. */
    private void days(String all, SimTruth truth) {
        long end = truth.at(SimPhone.now()).to();
        boolean tomorrow = Logic.today(end - 1).isAfter(Logic.today(SimPhone.now()));
        String until = "до " + SimTruth.clock(end);
        for (String line : all.split("\n")) {
            if (line.contains(until) && line.contains(until + " завтра") != tomorrow) life.broke("HELP", (tomorrow ? "no" : "a needless") + " «завтра» in " + line);
        }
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
        running(rows, truth);
    }

    /** One row is going on, and says how long it still lasts: tomorrow's hours count too. */
    private void running(List<Row> rows, SimTruth truth) {
        List<Row> going = rows.stream().filter(row -> row.words.contains(NOW)).toList();
        if (going.size() != (truth == null ? 0 : 1)) {
            life.broke("HOURS", going.size() + " rows are going on: " + rows);
        } else if (truth != null) {
            long minutes = (truth.at(SimPhone.now()).to() - SimPhone.now() + 59) / 60;
            String left = "ще " + SimRules.lasting(minutes);
            if (!going.get(0).words.endsWith(NOW + left)) life.broke("HOURS", left + ", but the row says " + going.get(0));
        }
    }

    private static String clock(int slot) { return String.format(Locale.ROOT, "%02d:%02d", slot / 2, slot % 2 * 30); }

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
            for (StatsChart chart : ViewGeometry.visible(root, StatsChart.class, view -> true)) {
                chart(String.valueOf(chart.getContentDescription()), past);
            }
        }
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
