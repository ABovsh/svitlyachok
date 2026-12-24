package ua.abovsh.svitlo;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Writes random lives. It knows the schedules it has published and the reminders it has asked for, never what
 * the app did, and aims at the minutes around a reminder: that is where defects live, not in quiet hours.
 */
final class SimAuthor {
    static final int SLOTS = 48;
    static final long MINUTE = 60;
    private static final long HOUR = 3600;
    private static final String[] REGIONS = {"kyiv_region", "lviv", "vinnytsia", "dnipro", RegionalFeed.IF, "zaporizhzhia",
        RegionalFeed.CV, "poltava", "kyiv", "mykolaiv",
        RegionalFeed.IF, RegionalFeed.CV};  // twice: each has a format and a source of its own
    private static final String[] NAMES = {"home", "work", "parents"};
    private static final String[] LEADS = {"0", "10", "15", "30", "60"};

    private static final String[] ZONES = {"America/New_York", "Asia/Tokyo", "Europe/London", "Pacific/Auckland"};
    private static final String EMERGENCY = "Застосовано екстрені відключення.";
    private static final String CALM = "Діють графіки погодинних відключень.";
    private static final String OVER = "Екстрені відключення скасовано, діють графіки погодинних відключень.";

    record Spot(String name, String region, String queue) {}

    final Random dice;
    final SimPlan plan = new SimPlan();
    final List<Spot> spots = new ArrayList<>();
    final Map<String, String> truth = new HashMap<>();
    final Map<String, Integer> leads = new HashMap<>();
    long now;
    private boolean online = true;
    private boolean dozing;
    private boolean nobody;  // somebody who only looks: no notification asked for, no widget

    SimAuthor(long seed) {
        dice = new Random(seed * 7919);
    }

    /** Every other life goes from scene to scene, the rest are left to chance. */
    static SimPlan plan(long seed) {
        SimAuthor author = new SimAuthor(seed);
        return seed % 2 == 0 ? author.write() : new SimScenes(author, seed / 2).write();
    }

    SimPlan write() {
        plan.start = switch (dice.nextInt(12)) {
            case 0 -> LocalDate.of(2026, 10, 24);  // the clock goes back on the second day
            case 1 -> LocalDate.of(2027, 3, 27);   // and forward
            case 2, 3 -> LocalDate.of(2026, 12, 30);  // a new month and a new year
            default -> LocalDate.of(2026, 11, 20);
        };
        now = plan.at(0, LocalTime.of(0, 1));
        settle(14 * 60);
        int fate = dice.nextInt(6);
        if (fate == 0) forgotten();
        if (fate == 1) left();
        if (fate == 2) dead();
        while (now < plan.end() - 2 * HOUR) {
            LocalDate day = Logic.today(now);
            long evening = plan.at((int) (day.toEpochDay() - plan.start.toEpochDay()), LocalTime.of(17, 0)) + dice.nextInt(5 * 60) * MINUTE;
            until(evening);
            tomorrow();
            until(day.plusDays(1).atStartOfDay(Logic.KYIV).toEpochSecond() + MINUTE);
            late();
        }
        plan.steps.sort(java.util.Comparator.comparingLong(plan::at));
        return plan;
    }

    // ---- the first hours ---------------------------------------------------------------------

