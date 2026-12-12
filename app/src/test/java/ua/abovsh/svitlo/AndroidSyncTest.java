package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowPausedLooper;

public class AndroidSyncTest extends AndroidRegressionFixture {
    private static final String FIRST = "p1";
    private static final String SECOND = "p2";
    private static final String PLACE_EXTRA = "notice_place";

    @Test
    public void oneScheduleNotificationPerPlaceEvenWhenTheSameFeedArrivesTwice() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Logic.Place first = place(FIRST, "Бібліотека");
        Logic.Place second = place(SECOND, "Музей");
        Logic.Place unrelated = place("p3", "Клуб");
        unrelated.region = RegionalFeed.CV;
        Prefs.savePlaces(context, List.of(first, second, unrelated));
        for (Logic.Place place : Prefs.places(context)) Prefs.setAlerts(context, place.id, Logic.newPlaceAlerts());

        Logic.Data before = new Logic.Data();
        Logic.Data after = new Logic.Data();
        after.days.put(DAY.plusDays(1), Map.of(QUEUE, "0".repeat(48)));
        Sync.notifyNotes(context, REGION, before, after, NOW);
        Map<String, Integer> delivered = children();
        assertEquals(Set.of(FIRST, SECOND), delivered.keySet());
        assertNotEquals(delivered.get(FIRST), delivered.get(SECOND));
        Sync.updateNotificationGroup(context);
        assertTrue(java.util.Arrays.stream(context.getSystemService(NotificationManager.class).getActiveNotifications())
                .anyMatch(n -> n.getId() == 900 && n.getNotification().extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("Музей · Графік опубліковано")));

