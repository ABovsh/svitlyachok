package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.ParameterizedRobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import ua.abovsh.svitlo.MainScreenGeometryFixture.Scenario;

/**
 * «зміна» in the places table of the statistics, with real changes of complete weeks (the screen
 * fixture's history has possible outages, so it only ever showed «—»). Seen on a phone with 1.12.0-rc.1:
 * «↓ 2 год 26 хв» broke onto a second line while «↓ 2 год 35 хв» above it did not.
 */
@RunWith(ParameterizedRobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class StatsChangeColumnTest {
    private static final int DPI = 420;
    /** Half-hours of light a day in the last complete week; the week before has 40 every day. */
    private static final int[][] LAST_WEEK = {
        {35, 35, 35, 35, 35, 35, 36},  // ↓ 2 год 26 хв
        {14, 14, 14, 14, 15, 15, 15},  // two-digit hours
        {34, 35, 35, 35, 35, 35, 35},
    };

    @ParameterizedRobolectricTestRunner.Parameters(name = "w{0}-f{1}")
    public static List<Object[]> profiles() {
        List<Object[]> out = new ArrayList<>();
        for (int width : new int[] {320, 360, 393, 411, 480}) {
            for (float scale : new float[] {1f, 1.1f, 1.3f}) out.add(new Object[] {width, scale});
        }
        return out;
    }

    private final int width;
    private final float scale;

    public StatsChangeColumnTest(int width, float scale) {
        this.width = width;
        this.scale = scale;
    }

    @Test
    public void everyChangeStaysOnOneLineAtOneSize() throws Exception {
        MainScreenGeometryFixture.profile(width, scale, "dark", DPI);
        var app = RuntimeEnvironment.getApplication();
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15, 3);
        LocalDate today = Logic.today(Sync.now());
        var history = app.getSharedPreferences("history", 0).edit();
        for (int p = 0; p < LAST_WEEK.length; p++) {
            JSONObject days = new JSONObject();
            for (int back = 28; back >= 1; back--) {
                int on = back <= 7 ? LAST_WEEK[p][7 - back] : 40;
                days.put(today.minusDays(back).toString(), "1".repeat(on) + "0".repeat(48 - on));
            }
            history.putString("p" + (p + 1), days.toString());
        }
        history.commit();
        try (var controller = Robolectric.buildActivity(StatsActivity.class).setup()) {
            View root = controller.get().getWindow().getDecorView();
            int w = Math.round(width * DPI / 160f);
            int h = Math.round(891 * DPI / 160f);
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, w, h);
            List<TextView> changes = new ArrayList<>();
            collect(root, changes);
            String profile = width + "dp/" + scale;
            assertEquals(profile + " a real change for each place", LAST_WEEK.length, changes.size());
            float size = changes.get(0).getTextSize();
            for (TextView t : changes) {
                assertEquals(profile + " one line: " + t.getText(), 1, t.getLineCount());
                assertEquals(profile + " one size for the column: " + t.getText(), size, t.getTextSize(), 0.01f);
                float ink = t.getPaint().measureText(t.getText().toString());
                assertTrue(profile + " whole value inside its cell: " + t.getText() + " " + ink + " > " + t.getWidth(),
                        ink <= t.getWidth() - t.getTotalPaddingLeft() - t.getTotalPaddingRight() + 1);
            }
        }
    }

    private static void collect(View v, List<TextView> out) {
        if (v instanceof TextView t && (t.getText().toString().startsWith("↓ ") || t.getText().toString().startsWith("↑ "))) {
            out.add(t);
        }
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
    }
}
