package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** The two nights a year when the wall clock skips an hour or shows it twice. */
public class ClockChangeTest {
    private static final LocalDate SPRING = LocalDate.of(2026, 3, 29);   // 03:00 -> 04:00
    private static final LocalDate AUTUMN = LocalDate.of(2026, 10, 25);  // 04:00 -> 03:00
    private static final String GROUP = "GPV1.1";
    private static final String LIGHT = "1".repeat(48);

    private static Logic.Place place() {
        Logic.Place p = new Logic.Place();
        p.id = "p1";
        p.name = "Дім";
        p.group = GROUP;
        return p;
    }

    private static Logic.Data data(LocalDate day, String slots) {
        Logic.Data d = new Logic.Data();
        d.days.put(day, Map.of(GROUP, slots));
        return d;
    }

    private static String cut(int from, int to) {
        return "1".repeat(from) + "0".repeat(to - from) + "1".repeat(48 - to);
    }

    /** The first time the autumn clock shows this; an hour later it shows it again. */
    private static long first(int hour, int minute) {
        return AUTUMN.atTime(hour, minute).atZone(Logic.KYIV).withEarlierOffsetAtOverlap().toEpochSecond();
    }

    private static Logic.Notice publication(String slots) {
        long evening = SPRING.minusDays(1).atTime(20, 0).atZone(Logic.KYIV).toEpochSecond();
        return Logic.scheduleNotice(place(), Logic.notes(place(), new Logic.Data(), data(SPRING, slots), evening));
    }

    @Test
    public void anOutageOfTheSkippedHourIsNoOutage() {
        String text = publication(cut(6, 8)).text;
        assertFalse(text, text.contains("🔴"));
        assertFalse(text, text.contains("03:00"));
        assertTrue(text, text.contains("23 год · 100%"));
        assertTrue(publication(cut(8, 10)).brief.contains("1 вимкнення"));
        // an outage over the jump keeps its wall times and its real length
        String over = publication(cut(4, 10)).text;
        assertTrue(over, over.contains("02:00\u00a0–\u00a005:00 · 2 год"));
        // one that only touches it starts with the first real half hour
        String after = publication(cut(6, 10)).text;
        assertTrue(after, after.contains("04:00\u00a0–\u00a005:00 · 1 год"));
        assertEquals(LIGHT, Logic.day(data(SPRING, cut(6, 8)), GROUP, SPRING));
        assertEquals(cut(6, 8), Logic.day(data(AUTUMN, cut(6, 8)), GROUP, AUTUMN));
    }

    @Test
    public void aChangeOfTheRepeatedHourIsTold() {
        // the first 03:35: 03:00–03:30 is still to come once more
        List<Logic.Note> notes = Logic.notes(place(), data(AUTUMN, LIGHT), data(AUTUMN, cut(6, 7)), first(3, 35));
        assertEquals(1, notes.size());
        assertEquals(-1, notes.get(0).display.difference);
        // before the hour both passes are ahead, in the second one only itself
        assertEquals(-2, Logic.notes(place(), data(AUTUMN, LIGHT), data(AUTUMN, cut(6, 7)), first(2, 35)).get(0).display.difference);
        assertEquals(-1, Logic.notes(place(), data(AUTUMN, LIGHT), data(AUTUMN, cut(6, 7)), first(3, 10) + 3600).get(0).display.difference);
        assertTrue(Logic.notes(place(), data(AUTUMN, LIGHT), data(AUTUMN, cut(6, 7)), first(3, 35) + 3600).isEmpty());
    }

    @Test
    public void theNotificationAndItsScreenCountTheSameRemainder() {
        long now = first(3, 35);
        Logic.Note note = Logic.notes(place(), data(AUTUMN, LIGHT), data(AUTUMN, cut(6, 7)), now).get(0);
        assertEquals(note.display.difference, Logic.notifiedChange(Logic.changedRecord(note, now), now).display.difference);
    }

    @Test
    public void theStateKnowsWhichPassItBeganIn() {
        String slots = "1".repeat(6) + "3" + "0".repeat(41);
        Logic.Now one = Logic.now(slots, AUTUMN, first(3, 15), false);
        assertEquals("Можливе вимкнення уже 15 хв", one.title + " " + one.already);
        Logic.Now two = Logic.now(slots, AUTUMN, first(3, 15) + 3600, false);
        assertEquals("Можливе увімкнення уже 15 хв", two.title + " " + two.already);
        // after the hour: dark since the second 03:30
        Logic.Now later = Logic.now(slots, AUTUMN, first(3, 45) + 3600 + 1800, false);
        assertEquals("уже 45 хв", later.already);
        Logic.Now nextDay = Logic.now("0".repeat(4) + "1".repeat(44), AUTUMN.plusDays(1),
                AUTUMN.plusDays(1).atTime(0, 30).atZone(Logic.KYIV).toEpochSecond(), false, slots);
        assertEquals("уже 21 год 00 хв", nextDay.already);
    }

    @Test
    public void theStateGoesOnOverTheSpringJump() {
        Logic.Now now = Logic.now(cut(4, 10), SPRING, SPRING.atTime(4, 15).atZone(Logic.KYIV).toEpochSecond(), false);
        assertEquals("з 02:00", now.since);
        assertEquals("уже 1 год 15 хв", now.already);
    }
}
