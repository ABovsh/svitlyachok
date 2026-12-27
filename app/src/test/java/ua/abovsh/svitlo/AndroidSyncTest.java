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
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPausedLooper;

@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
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
                .anyMatch(n -> n.getId() == 900 && n.getNotification().extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("Музей · Графік на завтра")));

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
        assertEquals("Бібліотека · 20.11 · 1 зміна\nСвітла стільки ж", shown.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString());
        assertTrue(shown.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString().contains("🔴 16:00\u00a0–\u00a020:00 · було 15:30\u00a0–\u00a019:30\n"));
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

    private android.os.Bundle posted(Logic.Notice notice, boolean reminder) {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        Sync.post(context, FIRST, reminder ? Sync.CH_REMIND : Sync.CH_SCHEDULE, notice, reminder);
        return Shadows.shadowOf(context.getSystemService(NotificationManager.class))
                .getNotification(Logic.noticeSlot(FIRST, reminder)).extras;
    }

    private Logic.Notice reminder(String timeline) {
        Logic.Event first = Logic.events(place(FIRST, "Дім"), timeline, DAY, NOW, new Logic.Alerts()).get(0);
        return Logic.eventText(first, timeline, DAY);
    }

    @Test
    public void remindersStopAtTheLastPublishedSlot() {
        String missing = "2".repeat(48);
        String prefix = "📍 Дім\n🕒 22:30\u00a0–\u00a024:00 · ";
        String note = "\nГрафік на завтра ще не опубліковано";
        assertEquals(prefix + "1 год 30 хв без світла" + note,
                posted(reminder("1".repeat(45) + "000" + missing), true).getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString());
        assertEquals(prefix + "1 год 30 хв світла" + note, reminder("0".repeat(45) + "111" + missing).text);
        assertEquals(prefix + "До 1 год 30 хв без світла" + note, reminder("1".repeat(45) + "333" + missing).text);
        assertEquals(prefix + "До 1 год 30 хв світла" + note, reminder("0".repeat(45) + "333" + missing).text);
        assertEquals("📍 Дім\n🕒 22:30\u00a0–\u00a023:00 · 30 хв без світла\nДалі даних немає до 23:30", reminder("1".repeat(45) + "021").text);
        assertEquals(prefix + "1 год 30 хв без світла", reminder("1".repeat(45) + "0001").text);
    }

    @Test
    public void collapsedReminderSeparatesClockAndDuration() {
        Logic.Notice notice = reminder("1".repeat(27) + "0".repeat(10) + "1".repeat(11));
        assertEquals("Дім · 13:30–18:30 · 5 год", posted(notice, true).getCharSequence(android.app.Notification.EXTRA_TEXT).toString());
        assertEquals("📍 Дім\n🕒 13:30\u00a0–\u00a018:30 · 5 год без світла", notice.text);
        assertEquals("Дім · 22:30–24:00 · До 1 год 30 хв", reminder("1".repeat(45) + "333").brief);
    }

    private static List<Logic.Note> publishedDays(Logic.Place home) {
        Logic.Data data = new Logic.Data();
        String day = "0".repeat(9) + "1".repeat(13) + "0".repeat(12) + "1".repeat(11) + "000";
        LocalDate date = LocalDate.of(2026, 12, 10);
        data.days.put(date, Map.of(home.group, day));
        data.days.put(date.plusDays(1), Map.of(home.group, day));
        return Logic.notes(home, new Logic.Data(), data, Logic.slotStart(date, 20));
    }

    private static final String PUBLISHED_ROWS = """
            🔴 00:00\u00a0–\u00a004:30 · 4 год 30 хв
            🔴 11:00\u00a0–\u00a017:00 · 6 год
            🔴 22:30\u00a0–\u00a024:00 · 1 год 30 хв""";

    @Test
    public void publishedDayHasSeparateTitlesAndTimedRows() {
        Logic.Place home = place(FIRST, "Дім");
        home.group = "GPV3.2";
        for (Logic.Note day : publishedDays(home)) {
            String word = day.today ? "сьогодні" : "завтра";
            String title = "Графік на " + word;
            android.os.Bundle extras = posted(Logic.scheduleNotice(home, List.of(day)), false);
            assertEquals(title, extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString());
            assertEquals(title + (day.today ? " · 10 грудня" : " · 11 грудня"),
                    extras.getCharSequence(android.app.Notification.EXTRA_TITLE_BIG, "").toString());
            assertEquals("Дім · 3 вимкнення · ⚡ 50%",
                    extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString());
            android.text.Spanned big = (android.text.Spanned) extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT);
            assertEquals("📍 Дім · черга 3.2\n" + PUBLISHED_ROWS + "\n⚡ Світло 12 год · 50%", big.toString());
            for (String range : List.of("00:00\u00a0–\u00a004:30", "11:00\u00a0–\u00a017:00", "22:30\u00a0–\u00a024:00")) {
                int start = big.toString().indexOf(range);
                int stop = start + range.length();
                assertEquals(1, big.getSpans(start, stop, android.text.style.StyleSpan.class).length);
                assertEquals(0, big.getSpans(stop + 1, stop + 4, android.text.style.StyleSpan.class).length);
            }
            Logic.Notice single = Logic.scheduleNotice(Logic.inNotices(home, 1), List.of(day));
            assertTrue(single.text.startsWith(PUBLISHED_ROWS));
            assertEquals("3 вимкнення · ⚡ 50%", single.brief);
            assertEquals("beside other places the day has to be named", (day.today ? "10.12" : "11.12") + " · 3 вимкнення · ⚡ 50%", single.groupText);
        }
    }

    @Test
    public void publishedPairKeepsBothDatesAndDurations() {
        Logic.Place home = place(FIRST, "Дім");
        Logic.Notice pair = Logic.scheduleNotice(home, publishedDays(home));
        assertEquals("Графік опубліковано", pair.title);
        assertEquals("Дім · 10.12 · 3 вимкнення · 12 год світла\n11.12 · 3 вимкнення · 12 год світла", pair.brief);
        String block = "\n" + PUBLISHED_ROWS + "\n⚡ Світло 12 год · 50%";
        assertEquals("📍 Дім\n10 грудня · опубліковано" + block + "\n\n11 грудня · опубліковано" + block, pair.text);
    }

    @Test
    public void unchangedLightIsExplicitInTheFooter() {
        Logic.Place home = place(FIRST, "Дім");
        Logic.Data before = new Logic.Data();
        Logic.Data after = new Logic.Data();
        before.days.put(DAY, Map.of(QUEUE, "1".repeat(26) + "0000" + "1".repeat(18)));
        after.days.put(DAY, Map.of(QUEUE, "1".repeat(28) + "0000" + "1".repeat(16)));
        Logic.Notice move = Logic.scheduleNotice(home, Logic.notes(home, before, after, NOW));
        android.text.Spanned big = (android.text.Spanned) posted(move, false).getCharSequence(android.app.Notification.EXTRA_BIG_TEXT);
        String text = big.toString();
        // the date, the hours now and the total stand out; the count of changes and the old hours do not
        for (String bold : List.of("20 листопада", "14:00\u00a0–\u00a016:00", "⚡ Світло 22 год · 92%, як і було")) assertEquals(bold, 1, bolds(big, bold));
        for (String plain : List.of("1 зміна", "13:00\u00a0–\u00a015:00")) assertEquals(plain, 0, bolds(big, plain));
        assertTrue(text, text.endsWith("⚡ Світло 22 год · 92%, як і було"));
    }

    private static int bolds(android.text.Spanned text, String words) {
        int at = text.toString().indexOf(words);
        assertTrue(words, at >= 0);
        return text.getSpans(at, at + words.length(), android.text.style.StyleSpan.class).length;
    }
}
