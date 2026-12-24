package ua.abovsh.svitlo;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;

/**
 * Lives written scene by scene: at a telling moment something goes wrong, and while it lasts the schedule or the
 * person changes something. Chance alone rarely brings the three together; here every trouble meets every event at
 * every moment once in {@link #ROUND} lives, whatever the seed they begin with.
 */
final class SimScenes {
    /** What is going on as the scene begins. */
    private enum Moment { NIGHT, BEFORE, SHOWN, RUNNING, EVENING, MIDNIGHT }

    private enum Trouble {
        NONE, KILL, OFF, NO_NET, FIRST_DOWN, FIRST_STILL, FIRST_BLIND, BOTH_DOWN, DOZE, LAG, SLOW, REMIND_OFF, SCHEDULE_OFF, SILENCED, OPENED, STAYED, ABROAD, WHILE_ASKED
    }

    private enum Event {
        LATER, SOONER, CANCELLED, LONGER, EXTRA, BACK, TOMORROW, TOMORROW_CHANGED, BOTH_DAYS, CLEAR, GONE, WORDS, QUEUE, NEIGHBOUR, ADDED, REMOVED,
        LEADS, NO_SCHEDULE, SWIPE, SWIPE_SCHEDULE, QUIET, WIDGET, FORM, NOTHING
    }

    private static final int DAYS = 3;
    private static final int PAIRS = Trouble.values().length * Event.values().length;  // 18 * 24
    private static final int STRIDE = 101;  // shares no divisor with PAIRS, so neighbours differ in both
    static final int ROUND = (PAIRS + DAYS - 1) / DAYS;
    private static final long MINUTE = SimAuthor.MINUTE;

    private final SimAuthor author;
    private final long number;
    private int guests;

    SimScenes(SimAuthor author, long number) {
        this.author = author;
        this.number = number;
    }

    SimPlan write() {
        SimPlan plan = author.plan;
        plan.start = LocalDate.of(2026, 11, 20);
        if (number % 9 == 4) plan.start = LocalDate.of(2026, 10, 24);
        if (number % 9 == 8) plan.start = LocalDate.of(2027, 3, 27);
        if (number % 9 == 0) plan.start = LocalDate.of(2026, 12, 30);
        author.now = plan.at(0, LocalTime.of(0, 1));
        author.settle(40);
        if (number % 9 == 2) author.forgotten();
        if (number % 9 == 6) author.left();
        if (number % 9 == 7) author.dead();
        for (int day = 0; day < DAYS; day++) {
            long midnight = plan.at(day, LocalTime.MIDNIGHT);
            if (author.now < midnight) author.now = midnight + 60;
            author.late();
            for (Moment moment : Moment.values()) {
                if (moment == Moment.EVENING && dice(3) > 0) announce(plan.at(day, LocalTime.of(17, 0)));
                if (day == DAYS - 1 && moment == Moment.MIDNIGHT) break;
                scene(moment, number * DAYS + day, plan.at(day + 1, LocalTime.MIDNIGHT));
            }
        }
        plan.days = DAYS;
        plan.steps.sort(java.util.Comparator.comparingLong(plan::at));
        return plan;
    }

    private int dice(int sides) { return author.dice.nextInt(sides); }

    private void step(String verb, Object... args) { author.step(verb, args); }

    private void minutes(int from, int more) { author.now += (from + dice(more)) * MINUTE + dice(60); }

    private void announce(long evening) {
        author.now = Math.max(author.now, evening) + dice(90) * MINUTE;
        author.tomorrow();
    }

    /** The scene of this moment, unless the hours before have already run past it. */
    private void scene(Moment moment, long block, long midnight) {
        SimAuthor.Spot spot = author.any();
        long at = when(moment, spot, midnight);
        if (at <= author.now || at >= midnight) return;
        author.now = at;
        int pair = (int) Math.floorMod((block + 67L * moment.ordinal()) * STRIDE, (long) PAIRS);
        Trouble trouble = Trouble.values()[pair % Trouble.values().length];
        Event event = Event.values()[pair / Trouble.values().length];
        begin(trouble, spot);
        if (trouble != Trouble.WHILE_ASKED) minutes(0, dice(3) == 0 ? 50 : 7);
        boolean later = trouble == Trouble.OFF && event.ordinal() >= Event.QUEUE.ordinal();  // nobody holds a phone that is off
        if (!later) happen(event, spot);
        minutes(1, trouble == Trouble.STAYED || dice(3) == 0 ? 60 : 12);
        boolean source = trouble == Trouble.FIRST_DOWN || trouble == Trouble.FIRST_STILL || trouble == Trouble.FIRST_BLIND;
        if (source && moment == Moment.MIDNIGHT && dice(3) > 0) minutes(120, 240);  // the day turns, and the file is of yesterday
        end(trouble, spot);
        if (later) happen(event, author.spots.contains(spot) ? spot : author.any());
        minutes(1, 9);
        if (dice(3) > 0) step("look");
    }

