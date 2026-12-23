package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.List;
import java.util.function.Predicate;
import org.json.JSONObject;
import org.junit.Before;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.util.ReflectionHelpers;

/** A phone with one place and no network, whose screens and panels a test opens and reads. */
abstract class ScreenFixture extends AndroidRegressionFixture {
    static final String HOME = "p1";
    static final String WORK = "p2";
    static final String SECOND_QUEUE = "GPV1.2";
    Logic.Place home;

    @Before
    @Override
    public void fixClock() {
        context = RuntimeEnvironment.getApplication();
        clock(0, 0);
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        ConnectivityManager network = context.getSystemService(ConnectivityManager.class);
        shadowOf(network).setNetworkCapabilities(network.getActiveNetwork(), ShadowNetworkCapabilities.newInstance());
        assertFalse(Store.online(context));
        home = place(HOME, "Дім");
        Prefs.savePlaces(context, List.of(home));
        Prefs.setCurrent(context, HOME);
        Sync.forgetWidgets();
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit().putLong("upd_checked", at(12, 0)).commit();
    }

    static long at(int hour, int minute) {
        return DAY.atTime(hour, minute).atZone(Logic.KYIV).toEpochSecond();
    }

    static void clock(int hour, int minute) {
        clock(at(hour, minute));
    }

    static void clock(long time) {
        SystemClock.setCurrentTimeMillis(time * 1000);
        assertEquals(time, Sync.now());
    }

    static String cut(int from, int to) {
        return "1".repeat(from) + "0".repeat(to - from) + "1".repeat(48 - to);
    }

    void publish(String today, String tomorrow) throws Exception {
        JSONObject days = new JSONObject().put(DAY.toString(), new JSONObject().put("1.1", today).put("1.2", ALL_LIGHT));
        if (tomorrow != null) days.put(DAY.plusDays(1).toString(), new JSONObject().put("1.1", tomorrow).put("1.2", ALL_LIGHT));
        keep(REGION, new JSONObject().put("region", REGION).put("updated", Long.toString(Sync.now())).put("days", days));
    }

    void keep(String region, JSONObject file) {
        context.getSharedPreferences(FEED, Context.MODE_PRIVATE).edit().putString("json_" + region, file.toString()).commit();
        context.getSharedPreferences("feed_state", Context.MODE_PRIVATE).edit().putLong("checked_" + region, Sync.now()).commit();
    }

    static <V extends View> V find(View v, Class<V> type, Predicate<V> wanted) {
        if (type.isInstance(v) && wanted.test(type.cast(v))) return type.cast(v);
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) {
            V match = find(g.getChildAt(i), type, wanted);
            if (match != null) return match;
        }
        return null;
    }

    static TextView words(View root, String part) {
        return find(root, TextView.class, t -> t.getText().toString().contains(part));
    }

    static View root(Activity a) {
        return a.findViewById(android.R.id.content);
    }

    static View sheet() {
        return ShadowDialog.getLatestDialog().findViewById(android.R.id.content);
    }

    static void settle(Activity a) throws Exception {
        for (int i = 0; i < 500 && (boolean) ReflectionHelpers.getField(a, "loading"); i++) {
            java.util.concurrent.locks.LockSupport.parkNanos(10_000_000);  // the request runs on its own thread
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertFalse(ReflectionHelpers.<Boolean>getField(a, "loading"));
    }

    Intent editor() {
        return new Intent(context, SetupActivity.class).putExtra("id", HOME);
    }

    static View spoken(View root, String start) {
        return find(root, View.class, v -> v.getContentDescription() != null && v.getContentDescription().toString().startsWith(start));
    }

    static String said(View root) {
        StringBuilder all = new StringBuilder();
        find(root, TextView.class, t -> {
            all.append(t.getText()).append('\n');
            return false;
        });
        return all.toString();
    }
}
