package ua.abovsh.svitlo;

import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.View;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.util.ReflectionHelpers;

/** The phone around the app: its clock, alarms, jobs, network, shade and launcher. Time only jumps forward. */
final class SimPhone {
    static final int SUMMARY = 900;
    private static final int FIRST_WIDGET = 101;
    /** In a deep sleep Android lets an app wake once in so many seconds. */
    private static final long DOZE_GAP = 9 * 60L;
    /** The periodic job comes by itself, never in step with the alarms. */
    private static final long JOB_EVERY = 15 * 60L + 7;

    final Context context;
    final NotificationManager shade;
    private final AlarmManager alarms;
    private final JobScheduler jobs;
    private final AppWidgetManager launcher;
    String network = "wifi";
    boolean dead;
    /** How many times the app has asked for its permission by itself. */
    int questions;
    boolean doze;
    boolean periodic;
    /** How late an alarm that is not exact may come, in seconds. */
    long lag;
    private long lastWake;
    private long lastJob;

    SimPhone(long now) {
        context = RuntimeEnvironment.getApplication();
        shade = context.getSystemService(NotificationManager.class);
        alarms = context.getSystemService(AlarmManager.class);
        jobs = context.getSystemService(JobScheduler.class);
        launcher = AppWidgetManager.getInstance(context);
        SystemClock.setCurrentTimeMillis(now * 1000);
        if (Sync.now() != now) throw new AssertionError("the app reads another clock: " + Sync.now() + " instead of " + now);
        lastJob = now;
        ShadowAlarmManager.setCanScheduleExactAlarms(true);  // the app holds USE_EXACT_ALARM
        forgetProcess();
        shadowOf(context.getSystemService(PowerManager.class)).setIgnoringBatteryOptimizations(context.getPackageName(), true);
        allow(true);
        connect(network);
    }

    // ---- time --------------------------------------------------------------------------

    static long now() { return System.currentTimeMillis() / 1000; }

    /** The clock at this second, with the notices that have run out gone by themselves. */
    void clock(long at) {
        if (at > now()) SystemClock.setCurrentTimeMillis(at * 1000);
        for (StatusBarNotification notice : shade.getActiveNotifications()) {
            long life = notice.getNotification().getTimeoutAfter();
            if (life > 0 && notice.getPostTime() + life <= now() * 1000) shade.cancel(notice.getId());
        }
    }

    /** One wake of the app: what for, and when Android lets it happen. */
    record Wake(long at, String what, PendingIntent operation) {}

    Map<String, Wake> armed() {
        Map<String, Wake> out = new HashMap<>();
        for (ShadowAlarmManager.ScheduledAlarm alarm : shadowOf(alarms).getScheduledAlarms()) {
            String action = shadowOf(alarm.operation).getSavedIntent().getAction();
            boolean exact = alarm.getWindowLengthMs() == 0;
            out.put(action, new Wake(alarm.getTriggerAtMs() / 1000 + (exact ? 0 : lag), action, alarm.operation));
        }
        return out;
    }

    /** The next thing that wakes the app, or null when nothing is armed. */
    Wake next() {
        Wake first = null;
        for (Wake wake : armed().values()) {
            long at = Math.max(wake.at, doze ? lastWake + DOZE_GAP : 0);
            if (first == null || at < first.at) first = new Wake(Math.max(at, now()), wake.what, wake.operation);
        }
        if (doze) return first;
        if (jobs.getPendingJob(Sync.JOB_NOW) != null && online()) return earlier(first, new Wake(now(), "job now", null));
        if (periodic && online() && jobs.getPendingJob(Sync.JOB_PERIODIC) != null) {
            return earlier(first, new Wake(Math.max(now(), lastJob + JOB_EVERY), "job", null));
        }
        return first;
    }

    private static Wake earlier(Wake one, Wake other) { return one == null || other.at < one.at ? other : one; }

    /** A phone taken in hand sleeps no more: what its sleep has held back comes at once. */
    void taken() {
        if (!doze) return;
        for (Wake wake : armed().values()) if (wake.at <= now()) wake(wake);
    }

    /** What the receiver and the job do, on this thread. */
    void wake(Wake wake) {
        asking = 0;
        if (wake.operation == null) {
            lastJob = now();
            jobs.cancel(Sync.JOB_NOW);
            if (!Sync.refreshInBackground(context)) retry();
            return;
        }
        alarms.cancel(wake.operation);
        lastWake = now();
        Sync.fireDue(context);
        Sync.apply(context);
        long asked = now();
        if (!Sync.refreshWithin(context, System.currentTimeMillis() + 7_000)) Sync.fetchSoon(context);
        asking = now() - asked;
    }

