package ua.abovsh.svitlo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static ua.abovsh.svitlo.LogicTest.OCT30;
import static ua.abovsh.svitlo.LogicTest.at;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** The words about a source that fails, and the hours tomorrow's schedule usually comes at. */
public class SourcesTest {
    private static final Sources.Answer NONE = Sources.Answer.NONE;

    private static Logic.Data data(long seen, long updated) {
        Logic.Data d = new Logic.Data();
        d.sourceTime = seen;
        d.updated = updated;
        return d;
    }

    private static Sources.Stale stale(String region, Logic.Data d, long checked, long fault, Sources.Answer twin, long now) {
        return Sources.stale(d, Logic.region(region), checked, fault, twin, now);
    }

    @Test
    public void onlyASourceThatNeverPausesIsCalledSilent() {
        long now = at(13, 0);
        Logic.Data d = data(at(10, 0), at(9, 48));
        Sources.Stale silent = new Sources.Stale(false, at(10, 0));
        assertEquals(silent, stale("vinnytsia", d, now - 600, 0, NONE, now));
        assertNull(stale("vinnytsia", d, now - 600, 0, NONE, now - 1));
        // the first DTEK archive is written with a change only: its twin has to agree that nobody looks at the site
        assertNull(stale("kyiv", d, now - 600, 0, NONE, now));
        assertNull(stale("kyiv", d, now - 600, 0, new Sources.Answer(at(9, 55), at(10, 5), false), now));
        assertEquals(silent, stale("kyiv", d, now - 600, 0, new Sources.Answer(at(9, 55), now - 600, true), now));
        for (String rests : List.of("lviv", "zaporizhzhia", RegionalFeed.IF, "poltava", "mykolaiv", "ternopil", Logic.CEK)) {
            assertNull(rests, stale(rests, d, now - 600, 0, NONE, now));
        }
        d.sourceOk = false;  // the archive says itself that the site gives nothing
        assertEquals(silent, stale("poltava", d, now - 600, 0, NONE, now));
        assertNull(stale("kyiv", null, now, 0, NONE, now));
        assertNull("the first check has its own words", stale("kyiv", d, 0, 0, NONE, now));
    }

    @Test
    public void theFileOfKirovohradRestsUntilTheScheduleChanges() {
        long now = at(13, 0);
        // the collector looks at the source every few minutes and writes the file with a change: 17 hours were seen
        Logic.Data d = data(at(-4, 0), at(-4, 0));
        assertNull(stale("kropyvnytskyi", d, now - 600, 0, NONE, now));
        assertEquals(0, Logic.region("kropyvnytskyi").quietLimit);
        assertFalse(Logic.region("kropyvnytskyi").steady());
        d.sourceOk = false;  // what the file says itself is still believed
        assertEquals(new Sources.Stale(false, at(-4, 0)), stale("kropyvnytskyi", d, now - 600, 0, NONE, now));
        for (String renewed : List.of("vinnytsia", "lutsk", "sumy")) {
            assertTrue(renewed, Logic.region(renewed).steady());
            assertEquals(renewed, 2 * 3600L, Logic.region(renewed).quietLimit);
        }
    }

    @Test
    public void aCheckThatFailsBlamesThePhoneUnlessTheSourceWasTheOneToFail() {
        long now = at(13, 0);
        Logic.Data d = data(at(9, 50), at(9, 48));
        long checked = at(9, 59);
        assertNull(stale("lviv", d, at(10, 0), 0, NONE, now));
        assertEquals(new Sources.Stale(true, checked), stale("lviv", d, checked, 0, NONE, now));
        assertEquals(new Sources.Stale(false, checked), stale("lviv", d, checked, now - 900, NONE, now));
        assertEquals(new Sources.Stale(true, checked), stale("lviv", d, checked, at(11, 0), NONE, now));
        assertEquals(new Sources.Stale(true, checked), stale("lviv", d, checked, at(9, 0), NONE, now));
    }

