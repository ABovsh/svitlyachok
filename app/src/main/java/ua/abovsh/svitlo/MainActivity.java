package ua.abovsh.svitlo;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** All places at a glance (two or more), then the chosen one: now, today and tomorrow in full. */
public class MainActivity extends Base {
    /** A widget or a notification names the place to open. */
    static final String EXTRA_PLACE = "place";
    static final String EXTRA_OFFER_WIDGET = "offer_widget";
    /** A notification of a changed schedule: the day whose change to show. */
    static final String EXTRA_CHANGE = "change";
    /** The shortcut on the app icon: share the schedule of the place on screen. */
    static final String EXTRA_SHARE = "share";
    /** The sign on a widget opens the oblenergo's notice of this region. */
    static final String EXTRA_NOTICE = "notice";
    /** The version being downloaded now, and how far; the card shows it after a re-render too. */

    private static final int HERO_BUTTON = 48;
    private FitText sub;
    private String shown = "";
    private View addWidget;
    private boolean placeRoom;  // the head drawn now offers one more place
    private SpacedColumn body;
    private Runnable openList;  // follows a new schedule while a list of a day is open
    private boolean loading;
    private final List<Runnable> clockUpdates = new ArrayList<>();
    private final BarTips tips = new BarTips(this);
    private float pullFrom = -1;
    private boolean entering;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Prefs.places(this).isEmpty()) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        placeRoom = Prefs.places(this).size() < Prefs.MAX_PLACES;
        page.addView(header());
        // the APK an older version downloaded: also when the update came without MY_PACKAGE_REPLACED
        // reaching the app (it was force-stopped), the first opening removes it
        Updates.forgetDownload(this);
        body = new SpacedColumn(this);
        page.addView(body, fill());
        pullToRefresh();
        Sync.ensureChannels(this);
        Sync.schedulePeriodic(this);
        Shortcuts.update(this);  // the places on the app icon, also for those added by an older version
        askNotifications();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);  // a widget or a notification of another place, while the app is open
    }

    @Override
    protected void onPause() {
        tips.hide();
        Sync.onChanged(null);
        super.onPause();
    }

    @Override
    protected void onResume() {
        entering = true;  // what the screen shows is decided below, once
        super.onResume();
        entering = false;
        if (body == null) return;
        Sync.onChanged(() -> runOnUiThread(() -> {
            if (loading) return;  // a running refresh draws once, when it ends
            onTick();
            panel.run();
        }));
        if (Prefs.places(this).isEmpty()) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        String want = getIntent().getStringExtra(EXTRA_PLACE);
        if (want != null) {
            if (Prefs.place(this, want) != null) Prefs.setCurrent(this, want);
            getIntent().removeExtra(EXTRA_PLACE);
        }
        // the source answered moments ago (the alarm, the job): the cache is fresh, no network
        // a refresh already running draws when it ends; this screen may have to show another place now
        if (!loading && Logic.dueOnOpen(Sync.countedFrom(this), Sync.now())) refresh(false);
        else onTick();
        Sync.deliverDue(getApplicationContext());
        offerWidgetOfNewPlace();
        String notice = getIntent().getStringExtra(EXTRA_NOTICE);
        if (notice != null) {
            getIntent().removeExtra(EXTRA_NOTICE);
            Notices.show(this, notice);
        }
        shareFromShortcut();
        changeFromNotification();
        Updates.checkIfDue(this, () -> runOnUiThread(() -> {
            if (!isFinishing()) render();
        }));
    }

    /**
     * The notification of a changed schedule opens what it moved, from the change it carries: the place
     * keeps only its last change. A notification of a day gone opens the app as usual.
     */
    private void changeFromNotification() {
        String carried = getIntent().getStringExtra(EXTRA_CHANGE);
        if (carried == null) return;
        getIntent().removeExtra(EXTRA_CHANGE);
        Logic.Place p = Prefs.place(this, Prefs.current(this));
        Logic.Changed c = Logic.notifiedChange(carried, Sync.now());
        if (p != null && c != null) ChangeSheet.show(this, p, c);
    }

    /** "Поділитися графіком" on the app icon: today's picture of the place on screen, once. */
    private void shareFromShortcut() {
        if (!getIntent().getBooleanExtra(EXTRA_SHARE, false)) return;
        getIntent().removeExtra(EXTRA_SHARE);
        Logic.Place p = Prefs.place(this, Prefs.current(this));
        if (p == null) p = Prefs.places(this).get(0);
        LocalDate today = Logic.today(Sync.now());
        if (Logic.day(Store.data(this, p.region), p.group, today) == null) {
            android.widget.Toast.makeText(this, "Графіка на сьогодні ще немає", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Share.send(this, p, today);
    }

    /** Asked once: the extra stays in the intent when the screen comes back. */
    private void offerWidgetOfNewPlace() {
        String id = getIntent().getStringExtra(EXTRA_OFFER_WIDGET);
        if (id == null) return;
        getIntent().removeExtra(EXTRA_OFFER_WIDGET);
        Logic.Place p = Prefs.place(this, id);
        if (p != null) Widgets.offer(this, p, "Пропустити");
    }

    private View header() {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        ImageView logo = logo();
        r.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38)));
        LinearLayout t = Ui.column(this);
        t.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        FitText name = new FitText(this, 18, 16, 1, Ui.display(this), pal.text).compact(1.05f);
        name.setText("Світлячок");
        name.setContentDescription(getString(R.string.app_name));
        t.addView(name);
        sub = new FitText(this, 13, 12.5f, 1, Ui.body(this), pal.muted).compact(1.1f);
        sub.setPadding(0, Ui.dp(this, 3), 0, 0);
        t.addView(sub);
        r.addView(t, weight());
        if (placeRoom) {
            r.addView(iconButton(R.drawable.ic_plus, "Додати місце", v -> startActivity(new Intent(this, SetupActivity.class))), headButton(8));
        }
        addWidget = iconButton(R.drawable.ic_widget, "Додати віджет на головний екран", v -> {
            List<Logic.Place> places = Prefs.places(this);
            if (!places.isEmpty()) Widgets.offer(this, current(places));
        });
        r.addView(addWidget, headButton(8));
        r.addView(iconButton(R.drawable.ic_gear, "Налаштування", v -> startActivity(new Intent(this, SettingsActivity.class))), headButton(0));
        android.graphics.Paint title = new android.graphics.Paint(name.getPaint());
        title.setTextSize(Ui.compactSp(this, 16, 1.05f));
        float titleWidth = title.measureText(name.getText().toString());
        int buttons = placeRoom ? 3 : 2;
        float titleRoom = Ui.px(this, getResources().getConfiguration().screenWidthDp - 32f - 38 - 20 + 8 - buttons * (HERO_BUTTON + 8f));
        if (titleWidth <= titleRoom) return r;
        if (placeRoom && titleWidth <= titleRoom + Ui.px(this, 50)) {
            // A narrow screen: the third button takes the place of the picture, not a row of its own.
            logo.setVisibility(View.GONE);
            t.setPadding(0, 0, Ui.dp(this, 8), 0);
            return r;
        }
        // Give large text the full width instead of trapping it between the icons.
        r.removeView(t); t.removeView(name); t.removeView(sub);
        View space = new View(this);
        r.addView(space, 1, new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout header = Ui.column(this);
        header.addView(r, fill()); header.addView(name, fill()); header.addView(sub, fill());
        return header;
    }

    private ImageView logo() {
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int lp = Ui.dp(this, 5);
        logo.setPadding(lp, lp, lp, lp);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[] {0xFFFFDD7A, 0xFFF5A800});
        g.setCornerRadius(Ui.px(this, 12));
        logo.setBackground(g);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return logo;
    }

    private LinearLayout.LayoutParams headButton(int gapDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Ui.dp(this, HERO_BUTTON), Ui.dp(this, HERO_BUTTON));
        l.rightMargin = Ui.dp(this, gapDp);
        return l;
    }

    /** A place added or removed elsewhere changes whether the head offers one more. */
    private void followPlaceRoom(int count) {
        boolean room = count < Prefs.MAX_PLACES;
        if (room == placeRoom) return;
        placeRoom = room;
        page.removeViewAt(0);
        page.addView(header(), 0);
    }

    private void showDate(LocalDate day) {
        String full = Ui.date(day);
        sub.formats(loading ? new String[] {"оновлюю графік…"} : new String[] {full, Ui.shortDate(day)});
        sub.setContentDescription(loading ? null : full);
    }

    // ---- data ------------------------------------------------------------------

    /** all: pulled by hand, every source is asked; else only those not asked a moment ago. */
    private void refresh(boolean all) {
        if (loading) return;
        loading = true;
        render();
        new Thread(() -> {
            List<String> failed = all ? Sync.fetchAndApply(getApplicationContext()) : Sync.refreshOnOpen(getApplicationContext());
            runOnUiThread(() -> {
                loading = false;
                if (isFinishing()) return;
                if (!failed.isEmpty()) Toast.makeText(this, refreshError(failed), Toast.LENGTH_SHORT).show();
                onTick();
                panel.run();
            });
        }).start();
    }

    private String refreshError(List<String> failed) {
        Logic.Place selected = Prefs.place(this, Prefs.current(this));
        if (selected != null && failed.size() == 1 && failed.contains(selected.region)) {
            if (Store.data(this, selected.region) == null) return Logic.FIRST_CHECK_FAILED;
            return "Не вдалося оновити графік";
        }
        List<String> names = new java.util.ArrayList<>();
        for (String id : failed) {
            Logic.Region region = Logic.region(id);
            if (region != null) names.add(region.name);
        }
        return names.isEmpty() ? "Не вдалося оновити графік" : "Не вдалося оновити: " + String.join(", ", names);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void pullToRefresh() {
        int need = Ui.dp(this, 90);
        scroll.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pullFrom = scroll.getScrollY() == 0 ? e.getRawY() : -1;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (pullFrom >= 0 && e.getRawY() - pullFrom > need) {
                        pullFrom = -1;
                        refresh(true);
                    }
                    break;
                default:
                    pullFrom = -1;
            }
            return false;
        });
    }

    private Logic.Place current(List<Logic.Place> places) {
        String id = Prefs.current(this);
        for (Logic.Place p : places) if (p.id.equals(id)) return p;
        return places.get(0);
    }

    private Logic.Now currentNow() {
        List<Logic.Place> places=Prefs.places(this);
        if (places.isEmpty()) return new Logic.Now();
        Logic.Place p=current(places);
        Logic.Data d=Store.data(this,p.region);
        long now=Sync.now();
        return placeNow(p, d, Logic.timeline(d, p.group, Logic.today(now)), Logic.today(now), now);
    }

    /**
     * The screen depends on the minute, the cached files, the places and their settings: when
     * none of these changed since the last drawing, nothing is rebuilt.
     */
    private String state() {
        StringBuilder b = new StringBuilder().append(Logic.today(Sync.now())).append(Logic.index(Logic.today(Sync.now()),Sync.now())).append(loading).append(Prefs.current(this));
        for (Logic.Place p : Prefs.places(this)) {
            Logic.Data d = Store.data(this, p.region);
            Logic.Now n = Logic.now(Logic.timeline(d, p.group, Logic.today(Sync.now())), Logic.today(Sync.now()), Sync.now(), d != null && d.none);
            b.append('|').append(Logic.highlight(n, Prefs.alerts(this, p.id), Sync.now()));
            b.append('|').append(p.id).append(p.name).append(p.region).append(p.group).append(Store.checkedAt(this, p.region))
                    .append(System.identityHashCode(d)).append(Store.stale(this, p.region, Sync.now()))
                    .append(Logic.alertsJson(Prefs.alerts(this, p.id)));
        }
        Logic.Now n = currentNow();
        b.append(n.state).append(n.soon).append(n.change);
        Logic.Place selected = current(Prefs.places(this));
        b.append(Logic.highlight(n,Prefs.alerts(this,selected.id),Sync.now()));
        android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
        b.append(nm.areNotificationsEnabled());
        Logic.Blocked blocked = Sync.blocked(this, selected.id);
        Logic.Event reminder = Sync.nextAlert(this, selected.id, Sync.now());
        b.append(blocked == null ? "" : blocked.reason + blocked.channel).append('|').append(reminder == null ? 0 : reminder.at).append('|');
        Logic.Release r = Updates.offered(this);
        return b.append(r == null ? "" : r.version).append(Updates.known(this)).toString();
    }

    @Override
    void onTick() {
        if (entering || Prefs.places(this).isEmpty()) return;
        if (!state().equals(shown)) {
            int y=scroll.getScrollY(); render(); scroll.post(() -> scroll.scrollTo(0,y));
        } else for (Runnable update : clockUpdates) update.run();
    }

    @Override
    void render() {
        if (body == null) return;
        List<Logic.Place> places = Prefs.places(this);
        if (places.isEmpty()) return;
        shown = state();
        tips.hide();  // its views go with the page
        long now = Sync.now();
        LocalDate base = Logic.today(now);
        followPlaceRoom(places.size());
        showDate(base);
        Logic.Place p = current(places);
        Logic.Data d = Store.data(this, p.region);
        String tl = Logic.timeline(d, p.group, base);
        int cur = Logic.index(base, now);
        float nowRel = cur + (Logic.z(now).getMinute() % 30) / 30f;

        clockUpdates.clear();
        body.removeAllViews();
        Logic.Release update = Updates.offered(this);
        if (update != null) body.addView(updateCard(update), gap(8));
        placesGroup(places, p, d, base, now);
        // no schedule of today: the card of the state would only repeat the grid below it
        if (!Logic.waitingForToday(d, p.group, base)) {
            HeroCard hero = hero(p, d, tl, base, now);
            body.addView(hero, gap(6));
            body.spring(hero, false, 6f, 20f);
            body.air(hero, 6.5f);
        }
        body.addView(scheduleHeading(p, d, now), gap(7));
        if (headingLink != null) fingerRoom(headingLink, body, Ui.dp(this, 44));
        else body.setTouchDelegate(null);
        View schedule = schedule(p, d, base, nowRel);
        body.addView(schedule, gap(8));
        body.spring(schedule, false, 8f, 20f);
        body.addView(actions(p), gap(6));
        View blocked = blockedReminders(p); if (blocked != null) body.addView(blocked, gap(6));
        body.addView(footer(p, placeNow(p, d, tl, base, now).state), fill());
        body.spring(body.getChildAt(0), true, 0f, 5f);  // under the header, before the first section

        // always offered, also beside an existing widget: this is where the other size is added
        boolean offer = android.appwidget.AppWidgetManager.getInstance(this).isRequestPinAppWidgetSupported();
        addWidget.setVisibility(offer ? View.VISIBLE : View.GONE);
        addWidget.setContentDescription("Додати віджет «" + p.name + "» на головний екран");
        if (openList != null) openList.run();
    }

    /** The places and the notice of the chosen place's region right under them: one group, then air. */
    private void placesGroup(List<Logic.Place> places, Logic.Place p, Logic.Data d, LocalDate base, long now) {
        View notice = Notices.strip(this, d, p.region);
        View group = null;
        if (places.size() > 1) {
            group = tiles(places, p, base, now);
            body.addView(group, gap(notice == null ? 16 : 6));
        }
        if (notice != null) {
            body.addView(notice, gap(10));
            group = notice;
        }
        if (group != null) body.spring(group, false, notice == null ? 16f : 10f, 21f);
    }

    /** A newer version on GitHub: what it is, and two ways on. The user decides; "later" hides it. */
    private View updateCard(Logic.Release r) {
        LinearLayout card = Ui.column(this);
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        android.graphics.drawable.GradientDrawable bg = Ui.round(Ui.blend(pal.card, Ui.fade(pal.accent, 0.12f)),
                Ui.px(this, 24));
        bg.setStroke(Ui.dp(this, 1.5f), Ui.fade(pal.accent, 0.7f));
        card.setBackground(bg);

        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_download);
        icon.setColorFilter(pal.accentInk, PorterDuff.Mode.SRC_IN);
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setBackground(Ui.round(pal.accent, Ui.px(this, 100)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        il.rightMargin = Ui.dp(this, 12);
        top.addView(icon, il);
        TextView title = Ui.text(this, 17, Ui.display(this), pal.text);
        title.setText("Нова версія " + r.version);
        top.addView(title, weight());
        card.addView(top, fill());

        TextView text = Ui.text(this, 14, Ui.body(this), pal.muted);
        text.setLineSpacing(0, 1.1f);
        text.setText("У вас " + BuildConfig.VERSION_NAME + ". Нову версію завантажте на сайті й встановіть поверх цієї: місця й налаштування збережуться.");
        text.setPadding(0, Ui.dp(this, 8), 0, 0);
        card.addView(text, fill());

        FlowRow buttons = new FlowRow(this, Ui.dp(this, 8), Ui.dp(this, 8));
        TextView get = Ui.text(this, 15, Ui.heavy(this), pal.accentInk);
        get.setText("Завантажити на сайті ›");
        get.setGravity(Gravity.CENTER);
        get.setMinHeight(Ui.dp(this, 46));
        get.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        get.setBackground(Ui.round(pal.accent, Ui.px(this, 100)));
        get.setOnClickListener(v -> Updates.open(this, Logic.SITE));  // downloaded there, in the browser
        buttons.addView(get);
        TextView what = Ui.text(this, 15, Ui.heavy(this), pal.text);
        what.setText("Що нового");
        what.setGravity(Gravity.CENTER);
        what.setMinHeight(Ui.dp(this, 46));
        what.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        what.setBackground(Ui.outline(pal.line, Ui.px(this, 100), Ui.dp(this, 1.5f)));
        what.setOnClickListener(v -> Updates.open(this, r.page));
        buttons.addView(what);
        // skipped, this version is not offered again; the next one is
        TextView skip = Ui.text(this, 15, Ui.heavy(this), pal.muted);
        skip.setText("Пропустити цю версію");
        skip.setGravity(Gravity.CENTER);
        skip.setMinHeight(Ui.dp(this, 46));
        skip.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        skip.setOnClickListener(v -> {
            Updates.dismiss(this, r.version);
            render();
        });
        buttons.addView(skip);
        LinearLayout.LayoutParams bl = fill();
        bl.topMargin = Ui.dp(this, 14);
        card.addView(buttons, bl);
        return card;
    }

    /** The place grid measures its own cards; optional details in the hero never affect it. */
    private View tiles(List<Logic.Place> places, Logic.Place chosen, LocalDate base, long now) {
        AdaptiveGrid grid = new AdaptiveGrid(this, 2, 6);
        for (Logic.Place place : places) {
            Logic.Data data = Store.data(this, place.region);
            Logic.Now state = Logic.nowWithHistory(Logic.timeline(data, place.group, base), base, now,
                    data != null && data.none, Prefs.knownHistory(this, place, data));
            if (data == null) { state.title = loading ? "Завантажую" : "Графіка немає"; state.big = ""; }
            boolean soon = Logic.highlight(state, Prefs.alerts(this, place.id), now);
            String dayShare = Logic.dayPercent(Logic.day(data, place.group, base), base);
            PlaceTile tile = new PlaceTile(this, pal, place, state, place.id.equals(chosen.id), soon, dayShare);
            if (emergency(data)) tile.emergency();
            tile.setOnClickListener(v -> { Prefs.setCurrent(this, place.id); render(); scroll.smoothScrollTo(0, 0); });
            grid.addView(tile);
        }
        return grid;
    }

    private HeroCard hero(Logic.Place p, Logic.Data d, String tl, LocalDate base, long now) {
        Logic.Now state = placeNow(p, d, tl, base, now);
        String[] next = d == null ? new String[] {"", state.hint, ""} : Logic.heroFuture(state, Logic.lastScheduleDay(d, base), Logic.scheduleAhead(d, p.group, base));
        String label = Logic.autoNamed(p) ? where(p) : p.name + " · " + where(p);
        HeroCard card = new HeroCard(this, pal, label, state, next, Logic.highlight(state, Prefs.alerts(this, p.id), now));
        clockUpdates.add(() -> card.update(currentNow()));
        return card;
    }

    private Logic.Now placeNow(Logic.Place p, Logic.Data d, String tl, LocalDate base, long now) {
        Logic.Now state = Logic.nowWithHistory(tl, base, now, d != null && d.none, Prefs.knownHistory(this, p, d));
        if (d == null) {
            state.title = loading ? "Завантажую графік" : "Графіка немає";
            state.big = "";
            state.hint = loading ? "" : Logic.FIRST_CHECK_FAILED;
        }
        return state;
    }

    private View actions(Logic.Place p) {
        AdaptiveGrid row = new AdaptiveGrid(this, 2, 6);
        Logic.Alerts wanted = Prefs.alerts(this, p.id);
        long now = Sync.now();
        int bellInk = pal.dark ? pal.accent : 0xFF5A4210;
        android.graphics.drawable.Drawable bell = wanted.any()
                ? Ui.toned(this, R.drawable.ic_bell, bellInk, Ui.blend(pal.card, Ui.fade(pal.accent, .35f)), 32, 17)
                : Ui.toned(this, R.drawable.ic_bell_off, pal.quiet, pal.raised, 32, 17);
        TextView alerts = action(Logic.alertsLabel(wanted), alertsAnswer(p, wanted, now), bell, v -> AlertsSheet.show(this, p, this::render));
        if (!wanted.any()) alerts.setTextColor(pal.quiet);
        alerts.setContentDescription("Сповіщення, " + p.name + ": " + Logic.alertsSummary(wanted));
        List<Logic.DayStat> week = Logic.window(Prefs.history(this, p.id), Logic.today(now), 7);
        int share = Logic.statShare(week, Logic.ON);
        float[] days = new float[week.size()];
        for (int i = 0; i < days.length; i++) {
            Logic.DayStat day = week.get(i);
            int all = day.on + day.off + day.maybe;
            days[i] = day.known && all > 0 ? (float) day.on / all : -1;
        }
        android.graphics.drawable.Drawable bars = new Ui.WeekBars(pal, days);
        TextView stats = action("Статистика", share < 0 ? "" : share + "% за тиждень",
                Ui.toned(this, bars, pal.soft(Logic.ON), 32, 17), v -> startActivity(new Intent(this, StatsActivity.class)));
        alerts.setMinimumWidth(Ui.dp(this, 128)); stats.setMinimumWidth(Ui.dp(this, 128));
        row.addView(alerts); row.addView(stats);
        return row;
    }

    private String alertsAnswer(Logic.Place p, Logic.Alerts wanted, long now) {
        if (!wanted.any()) return "";
        Logic.Event next = Sync.nextAlert(this, p.id, now);
        return next == null ? "" : Logic.alertButtonLine(next, now);
    }

    private View blockedReminders(Logic.Place p) {
        Logic.Blocked blocked = Sync.blocked(this, p.id);
        if (blocked == null) return null;
        FitText warning = new FitText(this, 14, 13, 1, Ui.heavy(this), pal.offText).compact(1.1f);
        warning.setText("Сповіщення не прийдуть · Увімкнути ›"); warning.setMinHeight(Ui.dp(this,48));
        warning.setContentDescription("Сповіщення не прийдуть. " + blocked.reason + ". Увімкнути");
        warning.setOnClickListener(v -> startActivity(Sync.unblock(this, blocked)));
        return warning;
    }

    /** The second line answers before the button is touched; without an answer there is none. */
    private TextView action(String text, String answer, android.graphics.drawable.Drawable icon, View.OnClickListener listener) {
        TextView b = new ActionButton(this);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14); b.setTypeface(Ui.heavy(this)); b.setTextColor(pal.text); b.setIncludeFontPadding(false);
        android.text.SpannableString words = new android.text.SpannableString(answer.isEmpty() ? text : text + "\n" + answer);
        if (!answer.isEmpty()) {
            words.setSpan(new android.text.style.RelativeSizeSpan(.89f), text.length(), words.length(), 0);
            words.setSpan(new android.text.style.ForegroundColorSpan(pal.muted), text.length(), words.length(), 0);
        }
        b.setText(words); b.setMinHeight(Ui.dp(this, 48));
        b.setPadding(Ui.dp(this, 7), Ui.dp(this, 6), Ui.dp(this, 7), Ui.dp(this, 6));
        b.setBackground(Ui.card(this, pal, 0));
        b.setCompoundDrawables(icon, null, null, null);  // a tinted disc with the icon, as the rows of settings
        b.setCompoundDrawablePadding(Ui.dp(this, 8));
        b.setOnClickListener(listener);
        return b;
    }

    private View schedule(Logic.Place p, Logic.Data d, LocalDate base, float nowRel) {
        LinearLayout card = Ui.column(this);
        card.setPadding(Ui.dp(this, 11), Ui.dp(this, 2), Ui.dp(this, 11), Ui.dp(this, 3));
        android.graphics.drawable.Drawable bg = Ui.card(this, pal, 0);
        // emergency outages somewhere in the region: the schedule stays, only its edge is red
        if (emergency(d) && bg instanceof android.graphics.drawable.GradientDrawable g) g.setStroke(Ui.dp(this, 1.5f), Ui.fade(pal.off, .75f));
        card.setBackground(bg);
        card.setOnClickListener(v -> tips.hide());  // a touch beside the bars takes the hint away
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);  // and is no button to hear of
        LocalDate tomorrow = base.plusDays(1);
        String today = Logic.day(d, p.group, base);
        String next = Logic.day(d, p.group, tomorrow);
        // one button for the picture of both days, on the first day that has a schedule
        LocalDate shared = null;
        if (today != null) shared = base;
        else if (next != null) shared = tomorrow;
        String what = shareLabel(today != null, next != null);
        day(card, p, base, "Сьогодні", today, nowRel, base.equals(shared) ? what : null);
        LinearLayout.LayoutParams line = fill(); line.height = Ui.dp(this, 1); line.topMargin = Ui.dp(this, 2);
        View divider = divider();
        card.addView(divider, line);
        body.spring(divider, true, 2f, 12f);
        body.spring(divider, false, 0f, 10f);
        day(card, p, tomorrow, "Завтра, " + Logic.shortDate(tomorrow),
                next, -1, tomorrow.equals(shared) ? what : null);
        return card;
    }

    /** What the one share button sends: the days that have a schedule. */
    private static String shareLabel(boolean today, boolean tomorrow) {
        String days = "завтра";
        if (today) days = tomorrow ? "сьогодні й завтра" : "сьогодні";
        return "Поділитися графіком на " + days;
    }

    private static boolean emergency(Logic.Data d) {
        return d != null && Logic.noticeLevel(d.notice) == Logic.NOTICE_EMERGENCY;
    }

    /** The name of a published day opens its intervals; closing them gives the focus back to the name. */
    private void intervals(DayHeader head, Logic.Place p, LocalDate date) {
        head.setTag(date);
        head.openIntervals(pal, trigger -> {
            tips.hide();
            boolean keyboard = trigger.isFocused();
            // the list reads its day anew from the stored schedule: a sync while it is open changes it too
            Runnable[] list = new Runnable[1];
            list[0] = DayIntervals.show(this, p, date, d -> Logic.day(Store.data(this, p.region), p.group, d), () -> body.post(() -> {
                if (openList == list[0]) openList = null;
                // The visible header may have been rebuilt by a sync while the panel was open.
                DayHeader visible = body.findViewWithTag(date);
                if (keyboard && visible != null) visible.restoreKeyboardFocus();
            }));
            openList = list[0];
        });
    }

    /** One section: the day and how much light it has, its bar, the times of its changes. */
    private void day(LinearLayout card, Logic.Place p, LocalDate date, String title, String slots, float nowRel,
                     String share) {
        boolean tomorrow = nowRel < 0;  // only today has a "now" on its bar
        boolean noData = slots == null && Store.data(this, p.region) == null;
        DayHeader head = dayHead(p, date, title, slots, share, tomorrow, noData);
        android.widget.FrameLayout section = new android.widget.FrameLayout(this);
        LinearLayout inner = Ui.column(this);
        inner.addView(head, fill());
        section.addView(inner, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(section, fill());
        if (slots == null) {
            if (tomorrow || noData) return;
            TextView none = Ui.text(this, 14, Ui.body(this), pal.maybeText);
            none.setText(notPublished(p));
            none.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 8));
            inner.addView(none, fill());
            return;
        }
        BarView bar = new BarView(this, pal); bar.set(slots, tomorrow ? -1 : nowRel);
        if (!tomorrow) clockUpdates.add(() -> {
            long time=Sync.now();bar.set(slots,Logic.index(date,time)+(Logic.z(time).getMinute()%30)/30f);
        });
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bar.setOnClickListener(v -> tips.touched(section, bar, slots, date, Prefs.knownHistory(this, p, Store.data(this, p.region))));
        inner.addView(bar, fill());
    }

    /** The day's heading: its name, its light and the share button, or why there is no schedule. */
    private DayHeader dayHead(Logic.Place p, LocalDate date, String title, String slots, String share, boolean tomorrow,
                              boolean noData) {
        String noSchedule = tomorrow && !noData ? Sources.tomorrow(Store.publications(this, p.region), Sync.now()) : "";
        ImageView button = null;
        if (slots != null && share != null) {
            button = iconButton(R.drawable.ic_share, share, v -> Share.send(this, p, date));
            button.setBackground(null);
        }
        String aloud = noData ? title : Logic.describe(title, null);
        DayHeader head = new DayHeader(this, pal, title, slots != null ? Logic.daySummaries(slots, date)
                : java.util.Collections.singletonList(noSchedule), slots != null ? pal.onText : pal.muted, button);
        if (slots == null) head.setContentDescription(noSchedule.isEmpty() ? aloud : title + ": " + noSchedule);
        else intervals(head, p, date);
        return head;
    }

    private String notPublished(Logic.Place p) {
        return Logic.missingSchedule(Store.data(this, p.region), p.group, Logic.today(Sync.now()));
    }

    /** «змінено … ›» of the heading just built, if any: it gets a finger's room from the page around it. */
    private View headingLink;

    /**
     * «ГРАФІК» over the card of both days, and beside it when the schedule was published and checked:
     * one time for both days, as the source publishes them together. A line too long for the row goes under.
     */
    private View scheduleHeading(Logic.Place p, Logic.Data d, long now) {
        headingLink = null;
        TextView label = Ui.text(this, 13, Ui.heavy(this), pal.muted);
        label.setText("ГРАФІК");
        label.setLetterSpacing(0.09f);
        label.setIncludeFontPadding(false);
        if (Build.VERSION.SDK_INT >= 28) label.setAccessibilityHeading(true);
        // a change still news takes the place of «отримано», in yellow, and opens what it moved
        Logic.Changed change = Logic.changeShown(Prefs.change(this, p.id), day -> Logic.day(d, p.group, day), now);
        Sources.Stale stale = Store.stale(this, p.region, now);
        long updated = d != null ? d.updated : 0;
        String line = stale != null ? Sources.line(stale, now) : Logic.checkedLine(Store.checkedAt(this, p.region), updated, change, now);
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        row.setMinimumHeight(Ui.dp(this, 20));
        row.addView(label);
        if (line.isEmpty()) return row;
        FitText time = new FitText(this, 13, 12, 1, Ui.body(this), pal.muted).compact(1.1f);
        time.setText(line);
        if (stale != null) staleLink(time, line, p);
        else if (change != null) changeLink(time, line, p, change);
        // no tick (2026-12-08): an old schedule says so here, a fresh one needs no sign
        android.graphics.Paint words = new android.graphics.Paint(time.getPaint());
        words.setTextSize(Ui.compactSp(this, 12, 1.1f));
        float room = Ui.px(this, getResources().getConfiguration().screenWidthDp - 32f - 12 - 10)
                - label.getPaint().measureText("ГРАФІК") * 1.09f;
        if (words.measureText(line) * (change != null || stale != null ? 1.05f : 1f) <= room) {  // the link is heavier
            // the time at the right edge; the box gives it an exact budget
            android.widget.FrameLayout right = new android.widget.FrameLayout(this);
            right.addView(time, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
            LinearLayout.LayoutParams tl = weight(); tl.leftMargin = Ui.dp(this, 10);
            row.addView(right, tl);
            return row;
        }
        // a narrow screen or large text: the time under the word, whole
        LinearLayout column = Ui.column(this);
        column.addView(row, fill());
        time.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), 0);
        column.addView(time, fill());
        return column;
    }

    /** «не оновлюється з 10:00 ›» in the heading: the line opens which source fails and what to do. */
    private void staleLink(TextView time, String line, Logic.Place p) {
        time.setTextColor(pal.maybeText);
        time.setTypeface(Ui.heavy(this));
        time.setContentDescription("Графік " + line.replace(" ›", "") + ". Докладніше");
        time.setOnClickListener(v -> StaleSheet.show(this, p, () -> refresh(true)));
        time.setGravity(Gravity.CENTER_VERTICAL);
        headingLink = time;
    }

    /** «змінено 12:40 ›» in the heading: yellow and heavier, and the line opens what the change moved. */
    private void changeLink(TextView time, String line, Logic.Place p, Logic.Changed change) {
        android.text.SpannableString words = new android.text.SpannableString(line);
        int at = line.lastIndexOf("змінено");
        words.setSpan(new android.text.style.ForegroundColorSpan(pal.accentText), at, line.length(), 0);
        words.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, line.length(), 0);
        time.setText(words);
        time.setContentDescription(line.substring(0, at).replace(" · ", ". ").replace("перевірено", "Графік перевірено о")
                + "Змінено о " + Logic.hm(change.at) + ". Що змінилося");
        time.setOnClickListener(v -> ChangeSheet.show(this, p, change));
        time.setGravity(Gravity.CENTER_VERTICAL);
        // no taller view (2026-12-09): a 40 dp link moved «ГРАФІК» and the grid against a place without one
        headingLink = time;
    }

    /**
     * A finger's room for a small link without growing its row, so switching places moves nothing: the page
     * around it takes the taps of at least {@code height} centred on the link. The area is measured at the
     * touch, as the link moves with the page above it without a layout of its own.
     */
    static void fingerRoom(View link, ViewGroup owner, int height) {
        owner.setTouchDelegate(new FingerRoom(link, owner, height));
    }

    /** Forwards a gesture that starts inside the link's room to the link, as if it touched its centre. */
    static final class FingerRoom extends android.view.TouchDelegate {
        private final View link;
        private final ViewGroup owner;
        private final int height;
        private boolean targeted;

        FingerRoom(View link, ViewGroup owner, int height) {
            super(new android.graphics.Rect(), link);
            this.link = link;
            this.owner = owner;
            this.height = height;
        }

        android.graphics.Rect area() {
            android.graphics.Rect area = new android.graphics.Rect();
            link.getDrawingRect(area);
            owner.offsetDescendantRectToMyCoords(link, area);
            area.inset(0, -Math.max(0, height - area.height()) / 2);
            return area;
        }

        private boolean inPage() {
            for (android.view.ViewParent at = link.getParent(); at != null; at = at.getParent()) {
                if (at == owner) return link.getVisibility() == View.VISIBLE;
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent event) {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                targeted = inPage() && area().contains((int) event.getX(), (int) event.getY());
            }
            if (!targeted) return false;
            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                targeted = false;
            }
            android.view.MotionEvent copy = android.view.MotionEvent.obtain(event);
            copy.setLocation(link.getWidth() / 2f, link.getHeight() / 2f);
            boolean handled = link.dispatchTouchEvent(copy);
            copy.recycle();
            return handled;
        }
    }

    /**
     * The help on a lamp that differs from the schedule, and the version: a newer one, even skipped,
     * is a tap away; otherwise the tap opens what each version brought.
     */
    private View footer(Logic.Place p, int state) {
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        FitText help = new FitText(this, 14, 13, 1, Ui.heavy(this), pal.accentText).compact(1.1f);
        help.setText(Logic.helpTitle(state) + "? ›");
        help.setGravity(Gravity.CENTER_VERTICAL);
        help.setMinHeight(Ui.dp(this, 44));
        help.setOnClickListener(v -> AlertsSheet.help(this, p));
        box.addView(help, fill());
        String known = Updates.known(this);
        FitText version = new FitText(this, 13, 12, 1, Ui.body(this), pal.muted).compact(1.1f);
        String line = Logic.versionLine(BuildConfig.VERSION_NAME, known);
        if (known != null && Logic.newer(known, BuildConfig.VERSION_NAME)) {
            android.text.SpannableString words = new android.text.SpannableString(line);
            int at = line.indexOf(" · ") + 3;
            words.setSpan(new android.text.style.ForegroundColorSpan(pal.accentText), at, line.length(), 0);
            words.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, line.length(), 0);
            version.setText(words);
            version.setMinHeight(Ui.dp(this, 44));
            version.setOnClickListener(v -> {
                Updates.undismiss(this);
                render();
                scroll.smoothScrollTo(0, 0);
            });
        } else {
            version.setText(line);
            version.setMinHeight(Ui.dp(this, 44));
            version.setOnClickListener(v -> Updates.open(this, Logic.CHANGELOG));
        }
        version.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams vl = fill(); vl.topMargin = Ui.dp(this, 4); vl.bottomMargin = Ui.dp(this, 8);
        box.addView(version, vl);
        return box;
    }

    // First start: notifications (Android 13+), then exemption from battery saving so the
    // widget and notifications keep working on Samsung and Xiaomi.
    private void askNotifications() {
        // asked once: after a refusal the main screen keeps its own line with the way to allow them
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && Prefs.once(this, "asked_notifications")) {
            BottomSheet.ask(this, "Сповіщення про світло",
                    "Дозвольте сповіщення, щоб знати заздалегідь про вимкнення й увімкнення світла.",
                    new BottomSheet.Choice("Продовжити", () -> requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1)),
                    new BottomSheet.Choice("Пізніше", this::askBattery));
        } else {
            askBattery();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        Sync.deliverDue(getApplicationContext());
        askBattery();
    }

    private void openBattery() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException ignored) {
            // some devices hide this screen
        }
    }

    private void askBattery() {
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) return;
        if (!Prefs.once(this, "asked_battery")) return;
        try {
            BottomSheet.ask(this, "Вчасні сповіщення",
                    "Дозвольте фонову роботу без обмежень батареї, щоб сповіщення могли приходити із вимкненим екраном.",
                    new BottomSheet.Choice("Відкрити налаштування", this::openBattery),
                    new BottomSheet.Choice("Пізніше", () -> { }));
        } catch (Exception ignored) {
            // some builds hide the dialog; notifications then may come a little late
        }
    }
}