    /** A failed job comes again later, not at once. */
    private void retry() { lastJob = now() - JOB_EVERY / 2; }

    // ---- the phone's own settings -------------------------------------------------------

    /** For how many seconds the last alarm held the phone awake to ask the sources. */
    long asking;

    boolean online() { return !"off".equals(network); }

    void connect(String kind) {
        network = kind;
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = ShadowNetworkCapabilities.newInstance();
        if (online()) {
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        }
        if ("wifi".equals(kind)) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        shadowOf(manager).setNetworkCapabilities(manager.getActiveNetwork(), caps);
    }

    void allow(boolean notifications) {
        if (notifications) shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        else shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        shadowOf(shade).setNotificationsEnabled(notifications);
    }

    void channel(String id, boolean on) {
        shade.getNotificationChannel(id).setImportance(on ? NotificationManager.IMPORTANCE_DEFAULT : NotificationManager.IMPORTANCE_NONE);
        if (on) return;
        for (StatusBarNotification notice : shade.getActiveNotifications()) {
            if (id.equals(notice.getNotification().getChannelId())) shade.cancel(notice.getId());
        }
    }

    boolean lets(String channel) {
        NotificationChannel set = shade.getNotificationChannel(channel);
        return shade.areNotificationsEnabled() && (set == null || set.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    // ---- the process ----------------------------------------------------------------------

    /** Android ends the process: whatever the app kept in memory alone is gone. */
    void forgetProcess() {
        for (String field : List.of("drawn", "queued", "lastGroupContent")) forget(Sync.class, field);
        for (String field : List.of("parsed", "parsedRaw")) forget(Store.class, field);
    }

    /** Fields come and go with versions; one that is not there keeps nothing. */
    private static void forget(Class<?> owner, String name) {
        try {
            owner.getDeclaredField(name);
        } catch (NoSuchFieldException e) {
            return;
        }
        Object value = ReflectionHelpers.getStaticField(owner, name);
        if (value instanceof Map<?, ?> kept) kept.clear();
        else ReflectionHelpers.setStaticField(owner, name, "");
    }

    /** The phone goes off: alarms and notices are gone, jobs and files stay. */
    void off() {
        for (Wake wake : armed().values()) alarms.cancel(wake.operation);
        shade.cancelAll();
        forgetProcess();
    }

    void boot() { new BootReceiver().onReceive(context, new Intent(Intent.ACTION_BOOT_COMPLETED)); }

    // ---- the shade ------------------------------------------------------------------------

    List<StatusBarNotification> notices() {
        List<StatusBarNotification> out = new ArrayList<>();
        for (StatusBarNotification notice : shade.getActiveNotifications()) if (notice.getId() >= 1000) out.add(notice);
        return out;
    }

    StatusBarNotification notice(int id) {
        for (StatusBarNotification notice : shade.getActiveNotifications()) if (notice.getId() == id) return notice;
        return null;
    }

    static String words(Notification notice) {
        Bundle extras = notice.extras;
        return extras.getCharSequence(Notification.EXTRA_TITLE, "") + " / " + extras.getCharSequence(Notification.EXTRA_TEXT, "");
    }

    boolean swipe(int id) {
        StatusBarNotification notice = notice(id);
        if (notice == null) return false;
        shade.cancel(id);
        new AlarmReceiver().onReceive(context, shadowOf(notice.getNotification().deleteIntent).getSavedIntent());
        return true;
    }

    // ---- the launcher -----------------------------------------------------------------------

    void addWidget(int number, String place, boolean large) {
        AppWidgetProviderInfo info = new AppWidgetProviderInfo();
        info.provider = new ComponentName(context, large ? LargeLightWidget.class : LightWidget.class);
        shadowOf(launcher).addBoundWidget(FIRST_WIDGET + number, info);
        Bundle size = new Bundle();
        // the lives judge the words; the pictures of every size are the work of the geometry tests
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 155);
        size.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 72);
        launcher.updateAppWidgetOptions(FIRST_WIDGET + number, size);
        Prefs.setWidgetChoice(context, FIRST_WIDGET + number, place);
        new LightWidget().onUpdate(context, launcher, new int[] {FIRST_WIDGET + number});
    }

    /** What a widget says now to someone who cannot see it, by the place it was set to. */
    private record Picture(Object drawable, long since) {}

    private final Map<Integer, Picture> pictures = new HashMap<>();