    @Test
    public void theLineAndThePanelNameTheSourceAndTheTime() {
        long now = at(13, 0);
        Logic.Data d = data(at(10, 0), at(9, 48));
        Logic.Region r = Logic.region("kyiv_region");
        Sources.Stale silent = new Sources.Stale(false, at(10, 0));
        assertEquals("не оновлюється з 10:00 ›", Sources.line(silent, now));
        assertEquals("не оновлюється з 29.10 ›", Sources.line(new Sources.Stale(true, at(-4, 0)), now));
        assertArrayEquals(new String[] {"stale", "Графік не оновлюється з 10:00", "останній отримано о 09:48"}, Sources.helpFact(silent, d, now));
        List<String[]> facts = Sources.facts(silent, r, d, List.of(new Sources.Answer(at(7, 0), now, true), new Sources.Answer(at(9, 50), at(9, 55), false)), now, now);
        assertEquals(3, facts.size());
        assertArrayEquals(new String[] {"stale", "Архів графіків ДТЕК не оновлюється", "outage-data-ua на GitHub · з 10:00"}, facts.get(0));
        assertArrayEquals(new String[] {"stale", "Резервний архів не відповідає", "outage-data-ua-clean на GitHub · з 09:55"}, facts.get(1));
        assertArrayEquals(new String[] {"none", "Останній графік отримано о 09:48", "застосунок перевіряв джерела о 13:00"}, facts.get(2));
        d.sourceOk = false;
        assertEquals("Сайт ДТЕК не віддає графік", Sources.facts(silent, r, d, List.of(new Sources.Answer(at(7, 0), now, true), NONE), now, now).get(0)[1]);
        List<String[]> phone = Sources.facts(new Sources.Stale(true, at(4, 40)), r, data(at(4, 0), at(-4, 10)), List.of(NONE, NONE), at(4, 40), now);
        assertArrayEquals(new String[] {"stale", "Телефон не отримує даних з 04:40", "перевірте інтернет"}, phone.get(0));
        assertEquals("Останній графік отримано вчора о 20:10", phone.get(1)[1]);
        assertEquals("be-svitlo.oe.if.ua", Sources.address(RegionalFeed.API));
    }

    @Test
    public void theDayOfALineIsAWordOrADate() {
        long now = at(13, 0);
        assertEquals("сьогодні", Logic.dayWord(at(0, 5), now));
        assertEquals("вчора", Logic.dayWord(at(0, 5) - 600, now));
        assertEquals("28.10", Logic.dayWord(now - 2 * 86_400L, now));
    }

    private static Logic.Data of(long seen, long updated, char state) {
        Logic.Data d = data(seen, updated);
        d.days.put(OCT30, Map.of("GPV1.1", String.valueOf(state).repeat(48)));
        return d;
    }

    @Test
    public void ofTwoArchivesTheFirstWinsAPublicationAndTheLaterChangeWinsOtherwise() {
        long now = at(13, 0);
        Logic.Region poltava = Logic.region("poltava");
        String reserve = poltava.urls[1];
        Logic.Data first = of(at(10, 0), at(9, 48), '1');
        assertFalse("one publication", Logic.preferSource(of(at(12, 0), at(9, 48), '3'), first, poltava, reserve, now));
        assertFalse("an earlier one", Logic.preferSource(of(at(12, 0), at(9, 0), '3'), first, poltava, reserve, now));
        assertTrue("a later change", Logic.preferSource(of(at(12, 0), at(11, 0), '3'), first, poltava, reserve, now));
        assertFalse("the first is back with an older one", Logic.preferSource(first, of(at(12, 0), at(11, 0), '3'), poltava, poltava.urls[0], now));
        assertTrue("the first is back with the same one", Logic.preferSource(first, of(at(12, 0), at(9, 48), '3'), poltava, poltava.urls[0], now));
        assertTrue("no times to compare", Logic.preferSource(of(at(10, 0), 0, '1'), of(at(12, 0), at(11, 0), '3'), poltava, poltava.urls[0], now));
        // the archives of DTEK are twins: neither is the first, the later look at the site is
        Logic.Region kyiv = Logic.region("kyiv");
        assertFalse(Logic.preferSource(first, of(at(12, 0), at(11, 0), '0'), kyiv, kyiv.urls[0], now));
        assertTrue(Logic.preferSource(of(at(12, 0), at(9, 48), '0'), first, kyiv, kyiv.urls[1], now));
        assertFalse("it looked later, but still shows what stood before", Logic.preferSource(of(at(12, 0), at(9, 0), '0'), first, kyiv, kyiv.urls[1], now));
    }

