package ua.abovsh.svitlo;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Two stored lives in one, their hours moved a little and a mishap or two in between: defects gather where
 * defects were. These lives know where that is, so they are no measure of what chance alone finds.
 */
final class SimRemix {
    static final String FOLDER = System.getProperty("sim.known", "src/test/resources/lives");
    private static final int LONGEST = 5;
    /** What goes wrong and what ends it. */
    private static final String[][] MISHAPS = {{"kill", "look"}, {"net off", "net wifi"}, {"off", "boot"}, {"doze on", "doze off"},
        {"lag 240", "lag 0"}, {"slow 8", "slow 0"}, {"quiet on", "quiet off"}, {"look", "pull"}};

    private SimRemix() {}

    static SimPlan plan(long seed) {
        Random dice = new Random(seed * 104729);
        List<SimPlan> lives = stored();
        SimPlan first = lives.get(dice.nextInt(lives.size()));
        SimPlan second = lives.get(dice.nextInt(lives.size()));
        SimPlan plan = new SimPlan();
        plan.start = first.start;
        plan.days = first.days + second.days;
        List<Long> moments = new ArrayList<>();
        copy(plan, first, 0, dice, moments);
        copy(plan, second, first.days, dice, moments);
        for (int i = 1 + dice.nextInt(3); i > 0; i--) {
            long at = moments.get(dice.nextInt(moments.size())) - 20 * 60 + dice.nextInt(40 * 60);
            for (String words : MISHAPS[dice.nextInt(MISHAPS.length)]) {
                String[] step = words.split(" ");
                if (at > plan.at(0, LocalTime.MIDNIGHT) && at < plan.end()) plan.add(at, step[0], (Object[]) Arrays.copyOfRange(step, 1, step.length));
                at += 60 + dice.nextInt(90 * 60);
            }
        }
        plan.steps.sort(java.util.Comparator.comparingLong(plan::at));
        return plan;
    }

    /** The steps of one life, all of a kind of shift: nothing changes its place in the order or its day. */
    private static void copy(SimPlan plan, SimPlan life, int after, Random dice, List<Long> moments) {
        int shift = (dice.nextInt(5) - 2) * 7 * 60;
        for (SimPlan.Step step : life.steps) {
            int second = Math.max(0, Math.min(24 * 3600 - 1, step.time().toSecondOfDay() + shift));
            SimPlan.Step moved = new SimPlan.Step(step.day() + after, LocalTime.ofSecondOfDay(second), step.verb(), step.args());
            plan.steps.add(moved);
            moments.add(plan.at(moved));
        }
    }

    private static List<SimPlan> stored() {
        String[] names = new File(FOLDER).list((folder, file) -> file.endsWith(".life"));
        if (names == null) throw new IllegalStateException("no stored lives in " + FOLDER);
        Arrays.sort(names);
        List<SimPlan> lives = new ArrayList<>();
        for (String name : names) {
            SimPlan life = read(name);
            if (life.days <= LONGEST) lives.add(life);
        }
        return lives;
    }

    static SimPlan read(String name) {
        try {
            return SimPlan.read(new String(Files.readAllBytes(new File(FOLDER, name).toPath()), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