    /** Up to three places, their schedules known and the phone set up within so many minutes. */
    void settle(int within) {
        nobody = dice.nextInt(8) == 0;
        int count = 1 + dice.nextInt(NAMES.length);
        String shared = REGIONS[dice.nextInt(REGIONS.length)];
        int first = dice.nextInt(NAMES.length);  // one of the three stays without a name of its own, see SimLife
        for (int i = 0; i < count; i++) {
            String region = i > 0 && dice.nextInt(3) > 0 ? shared : REGIONS[dice.nextInt(REGIONS.length)];
            if (i == 0) region = shared;
            spots.add(new Spot(NAMES[(first + i) % NAMES.length], region, queue(region, i)));
        }
        for (Spot spot : spots) publish(spot, 0, day(spot, true));
        // the site of DTEK is hardly ever without a word above its schedule
        for (String region : spots.stream().map(Spot::region).distinct().toList()) if (dice.nextInt(3) > 0) step("notice", region, words());
        if (dice.nextInt(10) == 0) firstDayAlone();
        if (dice.nextBoolean()) step("jobs", "on");
        if (dice.nextInt(3) == 0) step("net", "mobile");
        now += (5 + dice.nextInt(within)) * MINUTE;
        for (Spot spot : spots) {
            step("place", spot.name, spot.region, spot.queue);
            if (nobody || dice.nextInt(4) > 0) alerts(spot);
            else leads.put(spot.name, 15);
            now += 1 + dice.nextInt(90);
        }
        for (int i = nobody ? 0 : dice.nextInt(3); i > 0; i--) step("widget", i, any().name, dice.nextBoolean() ? "large" : "small");
        if (dice.nextInt(4) == 0) step("quiet", "on");
        if (dice.nextInt(8) == 0) step("zone", ZONES[dice.nextInt(ZONES.length)]);  // the phone is abroad
    }

    private String words() { return List.of(CALM, OVER, EMERGENCY).get(dice.nextInt(3)); }

    /** The app is new, and nobody answers it for a while. */
    private void firstDayAlone() {
        long back = now;
        for (String region : spots.stream().map(Spot::region).distinct().toList()) {
            for (int which = 0; which < 2; which++) step("archive", region, which, SimWorld.DOWN);
        }
        now += (20 + dice.nextInt(300)) * MINUTE;
        for (String region : spots.stream().map(Spot::region).distinct().toList()) {
            for (int which = 0; which < 2; which++) step("archive", region, which, SimWorld.WORKS);
        }
        now = back;
    }

    private String left = "";  // the region whose archives go their own way

    /** The oblenergo has no outages, and then every archive of it stands still for days: the calm must not last for ever. */
    void forgotten() {
        Spot spot = archived();
        if (spot == null) return;
        step("clear", spot.region, "on");
        long back = now;
        now += 20 * MINUTE;
        for (int which = 0; which < 2; which++) step("archive", spot.region, which, SimWorld.STILL);
        now = back;
        left = spot.region;
    }

    /** A place whose schedule comes from two archives; null: there is none. */
    private Spot archived() {
        return spots.stream().filter(spot -> !RegionalFeed.IF.equals(spot.region) && !RegionalFeed.CV.equals(spot.region)
                && Logic.region(spot.region).urls.length > 1).findFirst().orElse(null);
    }

    /** From some hour on nobody sees the site any more: the archives answer and say so, or are gone. */
    void dead() {
        Spot spot = archived();
        if (spot == null) return;
        long back = now;
        now += (2 + dice.nextInt(30)) * HOUR;
        for (int which = 0; which < 2; which++) step("archive", spot.region, which, dice.nextInt(3) == 0 ? SimWorld.DOWN : SimWorld.BLIND);
        now = back;
        left = spot.region;
    }

    /** The first archive is left behind for good, with days in it that go by; the second one lives on. */
    void left() {
        Spot spot = archived();
        if (spot == null) return;
        step("archive", spot.region, 0, SimWorld.STILL);
        left = spot.region;
    }

    static String queue(String region, int i) {
        return RegionalFeed.CV.equals(region) ? Integer.toString(i + 1) : "GPV" + (1 + i) + "." + (1 + i % 2);
    }

    Spot any() { return spots.get(dice.nextInt(spots.size())); }

    void step(String verb, Object... args) {
        if (verb.equals("archive") && args[0].equals(left)) return;
        plan.add(now, verb, args);
    }

    void alerts(Spot spot) {
        List<Object> words = new ArrayList<>(List.of(spot.name));
        String lead = LEADS[dice.nextInt(LEADS.length)];
        if (!nobody && dice.nextInt(8) > 0) words.add("off:" + lead);
        if (!nobody && dice.nextInt(8) > 0) words.add("on:" + LEADS[dice.nextInt(LEADS.length)]);
        if (!nobody && dice.nextInt(3) > 0) words.add("schedule");
        leads.put(spot.name, Integer.parseInt(lead));
        step("alerts", words.toArray());
    }

