package ua.abovsh.svitlo;

import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.ParameterizedRobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Random lives on small screens with large letters: whatever the schedule says, nothing is cut off. */
@RunWith(ParameterizedRobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = {
    "ua.abovsh.svitlo.Sim", "ua.abovsh.svitlo.Sync", "ua.abovsh.svitlo.Store", "ua.abovsh.svitlo.Base", "ua.abovsh.svitlo.SetupActivity",
    "ua.abovsh.svitlo.DayIntervals", "ua.abovsh.svitlo.Share"})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ScreenLivesTest {
    private static final String[] SCREENS = {"w320dp-h569dp", "w360dp-h640dp", "w280dp-h653dp", "w393dp-h851dp"};
    private static final float[] LETTERS = {1f, 1.3f, 2f};

    private final long seed;

    public ScreenLivesTest(long seed) { this.seed = seed; }

    @ParameterizedRobolectricTestRunner.Parameters(name = "life {0}")
    public static List<Object[]> seeds() {
        List<Object[]> seeds = new ArrayList<>();
        long from = Long.getLong("sim.from", 1);
        for (long seed = from; seed < from + Long.getLong("sim.lives", 12); seed++) seeds.add(new Object[] {seed});
        return seeds;
    }

    @Test
    public void nothingIsCutOff() {
        String screen = SCREENS[(int) (seed % SCREENS.length)];
        float letters = LETTERS[(int) (seed % LETTERS.length)];
        RuntimeEnvironment.setQualifiers("uk-rUA-" + screen + (seed % 2 == 0 ? "-night" : "-notnight") + "-xhdpi");
        RuntimeEnvironment.setFontScale(letters);
        SimPlan plan = new SimAuthor(seed).write();
        SimLife life = new SimLife(plan);
        life.measured = true;
        life.live();
        if (!life.broken.isEmpty()) System.out.println("life " + seed + " " + life.broken);
        assertTrue("life " + seed + " at " + screen + " x" + letters + ": " + life.broken + "\n" + plan.text(), life.broken.isEmpty());
    }
}
