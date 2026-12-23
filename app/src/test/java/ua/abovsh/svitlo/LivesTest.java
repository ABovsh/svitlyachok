package ua.abovsh.svitlo;

import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.ParameterizedRobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Random lives of a phone: the same seed is always the same life. `sim.from` and `sim.lives` choose others,
 * `sim.show` prints the diary of each, `sim.remix` makes them of two stored lives.
 */
@RunWith(ParameterizedRobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "uk-rUA-w360dp-h800dp-notnight-mdpi", instrumentedPackages = {
    "ua.abovsh.svitlo.Sim", "ua.abovsh.svitlo.Sync", "ua.abovsh.svitlo.Store", "ua.abovsh.svitlo.Base", "ua.abovsh.svitlo.SetupActivity",
    "ua.abovsh.svitlo.DayIntervals", "ua.abovsh.svitlo.Share"})
@GraphicsMode(GraphicsMode.Mode.LEGACY)  // no pictures are looked at here, and it is three times faster
public class LivesTest {
    private final long seed;

    public LivesTest(long seed) { this.seed = seed; }

    @ParameterizedRobolectricTestRunner.Parameters(name = "life {0}")
    public static List<Object[]> seeds() {
        List<Object[]> seeds = new ArrayList<>();
        long from = Long.getLong("sim.from", 1);
        for (long seed = from; seed < from + Long.getLong("sim.lives", 20); seed++) seeds.add(new Object[] {seed});
        return seeds;
    }

    @Test
    public void whatAPersonSeesAgreesWithTheSchedule() {
        SimPlan plan = Boolean.getBoolean("sim.remix") ? SimRemix.plan(seed) : SimAuthor.plan(seed);
        SimLife life = new SimLife(plan);
        life.live();
        if (Boolean.getBoolean("sim.record")) life.seen.forEach(line -> System.out.println("SAW " + seed + " " + line));
        if (Boolean.getBoolean("sim.show")) System.out.println(plan.text() + "\n" + String.join("\n", life.diary));
        else if (!life.broken.isEmpty()) System.out.println("life " + seed + " " + life.broken);
        assertTrue("life " + seed + ": " + life.broken + "\n" + plan.text(), life.broken.isEmpty());
    }
}