    // ---- the oblenergo ---------------------------------------------------------------------------

    String key(Spot spot, LocalDate day) { return spot.region + spot.queue + day; }

    void publish(Spot spot, int ahead, String slots) {
        truth.put(key(spot, Logic.today(now).plusDays(ahead)), slots);
        step("publish", spot.region, spot.queue, ahead, slots);
    }

    String day(Spot spot, boolean outages) {
        char[] slots = "1".repeat(SLOTS).toCharArray();
        int at = dice.nextInt(12);
        for (int i = outages ? 1 + dice.nextInt(4) : dice.nextInt(2); i > 0 && at < SLOTS; i--) {
            int to = Math.min(SLOTS, at + 1 + dice.nextInt(10));
            Arrays.fill(slots, at, to, dice.nextInt(6) == 0 ? '3' : dice.nextInt(40) == 0 ? SimTruth.UNKNOWN : '0');
            at = to + switch (dice.nextInt(4)) {
                case 0 -> 0;  // a possible one may follow an outage at once
                case 1 -> 1 + dice.nextInt(2);  // half an hour of light: every reminder of it stands beside another one
                default -> 1 + dice.nextInt(14);
            };
        }
        return real(spot, slots);
    }

    /** An hour of a file is one word: a half of it may only be light beside an outage; some sites know no possible ones. */
    static String real(Spot spot, char[] slots) {
        for (int i = 0; i < SLOTS; i += 2) {
            boolean unknown = slots[i] == SimTruth.UNKNOWN || slots[i + 1] == SimTruth.UNKNOWN;
            if (unknown) slots[i] = SimTruth.UNKNOWN;
            if (unknown || slots[i] != '1' && slots[i + 1] != '1') slots[i + 1] = slots[i];
        }
        String day = new String(slots);
        if (RegionalFeed.CV.equals(spot.region)) return day.replace(SimTruth.UNKNOWN, '0');
        return RegionalFeed.IF.equals(spot.region) ? day.replace('3', '0').replace(SimTruth.UNKNOWN, '0') : day;
    }

    void tomorrow() {
        for (Spot spot : spots) {
            if (dice.nextInt(5) == 0) continue;  // it comes in the morning, or never
            String whole = day(spot, dice.nextInt(4) > 0);
            if (Logic.DRAFT_REGION.equals(spot.region) && dice.nextInt(3) > 0) {
                publish(spot, 1, whole.substring(0, 12) + "1".repeat(36));
                if (dice.nextInt(4) > 0) now += (20 + dice.nextInt(60)) * MINUTE;
                else continue;  // the draft was the schedule
            }
            publish(spot, 1, whole);
        }
    }

    /** What nobody announced the day before comes in the night or in the morning. */
    void late() {
        for (Spot spot : spots) {
            if (truth.containsKey(key(spot, Logic.today(now)))) continue;
            if (dice.nextInt(6) == 0) continue;
            publish(spot, 0, day(spot, true));
            now += dice.nextInt(120) * MINUTE;
        }
    }

    /** A change of today or tomorrow, anywhere ahead. */
    private void edit(Spot spot) {
        int ahead = dice.nextInt(4) == 0 ? 1 : 0;
        change(spot, ahead, ahead == 1 ? dice.nextInt(SLOTS) : slot() + 1 + dice.nextInt(SLOTS), 1 + dice.nextInt(6));
    }

    private void change(Spot spot, int ahead, int from, int length) {
        String old = truth.get(key(spot, Logic.today(now).plusDays(ahead)));
        if (old == null || from >= SLOTS) return;
        char[] slots = old.toCharArray();
        Arrays.fill(slots, from, Math.min(SLOTS, from + length), slots[from] == '1' ? '0' : '1');
        publish(spot, ahead, real(spot, slots));
        if (dice.nextInt(4) > 0) return;
        long back = now;
        now += (5 + dice.nextInt(40)) * MINUTE;  // and it is taken back
        if (Logic.today(now).equals(Logic.today(back))) publish(spot, ahead, old);
        now = back;
    }