    /** Since when the oldest picture of this place has been on the home screen. */
    long pictured(String place) {
        long since = now();
        for (int id : Widgets.ids(context)) {
            if (place.equals(Prefs.widgetChoice(context, id)) && pictures.containsKey(id)) since = Math.min(since, pictures.get(id).since);
        }
        return since;
    }

    Map<String, List<String>> widgets() {
        Map<String, List<String>> out = new HashMap<>();
        for (int id : Widgets.ids(context)) {
            View view = shadowOf(launcher).getViewFor(id);
            View picture = view == null ? null : view.findViewById(R.id.w_img);
            String words = picture == null ? "" : String.valueOf(picture.getContentDescription());
            Object drawn = picture == null ? null : ((android.widget.ImageView) picture).getDrawable();
            if (pictures.get(id) == null || pictures.get(id).drawable != drawn) pictures.put(id, new Picture(drawn, now()));
            out.computeIfAbsent(Prefs.widgetChoice(context, id), place -> new ArrayList<>()).add(words);
        }
        return out;
    }

    // ---- the screens -----------------------------------------------------------------------

    /** Opens the app as a person does, waits for its own check, and lets `look` see the screen. */
    void open(java.util.function.Consumer<MainActivity> look) {
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putLong("upd_checked", now()).commit();
        android.app.Dialog before = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            android.app.Dialog panel = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            if (panel != before && panel != null && !ViewGeometry.visible(panel.findViewById(android.R.id.content), android.widget.TextView.class,
                    text -> text.getText().toString().equals("Сповіщення про світло")).isEmpty()) {
                questions++;
                panel.dismiss();  // "later"
            }
            look.accept(host.get());
        }
        shadowOf(Looper.getMainLooper()).idle();
    }

    private org.robolectric.android.controller.ActivityController<MainActivity> held;

    /** The app left open: time and every check go on under the eyes of a person. */
    MainActivity held() { return held == null ? null : held.get(); }

    void stay() {
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putLong("upd_checked", now()).commit();
        held = Robolectric.buildActivity(MainActivity.class).setup();
        settle(held.get());
    }

    void leave() {
        if (held == null) return;
        held.close();
        held = null;
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Whatever an open app does by itself as its clock goes on. */
    void tick() { if (held != null) settle(held.get()); }

    /** The form of a place, changed, turned on its side and left: what it says after the turn. */
    List<String> form(String id, String name, String queue) {
        Intent intent = new Intent(context, SetupActivity.class).putExtra("id", id);
        try (var host = Robolectric.buildActivity(SetupActivity.class, intent).setup()) {
            settle(host.get());
            ReflectionHelpers.setField(host.get(), "group", queue);
            ((android.widget.EditText) ReflectionHelpers.getField(host.get(), "name")).setText(name);
            host.recreate();
            settle(host.get());
            return List.of(((android.widget.EditText) ReflectionHelpers.getField(host.get(), "name")).getText().toString(), ReflectionHelpers.getField(host.get(), "group"));
        }
    }

    /** The form of a place opened over the network and closed as it was: it asks for the queues of the region. */
    void choose(String id) {
        if (id == null) return;
        try (var host = Robolectric.buildActivity(SetupActivity.class, new Intent(context, SetupActivity.class).putExtra("id", id)).setup()) {
            settle(host.get());
        }
    }

    /** The place form saved with these choices, as its button does. */
    void save(String id, Logic.Place chosen) {
        String before = network;
        connect("off");  // the queues it would load are not what is tested
        Intent intent = new Intent(context, SetupActivity.class);
        if (id != null) intent.putExtra("id", id);
        try (var host = Robolectric.buildActivity(SetupActivity.class, intent).setup()) {
            SetupActivity form = host.get();
            settle(form);
            connect(before);
            ReflectionHelpers.setField(form, "region", chosen.region);
            ReflectionHelpers.setField(form, "group", chosen.group);
            ReflectionHelpers.setField(form, "confirmedQueueChange", true);
            ((android.widget.EditText) ReflectionHelpers.getField(form, "name")).setText(chosen.name);
            ReflectionHelpers.callInstanceMethod(form, "save");
        }
        connect(before);
    }

    static void settle(Activity screen) {
        for (int i = 0; i < 1000; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            if (!(boolean) ReflectionHelpers.getField(screen, "loading")) return;
            java.util.concurrent.locks.LockSupport.parkNanos(2_000_000);  // the request runs on its own thread
        }
        throw new AssertionError("the screen never finished loading");
    }

    static boolean isReminder(Notification notice) { return notice.extras.containsKey("reminder_change"); }

    JobInfo job() { return jobs.getPendingJob(Sync.JOB_PERIODIC); }
}
