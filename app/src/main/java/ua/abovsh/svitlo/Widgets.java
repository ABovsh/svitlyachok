package ua.abovsh.svitlo;

import android.app.Dialog;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** One widget per place: which places have one, and offering a widget for a place. */
final class Widgets {
    private Widgets() {}

    static int[] ids(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] small = m.getAppWidgetIds(new ComponentName(c, LightWidget.class));
        int[] large = m.getAppWidgetIds(new ComponentName(c, LargeLightWidget.class));
        int[] all = java.util.Arrays.copyOf(small, small.length + large.length);
        System.arraycopy(large, 0, all, small.length, large.length);
        return all;
    }

    /** The place each placed widget shows. */
    static List<String> places(Context c) {
        List<Logic.Place> all = Prefs.places(c);
        List<String> out = new ArrayList<>();
        for (int id : ids(c)) {
            Logic.Place p = Logic.widgetPlace(all, Prefs.widgetChoice(c, id));
            if (p != null) out.add(p.id);
        }
        return out;
    }

    /** The places shown by all widgets except this one. */
    static List<String> placesOfOthers(Context c, int widget) {
        List<Logic.Place> all = Prefs.places(c);
        List<String> out = new ArrayList<>();
        for (int id : ids(c)) {
            Logic.Place p = id == widget ? null : Logic.widgetPlace(all, Prefs.widgetChoice(c, id));
            if (p != null) out.add(p.id);
        }
        return out;
    }

    /** Whether the app can offer a widget for this place: it has none yet and the launcher can pin. */
    static boolean canOffer(Context c, Logic.Place p) {
        return AppWidgetManager.getInstance(c).isRequestPinAppWidgetSupported() && Logic.needsWidget(p.id, places(c));
    }

    /**
     * The launcher's own "add to home screen" dialog for a widget of this place. The person
     * confirms or cancels there; when placed, PinReceiver records the place for the new widget.
     */
    static void offer(Base a, Logic.Place p) {
        offer(a, p, BottomSheet.CANCEL.words());
    }

    /** Nothing may open a screen after this: it would cover the launcher's window, and no widget would be placed. */
    static void offer(Base a, Logic.Place p, String decline) {
        LinearLayout col = Ui.column(a);
        BottomSheet.grip(a, col);
        BottomSheet.title(a, col, "Віджет для «" + Logic.placeLabel(p, Prefs.places(a)) + "»");
        View small = size(a, p, new String[] {"Малий", "що зараз і до котрої години"}, 155, 72);
        View large = size(a, p, new String[] {"Великий", "стан і графік на сьогодні й завтра"}, 330, 160);
        col.addView(small, a.gapTop(12));
        col.addView(large, a.gapTop(10));
        TextView skip = BottomSheet.quiet(a, decline);
        col.addView(skip, a.gapTop(6));
        Dialog shown = BottomSheet.show(a, col, () -> { });
        small.setOnClickListener(v -> { shown.dismiss(); pin(a, p, 0); });
        large.setOnClickListener(v -> { shown.dismiss(); pin(a, p, 1); });
        skip.setOnClickListener(v -> shown.dismiss());
    }

    /** One size to choose: the widget as it will look for this place, its name and what it shows. */
    private static View size(Base a, Logic.Place p, String[] words, int wDp, int hDp) {
        LinearLayout card = Ui.column(a);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 12), Ui.dp(a, 10));
        card.setBackground(Ui.card(a, a.pal, 0));
        long now = Sync.now();
        ImageView picture = new ImageView(a);
        picture.setImageBitmap(WidgetArt.draw(a, WidgetArt.model(a, now, p.id), now, wDp, hDp));
        picture.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        float room = a.getResources().getConfiguration().screenWidthDp - 32f - 25;  // and a dp for rounding
        float share = Math.min(1f, room / wDp);  // a narrow phone: the same picture, smaller
        card.addView(picture, new LinearLayout.LayoutParams(Ui.dp(a, wDp * share), Ui.dp(a, hDp * share)));
        TextView name = Ui.text(a, 16, Ui.heavy(a), a.pal.text);
        name.setText(words[0]);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, Ui.dp(a, 8), 0, 0);
        card.addView(name, Base.fill());
        TextView what = Ui.text(a, 13, Ui.body(a), a.pal.muted);
        what.setText(words[1]);
        what.setGravity(Gravity.CENTER);
        what.setPadding(0, Ui.dp(a, 2), 0, 0);
        card.addView(what, Base.fill());
        card.setContentDescription(words[0] + ": " + words[1]);
        Ui.button(card);
        return card;
    }

    private static final Class<?>[] SIZES = {LightWidget.class, LargeLightWidget.class};

    private static void pin(Context c, Logic.Place p, int size) {
        Intent placed = new Intent(c, PinReceiver.class).putExtra(PinReceiver.PLACE, p.id);
        // mutable, so the system can add the new widget's id; explicit, so nothing else can be aimed at
        int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent done = PendingIntent.getBroadcast(c, p.id.hashCode() * 3 + size, placed,
                mutable | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean asked = AppWidgetManager.getInstance(c).requestPinAppWidget(new ComponentName(c, SIZES[size]), null, done);
        if (!asked) Toast.makeText(c, "Не вдалося додати віджет. Додайте його зі списку віджетів на головному екрані.",
                Toast.LENGTH_LONG).show();
    }
}
