package ua.abovsh.svitlo;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * What a change of the schedule moved: the day's grid in the app's own colours with only the half
 * hours whose state changed in full colour, the rest veiled, and the lines of the notification.
 */
final class ChangeSheet {
    private ChangeSheet() {}

    static void show(Base a, Logic.Place place, Logic.Changed c) {
        Ui.Pal pal = a.pal;
        long now = Sync.now();
        LocalDate date = LocalDate.parse(c.day);
        boolean today = date.equals(Logic.today(now));
        LinearLayout col = Ui.column(a);
        BottomSheet.grip(a, col);
        TextView title = Ui.text(a, 19, Ui.display(a), pal.text);
        title.setText("Що змінилося · " + (today ? "сьогодні" : "завтра"));
        title.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        col.addView(title, Base.fill());
        TextView where = Ui.text(a, 13, Ui.body(a), pal.muted);
        where.setText(place.name + " · " + Base.where(place) + " · оновлення о\u00A0" + Logic.hm(c.at));
        where.setPadding(Ui.dp(a, 6), Ui.dp(a, 3), Ui.dp(a, 6), Ui.dp(a, 10));
        col.addView(where, Base.fill());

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

        String[] note = Logic.changeNote(c.old, c.neu, c.from, today);
        List<String> lines = new ArrayList<>();
        String light = "";
        if (note.length > 0) {
            String[] own = note[2].split("\n");
            for (int i = 0; i < own.length - 1; i++) lines.add(own[i].startsWith("• ") ? own[i].substring(2) : own[i]);
            light = own[own.length - 1];
            if (lines.isEmpty()) lines.add(note[1].substring(0, 1).toUpperCase(java.util.Locale.ROOT) + note[1].substring(1));
        }
        LinearLayout words = Ui.column(a);
        words.setPadding(Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6), 0);
        for (String line : lines) {
            TextView t = Ui.text(a, 15, Ui.heavy(a), pal.text);
            t.setText(line);
            t.setPadding(0, 0, 0, Ui.dp(a, 4));
            words.addView(t, Base.fill());
        }
        if (!light.isEmpty()) {
            TextView t = Ui.text(a, 14, Ui.heavy(a), pal.onText);
            t.setText(light.replace(" %", "\u00A0%"));
            t.setPadding(0, Ui.dp(a, 4), 0, 0);
            words.addView(t, Base.fill());
        }
        col.addView(words, Base.fill());
        BottomSheet.show(a, col, () -> { });
    }
}