    private long when(Moment moment, SimAuthor.Spot spot, long midnight) {
        long quarter = 15 * MINUTE;
        long aside = 20 + dice(200);
        long lead = author.leads.getOrDefault(spot.name(), 15) * MINUTE;
        return switch (moment) {
            case NIGHT -> author.now + dice(5 * 60) * MINUTE + aside;
            case BEFORE -> change(spot, lead + quarter) - lead - 6 * MINUTE - aside;
            case SHOWN -> change(spot, lead) - lead + (lead == 0 ? -aside : aside);
            case RUNNING -> change(spot, 0) + aside;
            case EVENING -> midnight - (3 * 60 + dice(3 * 60)) * MINUTE + aside;
            case MIDNIGHT -> midnight - 9 * MINUTE - aside;
        };
    }

    /** The first change of the light no sooner than so many seconds from now; 0: none today. */
    private long change(SimAuthor.Spot spot, long ahead) {
        LocalDate today = Logic.today(author.now);
        String slots = author.truth.get(author.key(spot, today));
        for (int i = author.slot() + 1; slots != null && i < SimAuthor.SLOTS; i++) {
            if (slots.charAt(i) != slots.charAt(i - 1) && Logic.slotStart(today, i) > author.now + ahead) return Logic.slotStart(today, i);
        }
        return 0;
    }

    // ---- what goes wrong -----------------------------------------------------------------------

    private void begin(Trouble trouble, SimAuthor.Spot spot) {
        switch (trouble) {
            case KILL -> step("kill");
            case OFF -> step("off");
            case NO_NET -> step("net", "off");
            case FIRST_DOWN -> step("archive", spot.region(), 0, SimWorld.DOWN);
            case FIRST_STILL -> step("archive", spot.region(), 0, SimWorld.STILL);
            case FIRST_BLIND -> step("archive", spot.region(), 0, SimWorld.BLIND);
            case BOTH_DOWN -> {
                step("archive", spot.region(), 0, SimWorld.DOWN);
                step("archive", spot.region(), 1, SimWorld.DOWN);
            }
            case DOZE -> step("doze", "on");
            case LAG -> step("lag", 480);
            case SLOW -> step("slow", 16);
            case REMIND_OFF -> step("channel", "remind", "off");
            case SCHEDULE_OFF -> step("channel", "schedule", "off");
            case SILENCED -> step("allow", "off");
            case OPENED -> step("look");
            case STAYED -> step("stay", new Object[] {"help", "hours", "alerts", "main"}[dice(4)]);
            case ABROAD -> step("zone", "America/New_York");
            case WHILE_ASKED -> step("during", dice(2) == 0 ? new Object[] {"swipe", spot.name(), "reminder"} : new Object[] {"alerts", spot.name(), "off:10", "on:10", "schedule"});
            default -> { /* a scene with nothing wrong in it */ }
        }
    }

    private void end(Trouble trouble, SimAuthor.Spot spot) {
        switch (trouble) {
            case OFF -> step("boot");
            case NO_NET -> step("net", dice(3) == 0 ? "mobile" : "wifi");
            case FIRST_DOWN, FIRST_STILL, FIRST_BLIND -> step("archive", spot.region(), 0, SimWorld.WORKS);
            case BOTH_DOWN -> {
                step("archive", spot.region(), 0, SimWorld.WORKS);
                step("archive", spot.region(), 1, SimWorld.WORKS);
            }
            case DOZE -> step("doze", "off");
            case LAG -> step("lag", 0);
            case SLOW -> step("slow", 0);
            case REMIND_OFF -> step("channel", "remind", "on");
            case SCHEDULE_OFF -> step("channel", "schedule", "on");
            case SILENCED -> step("allow", "on");
            case STAYED -> step("leave");
            case ABROAD -> step("zone", "Europe/Kyiv");
            default -> { /* over by itself */ }
        }
    }

