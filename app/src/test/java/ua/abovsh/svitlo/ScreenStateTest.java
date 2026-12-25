package ua.abovsh.svitlo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import java.io.File;
import java.io.FileNotFoundException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.json.JSONObject;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

/** Screens and widgets left open while the hour, the day, the schedule or the settings change; what was chosen survives. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ScreenStateTest extends ScreenFixture {
    private static final int WIDGET = 101;
    // ---- what is open follows the clock and the settings ---------------------------------

    @Test
    public void theBulbOfAPlaceInSettingsFollowsTheClock() throws Exception {
        clock(10, 0);
        publish(cut(21, 23), null);
        try (var host = Robolectric.buildActivity(SettingsActivity.class).setup()) {
            BulbView bulb = find(root(host.get()), BulbView.class, b -> true);
            assertEquals(Logic.ON, (int) ReflectionHelpers.getField(bulb, "state"));
            host.pause().stop();
            clock(10, 31);
            host.restart().start().resume();
            bulb = find(root(host.get()), BulbView.class, b -> true);
            assertEquals(Logic.OFF, (int) ReflectionHelpers.getField(bulb, "state"));
        }
    }

    @Test
    public void thePreviewOfAQueueMovesToTheNewDay() throws Exception {
        clock(23, 58);
        publish(cut(24, 26), ALL_LIGHT);
        try (var host = Robolectric.buildActivity(SetupActivity.class, editor()).setup()) {
            settle(host.get());
            assertTrue(find(root(host.get()), DayHeader.class, h -> true).getContentDescription().toString().contains("12:00"));
            host.pause().stop();
            clock(at(23, 59) + 120);
            host.restart().start().resume();
            assertEquals("Сьогодні: без вимкнень", find(root(host.get()), DayHeader.class, h -> true).getContentDescription().toString());
        }
    }

    @Test
    public void anOpenDayFollowsTheEveningBeforeIt() throws Exception {
        clock(21, 0);
        publish(ALL_LIGHT, "33" + "1".repeat(46));
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            Function<LocalDate, String> source = d -> Logic.day(Store.data(context, REGION), QUEUE, d);
            Runnable follow = DayIntervals.show(host.get(), home, DAY.plusDays(1), source, () -> { });
            assertNotNull(words(sheet(), "Можливе вимкнення"));
            clock(21, 1);
            publish(cut(46, 48), "33" + "1".repeat(46));
            follow.run();
            assertNotNull(words(sheet(), "Можливе увімкнення"));
            ShadowDialog.getLatestDialog().dismiss();
        }
    }

    @Test
    public void theMainScreenSaysAtOnceThatNotificationsWillNotCome() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        context.getSystemService(NotificationManager.class)
                .createNotificationChannel(new NotificationChannel(Sync.CH_QUIET, "Quiet", NotificationManager.IMPORTANCE_NONE));
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertNull(words(root(host.get()), "Сповіщення не прийдуть"));
            host.pause();
            clock(10, 1);
            Prefs.setFlag(context, "quiet", true);
            host.resume();
            assertNotNull(words(root(host.get()), "Сповіщення не прийдуть"));
        }
    }

    @Test
    public void theNextReminderOnTheButtonMovesOn() throws Exception {
        clock(10, 14);
        publish(cut(21, 23), null);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            clock(10, 15);
            host.get().onTick();
            assertNotNull(words(root(host.get()), "наступне о 10:15"));
            Sync.fireDue(context);
            Sync.apply(context);
            clock(10, 16);
            host.get().onTick();
            assertNotNull(words(root(host.get()), "наступне о 11:15"));
        }
    }

    @Test
    public void aMinuteThatChangesNothingRebuildsNothing() throws Exception {
        clock(10, 1);
        publish(cut(30, 32), null);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            DayHeader day = find(root(host.get()), DayHeader.class, h -> true);
            clock(10, 2);
            host.get().onTick();
            assertSame("the same views, with the focus and the scroll of the person", day, find(root(host.get()), DayHeader.class, h -> true));
            publish(cut(28, 32), null);
            clock(10, 3);
            host.get().onTick();
            assertNotSame("a new schedule is drawn", day, find(root(host.get()), DayHeader.class, h -> true));
        }
    }

    @Test
    public void theHoursOpenedFromTheMainScreenFollowANewSchedule() throws Exception {
        clock(10, 0);
        publish(cut(30, 32), null);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            find(root(host.get()), DayHeader.class, View::hasOnClickListeners).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            assertNotNull(spoken(sheet(), "15:00–16:00. Світла немає"));
            publish(cut(36, 40), null);
            clock(10, 1);
            host.get().onTick();
            assertNull(spoken(sheet(), "15:00–16:00. "));
            assertNotNull(spoken(sheet(), "18:00–20:00. Світла немає"));
        }
    }

    /** Checked in the background or by an alarm: the screen on view does not wait for its next minute. */
    @Test
    public void aCheckRedrawsTheScreenOnView() throws Exception {
        clock(10, 0);
        publish(cut(30, 32), null);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            assertNotNull(words(root(host.get()), "15:00"));
            publish(cut(36, 40), null);
            Sync.apply(context);
            shadowOf(Looper.getMainLooper()).idle();
            assertNull(words(root(host.get()), "15:00"));
            assertNotNull(words(root(host.get()), "18:00"));
        }
    }

    /** The queue, the name and the light may all be the same in the new region. */
    @Test
    public void aNewRegionAloneIsShownAtOnce() throws Exception {
        clock(10, 0);
        emergency("kyiv_region");
        emergency("lviv");
        home.region = "kyiv_region";
        Logic.Place work = place(WORK, "Майстерня");
        work.region = "lviv";
        Prefs.savePlaces(context, List.of(home, work));
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            host.get().onTick();  // both regions are checked: nothing else can redraw the screen
            assertNull(spoken(root(host.get()), "Дім · Львівська область"));
            home.region = "lviv";
            Prefs.savePlaces(context, List.of(home, work));
            host.get().onTick();
            assertNotNull(spoken(root(host.get()), "Дім · Львівська область"));
        }
    }

    /** A check at 10:15 and a reminder at 10:20 wake the phone once: the reminder asks the sources too. */
    @Test
    public void aReminderSoonAfterACheckTakesItsPlace() throws Exception {
        clock(10, 0);
        publish(cut(21, 23), null);
        Logic.Alerts alerts = Logic.newPlaceAlerts();
        alerts.leadOff = 10;
        Prefs.setAlerts(context, HOME, alerts);
        Sync.apply(context);
        assertEquals(List.of(at(10, 20)), alarms());
        alerts.leadOff = 0;  // at 10:30: later than the next picture, the check keeps its time
        Prefs.setAlerts(context, HOME, alerts);
        Sync.apply(context);
        assertEquals(List.of(at(10, 15), at(10, 30)), alarms());
    }

    private List<Long> alarms() {
        return shadowOf(context.getSystemService(AlarmManager.class)).getScheduledAlarms().stream()
                .map(alarm -> alarm.triggerAtTime / 1000).sorted().toList();
    }

    // ---- what was chosen survives the app being closed by the phone -----------------------

    @Test
    public void anUnsavedPlaceSurvivesRecreation() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        try (var host = Robolectric.buildActivity(SetupActivity.class, editor()).setup()) {
            words(root(host.get()), "1.2").performClick();
            find(root(host.get()), EditText.class, e -> true).setText("Майстерня");
            host.recreate();
            assertEquals("Майстерня", find(root(host.get()), EditText.class, e -> true).getText().toString());
            assertNotNull(words(root(host.get()), "Майстерня"));
            words(root(host.get()), "Зберегти").performClick();
            // the history of the old queue still goes only after a confirmation
            assertEquals(QUEUE, Prefs.place(context, HOME).group);
            PanelsAndWordsTest.press(ShadowDialog.getLatestDialog(), "Змінити");
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(SECOND_QUEUE, Prefs.place(context, HOME).group);
            assertEquals("Майстерня", Prefs.place(context, HOME).name);
        }
    }

    /** The statistics and the last change are of one queue: a new name keeps them, a new queue does not. */
    @Test
    public void aNewNameKeepsTheHistoryAndANewQueueStartsItsOwn() throws Exception {
        clock(10, 0);
        publish(cut(20, 24), null);
        LocalDate yesterday = DAY.minusDays(1);
        Prefs.saveHistory(context, HOME, new HashMap<>(Map.of(yesterday, cut(2, 6))));
        Prefs.setNotes(context, HOME, "old");
        try (var host = Robolectric.buildActivity(SetupActivity.class, editor()).setup()) {
            find(root(host.get()), EditText.class, e -> true).setText("Майстерня");
            words(root(host.get()), "Зберегти").performClick();
        }
        assertEquals("Майстерня", Prefs.place(context, HOME).name);
        assertEquals(cut(2, 6), Prefs.history(context, HOME).get(yesterday));
        assertEquals("old", Prefs.notes(context, HOME));
        try (var host = Robolectric.buildActivity(SetupActivity.class, editor()).setup()) {
            words(root(host.get()), "1.2").performClick();
            words(root(host.get()), "Зберегти").performClick();
            PanelsAndWordsTest.press(ShadowDialog.getLatestDialog(), "Змінити");
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertEquals(SECOND_QUEUE, Prefs.place(context, HOME).group);
        assertNull(Prefs.history(context, HOME).get(yesterday));
        assertEquals("", Prefs.notes(context, HOME));
    }

    @Test
    public void theChosenRegionOfANewPlaceSurvivesRecreation() throws Exception {
        clock(10, 0);
        try (var host = Robolectric.buildActivity(SetupActivity.class).setup()) {
            View lviv = find(root(host.get()), TextView.class, t -> "Львівська область".contentEquals(t.getContentDescription() == null ? "" : t.getContentDescription()));
            lviv.performClick();
            words(root(host.get()), "3.1").performClick();
            host.recreate();
            assertEquals("lviv", ReflectionHelpers.getField(host.get(), "region"));
            assertEquals("GPV3.1", ReflectionHelpers.getField(host.get(), "group"));
        }
    }

    @Test
    public void theComparedPlaceAndPeriodOfStatisticsSurviveRecreation() {
        clock(10, 0);
        Logic.Place work = place(WORK, "Майстерня");
        work.group = SECOND_QUEUE;
        Prefs.savePlaces(context, List.of(home, work));
        Map<LocalDate, String> light = new HashMap<>();
        Map<LocalDate, String> dark = new HashMap<>();
        for (int i = 0; i <= 28; i++) {
            light.put(DAY.minusDays(i), ALL_LIGHT);
            dark.put(DAY.minusDays(i), cut(36, 48));
        }
        Prefs.saveHistory(context, HOME, light);
        Prefs.saveHistory(context, WORK, dark);
        try (var host = Robolectric.buildActivity(StatsActivity.class).setup()) {
            spoken(root(host.get()), "Майстерня").performClick();
            spoken(root(host.get()), "Графік за 4 тижні").performClick();
            String before = find(root(host.get()), StatsChart.class, c -> true).getContentDescription().toString();
            assertTrue(before, before.contains("18 год"));
            host.recreate();
            assertEquals(before, find(root(host.get()), StatsChart.class, c -> true).getContentDescription().toString());
        }
    }

    @Test
    public void aPlaceAddedBeforeMidnightKeepsItsFirstDay() throws Exception {
        clock(23, 58);
        publish(cut(24, 26), null);
        Prefs.savePlaces(context, List.of());
        try (var host = Robolectric.buildActivity(SetupActivity.class).setup()) {
            find(root(host.get()), TextView.class, t -> "Івано-Франківська область".contentEquals(t.getContentDescription() == null ? "" : t.getContentDescription())).performClick();
            words(root(host.get()), "1.1").performClick();
            words(root(host.get()), "Почати").performClick();
        }
        Logic.Place added = Prefs.places(context).get(0);
        assertEquals(cut(24, 26), Prefs.history(context, added.id).get(DAY));
    }

    /** A file may bring tomorrow while the queue has no hours for today: both days stand there, each as it is. */
    @Test
    public void tomorrowIsShownWithoutAScheduleForToday() throws Exception {
        clock(20, 0);
        keep(REGION, new JSONObject().put("region", REGION).put("updated", Long.toString(Sync.now())).put("days", new JSONObject()
                .put(DAY.toString(), new JSONObject().put("1.2", ALL_LIGHT))
                .put(DAY.plusDays(1).toString(), new JSONObject().put("1.1", cut(20, 26)).put("1.2", ALL_LIGHT))));
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            assertNotNull("the name of tomorrow", find(root(host.get()), DayHeader.class, head -> DAY.plusDays(1).equals(head.getTag())));
            assertNotNull("its hours", find(root(host.get()), BarView.class, bar -> cut(20, 26).equals(ReflectionHelpers.getField(bar, "slots"))));
        }
    }

    /** A new version is downloaded on the app's own site, not on a page of the code. */
    @Test
    public void theNewVersionIsTakenFromTheSiteOfTheApp() throws Exception {
        org.junit.Assume.assumeFalse("a test build is never updated from here", BuildConfig.IS_RC);
        clock(10, 0);
        publish(ALL_LIGHT, null);
        context.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE).edit().putString("upd_version", "99.0.0").commit();
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            while (shadowOf(host.get()).getNextStartedActivity() != null) shadowOf(android.os.Looper.getMainLooper()).idle();
            words(root(host.get()), "Завантажити на сайті").performClick();
            assertEquals(Logic.SITE, String.valueOf(shadowOf(host.get()).getNextStartedActivity().getData()));
        }
    }

    /** The card of the state names its place, also when it is the only one. */
    @Test
    public void theCardOfTheStateNamesItsPlace() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            assertNotNull(words(find(root(host.get()), HeroCard.class, card -> true), "Дім"));
        }
    }

    /** The last place is deleted while the main screen waits behind: a late answer must not draw a screen of no place. */
    @Test
    public void theMainScreenWithoutPlacesLeadsToTheFirstSetup() throws Exception {
        clock(10, 0);
        publish(cut(24, 26), null);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            host.pause();
            Prefs.savePlaces(context, List.of());
            host.get().render();
            assertFalse(host.get().isFinishing());
            host.resume();
            assertTrue(host.get().isFinishing());
            assertEquals(SetupActivity.class.getName(), shadowOf(host.get()).getNextStartedActivity().getComponent().getClassName());
        }
    }

    /** A panel left open while the phone lay in a pocket says what is true now, not what was true then. */
    private void leftOpen(Consumer<MainActivity> panel) throws Exception {
        clock(10, 0);
        publish(cut(30, 32), null);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            panel.accept(host.get());
            String before = said(sheet());
            host.pause();
            clock(15, 10);
            host.resume();
            settle(host.get());
            String after = said(sheet());
            assertNotEquals(before, after);
            panel.accept(host.get());
            assertEquals(said(sheet()), after);
        }
    }

    @Test
    public void openNotificationSettingsNameTheReminderStillAhead() throws Exception {
        leftOpen(a -> AlertsSheet.show(a, home, () -> { }));
    }

    @Test
    public void anOpenHelpFollowsTheSchedule() throws Exception {
        leftOpen(a -> AlertsSheet.help(a, home));
    }

    @Test
    public void thePanelOfASilentSourceLeavesWhenTheScheduleIsRenewed() throws Exception {
        clock(6, 0);
        publish(cut(30, 32), null);
        clock(10, 0);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            StaleSheet.show(host.get(), home, () -> { });
            var panel = ShadowDialog.getLatestDialog();
            assertNotNull(words(sheet(), "Графік не оновлюється"));
            clock(10, 1);
            host.get().onTick();
            assertTrue(panel.isShowing());
            host.pause();
            publish(cut(30, 32), null);
            host.resume();
            settle(host.get());
            assertFalse(panel.isShowing());
        }
    }

    /** The oblenergo takes its words back while a person reads them: an emergency that is over is not left on view. */
    @Test
    public void thePanelOfANoticeFollowsTheOblenergo() throws Exception {
        clock(10, 0);
        home.region = "kyiv_region";
        Prefs.savePlaces(context, List.of(home));
        emergency(home.region);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            Notices.show(host.get(), home.region);
            var panel = ShadowDialog.getLatestDialog();
            assertTrue(said(sheet()).contains("Діють екстрені відключення."));
            host.pause();
            clock(12, 0);
            notice(home.region, "Діють графіки погодинних відключень.");
            host.resume();
            settle(host.get());
            assertTrue(panel.isShowing());
            assertFalse(said(sheet()), said(sheet()).contains("екстрені"));
            assertTrue(said(sheet()).contains("станом на 12:00"));
            host.pause();
            notice(home.region, "");
            host.resume();
            settle(host.get());
            assertFalse("nothing is said any more", panel.isShowing());
        }
    }

    /** The mark of now on the open changes moves with the clock, as it does on every other grid. */
    @Test
    public void theOpenChangesFollowTheClock() throws Exception {
        clock(10, 0);
        publish(cut(30, 32), null);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            ChangeSheet.show(host.get(), home, Logic.changed(DAY + "|" + cut(30, 32) + "|" + cut(34, 36) + "|" + at(9, 50) + "|26", DAY, at(10, 0)));
            Bitmap before = grid();
            host.pause();
            clock(14, 0);
            host.resume();
            settle(host.get());
            assertFalse(before.sameAs(grid()));
        }
    }

    private static Bitmap grid() {
        View bar = find(sheet(), BarView.class, v -> true);
        bar.measure(View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        bar.layout(0, 0, bar.getMeasuredWidth(), bar.getMeasuredHeight());
        Bitmap out = Bitmap.createBitmap(bar.getWidth(), bar.getHeight(), Bitmap.Config.ARGB_8888);
        bar.draw(new android.graphics.Canvas(out));
        return out;
    }

    // ---- widgets ------------------------------------------------------------------------

    private void widget(String place) {
        AppWidgetProviderInfo info = new AppWidgetProviderInfo();
        info.provider = new ComponentName(context, LightWidget.class);
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(WIDGET, info);
        Prefs.setWidgetChoice(context, WIDGET, place);
    }

    @Test
    public void theLineOfTheSmallWidgetMovesWithEveryCheck() throws Exception {
        clock(10, 0);
        publish(cut(20, 24), null);
        String start = widgetKey(180, 70);
        clock(10, 10);
        assertEquals("nothing to redraw between the checks", start, widgetKey(180, 70));
        clock(10, 15);
        String later = widgetKey(180, 70);
        assertNotEquals(start, later);
        clock(11, 15);
        assertNotEquals(later, widgetKey(180, 70));
    }

    /** The hour and the schedule stay, the letters grow: the picture on the launcher has to follow them. */
    @Test
    public void largerLettersRedrawTheWidgetAtOnce() throws Exception {
        clock(10, 0);
        publish(cut(20, 24), null);
        widget(HOME);
        Sync.renderWidgets(context, Sync.now());
        Bitmap before = widgetPicture();
        RuntimeEnvironment.setFontScale(1.3f);
        Sync.renderWidgets(context, Sync.now());
        assertFalse("the same picture in larger letters", before.sameAs(widgetPicture()));
    }

    private Bitmap widgetPicture() {
        ImageView picture = shadowOf(AppWidgetManager.getInstance(context)).getViewFor(WIDGET).findViewById(R.id.w_img);
        return ((BitmapDrawable) picture.getDrawable()).getBitmap();
    }

    @Test
    public void aWidgetWithoutALineIsNotRedrawnForTheTimeAlone() throws Exception {
        clock(10, 1);
        publish(ALL_LIGHT, ALL_LIGHT);
        assertEquals(-1f, Logic.progress(WidgetArt.model(context, Sync.now(), HOME).now, Sync.now()), 0f);
        String start = widgetKey(180, 70);
        clock(10, 46);
        assertEquals(start, widgetKey(180, 70));
    }

    private String widgetKey(int width, int height) {
        return WidgetArt.key(context, WidgetArt.model(context, Sync.now(), HOME), Sync.now(), width, height);
    }

    @Test
    public void theSignOnTheWidgetOpensTheNoticeOfTheNewRegion() throws Exception {
        clock(10, 0);
        Logic.Place work = place(WORK, "Майстерня");
        work.region = "kyiv_region";
        home.region = "kyiv_region";
        Prefs.savePlaces(context, List.of(home, work));
        emergency("kyiv_region");
        widget(HOME);
        Sync.apply(context);
        assertEquals("kyiv_region", noticeOfWidget());
        home.region = "dnipro";
        emergency("dnipro");
        Prefs.putPlace(context, home);
        Sync.apply(context);
        assertEquals("dnipro", noticeOfWidget());
    }

    /** A line of thanks from DTEK is no emergency: the widget has no sign for it and its touch opens the app as usual. */
    @Test
    public void onlyAnEmergencyIsMarkedOnTheWidget() throws Exception {
        clock(10, 0);
        home.region = "kyiv_region";
        Prefs.savePlaces(context, List.of(home));
        widget(HOME);
        notice(home.region, "");
        Sync.apply(context);
        Bitmap plain = widgetPicture();
        notice(home.region, "Дякуємо, що ощадливо споживаєте електроенергію.");
        assertNotEquals("the notice is stored", "", Store.data(context, home.region).notice);
        Sync.apply(context);
        assertTrue(plain.sameAs(widgetPicture()));
        emergency(home.region);
        Sync.apply(context);
        assertFalse(plain.sameAs(widgetPicture()));
    }

    private void emergency(String region) throws Exception {
        notice(region, "Діють екстрені відключення.");
    }

    private void notice(String region, String text) throws Exception {
        JSONObject hours = new JSONObject();
        for (int h = 1; h <= 24; h++) hours.put(Integer.toString(h), "yes");
        keep(region, new JSONObject().put("lastUpdated", Sync.now())
                .put("attention", new JSONObject().put("text", text))
                .put("fact", new JSONObject().put("data", new JSONObject().put(Long.toString(at(0, 0)), new JSONObject().put(QUEUE, hours)))));
    }

    private String noticeOfWidget() {
        PendingIntent touch = PendingIntent.getActivity(context, 20_000 + WIDGET,
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE);
        return shadowOf(touch).getSavedIntent().getStringExtra(MainActivity.EXTRA_NOTICE);
    }

    @Test
    public void theWidgetOfARemovedPlaceAsksForNoChecks() throws Exception {
        clock(10, 0);
        Prefs.savePlaces(context, List.of(home, place(WORK, "Майстерня")));
        Logic.Alerts none = new Logic.Alerts();
        none.off = false;
        none.on = false;
        Prefs.setAlerts(context, HOME, none);
        publish(ALL_LIGHT, null);
        widget(WORK);
        Prefs.removePlace(context, WORK);
        Sync.apply(context);
        assertEquals(6 * 3600_000L, context.getSystemService(JobScheduler.class).getPendingJob(Sync.JOB_PERIODIC).getIntervalMillis());
        assertEquals(at(16, 0) * 1000, shadowOf(context.getSystemService(AlarmManager.class)).peekNextScheduledAlarm().triggerAtTime);
        // a widget of a place that is still there brings the usual checks back
        Prefs.setWidgetChoice(context, WIDGET, HOME);
        Sync.apply(context);
        assertEquals(15 * 60_000L, context.getSystemService(JobScheduler.class).getPendingJob(Sync.JOB_PERIODIC).getIntervalMillis());
    }

    @Test
    public void theWidgetSaysThatThePossibleOutageIsTomorrow() throws Exception {
        clock(20, 0);
        publish(ALL_LIGHT, "1".repeat(44) + "33" + "11");
        String spoken = WidgetArt.describe(WidgetArt.model(context, Sync.now(), HOME));
        assertTrue(spoken, spoken.contains("до 22:00 завтра"));
        assertTrue(spoken, spoken.contains("Завтра можливе вимкнення 22:00–23:00"));
    }

    // ---- sharing ------------------------------------------------------------------------

    private Uri shared(Activity host, Logic.Place place) {
        Share.send(host, place, DAY);
        Intent send = shadowOf(host).getNextStartedActivity().getParcelableExtra(Intent.EXTRA_INTENT);
        return send.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    private static byte[] read(ShareProvider provider, Uri uri) throws Exception {
        try (var in = new ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(uri, "r"))) {
            return in.readAllBytes();
        }
    }

    @Test
    public void everySharedPictureKeepsItsOwnAddress() throws Exception {
        clock(10, 0);
        publish(cut(24, 26), null);
        Logic.Place work = place(WORK, "Майстерня");
        work.group = SECOND_QUEUE;
        Prefs.savePlaces(context, List.of(home, work));
        Activity host = Robolectric.buildActivity(Activity.class).setup().get();
        ShareProvider provider = Robolectric.buildContentProvider(ShareProvider.class).create().get();
        Uri first = shared(host, home);
        byte[] picture = read(provider, first);
        Uri second = shared(host, work);
        assertNotEquals(first, second);
        assertArrayEquals(picture, read(provider, first));
        assertEquals("image/png", provider.getType(first));
        for (String other : List.of("schedule.part", "..%2Fsecret.png", "0".repeat(32) + ".png")) {
            Uri wrong = Uri.parse("content://" + ShareProvider.AUTHORITY + "/" + other);
            assertNull(provider.getType(wrong));
            assertNull(provider.query(wrong, null, null, null, null));
            org.junit.Assert.assertThrows(FileNotFoundException.class, () -> provider.openFile(wrong, "r"));
        }
        // a picture of the day before is not kept for ever
        File dir = new File(context.getCacheDir(), "share");
        for (File f : dir.listFiles()) assertTrue(f.setLastModified((at(10, 0) - 2 * 86_400) * 1000));
        Uri third = shared(host, home);
        assertEquals(1, dir.listFiles().length);
        assertArrayEquals(picture, read(provider, third));
    }
}
