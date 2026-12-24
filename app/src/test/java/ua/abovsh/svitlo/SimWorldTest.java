package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Every trouble of a source is a trouble: one that changes no answer would let a defect pass as "never seen". */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SimWorldTest {
    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);
    private static final String MORNING = "1".repeat(12) + "0".repeat(8) + "1".repeat(28);
    private static final String EVENING = "1".repeat(30) + "0".repeat(8) + "1".repeat(10);
    private static final long NOON = DAY.atTime(12, 0).atZone(Logic.KYIV).toEpochSecond();

    private static SimWorld world(Logic.Region region) {
        SimWorld world = new SimWorld();
        world.publish(region.id, Logic.defaultGroups(region.id).get(0), DAY, MORNING, NOON - 7200);
        return world;
    }

    private static String address(String url) { return url.equals(RegionalFeed.API) ? url + "1.1" : url; }

    @Test
    public void aSourceThatIsDownHangsRefusesOrGivesAFileThatIsNoSchedule() throws Exception {
        for (Logic.Region region : Logic.regions()) {
            for (int which = 0; which < region.urls.length; which++) {
                String url = address(region.urls[which]);
                boolean silent = false;
                boolean spoiled = false;
                for (int minute = 0; minute < 3; minute++) {
                    SimWorld world = world(region);
                    String good = world.file(url, NOON);
                    assertNotNull(url, good);
                    long since = NOON + minute * 60;
                    world.archive(region.id, which, SimWorld.DOWN, since);
                    String bad = world.file(url, since);
                    assertNotEquals(url, good, bad);
                    silent |= world.hangs(url);
                    spoiled |= bad != null;
                    if (bad != null && !region.urls[which].equals(RegionalFeed.API)) assertTrue(url, refused(bad));
                }
                assertTrue(url + " never hangs", silent);
                assertTrue(url + " never gives a spoiled file", spoiled);
            }
        }
    }

    private static boolean refused(String file) {
        try {
            Logic.parse(file);
            return false;
        } catch (Logic.BadFile e) {
            return true;
        }
    }

    @Test
    public void aSourceThatStandsStillKnowsNothingOfAChange() throws Exception {
        for (Logic.Region region : Logic.regions()) {
            for (int which = 0; which < region.urls.length; which++) {
                String url = address(region.urls[which]);
                SimWorld world = world(region);
                world.archive(region.id, which, SimWorld.STILL, NOON);
                String before = world.file(url, NOON);
                world.publish(region.id, Logic.defaultGroups(region.id).get(0), DAY, EVENING, NOON + 600);
                assertEquals(url, before, world.file(url, NOON + 3600));
                world.archive(region.id, which, SimWorld.WORKS, NOON + 3600);
                assertNotEquals(url, before, world.file(url, NOON + 3600));
            }
        }
    }
}
