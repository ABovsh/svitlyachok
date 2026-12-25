package ua.abovsh.svitlo;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.List;

/**
 * What a change of the schedule moved: the day's grid in the app's own colours with only the half
 * hours whose state changed in full colour, the rest veiled, and the lines of the notification.
 */
final class ChangeSheet {
    private ChangeSheet() {}

    static void show(Base a, Logic.Changed c) {
        show(a, null, c);
    }

    static void show(Base a, Logic.Place place, Logic.Changed c) {
        LinearLayout col = Ui.column(a);
        fill(a, place, c, col);
        // the mark of now moves by the clock; in less than five minutes it would not move by a pixel worth redrawing
        BottomSheet.follow(a, BottomSheet.show(a, col, () -> { }), () -> Long.toString(Sync.now() / 300), () -> fill(a, place, c, col));
    }

    private static void fill(Base a, Logic.Place place, Logic.Changed c, LinearLayout col) {
        col.removeAllViews();
        BottomSheet.grip(a, col);
        if (place != null) Logic.changeHistory(c, Prefs.knownHistory(a, place, Store.data(a, place.region)));
        String span = c.next == null ? "" : Logic.overnight(c.display, c.next.display);
        List<Logic.Place> places = Prefs.places(a);
        String location = place != null && places.size() > 1 ? Logic.withQueue(place, Logic.placeLabel(place, places)) : "";
        append(a, col, c, span, location);
        if (c.next != null) append(a, col, c.next, span, "");
    }

    private static void append(Base a, LinearLayout col, Logic.Changed c, String span, String location) {
        Ui.Pal pal = a.pal;
        long now = Sync.now();
        LocalDate date = LocalDate.parse(c.day);
        boolean today = date.equals(Logic.today(now));
        TextView title = Ui.text(a, 19, Ui.display(a), pal.text);
        title.setText("Що змінилося · " + c.display.date);
        title.setPadding(Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, location.isEmpty() ? 10 : 2));
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        col.addView(title, Base.fill());
        if (!location.isEmpty()) {
            TextView name = Ui.text(a, 13, Ui.heavy(a), pal.muted);
            name.setText(location);
            name.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), Ui.dp(a, 8));
            col.addView(name, Base.fill());
        }

        LinearLayout card = Ui.column(a);
        card.setBackground(Ui.round(pal.card, Ui.px(a, 16)));
        card.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        BarView bar = new BarView(a, pal);
        float nowRel = today ? Logic.index(date, now) + (Logic.z(now).getMinute() % 30) / 30f : -1;
        bar.set(c.neu, nowRel);
        bar.focus(Logic.changedSlots(c.old, c.neu, c.from));
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(bar, Base.fill());
        col.addView(card, Base.fill());

        details(a, col, c.display, span);
    }

    private static void details(Base a, LinearLayout col, Logic.DayChange d, String span) {
        Ui.Pal pal = a.pal;
        for (Logic.Shift row : d.rows) shift(a, col, row, d.rows.size() > 1, span);
        if (!d.balance.isEmpty()) {
            int color = d.difference > 0 ? pal.onText : pal.offText;
            word(a, col, d.balance, d.difference == 0 ? pal.muted : color);
        }
    }

    private static void shift(Base a, LinearLayout col, Logic.Shift row, boolean several, String span) {
        Ui.Pal pal = a.pal;
        String interval = span.isEmpty() ? row.label() : span;
        int color = row.state == Logic.MAYBE || several ? pal.status(row.state) : pal.text;
        if (interval.isEmpty()) word(a, col, row.action, color);
        // Keep a date with its clock when the two ends need separate lines.
        else timed(a, col, row, color, span.isEmpty() ? interval : span.replace(' ', '\u00a0').replace("\u00a0—\u00a0", " — "));
        if (!row.detail.isEmpty()) word(a, col, row.detail, pal.muted);
    }

    /** The interval in its own tint, then the action in the row's colour. */
    private static void timed(Base a, LinearLayout col, Logic.Shift row, int color, String interval) {
        Ui.Pal pal = a.pal;
        FlowRow line = new FlowRow(a, Ui.dp(a, 8), Ui.dp(a, 3));
        line.setPadding(Ui.dp(a, 6), Ui.dp(a, 6), Ui.dp(a, 6), 0);
        TextView time = Ui.text(a, 15, Ui.heavy(a), pal.status(row.state));
        time.setText(interval);
        time.setBackground(Ui.round(pal.soft(row.state), Ui.px(a, 8)));
        time.setPadding(Ui.dp(a, 7), Ui.dp(a, 3), Ui.dp(a, 7), Ui.dp(a, 3));
        line.addView(time);
        TextView action = Ui.text(a, 15, Ui.heavy(a), color);
        action.setText(row.action);
        line.addView(action);
        col.addView(line, Base.fill());
    }

    private static void word(Base a, LinearLayout col, String line, int color) {
        TextView t = Ui.text(a, 15, Ui.heavy(a), color);
        t.setText(line);
        t.setPadding(Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6), 0);
        col.addView(t, Base.fill());
    }
}
