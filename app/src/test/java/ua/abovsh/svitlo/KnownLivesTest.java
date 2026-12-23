package ua.abovsh.svitlo;

import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.ParameterizedRobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** The lives in which something once went wrong, lived again: each is a file with its own story. */
@RunWith(ParameterizedRobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "uk-rUA-w360dp-h800dp-notnight-mdpi", instrumentedPackages = {
    "ua.abovsh.svitlo.Sim", "ua.abovsh.svitlo.Sync", "ua.abovsh.svitlo.Store", "ua.abovsh.svitlo.Base", "ua.abovsh.svitlo.SetupActivity",
    "ua.abovsh.svitlo.DayIntervals", "ua.abovsh.svitlo.Share"})
@GraphicsMode(GraphicsMode.Mode.LEGACY)
public class KnownLivesTest {
    private static final String FOLDER = System.getProperty("sim.known", "src/test/resources/lives");

    private final String name;

    public KnownLivesTest(String name) { this.name = name; }

    @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
    public static List<Object[]> lives() {
        String[] names = new File(FOLDER).list((folder, file) -> file.endsWith(".life"));
        assertTrue("no stored lives in " + FOLDER, names != null && names.length > 0);
        Arrays.sort(names);
        List<Object[]> lives = new ArrayList<>();
        for (String name : names) lives.add(new Object[] {name});
        return lives;
    }

    @Test
    public void doesNotGoWrongAgain() throws Exception {
        SimPlan plan = SimPlan.read(new String(Files.readAllBytes(new File(FOLDER, name).toPath()), StandardCharsets.UTF_8));
        SimLife life = new SimLife(plan);
        life.live();
        if (Boolean.getBoolean("sim.show")) System.out.println(String.join("\n", life.diary));
        else if (!life.broken.isEmpty()) System.out.println(name + " " + life.broken);
        assertTrue(plan.about + ": " + life.broken, life.broken.isEmpty());
    }
}
