package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
import ua.abovsh.svitlo.MainScreenGeometryFixture.Scenario;

/** A schedule that stopped being renewed: the line in the heading, its panel and the help, and nothing else moved. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class StaleScreenTest {
    private static final int DPI = 420;
    private static final String REGION = "kyiv_region";
    private static final String SILENT = "не оновлюється з 10:00 ›";
    private static final String OFFLINE = "не оновлюється з 04:40 ›";

    private static List<TextView> texts(View v) {
        List<TextView> out = new ArrayList<>();
        if (v instanceof TextView t && t.getVisibility() == View.VISIBLE) out.add(t);
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) out.addAll(texts(g.getChildAt(i)));
        return out;
    }

    private static TextView labelled(View root, String words) {
        return texts(root).stream().filter(t -> words.contentEquals(t.getText())).findFirst().orElse(null);
    }

    private static Context screen(int width, float font, Scenario scenario) throws Exception {
        Context app = MainScreenGeometryFixture.profile(width, font, "light", DPI);
        MainScreenGeometryFixture.seed(app, "light", scenario, 15);
        return app;
    }

    /** 13:00, both archives answer, and neither has looked at the site since 10:00. */
    static void silence(Context app) throws Exception {
        long now = Sync.now();
        var feed = app.getSharedPreferences("feed", 0);
        JSONObject file = new JSONObject(feed.getString("json_" + REGION, "")).put("lastUpdated", Long.toString(now - 3 * 3600))
                .put("attention", new JSONObject().put("text", "Ми проводимо технічні роботи."));
        file.getJSONObject("fact").put("update", "01.11.2026 09:48");
        feed.edit().putString("json_" + REGION, file.toString()).commit();
        app.getSharedPreferences("feed_state", 0).edit()
                .putString("first_" + REGION, new Sources.Answer(now - 5 * 3600, now, true).text())
                .putString("second_" + REGION, new Sources.Answer(now - 3 * 3600, now, true).text()).commit();
    }

    private static View layout(View root, Context app, int width) {
        ViewGeometry.layout(root, Ui.dp(app, width), Ui.dp(app, 891), View.MeasureSpec.EXACTLY);
        return root;
    }

    private static int top(View v, View root) {
        int y = 0;
        for (View at = v; at != root; at = (View) at.getParent()) y += at.getTop() - ((View) at.getParent()).getScrollY();
        return y;
    }

    @Test
    public void theLineTakesTheRoomOfTheCheckTimesAndMovesNothing() throws Exception {
        for (int[] size : new int[][] {{411, 100}, {360, 100}, {360, 130}}) {
            int[][] places = new int[2][];
            for (int i = 0; i < 2; i++) {
                Context app = screen(size[0], size[1] / 100f, Scenario.NORMAL);
                app.getSharedPreferences("feed_state", 0).edit().remove("second_" + REGION).commit();
                if (i == 1) silence(app);
                try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
                    View root = layout(host.get().getWindow().getDecorView(), app, size[0]);
                    TextView line = labelled(root, SILENT);
                    assertEquals(i == 1, line != null);
                    if (line != null) {
                        assertEquals("one whole line", 1, line.getLayout().getLineCount());
                        assertEquals("Графік не оновлюється з 10:00. Докладніше", line.getContentDescription().toString());
                        assertTrue(texts(root).stream().noneMatch(t -> t.getText().toString().startsWith("перевірено")));
                    }
                    TextView heading = labelled(root, "ГРАФІК");
                    View days = (View) texts(root).stream().filter(t -> t.getText().toString().startsWith("Завтра")).findFirst().orElseThrow();
                    places[i] = new int[] {top(heading, root), top(days, root)};
                }
            }
            // the notice of the fixture's file adds its own strip above, the same distance for both
            assertEquals(size[0] + "/" + size[1], places[0][1] - places[0][0], places[1][1] - places[1][0]);
        }
    }

    @Test
    public void theLineNeverLeavesTheScreen() throws Exception {
        for (int width : new int[] {320, 360, 411}) for (float font : new float[] {1f, 1.3f, 2f}) {
            Context app = screen(width, font, Scenario.NORMAL);
            silence(app);
            try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
                View root = layout(host.get().getWindow().getDecorView(), app, width);
                TextView line = labelled(root, SILENT);
                String where = width + "/" + font;
                assertNotNull(where, line);
                assertTrue(where, line.getLayout().getLineWidth(0) <= line.getWidth() + 1);
                assertEquals(where, 0, line.getLayout().getEllipsisCount(0));
            }
        }
    }

    private static View panel(MainActivity a, String line) {
        assertTrue(labelled(a.getWindow().getDecorView(), line).performClick());
        return ShadowDialog.getLatestDialog().getWindow().getDecorView();
    }

    @Test
    public void thePanelNamesTheArchivesAndLeadsToTheSiteAndTheAuthor() throws Exception {
        Context app = screen(360, 1f, Scenario.NORMAL);
        silence(app);
        try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
            View sheet = panel(host.get(), SILENT);
            for (String words : List.of("Графік не оновлюється", "Архів графіків ДТЕК не оновлюється", "outage-data-ua на GitHub · з 10:00",
                    "Резервний архів не оновлюється", "outage-data-ua-clean на GitHub · з 10:00", "Останній графік отримано о 09:48")) {
                assertNotNull(words, labelled(sheet, words));
            }
            assertNull(labelled(sheet, "Оновити зараз"));
            var opened = Shadows.shadowOf(host.get());
            assertTrue(labelled(sheet, "Сайт для Київської області ›").performClick());
            assertEquals(Logic.region(REGION).dso, opened.getNextStartedActivity().getDataString());
            assertTrue(labelled(sheet, "Повідомити автора ›").performClick());
            assertTrue(opened.getNextStartedActivity().getDataString().startsWith(Logic.REPO + "issues/new"));
        }
    }

    @Test
    public void withoutTheInternetThePanelOffersToTryAgain() throws Exception {
        screen(360, 1f, Scenario.STALE);
        try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
            View sheet = panel(host.get(), OFFLINE);
            Dialog shown = ShadowDialog.getLatestDialog();
            assertNotNull(labelled(sheet, "Телефон не отримує даних з 04:40"));
            assertNull("the author cannot mend the phone's internet", labelled(sheet, "Повідомити автора ›"));
            assertTrue(labelled(sheet, "Оновити зараз").performClick());
            assertFalse(shown.isShowing());
        }
    }

    @Test
    public void theHelpSaysTheSameAndNothingOfEmergencies() throws Exception {
        Context app = screen(360, 1f, Scenario.NORMAL);
        silence(app);
        try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
            AlertsSheet.help(host.get(), Prefs.place(app, "p4"));
            View sheet = ShadowDialog.getLatestDialog().getWindow().getDecorView();
            assertNull(labelled(sheet, "Екстрені відключення не оголошено"));
            assertNotNull(labelled(sheet, "Графік не оновлюється з 10:00"));
            assertNotNull(labelled(sheet, "останній отримано о 09:48"));
            assertNull(labelled(sheet, "Графік свіжий"));
        }
    }

    @Test
    public void tomorrowNamesTheUsualHours() throws Exception {
        StringBuilder known = new StringBuilder();
        for (int i = 1; i <= 6; i++) known.append(Logic.today(Scenario.NO_TOMORROW.now).minusDays(i)).append("=").append(1200 + 15 * i).append("\n");
        for (int width : new int[] {320, 360, 411}) for (float font : new float[] {1f, 1.3f, 2f}) {
            Context app = screen(width, font, Scenario.NO_TOMORROW);
            app.getSharedPreferences("feed_state", 0).edit().putString("came_" + REGION, known.toString()).commit();
            try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
                View root = layout(host.get().getWindow().getDecorView(), app, width);
                TextView words = labelled(root, "графік зазвичай о 20–22 год");
                String where = width + "/" + font;
                assertNotNull(where, words);
                for (int line = 0; line < words.getLayout().getLineCount(); line++) {
                    assertTrue(where, words.getLayout().getLineWidth(line) <= words.getWidth() + 1);
                }
            }
        }
    }
}
