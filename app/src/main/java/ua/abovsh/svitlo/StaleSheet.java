package ua.abovsh.svitlo;

import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** The panel behind «не оновлюється з 10:00 ›»: what does not answer, since when, what is on the screen and what to do. */
final class StaleSheet {
    private StaleSheet() {}

    /** `refresh`: asks the sources again. */
    static void show(Base a, Logic.Place place, Runnable refresh) {
        Sources.Stale stale = Store.stale(a, place.region, Sync.now());
        if (stale == null) return;  // renewed since the line was drawn
        LinearLayout col = Ui.column(a);
        android.app.Dialog[] shown = new android.app.Dialog[1];
        fill(a, place, col, stale, refresh, shown);
        shown[0] = BottomSheet.show(a, col, () -> { });
        BottomSheet.follow(a, shown[0], () -> {
            Sources.Stale still = Store.stale(a, place.region, Sync.now());
            return still == null ? "" : AlertsSheet.joined(facts(a, place, still));
        }, () -> {
            Sources.Stale still = Store.stale(a, place.region, Sync.now());
            if (still == null) shown[0].dismiss();
            else fill(a, place, col, still, refresh, shown);
        });
    }

    private static List<String[]> facts(Base a, Logic.Place place, Sources.Stale stale) {
        List<Sources.Answer> answers = List.of(Store.answer(a, place.region, 0), Store.answer(a, place.region, 1));
        return Sources.facts(stale, Logic.region(place.region), Store.data(a, place.region), answers, Store.tried(a, place.region), Sync.now());
    }

    private static void fill(Base a, Logic.Place place, LinearLayout col, Sources.Stale stale, Runnable refresh, android.app.Dialog[] shown) {
        Logic.Region r = Logic.region(place.region);
        col.removeAllViews();
        BottomSheet.grip(a, col);
        BottomSheet.title(a, col, "Графік не оновлюється");
        AlertsSheet.facts(a, col, facts(a, place, stale));
        TextView why = Ui.text(a, 14, Ui.body(a), a.pal.muted);
        why.setLineSpacing(0, 1.1f);
        why.setText(Sources.why(stale));
        why.setPadding(Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12));
        col.addView(why, Base.fill());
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
    }
}