    // ---- what happens meanwhile ------------------------------------------------------------------

    private void happen(Event event, SimAuthor.Spot spot) {
        switch (event) {
            case LATER, SOONER, CANCELLED, LONGER, EXTRA, BACK, TOMORROW, TOMORROW_CHANGED, BOTH_DAYS -> schedule(event, spot);
            case CLEAR -> author.gone(spot);
            case GONE -> author.away(spot);
            case WORDS -> step("notice", spot.region(), "Застосовано екстрені відключення.");
            case QUEUE -> author.move(spot);
            case NEIGHBOUR -> schedule(Event.SOONER, author.any());
            case ADDED -> add(spot);
            case REMOVED -> author.remove(spot);
            case LEADS -> author.alerts(spot);
            case NO_SCHEDULE -> {
                step("alerts", spot.name(), "off:15", "on:15");
                author.leads.put(spot.name(), 15);
            }
            case SWIPE -> step("swipe", spot.name(), "reminder");
            case SWIPE_SCHEDULE -> step("swipe", spot.name(), "schedule");
            case QUIET -> step("quiet", dice(2) == 0 ? "on" : "off");
            case WIDGET -> step("widget", 1 + dice(4), spot.name(), dice(2) == 0 ? "large" : "small");
            case FORM -> step("form", spot.name(), SimAuthor.queue(spot.region(), 5));
            default -> { /* only the trouble */ }
        }
    }

    private void schedule(Event event, SimAuthor.Spot spot) {
        LocalDate today = Logic.today(author.now);
        String old = author.truth.get(author.key(spot, today));
        boolean tomorrow = event == Event.TOMORROW || event == Event.TOMORROW_CHANGED || event == Event.BOTH_DAYS;
        if (old != null && event != Event.TOMORROW && event != Event.TOMORROW_CHANGED) {
            String fresh = changed(event == Event.BOTH_DAYS ? Event.LATER : event, old);
            if (!fresh.equals(old)) author.publish(spot, 0, SimAuthor.real(spot, fresh.toCharArray()));
            if (event == Event.BACK) {
                minutes(1, 15);
                if (Logic.today(author.now).equals(today)) author.publish(spot, 0, old);
            }
        }
        if (tomorrow) author.publish(spot, 1, author.day(spot, event != Event.TOMORROW || dice(4) > 0));
    }

    /** The rest of the day with its next change moved, taken away or a new one put before it. */
    private String changed(Event event, String old) {
        int next = author.slot() + 1;
        while (next < SimAuthor.SLOTS && old.charAt(next) == old.charAt(next - 1)) next++;
        int after = next + 1;
        while (after < SimAuthor.SLOTS && old.charAt(after) == old.charAt(after - 1)) after++;
        char[] slots = old.toCharArray();
        int soon = author.slot() + 1 + dice(3);
        char other = old.charAt(author.slot()) == '1' ? '0' : '1';
        switch (event) {
            case LATER -> fill(slots, next, next + 1 + dice(3), old.charAt(next - 1));
            case SOONER -> fill(slots, Math.max(author.slot() + 1, next - 1 - dice(3)), next, next < SimAuthor.SLOTS ? old.charAt(next) : other);
            case CANCELLED -> fill(slots, next, after, old.charAt(next - 1));
            case LONGER -> fill(slots, after, after + 1 + dice(4), next < SimAuthor.SLOTS ? old.charAt(next) : other);
            default -> fill(slots, soon, soon + 1 + dice(3), other);
        }
        return new String(slots);
    }

    private static void fill(char[] slots, int from, int to, char what) {
        if (from < SimAuthor.SLOTS) Arrays.fill(slots, from, Math.min(SimAuthor.SLOTS, to), what);
    }

    private void add(SimAuthor.Spot beside) {
        if (author.spots.size() > 3) return;
        SimAuthor.Spot guest = new SimAuthor.Spot("guest" + ++guests, beside.region(), SimAuthor.queue(beside.region(), 2 + guests % 3));
        for (SimAuthor.Spot other : author.spots) if (other.region().equals(guest.region()) && other.queue().equals(guest.queue())) return;
        author.publish(guest, 0, author.day(guest, true));
        author.now += 6 * MINUTE;
        author.spots.add(guest);
        step("place", guest.name(), guest.region(), guest.queue());
        author.alerts(guest);
    }
}
