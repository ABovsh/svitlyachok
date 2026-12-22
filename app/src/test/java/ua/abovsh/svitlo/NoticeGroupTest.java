package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowNotificationManager;

/** The summary of several places while Android is still working through what it was asked to show. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo", shadows = NoticeGroupTest.QueueingManager.class)
public class NoticeGroupTest extends AndroidRegressionFixture {
    private static final int SUMMARY = 900;
    private static final String HOME = "p1";
    private NotificationManager manager;
    private QueueingManager queue;

    /** As in the phone: a post is queued before it is listed, and a cancelled summary takes its children along. */
    @Implements(NotificationManager.class)
    public static class QueueingManager extends ShadowNotificationManager {
        private final Set<Integer> queued = new HashSet<>();

        @Implementation
        @Override
        protected void notify(String tag, int id, Notification notification) {
            if (getNotification(tag, id) == null) queued.add(id);
            super.notify(tag, id, notification);
        }

        @Implementation
        @Override
        protected void cancel(int id) {
            if (id == SUMMARY && getNotification(null, id) != null) {
                for (StatusBarNotification shown : super.getActiveNotifications()) {
                    if (shown.getId() != SUMMARY && shown.getNotification().getGroup() != null) super.cancel(shown.getId());
                }
            }
            super.cancel(id);
        }

        @Implementation
        @Override
        public StatusBarNotification[] getActiveNotifications() {
            List<StatusBarNotification> listed = new ArrayList<>(Arrays.asList(super.getActiveNotifications()));
            listed.removeIf(shown -> queued.contains(shown.getId()));
            return listed.toArray(new StatusBarNotification[0]);
        }

        void settle() { queued.clear(); }
    }

    @Before
    public void twoPlaces() {
        manager = context.getSystemService(NotificationManager.class);
        queue = Shadow.extract(manager);
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Prefs.savePlaces(context, List.of(place(HOME, "Дім"), place("p2", "Дача")));
        for (Logic.Place place : Prefs.places(context)) Sync.forget(context, place.id);  // nothing is left of the test before
    }

    private Notification shown(int id) {
        return queue.getNotification(null, id);
    }

    private void reminder() {
        Logic.Notice notice = new Logic.Notice();
        notice.title = "Вимкнуть світло";
        notice.text = "13:30–17:30";
        Sync.post(context, HOME, Sync.CH_REMIND, notice, true);
        queue.settle();
        Sync.updateNotificationGroup(context);
        queue.settle();
        assertNotNull(shown(SUMMARY));
    }

    private void change() {
        Sync.post(context, HOME, Sync.CH_SCHEDULE, "Графік змінено", "Світла на 3 год більше");
    }

    @Test
    public void aChangeThatTakesTheLastReminderBackIsStillTold() {
        reminder();
        manager.cancel(Logic.noticeSlot(HOME, true));
        change();
        Sync.updateNotificationGroup(context);
        assertNotNull("the notice went with the summary", shown(Logic.noticeSlot(HOME, false)));
        assertNotNull(shown(SUMMARY));
        assertEquals("Дім · Графік змінено", shown(SUMMARY).extras.getCharSequence(Notification.EXTRA_TEXT).toString());
    }

    @Test
    public void theSummaryGoesWithItsLastNotice() {
        reminder();
        change();
        queue.settle();
        manager.cancel(Logic.noticeSlot(HOME, true));
        manager.cancel(Logic.noticeSlot(HOME, false));
        SystemClock.setCurrentTimeMillis((NOW + 60) * 1000);
        Sync.updateNotificationGroup(context);
        assertNull(shown(SUMMARY));
    }

    @Test
    public void aNoticeSwipedAwayAtOnceLeavesNoSummary() {
        change();
        queue.settle();
        swipe(Logic.noticeSlot(HOME, false));
        assertNull(shown(SUMMARY));
    }

    /** As in the phone: the notice leaves the list, then the app is told. */
    private void swipe(int id) {
        android.content.Intent told = Shadows.shadowOf(shown(id).deleteIntent).getSavedIntent();
        manager.cancel(id);
        new AlarmReceiver().onReceive(context, told);
    }

    @Test
    public void swipingOnePlaceKeepsTheNoticeOfAnotherOnItsWay() {
        change();
        queue.settle();
        Sync.updateNotificationGroup(context);
        queue.settle();
        Sync.post(context, "p2", Sync.CH_SCHEDULE, "Графік змінено", "Світла на 2 год менше");
        swipe(Logic.noticeSlot(HOME, false));
        assertNotNull("the notice of the other place went with the summary", shown(Logic.noticeSlot("p2", false)));
        assertNotNull(shown(SUMMARY));
    }

    @Test
    public void aLateOutageNoticeIsReadEvenBeforeThePhoneListsIt() throws Exception {
        Logic.Alerts alerts = new Logic.Alerts();
        alerts.leadOff = 0;
        alerts.leadOn = 30;
        Prefs.setAlerts(context, HOME, alerts);
        context.getSharedPreferences(FEED, 0).edit()
                .putString(STORED_FEED, feed(DAY, Logic.repeat('1', 44) + "0" + Logic.repeat('1', 3), NOW)).commit();
        SystemClock.setCurrentTimeMillis(DAY.atTime(22, 6).atZone(Logic.KYIV).toEpochSecond() * 1000);
        Sync.fireDue(context);
        Sync.fireDue(context);  // the check that came with the alarm is ready at once
        String title = shown(Logic.noticeSlot(HOME, true)).extras.getCharSequence(Notification.EXTRA_TITLE).toString();
        assertEquals("🔴 Вимкнення світла", title);
    }

    @Test
    public void aNoticeThePhoneHoldsBackAtNightBringsNoSummary() {
        Prefs.setFlag(context, "quiet", true);
        Sync.ensureChannels(context);
        manager.deleteNotificationChannel(Sync.CH_QUIET);
        manager.createNotificationChannel(new android.app.NotificationChannel(Sync.CH_QUIET, Sync.CH_QUIET, NotificationManager.IMPORTANCE_NONE));
        SystemClock.setCurrentTimeMillis(DAY.atTime(23, 15).atZone(Logic.KYIV).toEpochSecond() * 1000);
        change();
        assertNull(shown(SUMMARY));
    }

    @Test
    public void aRemovedPlaceTakesItsFreshNoticeAndTheSummary() {
        change();
        Sync.forget(context, HOME);
        assertNull(shown(Logic.noticeSlot(HOME, false)));
        assertNull(shown(SUMMARY));
    }
}
