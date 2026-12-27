package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Notification;
import android.app.NotificationManager;
import java.util.Arrays;
import org.json.JSONObject;
import org.junit.Test;
import org.robolectric.annotation.Config;

/** A tomorrow the oblenergo takes back leaves everything that was told of it, and starts anew when it returns. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
public class WithdrawnScheduleTest extends ScreenFixture {
    private static final String DRAFTS = "kyiv_region";
    private static final int NONE = -1;
    private static final int EMPTY = -2;

    private static JSONObject hours(int cut) throws Exception {
        JSONObject hours = new JSONObject();
        for (int h = 1; h <= 24; h++) hours.put("" + h, h == cut + 1 ? "no" : "yes");
        return new JSONObject().put(QUEUE, hours);
    }

    /** The source of Kyiv region answers at this minute: today has an outage at 16:00, tomorrow one at the hour `tomorrow`. */
    private void answered(int hour, int minute, int tomorrow) throws Exception {
        clock(hour, minute);
        long today = Logic.slotStart(DAY, 0);
        JSONObject days = new JSONObject().put("" + today, hours(16));
        if (tomorrow != NONE) days.put("" + Logic.slotStart(DAY.plusDays(1), 0), tomorrow == EMPTY ? new JSONObject() : hours(tomorrow));
        String update = String.format(java.util.Locale.ROOT, "%02d.%02d.%d %02d:%02d", DAY.getDayOfMonth(), DAY.getMonthValue(), DAY.getYear(), hour, minute);
        String file = new JSONObject().put("lastUpdated", Sync.now())
                .put("fact", new JSONObject().put("data", days).put("update", update)).toString();
        assertEquals(Store.NEW, AndroidStoreTest.save(context, DRAFTS, Logic.region(DRAFTS).urls[0], file,
                android.os.SystemClock.elapsedRealtime() + 1000));
    }

    private String tomorrow() {
        return Logic.day(Store.data(context, DRAFTS), QUEUE, DAY.plusDays(1));
    }

    @Test
    public void aDraftThatWasTakenBackWaitsAnew() throws Exception {
        answered(10, 0, 1);
        assertNull(tomorrow());
        answered(10, 20, NONE);
        answered(13, 20, 1);
        assertNull("the same draft, but new again", tomorrow());
        clock(16, 21);
        assertNotNull(tomorrow());
    }

    @Test
    public void aDayWithoutQueuesWasNeverOnTheScreen() throws Exception {
        answered(10, 0, EMPTY);
        answered(10, 10, 1);
        assertNull(tomorrow());
    }

    private Notification schedule() {
        return Arrays.stream(context.getSystemService(NotificationManager.class).getActiveNotifications())
                .filter(n -> n.getId() == Logic.noticeSlot(HOME, false)).map(n -> n.getNotification()).findFirst().orElse(null);
    }

    private void told(String today, String tomorrow, long asked) throws Exception {
        Logic.Data before = Store.data(context, REGION);
        publish(today, tomorrow);
        Sync.notifyNotes(context, REGION, before, Store.data(context, REGION), asked);
        Sync.apply(context);
    }

    @Test
    public void theNoticeOfATomorrowTakenBackLeavesTheShade() throws Exception {
        clock(18, 0);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        told(ALL_LIGHT, null, Sync.now());
        told(ALL_LIGHT, cut(20, 24), Sync.now());
        assertNotNull(schedule());
        Sync.apply(context);
        assertNotNull("still published", schedule());
        told(ALL_LIGHT, null, Sync.now());
        assertNull(schedule());
    }

    @Test
    public void aChangeOfTheDayGoneByWhileAskingIsNotTold() throws Exception {
        clock(23, 59);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        told(ALL_LIGHT, null, Sync.now());
        long asked = Sync.now();
        clock(Logic.slotStart(DAY.plusDays(1), 0) + 1);
        told(cut(47, 48), null, asked);
        assertNull(schedule());
    }

    @Test
    public void aChangeOfTheDayStillGoingOnIsTold() throws Exception {
        clock(12, 0);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        told(ALL_LIGHT, null, Sync.now());
        told(cut(40, 44), null, Sync.now());
        assertNotNull(schedule());
        assertTrue(schedule().getTimeoutAfter() > 0);
        assertFalse(schedule().extras.containsKey("publication_day"));
    }
}
