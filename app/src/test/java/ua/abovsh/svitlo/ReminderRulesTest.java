package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.SystemClock;
import java.util.List;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;

/** Reminders and schedule notices while the schedule, the switches and the phone's settings change under them. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
public class ReminderRulesTest extends AndroidRegressionFixture {
    private static final String HOME = "p1";
    private static final String OBLAST = "kyiv_region";
    private NotificationManager manager;
    private Logic.Alerts alerts;

    /** The test clock only goes forward, so the day starts at midnight here. */
    @Before
    @Override
    public void fixClock() {
        context = RuntimeEnvironment.getApplication();
        manager = context.getSystemService(NotificationManager.class);
        clock(0, 0);
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Prefs.savePlaces(context, List.of(place(HOME, "Дім")));
        alerts = new Logic.Alerts();
        alerts.schedule(false);
        wanted();
    }

    private static long at(int hour, int minute) {
        return DAY.atTime(hour, minute).atZone(Logic.KYIV).toEpochSecond();
    }

    private static void clock(int hour, int minute) {
        SystemClock.setCurrentTimeMillis(at(hour, minute) * 1000);
        assertEquals(at(hour, minute), Sync.now());
    }

    private void wanted() {
        Prefs.setAlerts(context, HOME, alerts);
    }

    /** The day in pairs: the slots up to this hour, then the state of the slots up to the next one. */
    private static String slots(Object... parts) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i += 2) {
            int until = (int) Math.round(((Number) parts[i + 1]).doubleValue() * 2);
            while (out.length() < until) out.append(parts[i]);
        }
        return out.toString();
    }

    private void store(String slots) throws Exception {
        context.getSharedPreferences(FEED, Context.MODE_PRIVATE).edit()
                .putString(STORED_FEED, feed(DAY, slots, Sync.now())).commit();
    }

    /** A new file as a check delivers it: what it changed is told, then everything is armed again. */
    private void arrives(String slots) throws Exception {
        Logic.Data before = Store.data(context, REGION);
        store(slots);
        Sync.notifyNotes(context, REGION, before, Store.data(context, REGION), Sync.now());
        Sync.fireDue(context);
        Sync.apply(context);
    }

    private Notification shown(boolean reminder) {
        return Shadows.shadowOf(manager).getNotification(Logic.noticeSlot(HOME, reminder));
    }

    private String title() {
        return shown(true).extras.getCharSequence(Notification.EXTRA_TITLE).toString();
    }

    private long change() {
        return shown(true).extras.getLong("reminder_change");
    }

    private long nextAlarm(String action) {
        for (ShadowAlarmManager.ScheduledAlarm alarm : Shadows.shadowOf(context.getSystemService(AlarmManager.class)).getScheduledAlarms()) {
            if (action.equals(Shadows.shadowOf(alarm.operation).getSavedIntent().getAction())) return alarm.triggerAtTime / 1000;
        }
        return 0;
    }

    private void turnOff(String channel) {
        Sync.ensureChannels(context);
        manager.deleteNotificationChannel(channel);
        manager.createNotificationChannel(new NotificationChannel(channel, channel, NotificationManager.IMPORTANCE_NONE));
    }

    @Test
    public void anOutageAndTheCountdownToItsEndAreBothRead() throws Exception {
        alerts.leadOff = 0;
        for (int lead : new int[] {30, 60}) {
            Prefs.forgetNotices(context, HOME);
            alerts.leadOn = lead;
            wanted();
            int hour = lead == 30 ? 10 : 14;
            store(slots('1', hour, '0', hour + .5, '1', 24));
            clock(hour, 0);
            Sync.fireDue(context);
            assertTrue(title(), title().endsWith("Вимкнення світла"));
            assertEquals(at(hour, 5), Sync.nextAlert(context, HOME, Sync.now()).at);
            clock(hour, 5);
            Sync.fireDue(context);
            assertTrue(title(), title().endsWith("Увімкнуть світло"));
            assertEquals(at(hour, 30), change());
        }
    }

    @Test
    public void anOutageToldLateIsStillReadBeforeTheCountdown() throws Exception {
        alerts.leadOff = 0;
        alerts.leadOn = 30;
        wanted();
        store(slots('1', 10, '0', 10.5, '1', 24));
        clock(10, 6);  // the phone woke the app late: both reminders are due
        Sync.fireDue(context);
        assertTrue(title(), title().endsWith("Вимкнення світла"));
        assertEquals(at(10, 11), Sync.nextAlert(context, HOME, Sync.now()).at);
        Sync.fireDue(context);
        assertTrue("another check does not hurry it", title().endsWith("Вимкнення світла"));
        clock(10, 11);
        Sync.fireDue(context);
        assertTrue(title(), title().endsWith("Увімкнуть світло"));
    }

    @Test
    public void aCorrectedNoticeDoesNotHoldBackTheNextWarning() throws Exception {
        alerts.leadOff = 15;
        alerts.leadOn = 0;
        wanted();
        store(slots('0', 11.5, '1', 14, '0', 24));
        clock(11, 30);
        Sync.fireDue(context);
        assertTrue(title(), title().endsWith("Увімкнення світла"));
        clock(11, 54);
        store(slots('0', 11.5, '1', 12, '0', 24));
        Sync.apply(context);  // the notice on screen gets its new end, silently
        Sync.fireDue(context);
        assertEquals("the outage in six minutes is told at once", at(12, 0), change());
    }

    /** The outage goes on, its end was moved: the reminder on screen says the new one and lives as long. */
    @Test
    public void aReminderOnScreenFollowsTheMovedEnd() throws Exception {
        alerts.leadOff = 0;
        alerts.on = false;
        wanted();
        store(slots('1', 10, '0', 14, '1', 24));
        clock(10, 0);
        Sync.fireDue(context);
        assertTrue(words(), words().contains("14:00"));
        assertEquals(4 * 3600_000L, shown(true).getTimeoutAfter());
        clock(11, 0);
        store(slots('1', 10, '0', 12, '1', 24));
        Sync.apply(context);
        assertTrue(words(), words().contains("12:00"));
        assertFalse(words(), words().contains("14:00"));
        assertEquals(3600_000L, shown(true).getTimeoutAfter());
        assertTrue("silently", (shown(true).flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0);
    }

    private String words() {
        return shown(true).extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString();
    }

    /** A check that takes an old reminder back must not meet one the alarm is posting in its place. */
    @Test
    public void aCheckWaitsWhileAReminderIsBeingPosted() throws Exception {
        alerts.leadOff = 0;
        alerts.leadOn = 0;
        wanted();
        store(slots('1', 10, '0', 14, '1', 24));
        clock(10, 0);
        Sync.fireDue(context);
        clock(11, 0);
        store(slots('1', 10, '0', 11, '1', 24));
        var reconcile = Sync.class.getDeclaredMethod("reconcile", Context.class, String.class);
        reconcile.setAccessible(true);
        Thread check = new Thread(() -> {
            try {
                reconcile.invoke(null, context, REGION);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        synchronized (Sync.class) {  // as fireDue holds it
            check.start();
            check.join(700);
            assertNotNull("the check changed the slot under the alarm", shown(true));
            Sync.fireDue(context);
        }
        check.join();
        assertTrue(title(), title().endsWith("Увімкнення світла"));
    }

    @Test
    public void anEarlierOutageAddedLaterTakesTheCountdown() throws Exception {
        alerts.leadOff = 60;
        wanted();
        store(slots('1', 12, '0', 24));
        clock(11, 0);
        Sync.fireDue(context);
        assertEquals(at(12, 0), change());
        clock(11, 5);
        arrives(slots('1', 11.5, '3', 12, '0', 24));
        assertEquals(at(11, 30), change());
        // the countdown it replaced comes back once the earlier change is there
        clock(11, 30);
        Sync.fireDue(context);
        assertEquals(at(12, 0), change());
    }

    @Test
    public void anOutageTakenBackAndReturnedIsToldAgain() throws Exception {
        alerts.leadOff = 60;
        wanted();
        store(slots('1', 12, '0', 24));
        clock(11, 0);
        Sync.fireDue(context);
        clock(11, 15);
        arrives(ALL_LIGHT);
        assertNull(shown(true));
        clock(11, 30);
        arrives(slots('1', 12, '0', 24));
        assertNotNull(shown(true));
        assertEquals(at(12, 0), change());
    }

    @Test
    public void aReminderSwipedAwayStaysAwayWhileTheScheduleKeepsIt() throws Exception {
        alerts.leadOff = 60;
        wanted();
        store(slots('1', 12, '0', 24));
        clock(11, 0);
        Sync.fireDue(context);
        manager.cancel(Logic.noticeSlot(HOME, true));
        clock(11, 15);
        arrives(slots('1', 12, '0', 23, '1', 24));
        assertNull(shown(true));
    }

    @Test
    public void aReminderIsNotLostWhileThePhoneStopsNotifications() throws Exception {
        store(slots('1', 12, '0', 24));
        Shadows.shadowOf(manager).setNotificationsEnabled(false);
        clock(11, 50);
        Sync.fireDue(context);
        Sync.apply(context);
        manager.cancelAll();  // the phone drops them; the simulator keeps them
        long alarm = nextAlarm(Sync.ACTION_NOTIFY);
        assertTrue("no alarm each second while nothing can be shown", alarm == 0 || alarm >= at(12, 0));
        Shadows.shadowOf(manager).setNotificationsEnabled(true);
        clock(11, 51);
        Sync.deliverDue(context);
        assertEquals(at(12, 0), change());
    }

    @Test
    public void notificationsAllowedFromTheSettingsScreenBringTheReminderAtOnce() throws Exception {
        store(slots('1', 12, '0', 24));
        Shadows.shadowOf(manager).setNotificationsEnabled(false);
        clock(11, 50);
        try (var screen = org.robolectric.Robolectric.buildActivity(SettingsActivity.class).setup()) {
            assertNull(shown(true));
            screen.pause();
            Shadows.shadowOf(manager).setNotificationsEnabled(true);
            clock(11, 51);
            screen.resume();
            assertEquals(at(12, 0), change());
        }
    }

    @Test
    public void aChannelTurnedOffInThePhoneStaysOffAtNight() throws Exception {
        Prefs.setFlag(context, "quiet", true);
        store(slots('1', 23.5, '0', 24));
        turnOff(Sync.CH_REMIND);
        clock(23, 15);
        Sync.fireDue(context);
        assertNull(shown(true));
    }

    @Test
    public void quietNightsStillUseTheQuietChannel() throws Exception {
        Prefs.setFlag(context, "quiet", true);
        store(slots('1', 23.5, '0', 24));
        clock(23, 15);
        Sync.fireDue(context);
        assertEquals(Sync.CH_QUIET, shown(true).getChannelId());
    }

    @Test
    public void anOutageWhoseEndMovedIntoThePastLeavesTheShade() throws Exception {
        alerts.leadOff = 0;
        alerts.on = false;
        wanted();
        store(slots('1', 10, '0', 14, '1', 24));
        clock(10, 0);
        Sync.fireDue(context);
        assertNotNull(shown(true));
        clock(11, 5);
        arrives(slots('1', 10, '0', 11, '1', 24));
        assertNull(shown(true));
    }

    @Test
    public void aScheduleNoticeThatBecameUntrueGoesEvenWithScheduleNoticesOff() throws Exception {
        alerts.schedule(true);
        wanted();
        clock(9, 0);
        Logic.Data none = new Logic.Data();
        store(ALL_LIGHT);
        Sync.notifyNotes(context, REGION, none, Store.data(context, REGION), Sync.now());
        assertNotNull(shown(false));
        alerts.schedule(false);
        wanted();
        clock(9, 10);
        arrives(ALL_LIGHT);
        assertNotNull("nothing changed: the notice is still true", shown(false));
        clock(9, 15);
        arrives(slots('1', 10, '0', 14, '1', 24));
        assertNull(shown(false));
    }

    // ---- Kyiv region: a day first held back as a draft ---------------------------------

    private void oblast(String slots, String tomorrow, long changed) throws Exception {
        JSONObject days = new JSONObject().put(Long.toString(at(0, 0)), row(slots));
        if (tomorrow != null) days.put(Long.toString(Logic.slotStart(DAY, 48)), row(tomorrow));
        context.getSharedPreferences(FEED, Context.MODE_PRIVATE).edit().putString("json_" + OBLAST, new JSONObject()
                .put("lastUpdated", Sync.now()).put("fact", new JSONObject().put("data", days).put("update",
                        Logic.z(changed).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")))).toString()).commit();
    }

    private static JSONObject row(String slots) throws Exception {
        JSONObject hours = new JSONObject();
        for (int h = 1; h <= 24; h++) hours.put(Integer.toString(h), slots.charAt(2 * h - 2) == '0' ? "no" : "yes");
        return new JSONObject().put(QUEUE, hours);
    }

    private void oblastPlace() {
        Logic.Place place = place(HOME, "Дім");
        place.region = OBLAST;
        Prefs.savePlaces(context, List.of(place));
        alerts.off = false;
        alerts.on = false;
        alerts.schedule(true);
        wanted();
    }

    @Test
    public void aDayHeldBackAsADraftIsToldWhenItAppears() throws Exception {
        oblastPlace();
        String today = slots('1', 12, '0', 14, '1', 24);
        String night = slots('0', 2, '1', 24);
        clock(19, 0);
        oblast(today, night, at(19, 0));
        Sync.apply(context);
        assertNull(shown(false));
        clock(21, 59);
        Sync.apply(context);
        assertNull(shown(false));
        clock(22, 0);
        Sync.apply(context);
        assertEquals("Графік на завтра", shown(false).extras.getCharSequence(Notification.EXTRA_TITLE).toString());
        // once: neither the next check nor a file with another collection time repeats it
        manager.cancelAll();
        clock(22, 15);
        Logic.Data before = Store.data(context, OBLAST);
        oblast(today, night, at(19, 0));
        Sync.notifyNotes(context, OBLAST, before, Store.data(context, OBLAST), Sync.now());
        Sync.apply(context);
        assertNull(shown(false));
    }

    @Test
    public void aDraftReplacedByTheRealDayIsToldOnce() throws Exception {
        oblastPlace();
        String today = slots('1', 12, '0', 14, '1', 24);
        clock(19, 0);
        oblast(today, slots('0', 2, '1', 24), at(19, 0));
        Sync.apply(context);
        clock(19, 40);
        Logic.Data before = Store.data(context, OBLAST);
        oblast(today, slots('0', 2, '1', 16, '0', 20, '1', 24), at(19, 40));
        Sync.notifyNotes(context, OBLAST, before, Store.data(context, OBLAST), Sync.now());
        assertNotNull(shown(false));
        manager.cancelAll();
        Sync.apply(context);
        assertNull(shown(false));
        assertFalse(Prefs.notes(context, HOME).isEmpty());
    }
}
