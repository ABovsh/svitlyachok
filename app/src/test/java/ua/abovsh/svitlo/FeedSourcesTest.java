package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.util.ReflectionHelpers;

/** Which source answers: only the wire is replaced, no connection can leave the test. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
public class FeedSourcesTest extends AndroidRegressionFixture {
    private static final Map<String, String> REPLIES = new HashMap<>();
    private static final List<String> ASKED = new ArrayList<>();
    private static final String NOON_CUT = "1".repeat(24) + "00" + "1".repeat(22);
    private static final String EVENING_CUT = "1".repeat(38) + "00" + "1".repeat(8);

    @BeforeClass
    public static void wire() {
        URL.setURLStreamHandlerFactory(protocol -> "https".equals(protocol) ? new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                ASKED.add(url.toString());
                String body = REPLIES.get(url.toString());
                return new HttpURLConnection(url) {
                    @Override public void connect() { /* the answer is already here */ }
                    @Override public void disconnect() { /* nothing is open */ }
                    @Override public boolean usingProxy() { return false; }
                    @Override public int getResponseCode() { return body == null ? 503 : 200; }
                    @Override public InputStream getInputStream() {
                        return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
                    }
                };
            }
        } : null);
    }

    /** The test clock only goes forward, so the day starts at midnight here. */
    @Before
    @Override
    public void fixClock() {
        context = RuntimeEnvironment.getApplication();
        clock(at(0, 0));
        REPLIES.clear();
        ASKED.clear();
    }

    private static long at(int hour, int minute) {
        return DAY.atTime(hour, minute).atZone(Logic.KYIV).toEpochSecond();
    }

    private static void clock(long time) {
        SystemClock.setCurrentTimeMillis(time * 1000);
        assertEquals(time, Sync.now());
    }

    /** A file of the common format: collected at one time, changed by the oblenergo at another. */
    private static String file(long collected, long changed, String slots, int dayShift) throws Exception {
        JSONObject hours = new JSONObject();
        for (int h = 1; h <= 24; h++) {
            hours.put(Integer.toString(h), slots.charAt(2 * h - 2) == '0' ? "no" : "yes");
        }
        long midnight = DAY.plusDays(dayShift).atStartOfDay(Logic.KYIV).toEpochSecond();
        return new JSONObject().put("lastUpdated", collected).put("fact", new JSONObject()
                .put("data", new JSONObject().put(Long.toString(midnight), new JSONObject().put(QUEUE, hours)))
                .put("update", Logic.z(changed).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")))).toString();
    }

    private int fetch(String region) throws Exception {
        ASKED.clear();
        Method fetch = Store.class.getDeclaredMethod("fetchLocked", Context.class, String.class, long.class,
                boolean.class, Store.Request.class);
        fetch.setAccessible(true);
        return (int) fetch.invoke(null, context, region, SystemClock.elapsedRealtime() + 30_000, true, new Store.Request());
    }

    private String slots(String region) {
        return Logic.day(Store.data(context, region), QUEUE, DAY);
    }

    private static String[] urls(String region) {
        return Logic.region(region).urls;
    }

    @Test
    public void aStoppedPrimaryWithTodayLetsTheReserveBringTheNewerSchedule() throws Exception {
        String[] urls = urls("vinnytsia");
        clock(at(0, 58));
        REPLIES.put(urls[0], file(at(0, 57), at(0, 30), ALL_LIGHT, 0));
        assertEquals(Store.NEW, fetch("vinnytsia"));
        clock(at(10, 30));
        REPLIES.put(urls[1], file(at(10, 28), at(10, 22), NOON_CUT, 0));
        assertEquals(Store.NEW, fetch("vinnytsia"));
        assertEquals(NOON_CUT, slots("vinnytsia"));
        // the stopped file answers again at every check: it must not take the place of the newer one
        clock(at(10, 45));
        assertEquals(Store.SAME, fetch("vinnytsia"));
        assertEquals(NOON_CUT, slots("vinnytsia"));
        // once it works again, it is the first source as before
        clock(at(16, 10));
        REPLIES.put(urls[0], file(at(16, 9), at(16, 0), EVENING_CUT, 0));
        assertEquals(Store.NEW, fetch("vinnytsia"));
        assertEquals(EVENING_CUT, slots("vinnytsia"));
        assertFalse(ASKED.contains(urls[1]));
    }

    @Test
    public void aWorkingPrimaryNeverCostsASecondRequest() throws Exception {
        clock(at(10, 30));
        REPLIES.put(urls("vinnytsia")[0], file(at(10, 20), at(8, 0), ALL_LIGHT, 0));
        fetch("vinnytsia");
        assertEquals(List.of(urls("vinnytsia")[0]), ASKED);
    }

    @Test
    public void anOlderReserveDoesNotReplaceTheStoppedPrimary() throws Exception {
        String[] urls = urls("vinnytsia");
        clock(at(10, 30));
        REPLIES.put(urls[0], file(at(6, 0), at(5, 50), NOON_CUT, 0));
        REPLIES.put(urls[1], file(at(10, 28), at(1, 0), ALL_LIGHT, 0));
        fetch("vinnytsia");
        assertTrue(ASKED.contains(urls[1]));
        assertEquals(NOON_CUT, slots("vinnytsia"));
    }

    @Test
    public void aReserveWithOnlyTomorrowDoesNotTakeTodayAway() throws Exception {
        String[] urls = urls("vinnytsia");
        clock(at(18, 0));
        REPLIES.put(urls[0], file(at(17, 59), at(10, 30), EVENING_CUT, 0));
        fetch("vinnytsia");
        clock(at(20, 45));
        REPLIES.put(urls[1], file(at(20, 44), at(20, 30), NOON_CUT, 1));
        assertEquals(Store.SAME, fetch("vinnytsia"));
        assertTrue(ASKED.contains(urls[1]));
        assertEquals(EVENING_CUT, slots("vinnytsia"));
    }

    @Test
    public void aFirstSourceBackWithOnlyTomorrowDoesNotTakeTodayAway() throws Exception {
        String[] urls = urls("vinnytsia");
        clock(at(18, 0));
        REPLIES.put(urls[1], file(at(17, 59), at(10, 30), EVENING_CUT, 0));
        fetch("vinnytsia");
        assertEquals(EVENING_CUT, slots("vinnytsia"));
        clock(at(20, 45));
        REPLIES.put(urls[0], file(at(20, 44), at(20, 30), NOON_CUT, 1));
        fetch("vinnytsia");
        assertEquals(EVENING_CUT, slots("vinnytsia"));
    }

    @Test
    public void aFileWithTodayReplacesOneWithOnlyTomorrow() throws Exception {
        String[] urls = urls("vinnytsia");
        clock(at(10, 0));
        REPLIES.put(urls[0], file(at(6, 0), at(5, 50), NOON_CUT, 1));
        REPLIES.put(urls[1], file(at(9, 58), at(1, 0), EVENING_CUT, 0));
        assertEquals(Store.NEW, fetch("vinnytsia"));
        assertEquals(EVENING_CUT, slots("vinnytsia"));
    }

    @Test
    public void aCorrectionWithAnEarlierTimeOfTheSameSourceIsTaken() throws Exception {
        String url = urls("vinnytsia")[0];
        clock(at(10, 0));
        REPLIES.put(url, file(at(9, 59), at(9, 50), ALL_LIGHT, 0));
        fetch("vinnytsia");
        clock(at(10, 20));
        REPLIES.put(url, file(at(10, 19), at(9, 0), NOON_CUT, 0));
        assertEquals(Store.NEW, fetch("vinnytsia"));
        assertEquals(NOON_CUT, slots("vinnytsia"));
    }

    @Test
    public void aPrimaryStuckOnYesterdayDoesNotHideTheReserve() throws Exception {
        String[] urls = urls("zaporizhzhia");
        clock(at(9, 0));
        REPLIES.put(urls[0], file(at(8, 59), at(8, 0), ALL_LIGHT, 0));
        fetch("zaporizhzhia");
        clock(at(10, 0));
        REPLIES.put(urls[0], file(at(9, 0) - 86_400, at(8, 0) - 86_400, ALL_LIGHT, -1));
        REPLIES.put(urls[1], file(at(9, 45), at(9, 45), NOON_CUT, 0));
        assertEquals(Store.NEW, fetch("zaporizhzhia"));
        assertEquals(NOON_CUT, slots("zaporizhzhia"));
    }

    @Test
    public void anUnusableAnswerStillCountsAsAContactWithTheSource() throws Exception {
        String url = urls("lutsk")[0];
        clock(at(9, 0));
        REPLIES.put(url, file(at(8, 59), at(8, 0), ALL_LIGHT, 0));
        fetch("lutsk");
        clock(at(10, 0));
        REPLIES.put(url, file(at(9, 0) - 86_400, at(8, 0) - 86_400, ALL_LIGHT, -1));
        assertEquals(Store.SAME, fetch("lutsk"));
        assertEquals(at(10, 0), Store.checkedAt(context, "lutsk"));
        assertEquals(ALL_LIGHT, slots("lutsk"));
    }

    @Test
    public void longPausesOfZaporizhzhiaAreNormal() throws Exception {
        String[] urls = urls("zaporizhzhia");
        clock(at(20, 0));
        REPLIES.put(urls[0], file(at(0, 10), at(0, 5), ALL_LIGHT, 0));
        fetch("zaporizhzhia");
        assertEquals(List.of(urls[0]), ASKED);
    }

    @Test
    public void anEmergencyNoticeOfAFileWithoutAScheduleIsShown() throws Exception {
        String url = urls("kyiv")[0];
        clock(at(9, 45));
        REPLIES.put(url, file(at(9, 44), at(9, 0), ALL_LIGHT, 0));
        fetch("kyiv");
        assertEquals(Logic.NOTICE_NONE, Logic.noticeLevel(Store.data(context, "kyiv").notice));
        clock(at(10, 0));
        JSONObject empty = new JSONObject(file(at(9, 59), at(9, 59), ALL_LIGHT, 0))
                .put("attention", new JSONObject().put("text", "Діють екстрені відключення."));
        empty.getJSONObject("fact").put("data", new JSONObject());
        REPLIES.put(url, empty.toString());
        fetch("kyiv");
        assertEquals(ALL_LIGHT, slots("kyiv"));
        assertEquals(Logic.NOTICE_EMERGENCY, Logic.noticeLevel(Store.data(context, "kyiv").notice));
        // the next good file decides again, with the notice or without it
        clock(at(10, 20));
        REPLIES.put(url, file(at(10, 19), at(9, 0), ALL_LIGHT, 0));
        fetch("kyiv");
        assertEquals(Logic.NOTICE_NONE, Logic.noticeLevel(Store.data(context, "kyiv").notice));
    }

    // ---- how often the sources are asked --------------------------------------------------

    private void online() {
        ConnectivityManager network = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities can = ShadowNetworkCapabilities.newInstance();
        Shadows.shadowOf(can).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        Shadows.shadowOf(network).setNetworkCapabilities(network.getActiveNetwork(), can);
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putLong("upd_checked", Sync.now()).commit();
        assertTrue(Store.online(context));
    }

    private static Logic.Place place(String id, String region, String group) {
        Logic.Place place = place(id, id);
        place.region = region;
        place.group = group;
        return place;
    }

    /** The operator's own answer for one queue: one outage of the day. */
    private static void official(String queue, String from, String to) throws Exception {
        JSONObject cut = new JSONObject().put("from", from).put("to", to).put("status", 1);
        JSONObject day = new JSONObject().put("eventDate", DAY.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu")))
                .put("queues", new JSONObject().put(queue, new JSONArray().put(cut)));
        REPLIES.put(RegionalFeed.API + queue, new JSONArray().put(day).toString());
    }

    private static void settle(Activity screen) throws Exception {
        for (int i = 0; i < 500 && (boolean) ReflectionHelpers.getField(screen, "loading"); i++) {
            java.util.concurrent.locks.LockSupport.parkNanos(10_000_000);  // the request runs on its own thread
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertFalse(ReflectionHelpers.<Boolean>getField(screen, "loading"));
    }

    @Test
    public void openingTheAppAsksOnlyTheSourceThatDidNotAnswer() throws Exception {
        clock(at(10, 0));
        online();
        Prefs.savePlaces(context, List.of(place("a", REGION, "GPV1.1"), place("b", REGION, "GPV1.2"), place("c", "lviv", QUEUE)));
        Prefs.setCurrent(context, "a");
        official("1.1", "22:30", "00:00");
        official("1.2", "22:30", "00:00");
        String down = urls("lviv")[0];
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            assertEquals(3, ASKED.size());
            ASKED.clear();
            for (int i = 1; i <= 3; i++) {
                host.pause();
                clock(at(10, 0) + 20 * i);
                host.resume();
                settle(host.get());
            }
            assertEquals(List.of(down, down, down), ASKED);
            // a pull asks every source, as before
            ASKED.clear();
            ReflectionHelpers.callInstanceMethod(host.get(), "refresh", ReflectionHelpers.ClassParameter.from(boolean.class, true));
            settle(host.get());
            assertEquals(3, ASKED.size());
        }
    }

    @Test
    public void aChangedQueueIsAskedForWithoutWaitingForTheNextCheck() throws Exception {
        clock(at(11, 48));
        online();
        Prefs.savePlaces(context, List.of(place("a", REGION, "GPV1.1")));
        Prefs.setAlerts(context, "a", Logic.newPlaceAlerts());
        official("1.1", "22:30", "00:00");
        official("1.2", "12:00", "13:00");
        assertTrue(Sync.refreshInBackground(context));
        assertFalse(Store.knows(context, place("a", REGION, "GPV1.2")));
        // the editor's own look at all queues is cut short: not every queue answers
        clock(at(11, 49));
        try (var host = Robolectric.buildActivity(SetupActivity.class, new Intent(context, SetupActivity.class).putExtra("id", "a")).setup()) {
            settle(host.get());
            queue(host.get().findViewById(android.R.id.content), "1.2").performClick();
            queue(host.get().findViewById(android.R.id.content), "Зберегти").performClick();
            ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertNotNull(context.getSystemService(JobScheduler.class).getPendingJob(Sync.JOB_NOW));
        assertTrue(Logic.dueOnOpen(Sync.checkedAt(context), Sync.now()));
        clock(at(11, 50));
        ASKED.clear();
        assertTrue(Sync.refreshInBackground(context));
        assertEquals(List.of(RegionalFeed.API + "1.2"), ASKED);
        assertTrue(Store.knows(context, place("a", REGION, "GPV1.2")));
        assertNotNull(Shadows.shadowOf(context.getSystemService(NotificationManager.class)).getNotification(Logic.noticeSlot("a", true)));
    }

    private static TextView queue(View v, String words) {
        if (v instanceof TextView t && t.getText().toString().equals(words)) return t;
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) {
            TextView match = queue(g.getChildAt(i), words);
            if (match != null) return match;
        }
        return null;
    }

    /** A preview in the editor brings news of the places already there: their reminders follow it at once. */
    @Test
    public void aPreviewInTheEditorArmsTheRemindersOfExistingPlaces() throws Exception {
        clock(at(11, 48));
        online();
        Prefs.savePlaces(context, List.of(place("a", REGION, "GPV1.1")));
        Prefs.setAlerts(context, "a", Logic.newPlaceAlerts());
        for (int i = 0; i < 12; i++) official(RegionalFeed.queue(i), "22:30", "00:00");
        assertTrue(Sync.refreshInBackground(context));
        clock(at(11, 50));
        for (int i = 0; i < 12; i++) official(RegionalFeed.queue(i), "12:00", "13:00");
        assertEquals(Store.NEW, Sync.fetchRegion(context, REGION, new Store.Request()));
        assertNotNull(Shadows.shadowOf(context.getSystemService(NotificationManager.class)).getNotification(Logic.noticeSlot("a", true)));
    }

    @Test
    public void aCheckAndAReminderOfOneMomentWakeThePhoneOnce() throws Exception {
        clock(at(10, 0));
        Prefs.savePlaces(context, List.of(place("a", "lviv", QUEUE)));
        Prefs.setAlerts(context, "a", Logic.newPlaceAlerts());
        context.getSharedPreferences(FEED, Context.MODE_PRIVATE).edit()
                .putString("json_lviv", file(at(10, 0), at(9, 0), "1".repeat(22) + "00" + "1".repeat(24), 0)).commit();
        context.getSharedPreferences("feed_state", Context.MODE_PRIVATE).edit().putLong("checked_lviv", at(10, 0)).commit();
        assertEquals(at(10, 45), Sync.nextAlert(context, "a", Sync.now()).at);
        for (int[] time : new int[][] {{10, 0}, {10, 15}, {10, 30}}) {
            clock(at(time[0], time[1]));
            context.getSharedPreferences("feed_state", Context.MODE_PRIVATE).edit().putLong("checked_lviv", Sync.now()).commit();
            Sync.apply(context);
            Set<Long> times = new HashSet<>();
            for (var alarm : Shadows.shadowOf(context.getSystemService(AlarmManager.class)).getScheduledAlarms())
                assertTrue("two alarms at " + Logic.hm(alarm.triggerAtTime / 1000), times.add(alarm.triggerAtTime));
            assertTrue(times.contains(at(10, 45) * 1000));
        }
    }
}
