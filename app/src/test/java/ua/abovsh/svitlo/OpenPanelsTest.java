package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.text.Selection;
import android.text.Spannable;
import android.view.View;
import android.widget.TextView;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

/** Panels that stay open (Base.followPanels): one under another, one whose words are being copied, one changed by hand. */
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class OpenPanelsTest extends ScreenFixture {
    private static final String REGION_WITH_NOTICES = "kyiv";
    private static final String MESSAGE = "Діють екстрені відключення.";
    private static final String GAP = "Графік неповний";

    /** The file of a DTEK region: today is lit but its last hour, not told; `message` is the notice, if any. */
    private void source(String message) throws Exception {
        home.region = REGION_WITH_NOTICES;
        Prefs.savePlaces(context, List.of(home));
        JSONObject hours = new JSONObject();
        for (int h = 1; h <= 23; h++) hours.put("" + h, "yes");
        JSONObject file = new JSONObject().put("lastUpdated", Sync.now()).put("fact", new JSONObject().put("data",
                new JSONObject().put("" + Logic.slotStart(DAY, 0), new JSONObject().put(QUEUE, hours))));
        if (message != null) file.put("attention", new JSONObject().put("text", message));
        keep(REGION_WITH_NOTICES, file);
    }

    private static View root(Dialog d) {
        return d.findViewById(android.R.id.content);
    }

    @Test
    public void aNewerCheckLeavesTheWordsBeingCopied() throws Exception {
        clock(10, 0);
        source(MESSAGE);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            Notices.show(host.get(), REGION_WITH_NOTICES);
            Selection.setSelection((Spannable) words(sheet(), MESSAGE).getText(), 0, 5);
            host.pause();
            clock(10, 30);
            source(MESSAGE);
            host.resume();
            settle(host.get());
            assertTrue(said(sheet()), said(sheet()).contains("станом на 10:30"));
            assertEquals(5, words(sheet(), MESSAGE).getSelectionEnd());
        }
    }

    @Test
    public void aPanelUnderAnotherFollowsToo() throws Exception {
        clock(10, 0);
        source(MESSAGE);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            Notices.show(host.get(), REGION_WITH_NOTICES);
            Dialog under = ShadowDialog.getLatestDialog();
            ChangeSheet.show(host.get(), home, Logic.changed(DAY + "|" + cut(30, 32) + "|" + cut(34, 36) + "|" + at(9, 50) + "|26", DAY, at(10, 0)));
            Dialog over = ShadowDialog.getLatestDialog();
            host.pause();
            source(null);
            host.resume();
            settle(host.get());
            assertFalse("taken back by the oblenergo", under.isShowing());
            assertTrue(over.isShowing());
        }
    }

    @Test
    public void aReminderTurnedOnHereDoesNotStayNextOnceItIsOver() throws Exception {
        clock(10, 0);
        publish(cut(22, 24), null);
        Logic.Alerts none = Logic.newPlaceAlerts();
        none.off = none.on = false;
        Prefs.setAlerts(context, HOME, none);
        try (var host = Robolectric.buildActivity(SettingsActivity.class).setup()) {
            AlertsSheet.show(host.get(), home, () -> { });
            Dialog d = ShadowDialog.getLatestDialog();
            TextView label = words(root(d), "Про вимкнення");
            assertTrue(((View) label.getParent().getParent()).performClick());
            String next = Logic.alertSheetTitle(Sync.nextAlert(context, HOME, Sync.now()), Sync.now());
            assertNotNull(words(root(d), next));
            host.pause();
            clock(12, 30);
            host.resume();
            assertNull(Sync.nextAlert(context, HOME, Sync.now()));
            assertNull(words(root(d), next));
        }
    }

    @Test
    public void anIncompleteDayIsNotGreenInItsIntervals() throws Exception {
        clock(10, 0);
        source(null);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            settle(host.get());
            DayIntervals.show(host.get(), home, DAY, d -> Logic.day(Store.data(context, home.region), QUEUE, d), () -> { });
            assertEquals(host.get().pal.muted, words(sheet(), GAP).getCurrentTextColor());
            DayIntervals.show(host.get(), home, DAY, d -> ALL_LIGHT, () -> { });
            assertEquals(host.get().pal.onText, words(sheet(), "без вимкнень").getCurrentTextColor());
        }
    }

    @Test
    public void theCardNamesTheDayWhenTheUnknownHoursEnd() {
        String night = "1".repeat(46) + "2".repeat(6) + "1".repeat(44);
        assertEquals("завтра", beside(Logic.now(night, DAY, at(23, 20), false)));
        String day = "1".repeat(18) + "2".repeat(4) + "1".repeat(74);
        assertEquals("", beside(Logic.now(day, DAY, at(10, 0), false)));
    }

    private String beside(Logic.Now now) {
        HeroCard card = new HeroCard(context, Ui.pal(context), "Дім", now, Logic.heroFuture(now, ""), false);
        TextView clock = words(card, now.big);
        assertNotNull(clock);
        TextView side = find(card, TextView.class, t -> t.getText().toString().equals("завтра"));
        return side == null ? "" : side.getText().toString();
    }
}
