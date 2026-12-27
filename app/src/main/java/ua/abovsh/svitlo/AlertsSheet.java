package ua.abovsh.svitlo;

import android.app.Dialog;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/**
 * The notifications of one place, from its bell or from the settings: a sheet that rises from the
 * bottom. Every change is saved at once and re-arms the reminders; "Готово" closes the sheet,
 * for whoever does not expect a switch to be saved by itself.
 */
final class AlertsSheet {
    private final Base a;
    private final Logic.Place place;
    private final LinearLayout col;
    private Dialog shown;
    private Logic.Blocked blocked;

    private AlertsSheet(Base a, Logic.Place place, LinearLayout col) {
        this.a = a;
        this.place = place;
        this.col = col;
    }

    /** `closed` runs when the sheet goes, so the page under it shows the new state of the bell. */
    static void show(Base a, Logic.Place place, Runnable closed) {
        LinearLayout col = Ui.column(a);
        AlertsSheet sheet = new AlertsSheet(a, place, col);
        sheet.build();
        sheet.shown = BottomSheet.show(a, col, closed);
        BottomSheet.follow(a, sheet.shown, () -> {
            Logic.Event next = Sync.nextAlert(a, place.id, Sync.now());
            return next == null ? "" : Logic.alertSheetTitle(next, Sync.now()) + Logic.alertSheetDetail(next);
        }, sheet::build);
        // back from the phone's settings: the row about blocked notifications follows what was changed there
        col.getViewTreeObserver().addOnWindowFocusChangeListener(focus -> {
            if (focus && !java.util.Objects.equals(reason(sheet.blocked), reason(Sync.blocked(a, place.id)))) sheet.build();
        });
    }

    private static String reason(Logic.Blocked b) {
        return b == null ? null : b.reason;
    }

    /**
     * Why the lamp may differ from the schedule, by what the schedule says now: the facts first (the schedule now,
     * how fresh it is, emergencies where the source tells them), then the call centre and the site.
     */
    static void help(Base a, Logic.Place place) {
        LinearLayout col = Ui.column(a);
        fillHelp(a, place, col);
        Dialog d = BottomSheet.show(a, col, () -> { });
        BottomSheet.follow(a, d, () -> {
            Logic.Now state = stateOf(a, place);
            return Logic.helpTitle(state.state) + joined(helpFacts(a, place, state)) + Logic.helpNote(state);
        }, () -> fillHelp(a, place, col));
    }

    private static Logic.Now stateOf(Base a, Logic.Place place) {
        Logic.Data d = Store.data(a, place.region);
        long now = Sync.now();
        java.time.LocalDate base = Logic.today(now);
        return Logic.nowWithHistory(Logic.timeline(d, place.group, base), base, now,
                d != null && d.none, Prefs.knownHistory(a, place, d));
    }

    private static List<String[]> helpFacts(Base a, Logic.Place place, Logic.Now state) {
        Logic.Region r = Logic.region(place.region);
        Logic.Data d = Store.data(a, place.region);
        long now = Sync.now();
        int notice = d != null && r != null && r.notices() ? Logic.noticeLevel(d.notice) : Logic.NOTICE_UNTOLD;
        Sources.Stale stale = Store.stale(a, place.region, now);
        return Logic.helpFacts(state, place, notice, Store.checkedAt(a, place.region),
                d == null ? 0 : d.updated, stale == null ? null : Sources.helpFact(stale, d, now), now);
    }

    /** All the words of the facts, to tell whether they still hold. */
    static String joined(List<String[]> facts) {
        StringBuilder all = new StringBuilder();
        for (String[] fact : facts) all.append(String.join("|", fact)).append('\n');
        return all.toString();
    }