    /** The coming change is taken off the schedule and put back soon after: whoever was told of it is told again. */
    private void flicker(Spot spot) {
        String old = truth.get(key(spot, Logic.today(now)));
        if (old == null) return;
        int at = slot() + 1;
        while (at < SLOTS && old.charAt(at) == old.charAt(at - 1)) at++;
        int to = at;
        while (to < SLOTS && old.charAt(to) == old.charAt(at)) to++;
        if (at >= SLOTS) return;
        char[] slots = old.toCharArray();
        Arrays.fill(slots, at, to, slots[at - 1]);
        long back = now;
        publish(spot, 0, real(spot, slots));
        now += (8 + dice.nextInt(25)) * MINUTE;
        if (Logic.today(now).equals(Logic.today(back))) publish(spot, 0, old);
        now = back;
    }

    int slot() {
        var local = Logic.z(now);
        return local.getHour() * 2 + local.getMinute() / 30;
    }

    // ---- the hours in between ------------------------------------------------------------------------

    private void until(long end) {
        while (now < end) {
            long quiet = now + (5 + dice.nextInt(100)) * MINUTE + dice.nextInt(60);
            Spot spot = any();
            long reminder = reminder(spot);
            boolean aimed = reminder > 0 && dice.nextInt(3) > 0;
            now = aimed ? reminder : quiet;
            if (now >= end) break;
            if (aimed) race(spot);
            else event(spot);
        }
        now = Math.max(now, end);
    }

    /** A moment beside the next reminder of this place or beside its change: a few seconds or minutes off. */
    private long reminder(Spot spot) {
        String slots = truth.get(key(spot, Logic.today(now)));
        if (slots == null) return 0;
        for (int i = slot() + 1; i < SLOTS; i++) {
            if (slots.charAt(i) == slots.charAt(i - 1)) continue;
            long change = Logic.slotStart(Logic.today(now), i);
            long at = change - (dice.nextInt(3) == 0 ? 0 : leads.getOrDefault(spot.name, 15) * MINUTE);
            at += dice.nextBoolean() ? dice.nextInt(150) - 90 : (dice.nextInt(40) - 25) * MINUTE;
            if (change > 0 && at > now) return at;
        }
        return 0;
    }

    private void race(Spot spot) {
        switch (dice.nextInt(10)) {
            case 0, 1, 2 -> change(spot, 0, slot() + 1 + dice.nextInt(3), 1 + dice.nextInt(3));
            case 3 -> flicker(spot);
            case 4 -> step("swipe", spot.name, "reminder");
            case 5 -> alerts(spot);
            case 6 -> step("kill");
            case 7 -> step("look");
            case 8 -> step("during", dice.nextBoolean() ? new Object[] {"swipe", spot.name, "reminder"} : new Object[] {"alerts", spot.name, "off:10", "on:10"});
            default -> network();
        }
    }

    private void event(Spot spot) {
        int roll = dice.nextInt(100);
        if (roll < 34) edit(spot);
        else if (roll < 37) step("look");
        else if (roll < 40) watched(spot);
        else if (roll < 43) step("choose", spot.name);
        else if (roll < 44) step("letters", now % 2 == 0 ? "1.3" : "1.0");
        else if (roll < 50) step("kill");
        else if (roll < 56) step("swipe", spot.name, dice.nextBoolean() ? "reminder" : "schedule");
        else if (roll < 62) alerts(spot);
        else if (roll < 68) network();
        else if (roll < 76) archive(spot);
        else if (roll < 79) reboot();
        else if (roll < 83) doze();
        else if (roll < 86) mute();
        else if (roll < 87) step("quiet", dice.nextBoolean() ? "on" : "off");
        else if (roll < 91) move(spot);
        else if (roll < 93) step("lag", dice.nextInt(3) * 240);
        else if (roll < 95) step("slow", dice.nextInt(3) * 8);
        else if (roll < 96) step("pull");
        else if (roll < 97) site(spot);
        else step("widget", 3 + dice.nextInt(3), spot.name, dice.nextBoolean() ? "large" : "small");
    }

    /** The app lies open before a person when the schedule changes. */
    private void watched(Spot spot) {
        step("stay", List.of("hours", "hours", "help", "alerts", "main").get(dice.nextInt(5)));
        now += (1 + dice.nextInt(20)) * MINUTE;
        edit(spot);
    }

