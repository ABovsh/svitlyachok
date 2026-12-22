package ua.abovsh.svitlo;

import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** The panel behind «не оновлюється з 10:00 ›»: what does not answer, since when, what is on the screen and what to do. */
final class StaleSheet {
    private StaleSheet() {}

    /** `refresh`: asks the sources again. */
    static void show(Base a, Logic.Place place, Runnable refresh) {
        long now = Sync.now();
        Logic.Region r = Logic.region(place.region);
        Logic.Data d = Store.data(a, place.region);
        Sources.Stale stale = Store.stale(a, place.region, now);
        if (r == null || d == null || stale == null) return;  // renewed since the line was drawn
        LinearLayout col = Ui.column(a);
        BottomSheet.grip(a, col);
        BottomSheet.title(a, col, "Графік не оновлюється");
        List<Sources.Answer> answers = List.of(Store.answer(a, r.id, 0), Store.answer(a, r.id, 1));
        AlertsSheet.facts(a, col, Sources.facts(stale, r, d, answers, Store.tried(a, r.id), now));
        TextView why = Ui.text(a, 14, Ui.body(a), a.pal.muted);
        why.setLineSpacing(0, 1.1f);
        why.setText(Sources.why(stale));
        why.setPadding(Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12));
        col.addView(why, Base.fill());
        android.app.Dialog[] shown = new android.app.Dialog[1];
        if (stale.phone()) {
            col.addView(a.primary("Оновити зараз", v -> {
                shown[0].dismiss();
                refresh.run();
            }), Base.fill());
        } else {
            col.addView(a.primary(Logic.helpSite(r), v -> AlertsSheet.site(a, r)), Base.fill());
            TextView author = BottomSheet.quiet(a, "Повідомити автора ›");
            author.setOnClickListener(v -> Report.onGitHub(a));
            col.addView(author, a.gapTop(4));
        }
        shown[0] = BottomSheet.show(a, col, () -> { });
    }
}