    private static void fillHelp(Base a, Logic.Place place, LinearLayout col) {
        col.removeAllViews();
        BottomSheet.grip(a, col);
        Logic.Region r = Logic.region(place.region);
        Logic.Now state = stateOf(a, place);
        BottomSheet.title(a, col, Logic.helpTitle(state.state));
        facts(a, col, helpFacts(a, place, state));
        TextView why = Ui.text(a, 14, Ui.body(a), a.pal.muted);
        why.setLineSpacing(0, 1.1f);
        why.setText(Logic.helpWhy(state.state));
        why.setPadding(Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12));
        col.addView(why, Base.fill());
        if (r != null && r.phone != null) {
            col.addView(a.primary("Зателефонувати в кол-центр", v -> open(a, Logic.dialUri(r.phone), Intent.ACTION_DIAL)), Base.fill());
            TextView number = Ui.text(a, 13, Ui.body(a), a.pal.muted);
            number.setText("відкриє набір " + r.phone);
            number.setGravity(Gravity.CENTER);
            number.setPadding(0, Ui.dp(a, 4), 0, 0);
            col.addView(number, Base.fill());
        }
        if (r != null && !r.dso.isEmpty()) {
            if (r.phone == null) {
                col.addView(a.primary(Logic.helpSite(r), v -> site(a, r)), Base.fill());
            } else {
                TextView site = Ui.text(a, 15, Ui.heavy(a), a.pal.accentText);
                site.setText(Logic.helpSite(r));
                site.setGravity(Gravity.CENTER);
                site.setMinHeight(Ui.dp(a, 48));
                site.setOnClickListener(v -> site(a, r));
                col.addView(site, a.gapTop(4));
            }
        }
        TextView note = Ui.text(a, 13, Ui.body(a), a.pal.muted);
        note.setLineSpacing(0, 1.1f);
        note.setText(Logic.helpNote(state));
        note.setGravity(Gravity.CENTER);
        note.setPadding(Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6), 0);
        col.addView(note, Base.fill());
    }

    /** The facts of a panel, one card of them. */
    static void facts(Base a, LinearLayout col, List<String[]> facts) {
        LinearLayout card = Ui.column(a);
        android.graphics.drawable.GradientDrawable bg = Ui.round(a.pal.card, Ui.px(a, 16));
        bg.setStroke(Ui.dp(a, 1), a.pal.line);
        card.setBackground(bg);
        card.setPadding(Ui.dp(a, 12), Ui.dp(a, 4), Ui.dp(a, 12), Ui.dp(a, 4));
        for (String[] fact : facts) card.addView(fact(a, fact), Base.fill());
        col.addView(card, a.gapTop(12));
    }

    /** The page where the schedule of this region can be looked at. */
    static void site(Base a, Logic.Region r) {
        open(a, r.dso, Intent.ACTION_VIEW);
    }

    private static void open(Base a, String uri, String action) {
        try {
            a.startActivity(new Intent(action, android.net.Uri.parse(uri)));
        } catch (Exception ignored) {
            // no dialler or browser on this phone
        }
    }

    /** One fact: a round sign, a line in the state's colour and a quiet detail under it. */
    private static View fact(Base a, String[] f) {
        Ui.Pal pal = a.pal;
        int ink;
        int fill;
        String sign;
        switch (f[0]) {
            case "on": ink = pal.onText; fill = pal.soft(Logic.ON); sign = ""; break;
            case "off", "emergency": ink = pal.offText; fill = pal.soft(Logic.OFF); sign = "!"; break;
            case "maybe", "stale": ink = pal.maybeText; fill = pal.soft(Logic.MAYBE); sign = "!"; break;
            default: ink = pal.text; fill = pal.raised; sign = "–"; break;
        }
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        View icon;
        if ("on".equals(f[0]) || "off".equals(f[0])) {
            BulbView bulb = new BulbView(a, pal);
            bulb.still(); bulb.set("on".equals(f[0]) ? Logic.ON : Logic.OFF);
            icon = bulb;
        } else if ("fresh".equals(f[0]) || "calm".equals(f[0])) {
            android.widget.ImageView symbol = new android.widget.ImageView(a);
            int drawable = "fresh".equals(f[0]) ? R.drawable.ic_clock : R.drawable.ic_message;
            symbol.setImageDrawable(Ui.toned(a, drawable, pal.text, fill, 30, 20));
            icon = symbol;
        } else {
            TextView mark = Ui.text(a, 15, Ui.heavy(a), ink);
            mark.setText(sign);
            mark.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15);  // a sign in a fixed disc, not reading text
            mark.setIncludeFontPadding(false);
            mark.setGravity(Gravity.CENTER);
            mark.setBackground(Ui.round(fill, Ui.px(a, 15)));
            icon = mark;
        }
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(Ui.dp(a, 30), Ui.dp(a, 30));
        ip.rightMargin = Ui.dp(a, 12);
        row.addView(icon, ip);
        LinearLayout words = Ui.column(a);
        TextView line = Ui.text(a, 15, Ui.heavy(a), ink);
        line.setText(f[1]);
        words.addView(line, Base.fill());
        if (!f[2].isEmpty()) {
            TextView detail = Ui.text(a, 13, Ui.body(a), pal.muted);
            detail.setText(f[2]);
            words.addView(detail, Base.fill());
        }
        row.addView(words, Base.weight());
        row.setContentDescription(f[1] + (f[2].isEmpty() ? "" : ". " + f[2]));
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (int k = 0; k < row.getChildCount(); k++) row.getChildAt(k).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        return row;
    }

    private void close() {
        if (shown != null) shown.dismiss();
    }

    private void build() {
        col.removeAllViews();
        BottomSheet.grip(a, col);
        TextView title = Ui.text(a, 19, Ui.display(a), a.pal.text);
        title.setText("Сповіщення · " + place.name);
        title.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);
        col.addView(title, Base.fill());
        TextView where = Ui.text(a, 13, Ui.body(a), a.pal.muted);
        where.setText(Base.where(place));
        where.setPadding(Ui.dp(a, 6), Ui.dp(a, 3), Ui.dp(a, 6), Ui.dp(a, 10));
        col.addView(where, Base.fill());

        Logic.Alerts al = Prefs.alerts(a, place.id);
        LinearLayout box = a.box();
        box.addView(a.toggle("Про вимкнення", "", al.off, Ui.toned(a, R.drawable.ic_notify_off, a.pal.offText, a.pal.soft(Logic.OFF), 28, 18), v -> save(x -> x.off = v)), Base.fill());
        if (al.off) box.addView(a.leads(Logic.LEADS, al.leadOff, m -> save(x -> x.leadOff = m)), Base.fill());
        box.addView(a.divider());
        box.addView(a.toggle("Про увімкнення", "", al.on, Ui.toned(a, R.drawable.ic_notify_on, a.pal.onText, a.pal.soft(Logic.ON), 28, 18), v -> save(x -> x.on = v)), Base.fill());
        if (al.on) box.addView(a.leads(Logic.LEADS, al.leadOn, m -> save(x -> x.leadOn = m)), Base.fill());
        box.addView(a.divider());
        box.addView(a.toggle("Графік і його зміни", "", al.schedule(), Ui.toned(a, R.drawable.ic_notify_calendar, a.pal.muted, a.pal.raised, 28, 16), v -> save(x -> x.schedule(v))), Base.fill());
        col.addView(box, Base.fill());

        long now = Sync.now();
        blocked = Sync.blocked(a, place.id);
        Logic.Event next = Sync.nextAlert(a, place.id, now);
        if (blocked != null) col.addView(blockedBox(blocked), a.gapTop(8));
        else if (next != null) col.addView(nextBox(next, now), a.gapTop(8));
        col.addView(a.primary("Готово", v -> close()), a.gapTop(14));
        TextView saved = a.note("Зміни зберігаються одразу");
        saved.setGravity(Gravity.CENTER);
        col.addView(saved, Base.fill());
        if (Prefs.places(a).size() > 1) {
            TextView all = Ui.text(a, 15, Ui.heavy(a), a.pal.accentText);
            all.setText("Застосувати до всіх місць");
            all.setGravity(Gravity.CENTER);
            all.setMinHeight(Ui.dp(a, 48));
            all.setOnClickListener(v -> confirmAll());
            col.addView(all, Base.fill());
        }
    }

    /** In place of the next notification, which will not come: why, in the words of the main screen. */
    private View blockedBox(Logic.Blocked why) {
        LinearLayout row = Ui.row(a);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, 10), Ui.dp(a, 9), Ui.dp(a, 12), Ui.dp(a, 9));
        row.setBackground(Ui.round(a.pal.card, Ui.px(a, 14)));
        android.widget.ImageView icon = new android.widget.ImageView(a);
        icon.setImageDrawable(Ui.toned(a, R.drawable.ic_bell_off, a.pal.offText,
                Ui.blend(a.pal.card, Ui.fade(a.pal.offText, .16f)), 30, 16));
        icon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(a, 30), Ui.dp(a, 30));
        il.rightMargin = Ui.dp(a, 10);
        row.addView(icon, il);
        LinearLayout box = Ui.column(a);
        TextView title = Ui.text(a, 14, Ui.heavy(a), a.pal.offText);
        title.setText("Сповіщення не прийдуть");
        box.addView(title, Base.fill());
        TextView reason = Ui.text(a, 13, Ui.body(a), a.pal.muted);
        reason.setText(why.reason);
        reason.setPadding(0, Ui.dp(a, 2), 0, 0);
        box.addView(reason, Base.fill());
        row.addView(box, new LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView on = Ui.text(a, 14, Ui.heavy(a), a.pal.accentText);
        on.setText("Увімкнути ›");
        on.setPadding(Ui.dp(a, 8), 0, 0, 0);
        row.addView(on);
        row.setMinimumHeight(Ui.dp(a, 48));
        row.setContentDescription("Сповіщення не прийдуть. " + why.reason + ". Увімкнути");
        row.setOnClickListener(v -> a.startActivity(Sync.unblock(a, why)));
        return row;
    }

    private View nextBox(Logic.Event next, long now) {
        boolean on = next.kind == Logic.Event.SOON_ON || next.kind == Logic.Event.AT_ON;
        int state = on ? Logic.ON : Logic.OFF;
        if (next.possible) state = Logic.MAYBE;
        LinearLayout row = Ui.row(a);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(a, 10), Ui.dp(a, 9), Ui.dp(a, 12), Ui.dp(a, 9));
        row.setBackground(Ui.round(a.pal.soft(state), Ui.px(a, 14)));
        android.graphics.drawable.Drawable bell = Ui.toned(a, R.drawable.ic_bell, a.pal.status(state),
                Ui.blend(a.pal.soft(state), Ui.fade(a.pal.status(state), .16f)), 30, 16);
        android.widget.ImageView icon = new android.widget.ImageView(a);
        icon.setImageDrawable(bell);
        icon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(a, 30), Ui.dp(a, 30));
        il.rightMargin = Ui.dp(a, 10);
        row.addView(icon, il);
        LinearLayout box = Ui.column(a);
        TextView when = Ui.text(a, 14, Ui.heavy(a), a.pal.text);
        when.setText(Logic.alertSheetTitle(next, now));
        box.addView(when, Base.fill());
        TextView what = Ui.text(a, 13, Ui.body(a), a.pal.muted);
        what.setText(Logic.alertSheetDetail(next));
        what.setPadding(0, Ui.dp(a, 2), 0, 0);
        box.addView(what, Base.fill());
        row.addView(box, new LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private void confirmAll() {
        BottomSheet.ask(a, "Застосувати до всіх місць?",
                "Сповіщення інших місць стануть такими самими, як у місця «" + place.name + "».",
                new BottomSheet.Choice("Застосувати", () -> {
                    Logic.Alerts al = Prefs.alerts(a, place.id);
                    for (Logic.Place p : Prefs.places(a)) Prefs.setAlerts(a, p.id, al);
                    Sync.apply(a.getApplicationContext());
                    close();
                }), BottomSheet.CANCEL);
    }

    private void save(java.util.function.Consumer<Logic.Alerts> change) {
        Logic.Alerts al = Prefs.alerts(a, place.id);
        change.accept(al);
        Prefs.setAlerts(a, place.id, al);
        Sync.apply(a.getApplicationContext());
        a.followPanels();  // the next reminder is another one: remembered, so that its hour takes it away
        build();
    }
}
