package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Dialog;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@Config(instrumentedPackages = "ua.abovsh.svitlo", shadows = CanvasGeometry.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReviewAndroidTest extends AndroidRegressionFixture {
    private static final String PLACE = "p1";
    private static final String SECOND = "p2";
    private static final String EMERGENCY = "Діють екстрені відключення.";
    private static final String CALM = "Екстрені відключення не оголошено";
    private static final String CITY_NOTICE = "Екстрені відключення в місті";
    private static final String DAY_TOTAL = "За добу";
    private static final String STATE_PREFS = "feed_state";

    @Test public void tomorrowPublicationRollsOverSilentlyThenExpires() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Prefs.savePlaces(context, List.of(place(PLACE, "Майстерня")));
        Prefs.setAlerts(context, PLACE, Logic.newPlaceAlerts());
        Logic.Data after = new Logic.Data();
        after.days.put(DAY.plusDays(1), Map.of(QUEUE, ALL_LIGHT));
        Sync.notifyNotes(context, REGION, new Logic.Data(), after, NOW);
        assertEquals("Графік на завтра", title(publication()));
        setTime(DAY.plusDays(1), 0, 0);
        Sync.apply(context);
        Notification today = publication();
        assertEquals("Графік на сьогодні · 21 листопада", title(today));
        assertTrue((today.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0);
        setTime(DAY.plusDays(2), 0, 0);
        Sync.apply(context);
        assertNull(publication());
    }

    @Test public void notificationsKeepTheEarlierCountdownUntilItsEvent() throws Exception {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Prefs.savePlaces(context, List.of(place(PLACE, "Майстерня")));
        Logic.Alerts alerts = new Logic.Alerts();
        alerts.leadOff = 60;
        alerts.leadOn = 60;
        Prefs.setAlerts(context, PLACE, alerts);
        putFeed(REGION, feed(DAY, "1".repeat(22) + "0" + "1".repeat(25)), NOW);
        int id = Logic.noticeSlot(PLACE, true);
        assertEquals(setTime(DAY, 10, 0), Sync.now());
        Sync.fireDue(context);
        assertTrue(title(activeNotice(id)), title(activeNotice(id)).endsWith("Вимкнуть світло"));
        setTime(DAY, 10, 35);
        Sync.fireDue(context);
        assertTrue(title(activeNotice(id)), title(activeNotice(id)).endsWith("Вимкнуть світло"));
        setTime(DAY, 11, 0);
        Sync.fireDue(context);
        Notification restoration = activeNotice(id);
        assertTrue(title(restoration).endsWith("Увімкнуть світло"));
        assertTrue(restoration.extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith("11:30"));
    }

    @Test public void settingsExplainsIndependentNoticesAndPolling() {
        Prefs.savePlaces(context, List.of(place(PLACE, "Майстерня")));
        try (var controller = Robolectric.buildActivity(SettingsActivity.class).setup()) {
            View view = controller.get().findViewById(android.R.id.content);
            assertText(view, "Для кожного місця графік і нагадування показуються окремо; нове сповіщення того самого виду замінює попереднє. Поки є віджет або сповіщення, графік перевіряється приблизно кожні 10 хвилин через Wi-Fi і кожні 15 через мобільний інтернет.");
        }
    }

    @Test public void missingMeasurementIsDistinctFromZeroDelay() {
        assertTrue(Report.details(context).contains("Остання затримка сповіщення: нагадувань ще не було"));
        Prefs.reminderTiming(context, NOW, NOW);
        assertTrue(Report.details(context).contains("Остання затримка сповіщення: 0 с"));
    }

    @Test public void runningIntervalCountsPastMidnightAndKeepsCountingOnTheNextTick() {
        setTime(DAY, 23, 30);
        Logic.Place place = place(PLACE, "Майстерня");
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            DayIntervals.show(host.get(), place, DAY, d -> d.equals(DAY)
                    ? "1".repeat(44) + "0000" : "0000" + "1".repeat(44), () -> {});
            Dialog sheet = ShadowDialog.getLatestDialog();
            View root = sheet.findViewById(android.R.id.content);
            assertText(root, "Зараз · ще 2 год 30 хв");
            assertSpoken(root, "Зараз, ще 2 год 30 хв");
            shadowOf(Looper.getMainLooper()).idleFor(61, TimeUnit.SECONDS);
            assertText(root, "Зараз · ще 2 год 29 хв");
            sheet.dismiss();
        }
    }

    @Test public void refreshIsKeptAtAnEarlierStateChange() throws Exception {
        Logic.Place place = place(PLACE, "Майстерня");
        Prefs.savePlaces(context, List.of(place));
        Logic.Alerts alerts = new Logic.Alerts();
        alerts.off = false;
        Prefs.setAlerts(context, PLACE, alerts);
        putFeed(REGION, feed(DAY, "1".repeat(20) + "0" + "1".repeat(27)), NOW - 600);
        long now = setTime(DAY, 9, 50);
        Sync.armRefresh(context, now);
        assertEquals(NOW * 1000, shadowOf(context.getSystemService(AlarmManager.class)).getNextScheduledAlarm().triggerAtTime);
    }

    @Test public void widgetAnnouncesCertainAndPossibleIntervalsSeparately() {
        WidgetArt.Model model = widget();
        model.tl = ALL_LIGHT + "1".repeat(16) + "0000" + "1".repeat(16) + "33" + "1".repeat(10);
        assertTrue(WidgetArt.describe(model), WidgetArt.describe(model).contains(
                "Завтра без світла 08:00–10:00. Можливе вимкнення 18:00–19:00"));
    }

    @Test public void everyWidgetKeyChangesWhenOnlyTomorrowSpeechChanges() {
        WidgetArt.Model model = widget();
        model.tl = ALL_LIGHT + "1".repeat(36) + "0000" + "1".repeat(8);
        for (int[] size : List.of(new int[] {110, 40}, new int[] {300, 70}, new int[] {360, 190})) {
            String before = WidgetArt.key(context, model, NOW, size[0], size[1]);
            model.tl = ALL_LIGHT + "1".repeat(38) + "0000" + "1".repeat(6);
            assertNotEquals(before, WidgetArt.key(context, model, NOW, size[0], size[1]));
            model.tl = ALL_LIGHT + "1".repeat(36) + "0000" + "1".repeat(8);
        }
    }

    @Test public void singleHalfDayWidgetLabelsTheWholeDayTotal() {
        setTime(DAY, 14, 0);
        WidgetArt.Model model = widget();
        CanvasGeometry.start();
        List<CanvasGeometry.Frame> frames;
        try {
            WidgetArt.draw(context, model, Sync.now(), 300, 110).recycle();
        } finally {
            frames = CanvasGeometry.stop();
        }
        List<String> words = drawnWords(frames.get(0));
        assertTrue(words.toString(), words.contains("Сьогодні · 12–23"));
        assertTrue(words.toString(), words.contains(DAY_TOTAL));
    }

    @Test public void widgetTypographyUsesFontScaleWithinItsGeometry() {
        WidgetArt.Model model = widget();
        model.tl = "1".repeat(24) + "00" + "1".repeat(70);
        model.now = Logic.now(model.tl, DAY, NOW, false);
        for (int[] size : List.of(new int[] {300, 70}, new int[] {360, 190})) {
            String label = size[1] == 70 ? model.place.name : "Сьогодні";
            CanvasGeometry.Text ordinary = widgetText(model, size, label, 1f);
            CanvasGeometry.Text larger = widgetText(model, size, label, 1.3f);
            assertTrue(label + " stays the same size", larger.ink().height() > ordinary.ink().height());
        }
    }

    private CanvasGeometry.Text widgetText(WidgetArt.Model model, int[] size, String label, float scale) {
        RuntimeEnvironment.setFontScale(scale);
        CanvasGeometry.start();
        List<CanvasGeometry.Frame> frames;
        try {
            WidgetArt.draw(context, model, NOW, size[0], size[1]).recycle();
        } finally {
            frames = CanvasGeometry.stop();
        }
        return frames.get(0).text.stream().filter(t -> label.equals(t.value())).findFirst().orElseThrow();
    }

    @Test public void cityNoticeUsesCityWordingInTileAndWidget() {
        WidgetArt.Model model = widget();
        model.place.region = "kyiv";
        model.notice = Logic.NOTICE_EMERGENCY;
        PlaceTile tile = new PlaceTile(context, Ui.pal(context), model.place, model.now, false, false, "100%");
        tile.emergency();
        assertTrue(tile.getContentDescription().toString().contains(CITY_NOTICE));
        assertTrue(WidgetArt.describe(model).contains(CITY_NOTICE));
        for (int form : List.of(Logic.W_ROW, Logic.W_FULL)) {
            RemoteViews remote = new RemoteViews(context.getPackageName(), R.layout.widget);
            ReflectionHelpers.callStaticMethod(Sync.class, "noticeTouch",
                    ClassParameter.from(Context.class, context), ClassParameter.from(RemoteViews.class, remote),
                    ClassParameter.from(int.class, 8500), ClassParameter.from(WidgetArt.Model.class, model),
                    ClassParameter.from(int.class, form));
            View widget = remote.apply(context, new FrameLayout(context));
            int corner = form == Logic.W_ROW ? R.id.w_notice_start : R.id.w_notice_end;
            assertEquals(CITY_NOTICE + ": відкрити повідомлення", widget.findViewById(corner).getContentDescription());
        }
    }

    @Test public void helpDistinguishesAnEmptyNoticeFromMissingData() throws Exception {
        Logic.Place place = place(PLACE, "Майстерня");
        place.region = "kyiv";
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            AlertsSheet.help(host.get(), place);
            Dialog noData = ShadowDialog.getLatestDialog();
            View root = noData.findViewById(android.R.id.content);
            assertFalse(spoken(root, "Екстрених відключень немає"));
            assertFalse(spoken(root, CALM));
            noData.dismiss();

            for (String notice : List.of("", "Діють стабілізаційні відключення.", EMERGENCY)) {
                String raw = new org.json.JSONObject(LogicTest.TODAY_ONLY)
                        .put("attention", new org.json.JSONObject().put("text", notice)).toString();
                putFeed(place.region, raw, NOW);
                AlertsSheet.help(host.get(), place);
                Dialog loaded = ShadowDialog.getLatestDialog();
                View words = loaded.findViewById(android.R.id.content);
                assertSpoken(words, EMERGENCY.equals(notice) ? "Діють екстрені відключення" : CALM);
                assertSpoken(words, notice.isEmpty() ? "на сайті обленерго" : "за повідомленням обленерго");
                loaded.dismiss();
            }
        }
    }

    @Test public void shareStampUsesSuccessfulCheckIncludingItsDate() throws Exception {
        long checked = DAY.minusDays(1).atTime(9, 0).atZone(Logic.KYIV).toEpochSecond();
        putFeed(REGION, feed(DAY, ALL_LIGHT), checked);
        CanvasGeometry.start();
        List<CanvasGeometry.Frame> frames;
        try {
            Bitmap image = Share.draw(context, place(PLACE, "Майстерня"), DAY, NOW);
            image.recycle();
        } finally {
            frames = CanvasGeometry.stop();
        }
        List<String> words = drawnWords(frames.get(frames.size() - 1));
        assertTrue(words.toString(), words.contains("перевірено 19.11 о 09:00"));
    }

    @Test public void changeSheetNamesItsPlaceFromTheNotificationAndTheHeading() throws Exception {
        Logic.Place first = place(PLACE, "Майстерня");
        Logic.Place second = place(SECOND, "Бібліотека");
        second.group = "GPV3.2";
        Prefs.savePlaces(context, List.of(first, second));
        Prefs.setCurrent(context, PLACE);
        context.getSharedPreferences("prefs", 0).edit().putBoolean("asked_battery", true).apply();
        context.getSharedPreferences("updates", 0).edit().putLong("upd_checked", NOW).apply();
        String before = ALL_LIGHT;
        String after = "1".repeat(36) + "00" + "1".repeat(10);
        String raw = new org.json.JSONObject(feed(DAY, after)).put("days",
                new org.json.JSONObject().put(DAY.toString(), new org.json.JSONObject(Map.of("1.1", after, "3.2", after)))).toString();
        putFeed(REGION, raw, NOW);
        String changeRecord = DAY + "|" + before + "|" + after + "|" + NOW + "|20";
        Prefs.setChange(context, SECOND, changeRecord);
        Intent intent = new Intent(context, MainActivity.class).putExtra(MainActivity.EXTRA_PLACE, SECOND)
                .putExtra(MainActivity.EXTRA_CHANGE, changeRecord);
        try (var controller = Robolectric.buildActivity(MainActivity.class, intent).setup()) {
            Dialog carried = ShadowDialog.getLatestDialog();
            assertText(carried.findViewById(android.R.id.content), "Бібліотека · черга 3.2");
            carried.dismiss();
            View root = controller.get().findViewById(android.R.id.content);
            List<View> links = ViewGeometry.visible(root, View.class, v -> v.getContentDescription() != null
                    && v.getContentDescription().toString().contains("Що змінилося"));
            assertFalse(links.isEmpty());
            links.get(0).performClick();
            Dialog heading = ShadowDialog.getLatestDialog();
            assertText(heading.findViewById(android.R.id.content), "Бібліотека · черга 3.2");
            heading.dismiss();
        }
    }

    @Test public void alertsSheetNamesTheTogglesAndExplainsImmediateSaving() {
        Logic.Place place = place(PLACE, "Майстерня");
        Prefs.savePlaces(context, List.of(place));
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            AlertsSheet.show(host.get(), place, () -> {});
            Dialog sheet = ShadowDialog.getLatestDialog();
            View root = sheet.findViewById(android.R.id.content);
            assertText(root, "Про вимкнення");
            assertText(root, "Про увімкнення");
            assertText(root, "Готово");
            assertText(root, "Зміни зберігаються одразу");
            sheet.dismiss();
        }
    }

    @Test public void duplicateNamesAreQualifiedInShortcutsAndWidgets() {
        Logic.Place city = place(PLACE, "Черга 3.2");
        Logic.Place area = place(SECOND, city.name);
        city.group = area.group = "GPV3.2";
        city.region = "kyiv";
        area.region = "kyiv_region";
        List<Logic.Place> places = List.of(city, area);
        Prefs.savePlaces(context, places);
        assertEquals("Черга 3.2 · Київ", Logic.shortcuts(places).get(0)[1]);
        assertEquals("Черга 3.2 · Київська обл.", Logic.shortcuts(places).get(1)[1]);
        assertTrue(WidgetArt.describe(WidgetArt.model(context, NOW, SECOND)).contains("Черга 3.2 · Київська обл."));
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Logic.Data data = new Logic.Data();
        data.days.put(DAY.plusDays(1), Map.of(city.group, ALL_LIGHT));
        for (Logic.Place place : places) {
            Prefs.setAlerts(context, place.id, Logic.newPlaceAlerts());
            Sync.notifyNotes(context, place.region, new Logic.Data(), data, NOW);
            Notification notice = activeNotice(Logic.noticeSlot(place.id, false));
            String expected = place == city ? "Черга 3.2 · Київ" : "Черга 3.2 · Київська обл.";
            assertTrue(notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith(expected + "\n"));
        }
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            Widgets.offer(host.get(), area);
            android.app.Dialog offer = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertText(offer.getWindow().getDecorView(), "Віджет для «Черга 3.2 · Київська обл.»");
            offer.dismiss();
        }
    }

    @Test public void automaticNameDoesNotRepeatQueueInIntervalList() {
        Logic.Place place = place(PLACE, "Черга 3.2");
        place.group = "GPV3.2";
        place.region = "kyiv_region";
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            DayIntervals.show(host.get(), place, DAY, d -> d.equals(DAY) ? ALL_LIGHT : null, () -> {});
            Dialog sheet = ShadowDialog.getLatestDialog();
            assertText(sheet.findViewById(android.R.id.content), "Черга 3.2 · Київська область");
            assertEquals("Черга 3.2 · Київська область", Base.placeWhere(place));
            sheet.dismiss();
        }
    }

    @Test public void chartTalkBackInflectsPercentages() {
        StatsChart chart = new StatsChart(context, Ui.pal(context));
        Map<Integer, String> words = Map.of(1, "відсоток", 2, "відсотки", 4, "відсотки", 5, "відсотків", 11, "відсотків",
                12, "відсотків", 13, "відсотків", 14, "відсотків", 21, "відсоток", 92, "відсотки");
        for (var entry : words.entrySet()) {
            Logic.WeekStat week = new Logic.WeekStat();
            week.from = DAY.minusDays(7);
            week.to = DAY.minusDays(1);
            week.onPercent = entry.getKey();
            week.onMinutes = 120;
            chart.setWeeks(List.of(week));
            assertTrue(chart.getContentDescription().toString(), chart.getContentDescription().toString()
                    .contains(entry.getKey() + " " + entry.getValue()));
        }
    }

    @Test @Config(shadows = FetchOutcome.class)
    public void failedRefreshNamesTheOtherRegionAndKeepsTheSelectedCheck() throws Exception {
        Logic.Place first = place(PLACE, "Майстерня");
        Logic.Place second = place(SECOND, "Бібліотека");
        second.region = "lviv";
        Prefs.savePlaces(context, List.of(first, second));
        Prefs.setCurrent(context, PLACE);
        putFeed(REGION, feed(DAY, ALL_LIGHT), NOW - 3600);
        context.getSharedPreferences("prefs", 0).edit().putBoolean("asked_battery", true).apply();
        context.getSharedPreferences("updates", 0).edit().putLong("upd_checked", NOW).apply();
        try (var controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            AwaitRefresh.untilToast();
            assertEquals("Не вдалося оновити: Львівська область", ShadowToast.getTextOfLatestToast());
            assertEquals(NOW, Store.checkedAt(controller.get(), REGION));
        }
    }

    @Implements(value = Store.class, isInAndroidSdk = false)
    public static class FetchOutcome {
        @Implementation protected static int fetch(Context context, String region, long deadline, boolean always, Store.Request request) {
            if (!REGION.equals(region)) return Store.FAILED;
            context.getSharedPreferences(STATE_PREFS, 0).edit().putLong("checked_" + region, NOW).apply();
            return Store.SAME;
        }
    }

    private static final class AwaitRefresh {
        static void untilToast() throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (ShadowToast.getLatestToast() == null && System.nanoTime() < deadline) {
                java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));  // the refresh runs on its own thread
                shadowOf(Looper.getMainLooper()).idle();
            }
        }
    }

    private Notification publication() {
        return activeNotice(Logic.noticeSlot(PLACE, false));
    }

    private Notification activeNotice(int id) {
        return Arrays.stream(context.getSystemService(NotificationManager.class).getActiveNotifications())
                .filter(n -> n.getId() == id).findFirst()
                .map(n -> n.getNotification()).orElse(null);
    }

    private static String title(Notification notice) {
        return notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString();
    }

    private void putFeed(String region, String raw, long checked) {
        context.getSharedPreferences(FEED, 0).edit().putString("json_" + region, raw).apply();
        context.getSharedPreferences(STATE_PREFS, 0).edit().putLong("checked_" + region, checked).apply();
    }

    private static long setTime(LocalDate date, int hour, int minute) {
        long at = date.atTime(hour, minute).atZone(Logic.KYIV).toEpochSecond();
        SystemClock.setCurrentTimeMillis(at * 1000);
        return at;
    }

    private static WidgetArt.Model widget() {
        WidgetArt.Model model = new WidgetArt.Model();
        model.place = place(PLACE, "Майстерня");
        model.base = DAY;
        model.tl = ALL_LIGHT + ALL_LIGHT;
        model.now = Logic.now(model.tl, DAY, Sync.now(), false);
        return model;
    }

    private static List<String> drawnWords(CanvasGeometry.Frame frame) {
        return frame.text.stream().map(CanvasGeometry.Text::value).toList();
    }

    private static void assertText(View view, String words) {
        assertTrue(words, !ViewGeometry.visible(view, TextView.class, t -> words.contentEquals(t.getText())).isEmpty());
    }

    private static void assertSpoken(View view, String text) {
        assertTrue(text, spoken(view, text));
    }

    private static boolean spoken(View view, String text) {
        return !ViewGeometry.visible(view, View.class, v -> v.getContentDescription() != null
                && v.getContentDescription().toString().contains(text)).isEmpty();
    }
}
