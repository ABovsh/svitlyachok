package ua.abovsh.svitlo;

import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Intent;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.ParameterizedRobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Everything that can be pressed does something, from every screen, on a calm day and on one with troubles. */
@RunWith(ParameterizedRobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "uk-rUA-w360dp-h800dp-notnight-mdpi", instrumentedPackages = {
    "ua.abovsh.svitlo.Sim", "ua.abovsh.svitlo.Sync", "ua.abovsh.svitlo.Store", "ua.abovsh.svitlo.Base", "ua.abovsh.svitlo.SetupActivity",
    "ua.abovsh.svitlo.DayIntervals", "ua.abovsh.svitlo.Share"})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class ButtonsTest {
    private static final String CALM = """
        start 2026-11-20
        0 00:10 publish lviv GPV1.1 0 111111000000111111111111000000001111111111000000
        0 00:10 publish kyiv_region GPV2.1 0 111100001111111111110000001111111111000011111111
        0 07:00 place home lviv GPV1.1
        0 07:02 place work kyiv_region GPV2.1
        0 07:03 alerts home off:15 on:60 schedule
        0 07:04 widget 1 home small
        0 18:00 publish lviv GPV1.1 1 111111111100000000001111111111111111111111111111
        1 08:00 publish kyiv_region GPV2.1 0 111111111111111111110000000000111111000011111111
        1 12:10 publish lviv GPV1.1 0 111111111100000000001111000000111111111111111111
        1 12:40 look
        """;
    private static final String TROUBLED = CALM + """
        1 13:00 quiet on
        1 13:01 allow off
        1 13:05 archive lviv 0 down
        1 13:05 archive lviv 1 down
        1 13:10 net off
        """;

    private final Class<? extends Activity> screen;
    private final boolean troubled;

    public ButtonsTest(Class<? extends Activity> screen, boolean troubled) {
        this.screen = screen;
        this.troubled = troubled;
    }

    @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
    public static List<Object[]> screens() {
        List<Object[]> out = new ArrayList<>();
        for (Class<?> screen : List.of(MainActivity.class, SettingsActivity.class, StatsActivity.class, SetupActivity.class)) {
            out.add(new Object[] {screen, false});
            out.add(new Object[] {screen, true});
        }
        return out;
    }

    @Test
    public void everyOneDoesSomething() {
        if (troubled) org.robolectric.RuntimeEnvironment.setQualifiers("+night");
        SimLife life = new SimLife(SimPlan.read((troubled ? TROUBLED : CALM) + "end 2\n"));
        life.until(life.plan.at(1, java.time.LocalTime.of(14, 0)));
        assertTrue(life.broken.toString(), life.broken.isEmpty());
        Prefs.setTheme(life.phone.context, troubled ? "light" : "dark");  // never as the phone is
        Intent start = new Intent(life.phone.context, screen);
        if (screen == SetupActivity.class) start.putExtra("id", life.ids.get("home"));
        SimButtons buttons = new SimButtons(life.phone.context, screen, start);
        buttons.pressAll();
        for (String line : buttons.broken) {
            int space = line.indexOf(' ');
            System.out.println(screen.getSimpleName() + (troubled ? "-troubled" : "") + " {" + line.substring(0, space) + "=" + line.substring(space + 1).replace("\n", " ") + "}");
        }
        assertTrue(buttons.pressed + " presses", buttons.pressed > 5 || !buttons.broken.isEmpty());
        assertTrue(String.join("\n", buttons.broken), buttons.broken.isEmpty());
    }
}
