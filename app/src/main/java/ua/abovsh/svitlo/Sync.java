package ua.abovsh.svitlo;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.widget.RemoteViews;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fetch, tell about schedule changes, redraw widgets, arm the next refresh and reminder. */
final class Sync {
    static final int JOB_PERIODIC = 1;
    static final int JOB_NOW = 2;
    static final String CH_REMIND = "remind";
    static final String CH_SCHEDULE = "schedule";
    static final String CH_QUIET = "quiet";

    /** What the phone stops of the notifications this place asked for, or null. */
    static Logic.Blocked blocked(Context c, String placeId) {
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        return Logic.blocked(Prefs.alerts(c, placeId), !nm.areNotificationsEnabled(), channelOff(nm, CH_REMIND),
                channelOff(nm, CH_QUIET), Prefs.quietNights(c), channelOff(nm, CH_SCHEDULE));
    }

    private static boolean channelOff(android.app.NotificationManager nm, String id) {
        android.app.NotificationChannel ch = nm.getNotificationChannel(id);
        return ch != null && ch.getImportance() == android.app.NotificationManager.IMPORTANCE_NONE;
    }

    /** The settings page that brings blocked notifications back: one channel, or the whole app. */
    static Intent unblock(Context c, Logic.Blocked b) {
        Intent i = b.channel == null ? new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                : new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, b.channel);
        return i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.getPackageName());
    }
    private static final String CH_GROUP = "group";
    static final String ACTION_REFRESH = BuildConfig.APPLICATION_ID + ".REFRESH";
    static final String ACTION_NOTIFY = BuildConfig.APPLICATION_ID + ".NOTIFY";
    static final String ACTION_DISMISS = BuildConfig.APPLICATION_ID + ".DISMISS_NOTICE";
    private static final String DISMISSED_ID = "notice_id";
    private static final String NOTICE_GROUP = "places";
    private static final int SUMMARY_ID = 900;
    private static final String REMINDER_PLACE = "reminder_place";
    private static final String NOTICE_PLACE = "notice_place";
    private static final String PUBLICATION_DAY = "publication_day";
    private static final String REMINDER_CHANGE = "reminder_change";
    private static final String REMINDER_KIND = "reminder_kind";
    private static final String REMINDER_PLANNED = "reminder_planned";
    private static String lastGroupContent = "";
    /** How long Android may take to list a notice it was given. */
    private static final long QUEUED_MS = 2_000;
    /** Notices given to Android a moment ago, by id. */
    private static final Map<Integer, Child> queued = new java.util.concurrent.ConcurrentHashMap<>();

    private Sync() {}

    static long now() {
        return System.currentTimeMillis() / 1000;
    }

    /** Blocking (network): call off the main thread. Returns the regions that failed. */
    static List<String> fetchAndApply(Context c) {
        return fetchAndApply(c, true, Long.MAX_VALUE, new Store.Request());
    }

    /** The app was opened: only the sources not asked a moment ago, so one that fails does not wake the others. */
    static List<String> refreshOnOpen(Context c) {
        Store.Request request = new Store.Request();
        request.opening = true;
        return fetchAndApply(c, false, Long.MAX_VALUE, request);
    }

    /**
     * One region for a screen that needs its queues now (adding or editing a place): a new file still
     * tells the places already there what changed, as any other check does.
     */
    static int fetchRegion(Context c, String region, Store.Request request) {
        Store.Seen before = Store.seen(c, region);
        request.allQueues = RegionalFeed.IF.equals(region);
        int r = Store.fetch(c, region, Long.MAX_VALUE, request.allQueues, request);
        if (r == Store.NEW) {
            Store.rememberPublication(c, region, before.data(), Store.data(c, region), before.checked(), now());
            reconcile(c, region);
            notifyNotes(c, region, Store.compared(c, region, before), Store.data(c, region), now());
            rememberDays(c, now());
            fireDue(c);
            apply(c);
        }
        return r;
    }

    /** A background check: no network when the source answered moments ago (see Logic.dueForFetch). */
    static boolean refreshInBackground(Context c) {
        return refreshInBackground(c, new Store.Request());
    }

    /**
     * Inside a short broadcast budget: unfinished regions are left to a network-constrained job.
     */
    static boolean refreshWithin(Context c, long deadlineMs) {
        return fetchAndApply(c, false, deadlineMs, new Store.Request()).isEmpty();
    }

    static boolean refreshInBackground(Context c, Store.Request request) {
        return fetchAndApply(c, false, Long.MAX_VALUE, request).isEmpty();
    }

    /** How often the sources are asked on the network in use: more often where data costs nothing. */
    static long pollS(Context c) {
        return Store.network(c, android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? Logic.POLL_FREE_S : Logic.POLL_S;
    }

    /** One region asked: what the app knew of it before, and how the check ended. */
    private record Fetched(String region, Store.Seen before, int result) {}

    /** A region that took longer than this shows a slow network or source: the others do not wait for it. */
    private static final long SLOW_MS = 1_500;
    private static final int AT_ONCE = 4;

    private static List<String> fetchAndApply(Context c, boolean always, long deadlineMs, Store.Request request) {
        long now = now();
        request.poll = pollS(c);
        if (!always && !request.due(countedFrom(c), now)) {
            apply(c);
            return List.of();
        }
        List<String> failed = new ArrayList<>();
        java.util.function.Function<String, Fetched> ask = region -> fetchOne(c, region, always, deadlineMs, request);
        java.util.function.Consumer<Fetched> take = done -> take(c, done, failed, now);
        // in turn over one open connection: each new one costs more than the answer itself
        List<String> regions = new ArrayList<>(Prefs.regions(c));
        int next = 0;
        boolean bounded = deadlineMs != Long.MAX_VALUE;
        boolean slow = false;
        while (next < regions.size() && !slow) {
            long from = android.os.SystemClock.elapsedRealtime();
            long started = System.currentTimeMillis();
            // Keep a share of an alarm's short window for every region. A fast
            // response leaves its unused time for the regions still to check.
            long regionEnd = bounded ? started + (deadlineMs - started) / (regions.size() - next) : deadlineMs;
            take.accept(fetchOne(c, regions.get(next++), always, regionEnd, request));
            slow = !bounded && android.os.SystemClock.elapsedRealtime() - from > SLOW_MS;
        }
        if (next < regions.size()) together(regions.subList(next, regions.size()), ask, take);
        if (request.stopped) return regions;
        rememberDays(c, now);
        fireDue(c);
        apply(c);
        return failed;
    }

    /** Every region on its own connection; the answers are applied one by one, in the order of the list. */
    static <T> void together(List<String> regions, java.util.function.Function<String, T> ask, java.util.function.Consumer<T> take) {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(AT_ONCE, regions.size()));
        try {
            List<java.util.concurrent.CompletableFuture<T>> asked = new ArrayList<>();
            for (String region : regions) asked.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> ask.apply(region), pool));
            for (java.util.concurrent.CompletableFuture<T> one : asked) take.accept(one.join());
        } finally {
            pool.shutdown();
        }
    }

    private static Fetched fetchOne(Context c, String region, boolean always, long deadlineMs, Store.Request request) {
        Store.Seen before = Store.seen(c, region);
        boolean late = request.stopped || System.currentTimeMillis() > deadlineMs;
        return new Fetched(region, before, late ? Store.FAILED : Store.fetch(c, region, deadlineMs, always, request));
    }

    private static void take(Context c, Fetched done, List<String> failed, long now) {
        if (done.result == Store.FAILED) failed.add(done.region);
        if (done.result != Store.NEW) return;
        Logic.Data after = Store.data(c, done.region);
        Store.rememberPublication(c, done.region, done.before.data(), after, done.before.checked(), now);
        reconcile(c, done.region);
        notifyNotes(c, done.region, Store.compared(c, done.region, done.before), after, now);
    }

    /** Today's and tomorrow's schedule of every place into its history; written only when it changed. */
    static void rememberDays(Context c, long now) {
        LocalDate today = Logic.today(now);
        for (Logic.Place p : Prefs.places(c)) {
            Logic.Data d = Store.data(c, p.region);
            Map<LocalDate, String> before = Prefs.history(c, p.id);
            Map<LocalDate, String> after = Logic.remember(before, today, Logic.day(d, p.group, today), today);
            String next = Logic.day(d, p.group, today.plusDays(1));
            after = Logic.remember(after, today.plusDays(1), next, today);
            if (d != null && next == null) after.remove(today.plusDays(1));  // taken back by the source: it never came to be
            if (!after.equals(before)) Prefs.saveHistory(c, p.id, after);
        }
    }

    /** Redraw from the cache and re-arm alarms; no network. */
    static void apply(Context c) {
        long now = now();
        renderWidgets(c, now);
        rollPublications(c, Logic.today(now));
        tellHeldDays(c, now);
        for (String region : Prefs.regions(c)) reconcile(c, region);  // first: a reminder taken back frees the next
        armRefresh(c, now);
        armNotify(c, now);
        schedulePeriodic(c);
        updateNotificationGroup(c);
        Runnable screen = openScreen.get();
        if (screen != null) screen.run();
    }

    /** The screen on view, told at once when an alarm or a new schedule changes what it shows. */
    private static final java.util.concurrent.atomic.AtomicReference<Runnable> openScreen = new java.util.concurrent.atomic.AtomicReference<>();

    static void onChanged(Runnable screen) {
        openScreen.set(screen);
    }

    static String timeline(Context c, Logic.Place p, LocalDate base) {
        return Logic.timeline(Store.data(c, p.region), p.group, base);
    }

    static long checkedAt(Context c) {
        long t = Long.MAX_VALUE;
        for (String r : Prefs.regions(c)) t = Math.min(t, Store.checkedAt(c, r));
        return t == Long.MAX_VALUE ? 0 : t;
    }

    /** The oldest check from which the next one is counted; 0: it is due now. */
    static long countedFrom(Context c) {
        long t = Long.MAX_VALUE;
        for (String r : Prefs.regions(c)) t = Math.min(t, Store.countedFrom(c, r));
        return t == Long.MAX_VALUE ? 0 : t;
    }

    // ---- notifications ------------------------------------------------------------

    static void ensureChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel remind = new NotificationChannel(CH_REMIND, "Сповіщення перед вимкненням і увімкненням",
                NotificationManager.IMPORTANCE_HIGH);
        nm.createNotificationChannel(remind);
        nm.createNotificationChannel(new NotificationChannel(CH_SCHEDULE, "Новий графік і зміни графіка",
                NotificationManager.IMPORTANCE_DEFAULT));
        nm.createNotificationChannel(new NotificationChannel(CH_QUIET, "Уночі без звуку",
                NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_GROUP, "Групування сповіщень",
                NotificationManager.IMPORTANCE_LOW));
    }

    static final int RED = 0xFFE5484D;
    static final int GREEN = 0xFF2DB86C;
    private static final int GOLD = 0xFFF5B000;

    /** A place's schedule notice: gold, it stays until opened or swiped away. */
    static void post(Context c, String place, String channel, String title, String text) {
        Logic.Notice n = new Logic.Notice();
        n.title = title;
        n.text = text;
        post(c, place, channel, n, false);
    }

    /** A removed place takes its notification with it. */
    static synchronized void forget(Context c, String place) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        cancel(manager, Logic.noticeSlot(place, true));
        cancel(manager, Logic.noticeSlot(place, false));
        updateNotificationGroup(c);
    }

    /**
     * A reminder and a schedule summary have independent slots for each place.
     * A new schedule must never hide an active countdown. A tap opens that place.
     */
    static synchronized void post(Context c, String place, String channel, Logic.Notice n, boolean reminder) {
        if (!reminder) clearLegacySchedule(c, place);
        show(c, Logic.noticeSlot(place, reminder), place, channel, n, reminder);
    }

    /** Previous versions used the reminder slot for schedules; keep actual reminders. */
    private static void clearLegacySchedule(Context c, String place) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
            if (active.getId() == Logic.slot(place) && !active.getNotification().extras.containsKey(REMINDER_PLACE)) {
                cancel(manager, active.getId());
            }
        }
    }

    /**
     * A reminder's bulb and colour tell off from on before a word is read: Samsung paints the
     * circle with it. `n.until`: when the notice stops being true it goes by itself.
     */
    private static void show(Context c, int id, String place, String channel, Logic.Notice n, boolean reminder) {
        show(c, id, place, channel, n, reminder, false);
    }

    /** Whether the phone lets a notice of this channel out now, at night through the quiet one. */
    private static boolean allowed(Context c, String channel) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return nm.areNotificationsEnabled() && !channelOff(nm, channel) && !channelOff(nm, routed(c, channel));
    }

    /** Quiet nights change the sound, never what a person turned off in the phone. */
    private static String routed(Context c, String channel) {
        return Prefs.quietNights(c) && Logic.quiet(now()) ? CH_QUIET : channel;
    }

    private static int reminderIcon(Logic.Notice n) {
        if (n.state == Logic.MAYBE) return R.drawable.ic_notify_maybe;
        return n.on ? R.drawable.ic_notify_on : R.drawable.ic_notify_off;
    }

    /** What the app itself reads from its notice in the shade. */
    private static Bundle identity(String place, Logic.Notice n) {
        Bundle identity = new Bundle();
        identity.putString(NOTICE_PLACE, place);
        identity.putString("group_line", n.groupText);
        if (!n.publicationDay.isEmpty()) identity.putString(PUBLICATION_DAY, n.publicationDay);
        return identity;
    }

    private static void show(Context c, int id, String place, String channel, Logic.Notice n, boolean reminder, boolean silent) {
        int icon = reminder ? reminderIcon(n) : R.drawable.ic_notify_calendar;
        int colour = reminder ? reminderColour(n) : GOLD;
        ensureChannels(c);
        long now = now();
        if (!allowed(c, channel)) {
            // the new words may not come out, and those still in the shade are no longer true
            if (!reminder || silent) withdraw(c, id);
            return;
        }
        if (!reminder && n.until > 0 && n.until <= now) return;  // the day ended while the source was asked
        channel = routed(c, channel);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_PLACE, place);
        if (!n.changeRecord.isEmpty()) open.putExtra(MainActivity.EXTRA_CHANGE, n.changeRecord);
        Intent dismissed = new Intent(c, AlarmReceiver.class).setAction(ACTION_DISMISS).putExtra(DISMISSED_ID, id);
        Notification.Builder b = new Notification.Builder(c, channel)
                .setSmallIcon(icon)
                .setColor(colour)
                .setContentTitle(tinted(n.title, colour))
                .setContentText(n.brief.isEmpty() ? n.text : n.brief)
                .setWhen(now * 1000)
                .setShowWhen(true)
                .setAutoCancel(true)
                .addExtras(identity(place, n))
                .setDeleteIntent(PendingIntent.getBroadcast(c, id, dismissed, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setContentIntent(PendingIntent.getActivity(c, id, open,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        // Probes stay standalone; every grouped real notice needs a summary, even the first child.
        if (Prefs.places(c).size() > 1 && id >= 1000) b.setGroup(NOTICE_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN);
        if (silent) b.setOnlyAlertOnce(true);
        if (reminder) decorateReminder(b, place, n);
        b.setStyle(expanded(n));
        if (n.until > now) b.setTimeoutAfter((n.until - now) * 1000);
        post(c, id, b.build());
    }

    private static void post(Context c, int id, Notification notice) {
        try {
            if (isGroupChild(id, notice)) queued.put(id, new Child(id, notice, System.currentTimeMillis()));
            c.getSystemService(NotificationManager.class).notify(id, notice);
            updateNotificationGroup(c);
        } catch (SecurityException ignored) {
            // notifications not allowed: the app still works
        }
    }

    private static void withdraw(Context c, int id) {
        cancel(c.getSystemService(NotificationManager.class), id);
        updateNotificationGroup(c);
    }

    private static void cancel(NotificationManager manager, int id) {
        queued.remove(id);
        manager.cancel(id);
    }

    /** A notice was swiped away; one of another place may still be on its way. */
    static synchronized void dismissed(Context c, Intent told) {
        queued.remove(told.getIntExtra(DISMISSED_ID, 0));
        updateNotificationGroup(c);
    }

    /** One notice of a place, as the summary needs it. */
    private static final class Child {
        final int id;
        final Notification notice;
        final long time;

        Child(int id, Notification notice, long time) {
            this.id = id;
            this.notice = notice;
            this.time = time;
        }
    }

    /**
     * The notices of places, by id, with those Android has not listed yet: a summary cancelled for
     * the lack of children takes along one that is still on its way.
     */
    private static Map<Integer, Child> groupChildren(NotificationManager manager) {
        Map<Integer, Child> children = new java.util.TreeMap<>();
        for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
            if (!isGroupChild(active.getId(), active.getNotification())) continue;
            children.put(active.getId(), new Child(active.getId(), active.getNotification(), active.getPostTime()));
            queued.remove(active.getId());
        }
        long now = System.currentTimeMillis();
        queued.values().removeIf(child -> child.time < now - QUEUED_MS || child.time > now);  // later than now: the clock was moved
        children.putAll(queued);
        return children;
    }

    /** A silent native group when several places have messages; tests and expired children do not count. */
    static synchronized void updateNotificationGroup(Context c) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        Map<Integer, Child> children = groupChildren(manager);
        if (Prefs.places(c).size() < 2 || children.isEmpty()) {
            manager.cancel(SUMMARY_ID);
            lastGroupContent = "";
            return;
        }
        ensureChannels(c);
        StringBuilder signature = new StringBuilder();
        long until = 0;
        boolean persistent = false;
        Notification.InboxStyle style = new Notification.InboxStyle();
        List<String> summaries = new ArrayList<>();
        List<Logic.Place> places = Prefs.places(c);
        for (Child child : children.values()) {
            Bundle extras = child.notice.extras;
            String brief = extras.getCharSequence(Notification.EXTRA_TEXT, "").toString();
            Logic.Place location = Prefs.place(c, extras.getString(NOTICE_PLACE, ""));
            if (location != null) summaries.add(Logic.placeLabel(location, places) + " · " + extras.getCharSequence(Notification.EXTRA_TITLE, ""));
            String groupLine = extras.getString("group_line", "");
            style.addLine(groupLine.isEmpty() ? brief.replace("\n", " · ") : groupLine);
            signature.append(child.id).append(extras.getCharSequence(Notification.EXTRA_TITLE, ""))
                    .append(extras.getCharSequence(Notification.EXTRA_TEXT, "")).append('\n');
            long timeout = child.notice.getTimeoutAfter();
            if (timeout == 0) persistent = true;
            else until = Math.max(until, child.time + timeout);
        }
        String current = signature.toString();
        if (current.equals(lastGroupContent) || sameGroup(manager, current)) return;
        Bundle content = new Bundle();
        content.putString("group_content", signature.toString());
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification.Builder summary = new Notification.Builder(c, CH_GROUP)
                .setSmallIcon(R.drawable.ic_notify).setColor(GOLD)
                .setContentTitle("Сповіщення місць").setContentText(String.join("\n", summaries))
                .setStyle(style).setGroup(NOTICE_GROUP).setGroupSummary(true)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).setOnlyAlertOnce(true)
                .addExtras(content)
                .setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, SUMMARY_ID, open,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        if (!persistent && until > 0) summary.setTimeoutAfter(Math.max(1, until - System.currentTimeMillis()));
        try {
            manager.notify(SUMMARY_ID, summary.build());
            lastGroupContent = current;
        } catch (SecurityException ignored) {
            // Notifications are disabled; the app remains usable.
        }
    }

    private static boolean isGroupChild(int id, Notification notice) {
        return id != SUMMARY_ID && id != 998 && id != 999
                && !notice.extras.getString(NOTICE_PLACE, "").isEmpty();
    }

    private static boolean sameGroup(NotificationManager manager, String signature) {
        for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
            if (active.getId() == SUMMARY_ID && signature.equals(active.getNotification().extras.getString("group_content"))) return true;
        }
        return false;
    }

    private static int reminderColour(Logic.Notice n) {
        if (n.state == Logic.MAYBE) return GOLD;
        return n.on ? GREEN : RED;
    }

    private static void decorateReminder(Notification.Builder b, String place, Logic.Notice n) {
        if (n.change <= 0) return;
        Bundle extras = new Bundle();
        extras.putString(REMINDER_PLACE, place); extras.putLong(REMINDER_CHANGE, n.change);
        extras.putLong(REMINDER_PLANNED, n.planned); extras.putInt(REMINDER_KIND, n.kind);
        b.addExtras(extras);
        if (n.planned < n.change) b.setWhen(n.change * 1000).setUsesChronometer(true).setChronometerCountDown(true);
    }

    private static synchronized void rollPublications(Context c, LocalDate today) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
            Notification shown = active.getNotification();
            LocalDate date = publicationDate(shown);
            if (date == null) continue;
            if (date.isBefore(today) || (date.isAfter(today) && takenBack(c, shown, date))) {
                cancel(manager, active.getId());
            } else if (date.equals(today) && Logic.SCHEDULE_TOMORROW.contentEquals(shown.extras.getCharSequence(Notification.EXTRA_TITLE, ""))
                    && stillActive(manager, active.getId())) {
                String title = Logic.datedPublication(date);
                Notification.Builder update = Notification.Builder.recoverBuilder(c, shown)
                        .setContentTitle(title).setOnlyAlertOnce(true);
                update.setStyle(new Notification.BigTextStyle().setBigContentTitle(title)
                        .bigText(shown.extras.getCharSequence(Notification.EXTRA_BIG_TEXT, "")));
                Notification updated = update.build();
                updated.extras.putString(PUBLICATION_DAY, date.toString());
                try {
                    manager.notify(active.getId(), updated);
                } catch (SecurityException ignored) {
                    // Notification permission may have changed since it was posted.
                }
            }
        }
    }

    /** The source no longer has this day for the place of the notice: its hours are not to come. */
    private static boolean takenBack(Context c, Notification shown, LocalDate date) {
        Logic.Place p = Prefs.place(c, shown.extras.getString(NOTICE_PLACE, ""));
        Logic.Data d = p == null ? null : Store.data(c, p.region);
        return d != null && Logic.day(d, p.group, date) == null;
    }

    private static boolean hasPublication(Context c) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
            if (publicationDate(active.getNotification()) != null) return true;
        }
        return false;
    }

    private static LocalDate publicationDate(Notification n) {
        String saved = n.extras.getString(PUBLICATION_DAY, "");
        if (!saved.isEmpty()) return LocalDate.parse(saved);
        if (!n.extras.containsKey(NOTICE_PLACE) || n.when <= 0) return null;
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE, "");
        LocalDate posted = Logic.today(n.when / 1000);
        if (Logic.SCHEDULE_TOMORROW.contentEquals(title)) return posted.plusDays(1);
        if (Logic.SCHEDULE_TODAY.contentEquals(title)) return posted;
        return null;
    }

    /**
     * Only active reminders are eligible: a dismissed reminder is never reconstructed. Under the same
     * lock as fireDue: a check must not cancel the new reminder that took the place of the one it read.
     */
    private static synchronized void reconcile(Context c, String region) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification posted : nm.getActiveNotifications()) {
            reconcileOne(c, region, posted, nm);
        }
    }

    private static void reconcileOne(Context c, String region, android.service.notification.StatusBarNotification posted, NotificationManager nm) {
        Bundle extras = posted.getNotification().extras;
        String id = extras.getString(REMINDER_PLACE, "");
        Logic.Place p = Prefs.place(c, id);
        if (p == null || !p.region.equals(region)) return;
        LocalDate base = Logic.today(now()).minusDays(1);
        Logic.Data data = Store.data(c, region);
        String yesterday = Prefs.knownHistory(c, p, data).get(base);
        String tl = (yesterday == null ? Logic.repeat('2',48) : yesterday) + timeline(c,p,base.plusDays(1));
        Logic.Event match = Logic.shownEvent(Logic.inNotices(p, Prefs.places(c)),tl,base,Prefs.alerts(c,p.id),
                extras.getLong(REMINDER_CHANGE),extras.getInt(REMINDER_KIND),extras.getLong(REMINDER_PLANNED));
        if (match == null) {
            cancel(nm, posted.getId());
            Prefs.setReadUntil(c, id, 0);
            if (extras.getLong(REMINDER_CHANGE) > now()) Prefs.forgetFired(c, shownKey(extras));
            return;
        }
        Logic.Notice note = Logic.eventText(match,tl,base,now());
        if (note.until <= now()) { cancel(nm, posted.getId()); return; }
        CharSequence previous = extras.getCharSequence(Notification.EXTRA_TITLE, "");
        CharSequence previousText = extras.getCharSequence(Notification.EXTRA_TEXT, "");
        boolean changed = !note.title.contentEquals(previous) || !note.brief.contentEquals(previousText)
                || !note.text.contentEquals(extras.getCharSequence(Notification.EXTRA_BIG_TEXT, ""));
        if (changed && stillActive(nm,posted.getId())) {
            show(c, posted.getId(), id, posted.getNotification().getChannelId(),note,true,true);
        }
    }

    /** The key of a reminder on screen, as Logic.Event.key() gives it. */
    private static String shownKey(Bundle reminder) {
        Logic.Event e = new Logic.Event();
        e.place = reminder.getString(REMINDER_PLACE, "");
        e.kind = reminder.getInt(REMINDER_KIND);
        e.change = reminder.getLong(REMINDER_CHANGE);
        return e.key();
    }

    private static boolean stillActive(NotificationManager nm, int id) {
        for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications()) if (n.getId()==id) return true;
        return false;
    }

    private static Notification.BigTextStyle expanded(Logic.Notice n) {
        Notification.BigTextStyle style = new Notification.BigTextStyle();
        if (!n.expandedTitle.isEmpty()) style.setBigContentTitle(n.expandedTitle);
        android.text.SpannableString styled = new android.text.SpannableString(n.text);
        boldMatches(styled, "(?m)^\\d{1,2} [а-яіїє]+");
        boldMatches(styled, "(?m)^📍 .+?(?= · черга |$)");
        boldMatches(styled, "(?m)^⚡.*");
        // the hours an outage was moved from stay plain
        boldMatches(styled, "(?<!було )\\d{2}:\\d{2}\u00a0–\u00a0\\d{2}:\\d{2}");
        return style.bigText(styled);
    }

    private static void boldMatches(android.text.SpannableString styled, String pattern) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(pattern).matcher(styled);
        while (m.find()) styled.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                m.start(), m.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static CharSequence tinted(String title, int colour) {
        if (colour == GOLD) return title;
        android.text.SpannableString s = new android.text.SpannableString(title);
        s.setSpan(new android.text.style.ForegroundColorSpan(colour), 0, title.length(), 0);
        return s;
    }

    /**
     * What a fetch changed, per place: each change is told against the day as last told, kept for
     * the line "змінено … · що змінилося ›" (also with notifications off), then notified if wanted.
     */
    static void notifyNotes(Context c, String region, Logic.Data before, Logic.Data after, long now) {
        List<Logic.Place> places = Prefs.places(c);
        for (Logic.Place p : places) {
            if (p.region.equals(region)) notifyPlace(c, p, Logic.inNotices(p, places), before, after, now);
        }
    }

    /** One place: what is new to it is kept for the line over the grid, then notified if wanted. */
    private static void notifyPlace(Context c, Logic.Place p, Logic.Place named, Logic.Data before, Logic.Data after, long now) {
        String[] memory = {Prefs.notes(c, p.id)};
        List<Logic.Note> told = new ArrayList<>();
        for (Logic.Note n : Logic.notes(named, before, after, now, Prefs.knownHistory(c, p, after))) {
            if (isNews(n, named, memory)) told.add(n);
        }
        Prefs.setNotes(c, p.id, memory[0]);
        List<String> records = new ArrayList<>();
        for (Logic.Note n : told) {
            if (n.kind == Logic.Note.CHANGED) records.add(Logic.changedRecord(n, now));
        }
        String saved = String.join("\n", records);
        if (!told.isEmpty()) Prefs.setChange(c, p.id, saved);
        if (told.isEmpty()) return;
        if (!Prefs.alerts(c, p.id).schedule()) {
            // no new notice is wanted, but one still in the shade now says something untrue
            withdraw(c, Logic.noticeSlot(p.id, false));
            return;
        }
        Logic.Notice notice = Logic.scheduleNotice(p, told, named.name);
        notice.changeRecord = saved;
        post(c, p.id, CH_SCHEDULE, notice, false);
    }

    /**
     * A day held back as a draft appears with time alone, without a new file. It is told then like any
     * other new day; what was already told of it is not repeated.
     */
    private static synchronized void tellHeldDays(Context c, long now) {
        List<Logic.Place> places = Prefs.places(c);
        for (Logic.Place p : places) {
            Logic.Data d = Store.data(c, p.region);
            if (d == null) continue;
            String held = Prefs.held(c, p.id);
            LocalDate day = held.isEmpty() ? null : LocalDate.parse(held);
            if (day != null && !d.held.contains(day)) {
                Prefs.setHeld(c, p.id, "");
                if (Logic.day(d, p.group, day) != null) notifyPlace(c, p, Logic.inNotices(p, places), Logic.withoutDay(d, day), d, now);
            }
            if (!d.held.isEmpty()) Prefs.setHeld(c, p.id, d.held.get(0).toString());
        }
    }

    /**
     * Whether a note tells the person something: not a day the source dropped and brought back
     * unchanged, and as a change, a change from the day as they were last told it. Remembers it.
     */
    private static boolean isNews(Logic.Note n, Logic.Place named, String[] memory) {
        if (Logic.noteSeen(memory[0], n.day, n.key)) return false;
        String shown = Logic.toldDay(memory[0], n.day);
        boolean news = shown == null || shown.equals(n.old) || Logic.told(n, named, shown);
        memory[0] = Logic.rememberNote(memory[0], n.day, n.key);
        return news;
    }

    /** The next notification of one place, or null. */
    static Logic.Event nextAlert(Context c, String place, long now) {
        List<Logic.Event> own = new ArrayList<>();
        for (Object[] o : upcoming(c, now)) {
            Logic.Event e = (Logic.Event) o[0];
            if (e.place.equals(place)) own.add(e);
        }
        return Logic.nextAlert(own, now);
    }

    /** All reminders still to come, earliest first, without those already shown. */
    static List<Object[]> upcoming(Context c, long now) {
        List<Object[]> out = new ArrayList<>();
        LocalDate base = Logic.today(now);
        Set<String> fired = Prefs.fired(c);
        Map<String, Long> countdowns = activeCountdowns(c, now);
        List<Logic.Place> places = Prefs.places(c);
        for (Logic.Place p : places) {
            Logic.Alerts a = Prefs.alerts(c, p.id);
            if (!a.off && !a.on) continue;
            LocalDate eventBase = base.minusDays(1);
            Logic.Data data = Store.data(c, p.region);
            String yesterday = Prefs.knownHistory(c, p, data).get(eventBase);
            String tl = (yesterday == null ? Logic.repeat('2', 48) : yesterday) + timeline(c, p, base);
            long activeUntil = countdowns.getOrDefault(p.id, 0L);
            long readUntil = Prefs.readUntil(c, p.id, now);
            for (Logic.Event e : Logic.events(Logic.inNotices(p, places), tl, eventBase, now, a)) {
                if (e.change == activeUntil || fired.contains(e.key())) continue;
                e.at = freeAt(e, activeUntil, readUntil);
                out.add(new Object[] {e, tl});
            }
        }
        out.sort((x, y) -> Long.compare(((Logic.Event) x[0]).at, ((Logic.Event) y[0]).at));
        return out;
    }

    /** When a reminder may come: not over a countdown to an earlier change, nor over an outage just told. */
    private static long freeAt(Logic.Event e, long activeUntil, long readUntil) {
        long at = e.at;
        // a change before the one counted down to is news of a revised schedule: it does not wait
        if (e.change > activeUntil) at = Math.max(at, activeUntil);
        return readUntil < e.change ? Math.max(at, readUntil) : at;
    }

    private static Map<String, Long> activeCountdowns(Context c, long now) {
        Map<String, Long> out = new HashMap<>();
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification active : manager.getActiveNotifications()) {
            if (active.getId() < 1000) continue;
            Bundle fields = active.getNotification().extras;
            String place = fields.getString(REMINDER_PLACE);
            long change = fields.getLong(REMINDER_CHANGE);
            if (place != null && change > now && fields.getLong(REMINDER_PLANNED) < change) out.put(place, change);
        }
        return out;
    }

    /**
     * Show the reminders that are due now (the NOTIFY alarm), one for a place: two would share its slot,
     * and the first would be gone unread. One the phone does not let out stays due.
     */
    static synchronized void fireDue(Context c) {
        if (!allowed(c, CH_REMIND)) return;
        long now = now();
        LocalDate base = Logic.today(now);
        Set<String> served = new java.util.HashSet<>();
        for (Object[] x : upcoming(c, now)) {
            Logic.Event e = (Logic.Event) x[0];
            if (e.at > now) break;
            if (served.add(e.place)) remind(c, e, Logic.eventText(e, (String) x[1], base.minusDays(1), now), now);
        }
    }

    private static void remind(Context c, Logic.Event e, Logic.Notice n, long now) {
        freeLaterCountdown(c, e);
        post(c, e.place, CH_REMIND, n, true);
        Prefs.addFired(c, e.key(), now);
        // from the moment it is told, also when the phone woke the app late
        Prefs.setReadUntil(c, e.place, e.at < e.change ? 0 : now + Logic.READ_S);
        Prefs.reminderTiming(c, e.at, now);
    }

    /** An earlier change takes the place of a countdown to a later one, which is told again in its turn. */
    private static void freeLaterCountdown(Context c, Logic.Event e) {
        for (android.service.notification.StatusBarNotification active : c.getSystemService(NotificationManager.class).getActiveNotifications()) {
            Bundle extras = active.getNotification().extras;
            if (e.place.equals(extras.getString(REMINDER_PLACE)) && extras.getLong(REMINDER_CHANGE) > e.change) {
                Prefs.forgetFired(c, shownKey(extras));
            }
        }
    }

    /** Notifications may have been allowed a moment ago: what is still due comes now, not at the next check. */
    static void deliverDue(Context c) {
        long now = now();
        List<Object[]> up = upcoming(c, now);
        if (up.isEmpty() || ((Logic.Event) up.get(0)[0]).at > now || !allowed(c, CH_REMIND)) return;
        fireDue(c);
        apply(c);
    }

    /** Two examples in the real format, for the place on screen; they go by themselves in 10 minutes. */
    static void testNotification(Context c) {
        List<Logic.Place> ps = Prefs.places(c);
        Logic.Place at = ps.isEmpty() ? null : ps.get(0);
        for (Logic.Place p : ps) if (p.id.equals(Prefs.current(c))) at = p;
        String name = at == null || ps.size() < 2 ? "" : Logic.placeLabel(at, ps);
        String id = at == null ? "" : at.id;
        long gone = now() + 600;
        show(c, 998, id, CH_REMIND, Logic.probeNotice(name, false, gone), true);
        show(c, 999, id, CH_REMIND, Logic.probeNotice(name, true, gone), true);
    }

    // ---- widget --------------------------------------------------------------------

    /** What each widget shows now; an unchanged picture is not sent to the launcher again. */
    private static final Map<Integer, String> drawn = new HashMap<>();

    static synchronized void renderWidgets(Context c, long now) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = Widgets.ids(c);
        Map<String, WidgetArt.Model> models = new HashMap<>();
        for (int id : ids) {
            String choice = Prefs.widgetChoice(c, id);
            if (!models.containsKey(choice)) models.put(choice, WidgetArt.model(c, now, choice));
            WidgetArt.Model model = models.get(choice);
            Bundle o = m.getAppWidgetOptions(id);
            // Portrait: the real cell is MIN_WIDTH x MAX_HEIGHT.
            android.appwidget.AppWidgetProviderInfo info = m.getAppWidgetInfo(id);
            String provider = info == null ? "" : info.provider.getClassName();
            int[] cell = Logic.widgetDefaultSize(LargeLightWidget.class.getName().equals(provider));
            int wDp = Math.max(110, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, cell[0]));
            int hDp = Math.min(260, Math.max(40, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, cell[1])));
            String key = BuildConfig.VERSION_CODE + "|" + c.getResources().getConfiguration().fontScale + "|" + WidgetArt.key(c, model, now, wDp, hDp);
            if (key.equals(drawn.get(id))) continue;
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
            v.setImageViewBitmap(R.id.w_img, WidgetArt.draw(c, model, now, wDp, hDp));
            v.setContentDescription(R.id.w_img, WidgetArt.describe(model));
            Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (model != null && model.place != null) open.putExtra(MainActivity.EXTRA_PLACE, model.place.id);
            v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 10_000 + id, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            noticeTouch(c, v, id, model, Logic.widgetForm(wDp, hDp));
            m.updateAppWidget(id, v);
            drawn.put(id, key);
        }
    }

    /** The corner with the sign of a notice opens that notice; the rest of the widget opens the app. */
    private static void noticeTouch(Context c, RemoteViews v, int id, WidgetArt.Model model, int form) {
        boolean shown = model != null && model.place != null && model.notice != Logic.NOTICE_NONE;
        int corner = form == Logic.W_FULL ? R.id.w_notice_end : R.id.w_notice_start;
        v.setViewVisibility(R.id.w_notice_start, shown && corner == R.id.w_notice_start ? android.view.View.VISIBLE : android.view.View.GONE);
        v.setViewVisibility(R.id.w_notice_end, shown && corner == R.id.w_notice_end ? android.view.View.VISIBLE : android.view.View.GONE);
        if (!shown) return;
        Intent notice = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_PLACE, model.place.id).putExtra(MainActivity.EXTRA_NOTICE, model.place.region);
        v.setOnClickPendingIntent(corner, PendingIntent.getActivity(c, 20_000 + id, notice,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setContentDescription(corner, model.notice == Logic.NOTICE_EMERGENCY
                ? Logic.emergencyTitle(model.place.region) + ": відкрити повідомлення" : "Відкрити повідомлення обленерго");
    }

    /** The launcher asked again (a resize, a restart of the launcher): draw anew. */
    static synchronized void forgetWidgets() {
        drawn.clear();
    }

    // ---- alarms and jobs -------------------------------------------------------------

    private static PendingIntent alarm(Context c, String action, int code) {
        Intent i = new Intent(c, AlarmReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, code, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void setAlarm(Context c, long epoch, PendingIntent pi, boolean wantExact) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        long ms = epoch * 1000;
        boolean exact = wantExact && (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi);
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi);
    }

    static void armRefresh(Context c, long now) {
        PendingIntent pi = alarm(c, ACTION_REFRESH, 1);
        List<Logic.Place> places = Prefs.places(c);
        if (places.isEmpty()) {
            c.getSystemService(AlarmManager.class).cancel(pi);
            return;
        }
        LocalDate base = Logic.today(now);
        long redraw = Logic.slotStart(base, 48);
        boolean consumers = !Widgets.places(c).isEmpty();
        for (Logic.Place place : places) {
            Logic.Alerts alerts = Prefs.alerts(c, place.id);
            consumers |= alerts.any();
            redraw = Math.min(redraw, Logic.nextRedraw(timeline(c, place, base), base, now, alerts));
        }
        long checked = countedFrom(c);
        long every = pollS(c);
        long poll = checked > 0 && checked + every > now ? checked + every : now + every;
        long at = now + 6 * 3600;
        if (consumers) at = Math.min(poll, redraw);
        else if (hasPublication(c)) {
            redraw = Logic.slotStart(base, 48);
            at = Math.min(at, redraw);
        }
        if (at < redraw) at = mergePoll(c, now, at, redraw, every);
        if (at == nextReminder(c, now)) {  // its alarm refreshes too: one wake, one request
            c.getSystemService(AlarmManager.class).cancel(pi);
            return;
        }
        setAlarm(c, at, pi, redraw >= at && redraw - at < every);
    }

    private static long mergePoll(Context c, long now, long poll, long redraw, long every) {
        List<Object[]> reminders = upcoming(c, now);
        if (reminders.isEmpty()) return poll;
        long notify = ((Logic.Event) reminders.get(0)[0]).at;
        return notify >= poll && notify <= redraw && notify - poll <= every ? notify : poll;
    }

    static void armNotify(Context c, long now) {
        PendingIntent pi = alarm(c, ACTION_NOTIFY, 2);
        long at = nextReminder(c, now);
        if (at > 0) setAlarm(c, at, pi, true);
        else c.getSystemService(AlarmManager.class).cancel(pi);
    }

    /** When the next reminder wakes the phone; 0: none. */
    private static long nextReminder(Context c, long now) {
        boolean allowed = allowed(c, CH_REMIND);
        for (Object[] x : upcoming(c, now)) {
            long at = ((Logic.Event) x[0]).at;
            if (at > now || allowed) return Math.max(at, now + 1);
            // due, but the phone does not let it out: it waits for the permission, not for the next second
        }
        return 0;
    }

    static void schedulePeriodic(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        long interval = 6 * 3600_000L;
        boolean consumers = !Widgets.places(c).isEmpty();
        for (Logic.Place p : Prefs.places(c)) consumers |= Prefs.alerts(c,p.id).any();
        if (consumers) interval = 15 * 60_000L;
        JobInfo existing=js.getPendingJob(JOB_PERIODIC);
        if (existing != null && existing.getIntervalMillis()==interval) return;
        js.schedule(new JobInfo.Builder(JOB_PERIODIC, new ComponentName(c, FetchJob.class))
                .setPeriodic(interval)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build());
    }

    /**
     * Fetch inside the alarm's own broadcast: an exact alarm may run a short request even when
     * the app sits in a restricted standby bucket, where a job is held back for hours. A failed
     * fetch falls back to a job that waits for the network.
     */
    static void fetchNow(Context c, BroadcastReceiver.PendingResult result) {
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                if (!refreshWithin(app, System.currentTimeMillis() + 7_000)) fetchSoon(app);
            } finally {
                result.finish();
            }
        }).start();
    }

    static void fetchSoon(Context c) {
        c.getSystemService(JobScheduler.class).schedule(
                new JobInfo.Builder(JOB_NOW, new ComponentName(c, FetchJob.class))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .build());
    }
}