    @Test
    public void anotherArchivesDetailsAreNoNewsButItsNewDayIs() {
        Logic.Data before = of(at(10, 0), at(9, 48), '1');
        Logic.Data after = of(at(12, 0), at(9, 48), '3');
        after.days.put(OCT30.plusDays(1), after.days.get(OCT30));
        Logic.Data same = Logic.sameOutages(before, after);
        assertEquals(after.days.get(OCT30), same.days.get(OCT30));
        assertNull("tomorrow is still news", same.days.get(OCT30.plusDays(1)));
        assertEquals(at(9, 48), same.updated);
    }

    @Test
    public void anAnswerIsReadBackAndADamagedOneIsNone() {
        Sources.Answer a = new Sources.Answer(at(7, 0), at(8, 0), false);
        assertEquals(a, Sources.Answer.of(a.text()));
        for (String bad : List.of("", "1|2", "a|b|1", "1|2|3")) assertEquals(NONE, Sources.Answer.of(bad));
    }

    private static Logic.Data days(long updated, boolean tomorrow) {
        Logic.Data d = data(updated, updated);
        d.days.put(OCT30, Map.of("GPV1.1", "1".repeat(48)));
        if (tomorrow) d.days.put(OCT30.plusDays(1), Map.of("GPV1.1", "1".repeat(48)));
        return d;
    }

    @Test
    public void tomorrowIsRememberedByTheOblenergosTimeOrByTheAppsOwn() {
        long now = at(20, 45);
        Logic.Data before = days(at(8, 0), false);
        assertEquals("2026-10-30=1231", Sources.withPublication("", before, days(at(20, 31), true), at(20, 30), now));
        // a source without times, asked a moment ago: when the app saw it
        assertEquals("2026-10-30=1245", Sources.withPublication("", before, days(0, true), at(20, 30), now));
        assertEquals("the phone was off for hours", "", Sources.withPublication("", before, days(0, true), at(12, 0), now));
        assertEquals("", Sources.withPublication("", days(at(8, 0), true), days(at(20, 31), true), at(20, 30), now));
        assertEquals("", Sources.withPublication("", null, days(at(20, 31), true), 0, now));
        assertEquals("taken back and published again: the first time stays", "2026-10-30=1100",
                Sources.withPublication("2026-10-30=1100", before, days(at(20, 31), true), at(20, 30), now));
        assertEquals("the oldest days go", "2026-10-17=1200\n2026-10-30=1231",
                Sources.withPublication("2026-10-16=1200\n2026-10-17=1200", before, days(at(20, 31), true), at(20, 30), now));
    }

    private static String days(int... minutes) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < minutes.length; i++) out.add(OCT30.minusDays(minutes.length - i) + "=" + minutes[i]);
        return String.join("\n", out);
    }

    @Test
    public void theUsualHoursNeedEnoughDaysThatAgree() {
        long now = at(18, 0);
        String usual = days(1210, 1231, 1260, 1290, 1315);  // 20:10–21:55
        assertEquals("20–22", Sources.usualHours(usual, now));
        assertEquals("графік зазвичай о 20–22 год", Sources.tomorrow(usual, now));
        assertEquals("графік зазвичай о 20–22 год", Sources.tomorrow(usual, at(21, 59)));
        assertEquals("the hours are over", "графік ще не опубліковано", Sources.tomorrow(usual, at(22, 0)));
        assertEquals("", Sources.usualHours(days(1210, 1231, 1260, 1290), now));
        assertEquals("", Sources.usualHours(days(900, 1231, 1260, 1290, 1315), now));
        assertEquals("one early and one late day of seven do not count", "20–22", Sources.usualHours(days(900, 1210, 1231, 1260, 1290, 1315, 1430), now));
        assertEquals("20–21", Sources.usualHours(days(1200, 1200, 1200, 1200, 1200), now));
        assertEquals("days of a month ago are forgotten", "", Sources.usualHours(usual, now + 20 * 86_400L));
    }
}
