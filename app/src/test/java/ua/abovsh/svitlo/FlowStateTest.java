package ua.abovsh.svitlo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.util.ReflectionHelpers;

/** What a person does step by step: answers a question, changes the queue, opens a panel, loses the network. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FlowStateTest extends ScreenFixture {
    private static final String QUESTION = "Сповіщення про світло";
    private static final String BLOCKED = "Сповіщення не прийдуть";
    private static final String LATER = "Пізніше";

    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    private static Dialog press(String words) {
        Dialog open = ShadowDialog.getLatestDialog();
        PanelsAndWordsTest.press(open, words);
        idle();
        return open;
    }

    @Test
    public void aRefusedPermissionIsAskedForOnceAndTheScreenSaysSo() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        shadowOf(context.getSystemService(NotificationManager.class)).setNotificationsEnabled(false);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertNotNull(words(sheet(), QUESTION));
            press(LATER);
            press(LATER);  // the question about the battery follows
            assertNotNull(words(root(host.get()), BLOCKED));
        }
        int asked = ShadowDialog.getShownDialogs().size();
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertEquals(asked, ShadowDialog.getShownDialogs().size());
            assertNotNull(words(root(host.get()), BLOCKED));
            AlertsSheet.show(host.get(), home, () -> { });
            assertNotNull(words(sheet(), BLOCKED));
        }
    }

    /** The colour behind the panel: of the theme chosen in the app, whichever the phone has. */
    private int panelColour(String theme) {
        Prefs.setTheme(context, theme);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            AlertsSheet.show(host.get(), home, () -> { });
            Dialog open = ShadowDialog.getLatestDialog();
            int colour = ((GradientDrawable) open.getWindow().getDecorView().getBackground()).getColor().getDefaultColor();
            open.dismiss();
            return colour;
        }
    }

    @Test
    public void aPanelHasTheThemeOfTheAppAndNotOfThePhone() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        assertEquals(new Ui.Pal(true).bg, panelColour("dark"));
        RuntimeEnvironment.setQualifiers("+night");
        assertEquals(new Ui.Pal(false).bg, panelColour("light"));
    }

    @Test
    public void theNoticesOfTheOldQueueLeaveWithIt() throws Exception {
        clock(15, 20);
        publish(cut(31, 35), null);
        Prefs.setAlerts(context, HOME, Logic.newPlaceAlerts());
        Sync.fireDue(context);
        NotificationManager shade = context.getSystemService(NotificationManager.class);
        Logic.Notice changed = new Logic.Notice();
        changed.title = "Графік змінено";
        changed.text = "18:00–19:00 · Додано вимкнення";
        Sync.post(context, HOME, Sync.CH_SCHEDULE, changed, false);
        assertTrue(shown(shade, true) && shown(shade, false));
        try (var host = Robolectric.buildActivity(SetupActivity.class, editor()).setup()) {
            words(root(host.get()), "1.2").performClick();
            words(root(host.get()), "Зберегти").performClick();
            press("Змінити");
            assertEquals(SECOND_QUEUE, Prefs.place(context, HOME).group);
            assertFalse(shown(shade, true) || shown(shade, false));
        }
    }

    private static boolean shown(NotificationManager shade, boolean reminder) {
        int own = Logic.noticeSlot(HOME, reminder);
        return Arrays.stream(shade.getActiveNotifications()).anyMatch(n -> n.getId() == own);
    }

    @Test
    public void aListThatDidNotLoadOffersAnotherTry() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        try (var host = Robolectric.buildActivity(SetupActivity.class).setup()) {
            words(root(host.get()), "Львівська").performClick();
            settle(host.get());
            var again = words(root(host.get()), "Спробувати ще раз");
            assertNotNull(again);
            assertTrue(again.performClick());
            assertTrue(ReflectionHelpers.<Boolean>getField(host.get(), "loading"));
            settle(host.get());
        }
    }

    @Test
    public void onlyTheRegionsOfThePlacesStayOnThePhone() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        SharedPreferences feed = context.getSharedPreferences(FEED, Context.MODE_PRIVATE);
        SharedPreferences state = context.getSharedPreferences("feed_state", Context.MODE_PRIVATE);
        feed.edit().putString("json_lviv", "{}").commit();
        state.edit().putLong("checked_lviv", 1).commit();
        try (var host = Robolectric.buildActivity(SetupActivity.class).setup()) {
            settle(host.get());  // looked at and left without adding a place
        }
        assertFalse(feed.contains("json_lviv") || state.contains("checked_lviv"));
        assertTrue(feed.contains(STORED_FEED) && state.contains("checked_" + REGION));
    }

    // ---- what changed, the hours of a day -------------------------------------------------

    private static final String CHANGED = "Що змінилося";

    private static View link(View root, String words) {
        return find(root, View.class, v -> v.hasOnClickListeners() && v.getContentDescription() != null
                && v.getContentDescription().toString().contains(words));
    }

    @Test
    public void theLineOfAChangeOpensTheHoursItMoved() throws Exception {
        clock(10, 0);
        publish(cut(36, 38), null);
        Prefs.setChange(context, HOME, DAY + "|" + ALL_LIGHT + "|" + cut(36, 38) + "|" + Sync.now() + "|20");
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            link(root(host.get()), CHANGED).performClick();
            idle();
            BarView bar = find(sheet(), BarView.class, b -> ReflectionHelpers.getField(b, "focus") != null);
            assertNotNull("the moved hours stand out", bar);
            boolean[] moved = new boolean[48];
            moved[36] = true;
            moved[37] = true;
            assertArrayEquals(moved, ReflectionHelpers.<boolean[]>getField(ReflectionHelpers.getField(bar, "focus"), "focus"));
        }
    }

    /** A schedule nobody renews says so first: what it changed hours ago is no news. */
    @Test
    public void aSilentSourceStandsBeforeAChange() throws Exception {
        clock(6, 0);
        publish(cut(36, 38), null);
        Prefs.setChange(context, HOME, DAY + "|" + ALL_LIGHT + "|" + cut(36, 38) + "|" + Sync.now() + "|12");
        clock(10, 0);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertNull(link(root(host.get()), CHANGED));
            link(root(host.get()), "не оновлюється").performClick();
            idle();
            assertNotNull(words(sheet(), "Графік не оновлюється"));
        }
    }

    @Test
    public void theHoursOfADayRunIntoTomorrowAndSwitchToIt() throws Exception {
        clock(10, 0);
        publish(cut(44, 48), cut(0, 4));
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            find(root(host.get()), DayHeader.class, View::hasOnClickListeners).performClick();
            idle();
            assertNotNull(words(sheet(), "світла немає до 02:00 завтра"));
            assertNotNull(spoken(sheet(), "Сьогодні, вибрано"));
            spoken(sheet(), "Завтра, показати").performClick();
            idle();
            assertNotNull(spoken(sheet(), "Завтра, вибрано"));
            assertNotNull(words(sheet(), "21 листопада"));
            assertNotNull(spoken(sheet(), "00:00–02:00. Світла немає"));
        }
    }

    /** An open panel is drawn anew when any word of its facts differs, and for nothing else. */
    @Test
    public void anyWordOfAFactIsNewsToAnOpenPanel() {
        String[] silent = {"stale", "Графік не оновлюється з 10:00", "останній отримано о 10:00"};
        String before = AlertsSheet.joined(List.<String[]>of(silent));
        assertEquals(before, AlertsSheet.joined(List.<String[]>of(silent.clone())));
        String[] later = silent.clone();
        later[2] = "останній отримано вчора о 10:00";
        assertNotEquals(before, AlertsSheet.joined(List.<String[]>of(later)));
        assertNotEquals(before, AlertsSheet.joined(List.of(silent, later)));
    }

    // ---- the icon of the app ---------------------------------------------------------------

    @Test
    public void openingTheAppBringsThePlacesToItsIcon() throws Exception {
        clock(10, 0);
        publish(ALL_LIGHT, null);
        ShortcutManager icon = context.getSystemService(ShortcutManager.class);
        icon.removeAllDynamicShortcuts();  // the version before had none
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertNotNull(host.get());
            assertEquals(List.of("place-" + HOME, "share"), icon.getDynamicShortcuts().stream().map(ShortcutInfo::getId).sorted().toList());
        }
    }

    @Test
    public void theShortcutSharesTheScheduleOnce() throws Exception {
        clock(10, 0);
        publish(cut(36, 38), null);
        Intent shortcut = new Intent(context, MainActivity.class).putExtra(MainActivity.EXTRA_PLACE, HOME).putExtra(MainActivity.EXTRA_SHARE, true);
        try (var host = Robolectric.buildActivity(MainActivity.class, shortcut).setup()) {
            Intent chooser = shadowOf(host.get()).getNextStartedActivity();
            assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
            Intent send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            assertEquals("image/png", send.getType());
            assertNull("the picture alone, with no words beside it", send.getStringExtra(Intent.EXTRA_TEXT));
            host.recreate();
            assertNull(shadowOf(host.get()).getNextStartedActivity());
        }
    }
}
