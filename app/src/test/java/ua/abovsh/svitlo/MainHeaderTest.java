package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import ua.abovsh.svitlo.MainScreenGeometryFixture.Scenario;

/** The head of the main screen: «+» adds a place while the list has room, and never costs height. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MainHeaderTest {
    private static final int DPI = 420;
    private static final String ADD = "Додати місце";
    private static final String TITLE = "Світлячок";
    // the longest date the head can show
    private static final long LONG_DATE = LocalDateTime.of(2026, 11, 23, 13, 0).atZone(Logic.KYIV).toEpochSecond();
    private static final String LONG_TEXT = "понеділок, 23 листопада";

    @Test
    public void theButtonOpensANewPlaceWhileTheListHasRoom() throws Exception {
        for (int count = 1; count <= Prefs.MAX_PLACES; count++) {
            Context app = MainScreenGeometryFixture.profile(393, 1f, "dark", DPI);
            MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15, count);
            try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
                View add = described(host.get(), ADD);
                if (count == Prefs.MAX_PLACES) {
                    assertNull("a full list offers no more places", add);
                    continue;
                }
                assertNotNull(count + " places leave room", add);
                assertTrue(add.performClick());
                assertEquals(SetupActivity.class.getName(),
                        shadowOf(host.get()).getNextStartedActivity().getComponent().getClassName());
            }
        }
    }

    @Test
    public void theButtonFollowsTheNumberOfPlacesOnReturn() throws Exception {
        Context app = MainScreenGeometryFixture.profile(393, 1f, "dark", DPI);
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15);
        List<Logic.Place> four = Prefs.places(app);
        Prefs.savePlaces(app, four.subList(0, 3));
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            assertNotNull(described(host.get(), ADD));
            host.pause();
            Prefs.savePlaces(app, four);
            host.resume();
            assertNull("the fourth place takes the button away", described(host.get(), ADD));
            assertNotNull(text(host.get(), TITLE));
            host.pause();
            Prefs.savePlaces(app, four.subList(0, 2));
            host.resume();
            assertNotNull("a removed place brings it back", described(host.get(), ADD));
            assertEquals("one head", 1, texts(host.get()).stream().filter(t -> TITLE.contentEquals(t.getText())).count());
        }
    }

    @Test
    public void theButtonCostsNoHeightAndCutsNoDate() throws Exception {
        for (int width : new int[] {320, 340, 360, 393, 411, 480}) {
            for (float font : new float[] {1f, 1.3f, 2f}) {
                String label = width + "dp, font " + font;
                int full = head(label, width, font, Prefs.MAX_PLACES);
                assertEquals(label + ": same head with the button", full, head(label, width, font, 1));
            }
        }
        for (float font : new float[] {1f, 2f}) head("280dp, font " + font, 280, font, 1);
    }

    /** Height of the head; on the way checks that its texts are whole and its buttons keep the finger size. */
    private static int head(String label, int width, float font, int count) throws Exception {
        Context app = MainScreenGeometryFixture.profile(width, font, "dark", DPI);
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15, count);
        SystemClock.setCurrentTimeMillis(LONG_DATE * 1000);
        app.getSharedPreferences("feed_state", 0).edit().putLong("checked_kyiv_region", LONG_DATE).commit();
        try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
            MainActivity activity = host.get();
            View root = activity.getWindow().getDecorView();
            ViewGeometry.layout(root, Ui.dp(app, width), Ui.dp(app, 891), View.MeasureSpec.EXACTLY);
            View head = activity.page.getChildAt(0);
            TextView title = text(activity, TITLE);
            TextView date = texts(activity).stream().filter(t -> LONG_TEXT.contentEquals(
                    t.getContentDescription() == null ? t.getText() : t.getContentDescription())).findFirst().orElse(null);
            assertNotNull(label + ": the date", date);
            for (TextView t : List.of(title, date)) {
                assertEquals(label + ": one line of " + t.getText(), 1, t.getLineCount());
                assertTrue(label + ": whole " + t.getText(), t.getLayout().getLineWidth(0)
                        <= t.getWidth() - t.getTotalPaddingLeft() - t.getTotalPaddingRight() + 1);
                assertFalse(label, t.getLayout().getEllipsisCount(0) > 0);
            }
            if (font == 1f && (width >= 411 || width >= 360 && count == Prefs.MAX_PLACES)) assertEquals(label + ": the full date", LONG_TEXT, date.getText().toString());
            for (String button : count == Prefs.MAX_PLACES ? List.of("Налаштування") : List.of(ADD, "Налаштування")) {
                View v = described(activity, button);
                assertNotNull(label + ": " + button, v);
                assertEquals(label + ": " + button, Ui.dp(app, 48), v.getWidth());
                assertTrue(label + ": " + button + " on screen", right(v) <= root.getWidth());
            }
            return head.getHeight();
        }
    }

    private static int right(View v) {
        int x = v.getWidth();
        for (View at = v; ; at = (View) at.getParent()) {
            x += at.getLeft();
            if (!(at.getParent() instanceof View)) return x;
        }
    }

    private static View described(MainActivity host, String word) {
        return all(host).stream().filter(v -> v.getVisibility() == View.VISIBLE && v.getContentDescription() != null
                && word.contentEquals(v.getContentDescription())).findFirst().orElse(null);
    }

    private static TextView text(MainActivity host, String word) {
        return texts(host).stream().filter(t -> word.contentEquals(t.getText())).findFirst().orElseThrow();
    }

    private static List<TextView> texts(MainActivity host) {
        List<TextView> found = new ArrayList<>();
        for (View v : all(host)) if (v instanceof TextView t) found.add(t);
        return found;
    }

    private static List<View> all(MainActivity host) {
        List<View> found = new ArrayList<>(List.of(host.getWindow().getDecorView()));
        for (int i = 0; i < found.size(); i++) {
            if (found.get(i) instanceof ViewGroup g) for (int j = 0; j < g.getChildCount(); j++) found.add(g.getChildAt(j));
        }
        return found;
    }
}