    /** The site of the oblenergo itself: a word above the schedule, no schedules at all, a day gone and back. */
    private void site(Spot spot) {
        int what = dice.nextInt(4);
        if (what == 0) step("notice", spot.region, words());
        else if (what == 1) gone(spot);
        else if (what == 2) away(spot);
        else remove(spot);
    }

    void gone(Spot spot) {
        if (spot.region.equals(left)) return;
        if (RegionalFeed.IF.equals(spot.region) || RegionalFeed.CV.equals(spot.region)) return;  // these sites have no such word
        step("clear", spot.region, "on");
        long back = now;
        now += (30 + dice.nextInt(600)) * MINUTE;
        if (now < plan.end()) {
            step("clear", spot.region, "off");
            // a site has a schedule of today to put back, or it would still say there is none
            if (!truth.containsKey(key(spot, Logic.today(now)))) publish(spot, 0, day(spot, true));
        }
        now = back;
    }

    void away(Spot spot) {
        LocalDate next = Logic.today(now).plusDays(1);
        String slots = truth.get(key(spot, next));
        if (slots == null) return;
        step("drop", spot.region, 1);
        long back = now;
        now += (6 + dice.nextInt(60)) * MINUTE;
        if (Logic.today(now).isBefore(next)) step("publish", spot.region, spot.queue, 1, slots);
        now = back;
    }

    void remove(Spot spot) {
        if (spots.size() < 2) return;
        step("remove", spot.name);
        spots.remove(spot);
    }

    private void network() {
        online = !online;
        String kind = dice.nextBoolean() ? "wifi" : "mobile";
        step("net", online ? kind : "off");
        if (online && dice.nextInt(3) == 0) step("choose", any().name);
    }

    private void archive(Spot spot) {
        if (spot.region.equals(left)) return;
        boolean site = dice.nextInt(3) == 0;  // the site itself is out of reach: every archive of it says so for hours
        String[] modes = {SimWorld.DOWN, SimWorld.STILL, SimWorld.BLIND, SimWorld.WORKS};
        String mode = site ? SimWorld.BLIND : modes[dice.nextInt(modes.length)];
        int first = !site && dice.nextInt(4) == 0 ? 1 : 0;
        int last = site ? Logic.region(spot.region).urls.length - 1 : first;
        for (int i = first; i <= last; i++) step("archive", spot.region, i, mode);
        long back = now;
        now += (10 + dice.nextInt(9 * 60)) * MINUTE;
        if (now < plan.end()) {
            if (site) step("look");
            for (int i = first; i <= last; i++) step("archive", spot.region, i, SimWorld.WORKS);
        }
        now = back;
    }

    private void reboot() {
        step("off");
        now += dice.nextInt(90) * MINUTE + 40;
        step("boot");
    }

    private void doze() {
        dozing = !dozing;
        step("doze", dozing ? "on" : "off");
    }

    private void mute() {
        String channel = new String[] {"remind", "schedule", "quiet"}[dice.nextInt(3)];
        boolean all = dice.nextInt(3) == 0;
        if (all) step("allow", "off");
        else step("channel", channel, "off");
        if (all) step("look");
        now += (3 + dice.nextInt(120)) * MINUTE;
        if (all) step("look");
        if (all) step("allow", "on");
        else step("channel", channel, "on");
    }

    /** The place is given another queue, or another region. */
    void move(Spot spot) {
        if (spot.region.equals(left)) return;  // whoever lives there stays, to see what comes of it
        String region = dice.nextBoolean() ? spot.region : REGIONS[dice.nextInt(REGIONS.length)];
        Spot moved = new Spot(spot.name, region, queue(region, 3 + dice.nextInt(3)));
        for (Spot other : spots) if (other.region.equals(region) && other.queue.equals(moved.queue)) return;
        spots.set(spots.indexOf(spot), moved);
        if (!truth.containsKey(key(moved, Logic.today(now)))) publish(moved, 0, day(moved, true));
        now += 6 * MINUTE;
        step("queue", moved.name, moved.region, moved.queue);
    }
}
