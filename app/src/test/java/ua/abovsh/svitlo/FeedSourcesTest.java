package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

/** Which source answers: only the wire is replaced, no connection can leave the test. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
public class FeedSourcesTest extends AndroidRegressionFixture {
    /** The one region whose first source is renewed all the time and that has a second archive of another make. */
    private static final String STEADY = RegionalFeed.CV;
    private static final Map<String, String> REPLIES = new HashMap<>();
    /** Bodies sent: "whole", "tail" or "same" (an empty 304), with the address; only files with a tag know the last two. */
    private static final List<String> SENT = new ArrayList<>();
    private static final Set<String> TAGGED = new HashSet<>();
    private static final List<String> ASKED = Collections.synchronizedList(new ArrayList<>());
    /** How long an address thinks before it answers, in ms: the clock of the test moves by that. */
    private static final Map<String, Integer> SLOW = new HashMap<>();
    /** An address that never answers: only closing the connection ends the wait, as with a real socket. */
    private static final Set<String> SILENT = ConcurrentHashMap.newKeySet();
    /** What a person does while the next question is on its way. */
    private static Runnable meanwhile = () -> { };
    private static final String NOON_CUT = "1".repeat(24) + "00" + "1".repeat(22);
    private static final String EVENING_CUT = "1".repeat(38) + "00" + "1".repeat(8);

    @BeforeClass
    public static void wire() {
        FakeNet.install(url -> {
            ASKED.add(url.toString());
            Runnable now = meanwhile;
            meanwhile = () -> { };
            now.run();
            return new Wire(url, REPLIES.get(url.toString()));
        });
    }

    /** Answers like GitHub: a tag for the file and another for its end, and nothing at all when the asker has it. */
    private static final class Wire extends HttpURLConnection {
        private final String body;
        private int code;
        private final CountDownLatch closed = new CountDownLatch(1);

        Wire(URL url, String body) {
            super(url);
            this.body = body;
        }

        @Override public void connect() { /* the answer is already here */ }
        @Override public void disconnect() { closed.countDown(); }
        @Override public boolean usingProxy() { return false; }

        private boolean end() {
            return getRequestProperty("Range") != null && TAGGED.contains(url.toString());
        }

        @Override public String getHeaderField(String name) {
            if (!"ETag".equals(name) || !TAGGED.contains(url.toString())) return null;
            return (end() ? "\"end-" : "\"file-") + body.hashCode() + "\"";
        }

        private void hang() throws SocketException {
            boolean interrupted = false;  // that alone ends no wait on a socket
            for (int i = 0; i < 1000 && closed.getCount() > 0; i++) {
                LockSupport.parkNanos(10_000_000);
                interrupted |= Thread.interrupted();
            }
            if (interrupted) Thread.currentThread().interrupt();
            throw new SocketException("Socket closed");
        }

        @Override public int getResponseCode() throws IOException {
            if (SILENT.contains(url.toString())) hang();
            int wait = SLOW.getOrDefault(url.toString(), 0);
            ShadowSystemClock.advanceBy(Duration.ofMillis(Math.min(wait, getReadTimeout())));
            if (wait > getReadTimeout()) throw new SocketTimeoutException();
            if (body == null) return 503;
            if (code == 0) {
                String has = getRequestProperty("If-None-Match");
                if (has != null && has.equals(getHeaderField("ETag"))) code = HTTP_NOT_MODIFIED;
                else code = end() ? HTTP_PARTIAL : HTTP_OK;
                SENT.add(Map.of(HTTP_NOT_MODIFIED, "same ", HTTP_PARTIAL, "tail ", HTTP_OK, "whole ").get(code) + url);
            }
            return code;
        }

        @Override public InputStream getInputStream() {
            String text = code == HTTP_NOT_MODIFIED ? "" : body;
            if (code == HTTP_PARTIAL) text = text.substring(Math.max(0, text.length() - 600));
            return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** The test clock only goes forward, so the day starts at midnight here. */
    @Before
    @Override
    public void fixClock() {
        context = RuntimeEnvironment.getApplication();
        clock(at(0, 0));
        REPLIES.clear();
        ASKED.clear();
        SENT.clear();
        TAGGED.clear();
        SLOW.clear();
        SILENT.clear();
        meanwhile = () -> { };
    }

    private static long at(int hour, int minute) {
        return DAY.atTime(hour, 0).plusMinutes(minute).atZone(Logic.KYIV).toEpochSecond();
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
        return fetch(region, true);
    }

    private int fetch(String region, boolean always) throws Exception {
        ASKED.clear();
        SENT.clear();
        Method fetch = Store.class.getDeclaredMethod("fetchLocked", Context.class, String.class, long.class,
                boolean.class, Store.Request.class);
        fetch.setAccessible(true);
        return (int) fetch.invoke(null, context, region, SystemClock.elapsedRealtime() + 30_000, always, new Store.Request());
    }

    private String slots(String region) {
        return Logic.day(Store.data(context, region), QUEUE, DAY);
    }

    private static String[] urls(String region) {
        return Logic.region(region).urls;
    }

    @Test
    public void aStoppedPrimaryWithTodayLetsTheReserveBringTheNewerSchedule() throws Exception {
        String[] urls = urls(STEADY);
        clock(at(0, 58));
        REPLIES.put(urls[0], file(at(0, 57), at(0, 30), ALL_LIGHT, 0));
        assertEquals(Store.NEW, fetch(STEADY));
        clock(at(10, 30));
        REPLIES.put(urls[1], file(at(10, 28), at(10, 22), NOON_CUT, 0));
        assertEquals(Store.NEW, fetch(STEADY));
        assertEquals(NOON_CUT, slots(STEADY));
        // the stopped file answers again at every check: it must not take the place of the newer one
        clock(at(10, 45));
        assertEquals(Store.SAME, fetch(STEADY));
        assertEquals(NOON_CUT, slots(STEADY));
        // once it works again, it is the first source as before
        clock(at(16, 10));
        REPLIES.put(urls[0], file(at(16, 9), at(16, 0), EVENING_CUT, 0));
        assertEquals(Store.NEW, fetch(STEADY));
        assertEquals(EVENING_CUT, slots(STEADY));
        assertFalse(ASKED.contains(urls[1]));
    }

    @Test
    public void aWorkingPrimaryNeverCostsASecondRequest() throws Exception {
        clock(at(10, 30));
        REPLIES.put(urls(STEADY)[0], file(at(10, 20), at(8, 0), ALL_LIGHT, 0));
        fetch(STEADY);
        assertEquals(List.of(urls(STEADY)[0]), ASKED);
    }

    @Test
    public void anOlderReserveDoesNotReplaceTheStoppedPrimary() throws Exception {
        String[] urls = urls(STEADY);
        clock(at(10, 30));
        REPLIES.put(urls[0], file(at(6, 0), at(5, 50), NOON_CUT, 0));
        REPLIES.put(urls[1], file(at(10, 28), at(1, 0), ALL_LIGHT, 0));
        fetch(STEADY);
        assertTrue(ASKED.contains(urls[1]));
        assertEquals(NOON_CUT, slots(STEADY));
    }

    @Test
    public void aReserveWithOnlyTomorrowDoesNotTakeTodayAway() throws Exception {
        String[] urls = urls(STEADY);
        clock(at(18, 0));
        REPLIES.put(urls[0], file(at(17, 59), at(10, 30), EVENING_CUT, 0));
        fetch(STEADY);
        clock(at(20, 45));
        REPLIES.put(urls[1], file(at(20, 44), at(20, 30), NOON_CUT, 1));
        assertEquals(Store.SAME, fetch(STEADY));
        assertTrue(ASKED.contains(urls[1]));
        assertEquals(EVENING_CUT, slots(STEADY));
    }

    @Test
    public void aFirstSourceBackWithOnlyTomorrowDoesNotTakeTodayAway() throws Exception {
        String[] urls = urls(STEADY);
        clock(at(18, 0));
        REPLIES.put(urls[1], file(at(17, 59), at(10, 30), EVENING_CUT, 0));
        fetch(STEADY);
        assertEquals(EVENING_CUT, slots(STEADY));
        clock(at(20, 45));
        REPLIES.put(urls[0], file(at(20, 44), at(20, 30), NOON_CUT, 1));
        fetch(STEADY);
        assertEquals(EVENING_CUT, slots(STEADY));
    }

    @Test
    public void aFileWithTodayReplacesOneWithOnlyTomorrow() throws Exception {
        String[] urls = urls(STEADY);
        clock(at(10, 0));
        REPLIES.put(urls[0], file(at(6, 0), at(5, 50), NOON_CUT, 1));
        REPLIES.put(urls[1], file(at(9, 58), at(1, 0), EVENING_CUT, 0));
        assertEquals(Store.NEW, fetch(STEADY));
        assertEquals(EVENING_CUT, slots(STEADY));
    }

    @Test
    public void aCorrectionWithAnEarlierTimeOfTheSameSourceIsTaken() throws Exception {
        String url = urls(STEADY)[0];
        clock(at(10, 0));
        REPLIES.put(url, file(at(9, 59), at(9, 50), ALL_LIGHT, 0));
        fetch(STEADY);
        clock(at(10, 20));
        REPLIES.put(url, file(at(10, 19), at(9, 0), NOON_CUT, 0));
        assertEquals(Store.NEW, fetch(STEADY));
        assertEquals(NOON_CUT, slots(STEADY));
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
        assertEquals("the notice has the time of its own file", at(9, 59), Logic.noticeTime(Store.data(context, "kyiv")));
        assertEquals("the schedule keeps its own", at(9, 44), Store.data(context, "kyiv").sourceTime);
        // the next good file decides again, with the notice or without it
        clock(at(10, 20));
        REPLIES.put(url, file(at(10, 19), at(9, 0), ALL_LIGHT, 0));
        fetch("kyiv");
        assertEquals(Logic.NOTICE_NONE, Logic.noticeLevel(Store.data(context, "kyiv").notice));
        assertEquals(at(10, 19), Logic.noticeTime(Store.data(context, "kyiv")));
    }

    // ---- the twin archives of DTEK ---------------------------------------------------------

    private static final String TOWN = "kyiv";

    /** A file of the DTEK archives: the hash of its schedule and the last look at the site stand at its end. */
    private static void archive(String url, long collected, long changed, String slots) throws Exception {
        TAGGED.add(url);
        REPLIES.put(url, new JSONObject(file(collected, changed, slots, 0))
                .put("lastUpdateStatus", new JSONObject().put("ok", true).put("at", Long.toString(collected)))
                .put("meta", new JSONObject().put("contentHash", String.format("%064x", slots.hashCode() & 0xFFFFFFFFL))
                        .put("attentionHash", JSONObject.NULL)).toString());
    }

    @Test
    public void theTwinConfirmsAScheduleThatDoesNotChangeOnceAnHour() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(1, 0));
        archive(urls[0], at(0, 58), at(0, 30), NOON_CUT);
        fetch(TOWN);
        assertEquals(List.of(urls[0]), ASKED);
        int asked = 0;
        for (int minutes = 75; minutes <= 9 * 60; minutes += 15) {
            clock(at(0, minutes));
            archive(urls[1], at(0, minutes - 3), at(0, 30), NOON_CUT);
            assertEquals(Store.SAME, fetch(TOWN));
            if (ASKED.contains(urls[1])) asked++;
            assertNull("no change in the night is no silence", Store.stale(context, TOWN, Sync.now()));
        }
        assertTrue("asked " + asked, asked >= 6 && asked <= 8);
        assertEquals(NOON_CUT, slots(TOWN));
        assertEquals(at(0, 30), Store.data(context, TOWN).updated);
    }

    @Test
    public void aNewerScheduleOfTheTwinIsTakenAndTheOldFileNeverReturns() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(9, 0));
        archive(urls[0], at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        clock(at(10, 0));
        archive(urls[1], at(9, 57), at(9, 50), EVENING_CUT);
        assertEquals(Store.NEW, fetch(TOWN));
        assertEquals(EVENING_CUT, slots(TOWN));
        clock(at(10, 15));
        assertEquals(Store.SAME, fetch(TOWN));
        for (int minutes : new int[] {30, 45}) {
            clock(at(10, minutes));
            archive(urls[1], at(10, minutes - 3), at(9, 50), EVENING_CUT);
            assertEquals(Store.SAME, fetch(TOWN));
            assertEquals("the file not taken is not sent again", List.of("same " + urls[0], "tail " + urls[1]), SENT);
            assertEquals(EVENING_CUT, slots(TOWN));
        }
        // the first archive brings the same schedule at last: one source is enough again
        clock(at(11, 0));
        archive(urls[0], at(10, 58), at(9, 50), EVENING_CUT);
        fetch(TOWN);
        assertEquals(List.of(urls[0]), ASKED);
        clock(at(11, 15));
        fetch(TOWN);
        assertEquals(List.of(urls[0]), ASKED);
        assertEquals(EVENING_CUT, slots(TOWN));
    }

    /** The twin that gave the schedule is gone, and the first archive, behind it, says that the site lets it see nothing. */
    @Test
    public void anArchiveThatSeesNothingIsNoProofThatNothingChanged() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(9, 0));
        archive(urls[0], at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        clock(at(10, 0));
        archive(urls[1], at(9, 57), at(9, 50), EVENING_CUT);
        fetch(TOWN);
        REPLIES.remove(urls[1]);
        for (int minutes = 75; minutes <= 5 * 60; minutes += 15) {
            clock(at(9, minutes));
            blind(urls[0], at(9, minutes - 3));
            fetch(TOWN);
            assertEquals(EVENING_CUT, slots(TOWN));
        }
        Sources.Stale stale = Store.stale(context, TOWN, Sync.now());
        assertNotNull("nobody has seen the site for four hours", stale);
        List<Sources.Answer> answers = List.of(Store.answer(context, TOWN, 0), Store.answer(context, TOWN, 1));
        String why = Sources.facts(stale, Logic.region(TOWN), Store.data(context, TOWN), answers, Store.tried(context, TOWN), Sync.now()).get(0)[1];
        assertEquals("Сайт ДТЕК не віддає графік", why);
        // it sees the site again, and there is nothing new
        clock(at(14, 15));
        archive(urls[0], at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        assertNull(Store.stale(context, TOWN, Sync.now()));
        assertEquals(EVENING_CUT, slots(TOWN));
    }

    /** The same, but the first archive said so once: its file stands still, and the wire sends an empty answer. */
    @Test
    public void aBlindArchiveWhoseFileStandsStillIsNoProofEither() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(9, 0));
        archive(urls[0], at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        clock(at(10, 0));
        archive(urls[1], at(9, 57), at(9, 50), EVENING_CUT);
        fetch(TOWN);
        blind(urls[0], at(10, 5));
        for (int minutes = 15; minutes <= 60; minutes += 15) {
            clock(at(10, minutes));
            archive(urls[1], at(10, minutes - 3), at(9, 50), EVENING_CUT);
            fetch(TOWN);
            assertNull("the twin sees the site", Store.stale(context, TOWN, Sync.now()));
        }
        REPLIES.remove(urls[1]);
        for (int minutes = 15; minutes <= 4 * 60; minutes += 15) {
            clock(at(11, minutes));
            fetch(TOWN);
            assertEquals(EVENING_CUT, slots(TOWN));
        }
        assertTrue("an empty answer", SENT.contains("same " + urls[0]));
        assertNotNull("nobody has seen the site for four hours", Store.stale(context, TOWN, Sync.now()));
    }

    /** An archive that lost the site for good has only days gone by: it still says that it sees nothing. */
    @Test
    public void aBlindArchiveWithoutTodayIsNoProofEither() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(0, 30));
        archive(urls[1], at(0, 27), at(0, 20), EVENING_CUT);
        fetch(TOWN);
        assertEquals(EVENING_CUT, slots(TOWN));

        REPLIES.remove(urls[1]);
        TAGGED.add(urls[0]);
        REPLIES.put(urls[0], file(at(0, 0) - 3 * 3600, at(0, 0) - 4 * 3600, NOON_CUT, -1));
        blind(urls[0], at(0, 40));
        clock(at(0, 45));
        fetch(TOWN);

        SENT.clear();
        for (int minutes = 60; minutes <= 5 * 60; minutes += 15) {
            clock(at(0, minutes));
            fetch(TOWN);
            assertEquals(EVENING_CUT, slots(TOWN));
        }
        assertTrue("the old primary file was confirmed by a 304", SENT.contains("same " + urls[0]));
        Sources.Stale stale = Store.stale(context, TOWN, Sync.now());
        assertNotNull("nobody has seen the site since half past midnight", stale);
        List<Sources.Answer> answers = List.of(Store.answer(context, TOWN, 0), Store.answer(context, TOWN, 1));
        String why = Sources.facts(stale, Logic.region(TOWN), Store.data(context, TOWN), answers, Store.tried(context, TOWN), Sync.now()).get(0)[1];
        assertEquals("Сайт ДТЕК не віддає графік", why);
    }

    /** The first archive looks at the site only with a change: an empty answer from it is no look, and proves nothing. */
    @Test
    public void aRestingArchiveDoesNotTakeBackTheWordOfItsTwin() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(9, 0));
        archive(urls[0], at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        clock(at(10, 0));
        archive(urls[1], at(9, 57), at(9, 50), EVENING_CUT);
        fetch(TOWN);
        for (int minutes = 15; minutes <= 4 * 60; minutes += 15) {
            clock(at(10, minutes));
            if (minutes == 15) blind(urls[1], at(10, 12));
            if (minutes == 30) REPLIES.remove(urls[1]);
            fetch(TOWN);
        }
        assertNotNull("the last one who looked saw nothing", Store.stale(context, TOWN, Sync.now()));
    }

    /** The last look of this archive at the site brought nothing: its schedule stands as it was. */
    private static void blind(String url, long at) throws Exception {
        JSONObject file = new JSONObject(REPLIES.get(url));
        REPLIES.put(url, file.put("lastUpdateStatus", new JSONObject().put("ok", false).put("at", Long.toString(at))).toString());
    }

    /** The twin looked later but still shows what stood before: the two must not take turns. */
    @Test
    public void aTwinThatLagsNeverTakesANewerScheduleAway() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(9, 0));
        archive(urls[0], at(8, 58), at(8, 55), EVENING_CUT);
        fetch(TOWN);
        for (int minutes = 15; minutes <= 150; minutes += 15) {
            clock(at(9, minutes));
            archive(urls[1], at(9, minutes - 3), at(8, 30), NOON_CUT);
            assertEquals(Store.SAME, fetch(TOWN));
            assertEquals(EVENING_CUT, slots(TOWN));
        }
    }

    @Test
    public void aFailedRequestIsAnsweredByTheTwin() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(9, 0));
        archive(urls[0], at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        clock(at(9, 15));
        archive(urls[1], at(9, 12), at(8, 30), NOON_CUT);
        REPLIES.remove(urls[0]);
        assertEquals(Store.SAME, fetch(TOWN));
        assertEquals(List.of("tail " + urls[1]), SENT);
        assertEquals(at(9, 15), Store.checkedAt(context, TOWN));
    }

    @Test
    public void anUnchangedFileCostsAnEmptyAnswer() throws Exception {
        String url = urls(TOWN)[0];
        clock(at(9, 0));
        archive(url, at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        clock(at(9, 15));
        fetch(TOWN);
        assertEquals(List.of("tail " + url), SENT);
        clock(at(9, 30));
        assertEquals(Store.SAME, fetch(TOWN));
        assertEquals(List.of("same " + url), SENT);
        assertEquals(at(9, 30), Store.checkedAt(context, TOWN));
        // a new file is not mistaken for the old one
        clock(at(9, 45));
        archive(url, at(9, 43), at(9, 40), EVENING_CUT);
        assertEquals(Store.NEW, fetch(TOWN));
        assertEquals(EVENING_CUT, slots(TOWN));
    }

    @Test
    public void bothArchivesStandingStillAreNamedAfterThreeHours() throws Exception {
        String[] urls = urls(TOWN);
        clock(at(9, 0));
        archive(urls[0], at(8, 58), at(8, 30), NOON_CUT);
        archive(urls[1], at(8, 55), at(8, 30), NOON_CUT);
        fetch(TOWN);
        for (int minutes = 15; minutes <= 180; minutes += 15) {
            clock(at(9, minutes));
            fetch(TOWN);
        }
        assertEquals(new Sources.Stale(false, at(8, 58)), Store.stale(context, TOWN, Sync.now()));
        // the twin fails: the first one may simply have nothing new
        REPLIES.remove(urls[1]);
        clock(at(12, 15));
        assertEquals(Store.SAME, fetch(TOWN));
        assertNull(Store.stale(context, TOWN, Sync.now()));
        // nobody answers over a working network: that is not the phone's fault
        REPLIES.remove(urls[0]);
        Shadows.shadowOf(online()).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        clock(at(15, 30));
        assertEquals(Store.FAILED, fetch(TOWN));
        assertEquals(new Sources.Stale(false, at(12, 15)), Store.stale(context, TOWN, Sync.now()));
        assertEquals("the panel names the last try", at(15, 30), Store.tried(context, TOWN));
        // no request for hours: the phone was without a network
        clock(at(17, 0));
        assertEquals(new Sources.Stale(true, at(12, 15)), Store.stale(context, TOWN, Sync.now()));
    }

    /** The collector looked but the site gave it nothing: the schedule stays and three hours later the screen says so. */
    @Test
    public void aSiteThatGivesNoScheduleIsNamedUntilItWorksAgain() throws Exception {
        String url = urls(TOWN)[0];
        clock(at(9, 0));
        archive(url, at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        assertTrue(Store.data(context, TOWN).sourceOk);
        clock(at(9, 15));
        String good = REPLIES.get(url);
        REPLIES.put(url, good.replace("\"ok\":true", "\"ok\":false"));
        assertNotEquals(good, REPLIES.get(url));
        fetch(TOWN);
        assertEquals("only the end is read", List.of("tail " + url), SENT);
        assertFalse(Store.data(context, TOWN).sourceOk);
        assertNull("one bad look is no fault yet", Store.stale(context, TOWN, Sync.now()));
        clock(at(12, 0));
        fetch(TOWN);
        assertEquals(new Sources.Stale(false, at(8, 58)), Store.stale(context, TOWN, Sync.now()));
        assertEquals(NOON_CUT, slots(TOWN));
        clock(at(12, 15));
        archive(url, at(12, 13), at(8, 30), NOON_CUT);
        fetch(TOWN);
        assertTrue(Store.data(context, TOWN).sourceOk);
        assertNull(Store.stale(context, TOWN, Sync.now()));
    }

    /** DTEK writes of an emergency without touching the schedule: the end of the file has to show it. */
    @Test
    public void aNoticeAloneBringsTheWholeFileOnce() throws Exception {
        String url = urls(TOWN)[0];
        clock(at(9, 0));
        archive(url, at(8, 58), at(8, 30), NOON_CUT);
        fetch(TOWN);
        clock(at(9, 15));
        archive(url, at(9, 13), at(8, 30), NOON_CUT);
        JSONObject told = new JSONObject(REPLIES.get(url)).put("attention", new JSONObject().put("text", "Діють екстрені відключення."));
        told.getJSONObject("meta").put("attentionHash", "a".repeat(64));
        // the end of a real file: the look at the site and the hashes
        REPLIES.put(url, new JSONObject().put("fact", told.remove("fact")).put("attention", told.remove("attention")).toString()
                .replaceFirst("}$", "," + told.toString().substring(1)));
        fetch(TOWN);
        assertEquals(List.of("tail " + url, "whole " + url), SENT);
        assertEquals(Logic.NOTICE_EMERGENCY, Logic.noticeLevel(Store.data(context, TOWN).notice));
        assertEquals(NOON_CUT, slots(TOWN));
        clock(at(9, 30));
        fetch(TOWN);
        assertEquals("the notice is known now", List.of("tail " + url), SENT);
    }

    // ---- two archives of different makes ----------------------------------------------------

    @Test
    public void oneFailureDoesNotSwapTheSource() throws Exception {
        String[] urls = urls("poltava");
        clock(at(9, 0));
        REPLIES.put(urls[0], file(at(8, 58), at(8, 30), NOON_CUT, 0));
        REPLIES.put(urls[1], file(at(8, 59), at(8, 30), ALL_LIGHT, 0));
        fetch("poltava");
        String good = REPLIES.remove(urls[0]);
        clock(at(9, 15));
        assertEquals(Store.FAILED, fetch("poltava"));
        assertFalse(ASKED.contains(urls[1]));
        // an hour without an answer: the second is asked, and where it only tells less of the same publication, it is not taken
        clock(at(10, 5));
        assertEquals(Store.SAME, fetch("poltava"));
        assertEquals(NOON_CUT, slots("poltava"));
        clock(at(10, 30));
        REPLIES.put(urls[1], file(at(10, 28), at(10, 20), EVENING_CUT, 0));
        assertEquals(Store.NEW, fetch("poltava"));
        assertEquals(EVENING_CUT, slots("poltava"));
        // the first source is back with its old file: the later change of the oblenergo stays
        clock(at(10, 45));
        REPLIES.put(urls[0], good);
        assertEquals(Store.SAME, fetch("poltava"));
        assertEquals(EVENING_CUT, slots("poltava"));
        clock(at(11, 0));
        REPLIES.put(urls[0], file(at(10, 58), at(10, 20), EVENING_CUT, 0));
        fetch("poltava");
        clock(at(11, 15));
        fetch("poltava");
        assertEquals("one source is enough again", List.of(urls[0]), ASKED);
    }

    /** A source given an hour to come back is no failure to the phone: no extra jobs, no message. */
    @Test
    public void aSourceGivenTimeIsAskedAtTheNextCheckOnly() throws Exception {
        String[] urls = urls("poltava");
        clock(at(9, 0));
        Shadows.shadowOf(online()).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        REPLIES.put(urls[0], file(at(8, 58), at(8, 30), NOON_CUT, 0));
        fetch("poltava");
        REPLIES.clear();
        clock(at(9, 15));
        assertEquals(Store.SAME, fetch("poltava", false));
        assertEquals("nobody confirmed the schedule", at(9, 0), Store.checkedAt(context, "poltava"));
        assertEquals("asked by hand, the person is told", Store.FAILED, fetch("poltava", true));
        // without the internet it is the phone that has to try again
        online();
        assertEquals(Store.FAILED, fetch("poltava", false));
    }

    /** 1.15 kept the schedule of an archive that is now the reserve, or of one that is gone. */
    @Test
    public void anotherArchiveOfTheSameScheduleIsNoChange() throws Exception {
        online();
        int hour = 8;
        for (String region : List.of("poltava", "vinnytsia")) {
            hour++;
            REPLIES.clear();
            clock(at(hour, 0));
            Prefs.savePlaces(context, List.of(place(region, region, QUEUE)));
            context.getSharedPreferences("feed", Context.MODE_PRIVATE).edit()
                    .putString("json_" + region, file(at(hour - 1, 50), at(hour - 1, 30), ALL_LIGHT, 0)).commit();
            context.getSharedPreferences("feed_state", Context.MODE_PRIVATE).edit()
                    .putString("url_" + region, "https://raw.githubusercontent.com/older/archive/main/x.json").putLong("checked_" + region, at(hour - 1, 50)).commit();
            String url = urls(region)[0];
            REPLIES.put(url, file(at(hour - 1, 58), at(hour - 1, 31), EVENING_CUT, 0));
            Sync.fetchAndApply(context);
            assertEquals(EVENING_CUT, slots(region));
            assertEquals(region, "", Prefs.change(context, region));
            // the next change is the oblenergo's
            clock(at(hour, 15));
            REPLIES.put(url, file(at(hour, 13), at(hour, 10), NOON_CUT, 0));
            Sync.fetchAndApply(context);
            assertFalse(region, Prefs.change(context, region).isEmpty());
        }
    }

    @Test
    public void aReserveReadAndNotTakenIsNotSentAgain() throws Exception {
        String[] urls = urls(STEADY);
        clock(at(9, 0));
        TAGGED.addAll(List.of(urls));
        REPLIES.put(urls[0], file(at(6, 0), at(5, 50), NOON_CUT, 0));
        REPLIES.put(urls[1], file(at(5, 0), at(1, 0), ALL_LIGHT, 0));
        fetch(STEADY);
        assertEquals(List.of("whole " + urls[0], "whole " + urls[1]), SENT);
        clock(at(9, 15));
        fetch(STEADY);
        assertEquals(List.of("same " + urls[0], "same " + urls[1]), SENT);
        clock(at(9, 30));
        REPLIES.put(urls[1], file(at(9, 28), at(9, 20), EVENING_CUT, 0));
        assertEquals(Store.NEW, fetch(STEADY));
        assertEquals(EVENING_CUT, slots(STEADY));
        // now the first one is the file not taken
        clock(at(9, 45));
        fetch(STEADY);
        clock(at(10, 0));
        fetch(STEADY);
        assertEquals(List.of("same " + urls[0], "same " + urls[1]), SENT);
        assertEquals(EVENING_CUT, slots(STEADY));
    }

    @Test
    public void onlyDtekNoticesAreShown() throws Exception {
        String text = "За командою НЕК «Укренерго» застосовуються графіки.";
        clock(at(9, 0));
        for (String region : List.of("poltava", TOWN)) {
            REPLIES.put(urls(region)[0], new JSONObject(file(at(8, 58), at(8, 30), NOON_CUT, 0))
                    .put("attention", new JSONObject().put("text", text)).toString());
            fetch(region);
            assertEquals(TOWN.equals(region) ? text : "", Store.data(context, region).notice);
        }
    }

    // ---- how often the sources are asked --------------------------------------------------

    @Test
    public void wiFiIsAskedEveryTenMinutesAndMobileDataEveryFifteen() throws Exception {
        clock(at(10, 0));
        NetworkCapabilities can = online();
        Prefs.savePlaces(context, List.of(place("a", "lviv", QUEUE)));
        Prefs.setAlerts(context, "a", Logic.newPlaceAlerts());
        REPLIES.put(urls("lviv")[0], file(at(9, 58), at(8, 0), ALL_LIGHT, 0));
        assertTrue(Sync.refreshInBackground(context));
        assertEquals(at(10, 15) * 1000, refreshAlarm());
        Shadows.shadowOf(can).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        Sync.armRefresh(context, Sync.now());
        assertEquals(at(10, 10) * 1000, refreshAlarm());
        ASKED.clear();
        clock(at(10, 7));
        Sync.refreshInBackground(context);
        assertEquals(List.of(), ASKED);
        clock(at(10, 10));
        Sync.refreshInBackground(context);
        assertEquals(1, ASKED.size());
        // on the way the Wi-Fi is gone: the check waits for its fifteen minutes
        Shadows.shadowOf(can).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        clock(at(10, 20));
        ASKED.clear();
        Sync.refreshInBackground(context);
        assertEquals(List.of(), ASKED);
        assertEquals(at(10, 25) * 1000, refreshAlarm());
    }

    private long refreshAlarm() {
        long next = Long.MAX_VALUE;
        for (var alarm : Shadows.shadowOf(context.getSystemService(AlarmManager.class)).getScheduledAlarms()) next = Math.min(next, alarm.triggerAtTime);
        return next;
    }

    @Test
    public void slowRegionsAreAskedTogetherAndAppliedInOrder() {
        List<String> regions = List.of("kyiv", "lviv", "odesa");
        var all = new java.util.concurrent.CountDownLatch(regions.size());
        List<String> applied = new ArrayList<>();
        Sync.together(regions, region -> {
            all.countDown();
            try {
                assertTrue("every region is on its way at once", all.await(10, java.util.concurrent.TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            return region;
        }, applied::add);
        assertEquals(regions, applied);
    }

    @Test
    public void aStoppedRequestStopsEveryRegion() throws Exception {
        clock(at(10, 0));
        online();
        Store.Request request = new Store.Request();
        List<Wire> open = List.of(new Wire(new URL("https://one.invalid/"), null), new Wire(new URL("https://two.invalid/"), null));
        for (Wire wire : open) request.connect(wire);
        request.cancel();
        assertEquals(Store.FAILED, Store.fetch(context, "lviv", Long.MAX_VALUE, true, request));
        org.junit.Assert.assertThrows(java.io.IOException.class, () -> request.connect(open.get(0)));
        assertEquals(List.of(), ASKED);
    }

    @Test
    public void theHourOfTomorrowIsRememberedOncePerDay() throws Exception {
        clock(at(20, 0));
        online();
        Prefs.savePlaces(context, List.of(place("a", "lviv", QUEUE)));
        String url = urls("lviv")[0];
        REPLIES.put(url, file(at(19, 58), at(8, 0), NOON_CUT, 0));
        Sync.fetchAndApply(context);
        assertEquals("", Store.publications(context, "lviv"));
        clock(at(20, 45));
        JSONObject both = new JSONObject(file(at(20, 44), at(20, 31), NOON_CUT, 0));
        JSONObject next = new JSONObject(file(at(20, 44), at(20, 31), EVENING_CUT, 1)).getJSONObject("fact").getJSONObject("data");
        String key = next.keys().next();
        both.getJSONObject("fact").getJSONObject("data").put(key, next.get(key));
        REPLIES.put(url, both.toString());
        Sync.fetchAndApply(context);
        assertEquals(DAY + "=" + (20 * 60 + 31), Store.publications(context, "lviv"));
        // a later change of the same day is not a publication
        clock(at(22, 0));
        both.getJSONObject("fact").put("update", Logic.z(at(21, 55)).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")));
        REPLIES.put(url, both.toString());
        Sync.fetchAndApply(context);
        assertEquals(DAY + "=" + (20 * 60 + 31), Store.publications(context, "lviv"));
    }

    private NetworkCapabilities online() {
        ConnectivityManager network = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities can = ShadowNetworkCapabilities.newInstance();
        Shadows.shadowOf(can).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        Shadows.shadowOf(network).setNetworkCapabilities(network.getActiveNetwork(), can);
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putLong("upd_checked", Sync.now()).commit();
        assertTrue(Store.online(context));
        return can;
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
        JSONObject day = new JSONObject().put("eventDate", dotted(DAY))
                .put("queues", new JSONObject().put(queue, new JSONArray().put(cut)));
        REPLIES.put(RegionalFeed.API + queue, new JSONArray().put(day).toString());
    }

    /** Late in the evening the operator may answer with the next day alone: today comes from the reserve. */
    @Test
    public void anOperatorWithoutTodayLeavesItsTurnToTheReserve() throws Exception {
        clock(at(21, 0));
        Prefs.savePlaces(context, List.of(place("a", REGION, "GPV1.1")));
        official("1.1", "22:30", "00:00");
        REPLIES.computeIfPresent(RegionalFeed.API + "1.1", (url, body) -> body.replace(dotted(DAY), dotted(DAY.plusDays(1))));
        REPLIES.put(urls(REGION)[1], file(at(20, 0), at(8, 0), NOON_CUT, 0));
        assertEquals(Store.NEW, fetch(REGION));
        assertEquals(NOON_CUT, Logic.day(Store.data(context, REGION), "GPV1.1", DAY));
    }

    /** An operator that thinks long over every queue must not use up the time of the reserve. */
    @Test
    public void aSlowOperatorLeavesTimeForTheReserve() throws Exception {
        clock(at(10, 0));
        List<Logic.Place> places = new ArrayList<>();
        for (String queue : List.of("1.1", "1.2", "2.1", "2.2")) {
            places.add(place(queue, REGION, "GPV" + queue));
            official(queue, "22:30", "00:00");
            SLOW.put(RegionalFeed.API + queue, 9_000);
        }
        Prefs.savePlaces(context, places);
        REPLIES.put(urls(REGION)[1], file(at(9, 50), at(8, 0), NOON_CUT, 0));
        assertEquals(Store.NEW, fetch(REGION));
        assertTrue(ASKED.contains(urls(REGION)[1]));
        assertEquals(NOON_CUT, slots(REGION));
    }

    /** The phone takes its time back in the middle of a request: the connection closes at once and the cache stays. */
    @Test
    public void aStoppedCheckClosesItsConnection() throws Exception {
        clock(at(10, 0));
        online();
        String url = urls("lviv")[0];
        SILENT.add(url);
        Store.Request request = new Store.Request();
        AtomicInteger result = new AtomicInteger(Store.NEW);
        Thread check = new Thread(() -> result.set(Sync.fetchRegion(context, "lviv", request)));
        check.start();
        for (int i = 0; i < 500 && !ASKED.contains(url); i++) LockSupport.parkNanos(10_000_000);
        assertTrue(ASKED.contains(url));
        request.cancel();
        check.join(3_000);
        assertFalse("the check still waits for the source", check.isAlive());
        assertEquals(Store.FAILED, result.get());
        assertNull(Store.data(context, "lviv"));
    }

    private static String dotted(java.time.LocalDate day) {
        return day.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu"));
    }

    private static void settle(Activity screen) throws Exception {
        for (int i = 0; i < 500 && (boolean) ReflectionHelpers.getField(screen, "loading"); i++) {
            LockSupport.parkNanos(10_000_000);  // the request runs on its own thread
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
            PanelsAndWordsTest.press(ShadowDialog.getLatestDialog(), "Змінити");
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        }
        assertNotNull(context.getSystemService(JobScheduler.class).getPendingJob(Sync.JOB_NOW));
        assertEquals("the screen says when somebody was really asked", at(11, 48), Store.checkedAt(context, REGION));
        clock(at(11, 50));
        ASKED.clear();
        assertTrue(Sync.refreshInBackground(context));
        assertEquals(List.of(RegionalFeed.API + "1.2"), ASKED);
        assertTrue(Store.knows(context, place("a", REGION, "GPV1.2")));
        assertNotNull(Shadows.shadowOf(context.getSystemService(NotificationManager.class)).getNotification(Logic.noticeSlot("a", true)));
    }

    @Test
    public void aQueueChosenDuringACheckIsAskedForAtTheNextOne() throws Exception {
        clock(at(11, 48));
        online();
        Prefs.savePlaces(context, List.of(place("a", REGION, "GPV1.1")));
        official("1.1", "22:30", "00:00");
        official("1.2", "12:00", "13:00");
        meanwhile = () -> Prefs.savePlaces(context, List.of(place("a", REGION, "GPV1.1"), place("b", REGION, "GPV1.2")));
        assertTrue(Sync.refreshInBackground(context));
        assertFalse(Store.knows(context, place("b", REGION, "GPV1.2")));
        clock(at(11, 49));
        assertTrue(Sync.refreshInBackground(context));
        assertTrue(Store.knows(context, place("b", REGION, "GPV1.2")));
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
        assertNotNull("the change is told too", Shadows.shadowOf(context.getSystemService(NotificationManager.class))
                .getNotification(Logic.noticeSlot("a", false)));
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