        for (int id : delivered.values()) context.getSystemService(NotificationManager.class).cancel(id);
        Sync.notifyNotes(context, REGION, before, after, NOW);
        assertTrue("The same schedule must stay seen after dismissal", children().isEmpty());
    }

    @Test
    public void aChangeIsKeptForItsScreenAndItsNotificationSaysWhatHappenedAndOpensIt() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Prefs.savePlaces(context, List.of(place(FIRST, "Бібліотека"), place(SECOND, "Музей")));
        Logic.Alerts quiet = Logic.newPlaceAlerts();
        quiet.schedule(false);
        Prefs.setAlerts(context, FIRST, Logic.newPlaceAlerts());
        Prefs.setAlerts(context, SECOND, quiet);
        String was = "0".repeat(18) + "1".repeat(13) + "0".repeat(8) + "1".repeat(9);
        String now = "0".repeat(18) + "1".repeat(14) + "0".repeat(8) + "1".repeat(8);
        Logic.Data before = new Logic.Data();
        before.days.put(DAY, Map.of(QUEUE, was));
        Logic.Data after = new Logic.Data();
        after.days.put(DAY, Map.of(QUEUE, now));
        Sync.notifyNotes(context, REGION, before, after, NOW);

        for (String id : List.of(FIRST, SECOND)) {
            Logic.Changed kept = Logic.changed(Prefs.change(context, id), DAY, NOW + 60);
            assertTrue("kept for " + id + ", notifications or not", kept != null && kept.old.equals(was) && kept.neu.equals(now));
        }
        Map<String, Integer> delivered = children();
        assertEquals(Set.of(FIRST), delivered.keySet());
        android.app.Notification shown = null;
        for (StatusBarNotification active : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (active.getId() == delivered.get(FIRST)) shown = active.getNotification();
        }
        assertEquals("Графік змінено", shown.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString());
        assertEquals("Бібліотека · 16:00–20:00\nВимкнення перенесено", shown.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString());
        assertTrue(shown.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString().contains("16:00–20:00 · Вимкнення перенесено\nБуло 15:30–19:30"));
        Intent open = Shadows.shadowOf(shown.contentIntent).getSavedIntent();
        Logic.Changed carried = Logic.notifiedChange(open.getStringExtra(MainActivity.EXTRA_CHANGE), NOW + 60);
        assertTrue("the notification carries its own change", carried != null && carried.day.equals(DAY.toString())
                && carried.old.equals(was) && carried.neu.equals(now));
        assertEquals(FIRST, open.getStringExtra(MainActivity.EXTRA_PLACE));
    }

    /** 2026-12-09: both days changed, the place keeps one change; the notification still opens the one it names first. */
    @Test
    public void aNotificationOfBothDaysOpensItsOwnChangeNotTheOneThePlaceKeeps() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Prefs.savePlaces(context, List.of(place(FIRST, "Бібліотека")));
        Prefs.setAlerts(context, FIRST, Logic.newPlaceAlerts());
        String was = "0".repeat(18) + "1".repeat(13) + "0".repeat(8) + "1".repeat(9);
        String now = "0".repeat(18) + "1".repeat(14) + "0".repeat(8) + "1".repeat(8);
        Logic.Data before = new Logic.Data();
        before.days.put(DAY, Map.of(QUEUE, was));
        before.days.put(DAY.plusDays(1), Map.of(QUEUE, was));
        Logic.Data after = new Logic.Data();
        after.days.put(DAY, Map.of(QUEUE, now));
        after.days.put(DAY.plusDays(1), Map.of(QUEUE, now));
        Sync.notifyNotes(context, REGION, before, after, NOW);

        android.app.Notification shown = null;
        for (StatusBarNotification active : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (active.getId() == children().get(FIRST)) shown = active.getNotification();
        }
        assertNotNull(shown);
        Intent open = Shadows.shadowOf(shown.contentIntent).getSavedIntent();
        Logic.Changed carried = Logic.notifiedChange(open.getStringExtra(MainActivity.EXTRA_CHANGE), NOW + 60);
        assertNotNull(carried);
        assertNotNull(carried.next);
        assertEquals(DAY.plusDays(1).toString(), carried.next.day);
        assertTrue("today's change, named first", carried != null && carried.day.equals(DAY.toString()) && carried.neu.equals(now));
    }

    @Test
    public void unblockOpensTheSwitchThatStopsTheNotifications() {
        Logic.Blocked channel = new Logic.Blocked("x", "schedule");
        Intent one = Sync.unblock(context, channel);
        assertEquals(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, one.getAction());
        assertEquals("schedule", one.getStringExtra(android.provider.Settings.EXTRA_CHANNEL_ID));
        assertEquals(context.getPackageName(), one.getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE));
        Intent all = Sync.unblock(context, new Logic.Blocked("x", null));
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, all.getAction());
    }

    @Test
    public void orderedAlarmFinishesAndRequestsANetworkConstrainedRetryOffline() throws Exception {
        Shadows.shadowOf(context.getSystemService(ConnectivityManager.class)).setActiveNetworkInfo(null);
        assertFalse(Store.online(context));
        Prefs.savePlaces(context, List.of(place(FIRST, "Бібліотека")));
        AlarmReceiver alarm = new AlarmReceiver();
        boolean[] finished = {false};
        BroadcastReceiver completion = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                finished[0] = true;
            }
        };
        context.registerReceiver(alarm, new IntentFilter(Sync.ACTION_REFRESH), Context.RECEIVER_NOT_EXPORTED);
        try {
            context.sendOrderedBroadcast(new Intent(Sync.ACTION_REFRESH).setPackage(context.getPackageName()),
                    null, completion, null, 0, null, null);
            ShadowPausedLooper main = (ShadowPausedLooper) Shadows.shadowOf(Looper.getMainLooper());
            long stop = System.nanoTime() + 2_000_000_000L;
            main.idle();
            while (!finished[0]) {
                long remainingMillis = TimeUnit.NANOSECONDS.toMillis(stop - System.nanoTime());
                if (remainingMillis <= 0) break;
                main.poll(remainingMillis);
                main.idle();
            }
            assertTrue("The ordered broadcast must complete after goAsync", finished[0]);
            JobInfo retry = context.getSystemService(JobScheduler.class).getPendingJob(Sync.JOB_NOW);
            assertNotNull(retry);
            assertEquals(FetchJob.class.getName(), retry.getService().getClassName());
            assertNotNull(retry.getRequiredNetwork());
        } finally {
            context.unregisterReceiver(alarm);
        }
    }

    @Test
    public void definiteRestorationFollowsAPossibleOne() {
        String slots = "0".repeat(24) + "3".repeat(4) + "1".repeat(20);
        Logic.Place place = place(FIRST, "Бібліотека");
        Logic.Alerts alerts = new Logic.Alerts();
        long restoration = DAY.atTime(14, 0).atZone(Logic.KYIV).toEpochSecond();
        String definiteOutage = slots.replace('3', '0');
        assertTrue("Fixture must send a reminder for an uninterrupted outage",
                hasRestorationReminder(place, definiteOutage, alerts, restoration));
        assertTrue("Missing the 14:00 restoration reminder after a possible restoration",
                hasRestorationReminder(place, slots, alerts, restoration));
    }

    @Test
    public void rereadingTheScheduleKeepsOnlyTheReminderThatHasNotFired() throws Exception {
        long observed = Sync.now();
        LocalDate today = Logic.today(observed);
        long before = today.atTime(10, 0).atZone(Logic.KYIV).toEpochSecond();
        Logic.Place place = place(FIRST, "Бібліотека");
        Prefs.savePlaces(context, List.of(place));
        Prefs.setAlerts(context, place.id, new Logic.Alerts());
        String slots = "0".repeat(24) + "3".repeat(4) + "1".repeat(20);
        context.getSharedPreferences(FEED, Context.MODE_PRIVATE).edit()
                .putString(STORED_FEED, feed(today, slots, observed)).apply();
        List<Object[]> beforeFiring = Sync.upcoming(context, before);
        assertEquals(2, beforeFiring.size());
        Logic.Event possible = (Logic.Event) beforeFiring.get(0)[0];
        Logic.Event definite = (Logic.Event) beforeFiring.get(1)[0];
        Prefs.addFired(context, possible.key(), before);
        List<Object[]> remaining = Sync.upcoming(context, before);
        assertEquals(1, remaining.size());
        assertEquals(definite.key(), ((Logic.Event) remaining.get(0)[0]).key());
        Prefs.addFired(context, definite.key(), before);
        assertTrue(Sync.upcoming(context, before).isEmpty());
    }

    private static boolean hasRestorationReminder(Logic.Place place, String slots, Logic.Alerts alerts,
            long restoration) {
        return Logic.events(place, slots, DAY, NOW, alerts).stream()
                .anyMatch(event -> event.kind == Logic.Event.SOON_ON && event.change == restoration);
    }

    private Map<String, Integer> children() {
        Map<String, Integer> ids = new HashMap<>();
        for (StatusBarNotification active : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            String place = active.getNotification().extras.getString(PLACE_EXTRA);
            if (place != null) {
                assertFalse("Duplicate notification for " + place, ids.containsKey(place));
                ids.put(place, active.getId());
            }
        }
        return ids;
    }
}
