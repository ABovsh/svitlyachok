package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.SystemClock;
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
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Which source answers: only the wire is replaced, no connection can leave the test. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
public class FeedSourcesTest extends AndroidRegressionFixture {
    private static final Map<String, String> REPLIES = new HashMap<>();
    private static final List<String> ASKED = new ArrayList<>();
    private static final String NOON_CUT = "1".repeat(24) + "00" + "1".repeat(22);
    private static final String EVENING_CUT = "1".repeat(38) + "00" + "1".repeat(8);

    @BeforeClass
    public static void wire() {
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                ASKED.add(url.toString());
                String body = REPLIES.get(url.toString());
                return new HttpURLConnection(url) {
                    @Override public void connect() { }
                    @Override public void disconnect() { }
                    @Override public boolean usingProxy() { return false; }
                    @Override public int getResponseCode() { return body == null ? 503 : 200; }
                    @Override public InputStream getInputStream() {
                        return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
                    }
                };
            }
        });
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
}
