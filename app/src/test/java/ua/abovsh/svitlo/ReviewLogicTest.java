package ua.abovsh.svitlo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static ua.abovsh.svitlo.LogicTest.OCT30;
import static ua.abovsh.svitlo.LogicTest.at;
import static ua.abovsh.svitlo.LogicTest.repeat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class ReviewLogicTest {
    private static Logic.Place firstPlace() {
        Logic.Place p = new Logic.Place();
        p.id = "p1";
        p.name = "Дім";
        p.region = "kyiv_region";
        p.group = "GPV1.1";
        return p;
    }

    private static final String ON = repeat('1', 48);
    private static final String AFTER_GAP = repeat('2', 4) + repeat('1', 44);
    private static final String NEXT_DAY_MISSING = "Графік на завтра ще не опубліковано";
    private static final String NO_MORE_OUTAGES = "До кінця завтра вимкнень немає";
    private static final String NEXT_DATA_MISSING = "Далі даних немає";
    private static final String GAP_HINT = "Графік на цей час неповний";
    private static final String POSSIBLE_ON = "Можливе увімкнення";

    @Test public void remainingOutageFreeTimeDoesNotEraseAnEarlierOutage() {
        for (char state : new char[] {'0', '3', '2'}) {
            Logic.Now now = Logic.now(repeat(state, 18) + repeat('1', 78), OCT30, at(9, 10), false);
            assertEquals(NO_MORE_OUTAGES, now.hint);
            assertEquals("До кінця завтра", Logic.widgetFuture(now)[0]);
            assertTrue(Logic.heroDescription(now).contains(NO_MORE_OUTAGES));
        }
        assertEquals("Сьогодні й завтра", Logic.widgetFuture(Logic.now(ON + ON, OCT30, at(9, 10), false))[0]);
    }

    @Test public void tomorrowGapKeepsTheKnownBoundary() {
        Logic.Now now = Logic.now(ON + repeat('1', 18) + repeat('2', 2) + repeat('1', 28), OCT30, at(22, 0), false);
        assertEquals("до 09:00", now.big);
        assertEquals(NEXT_DATA_MISSING, now.hint);
        assertArrayEquals(new String[] {NEXT_DATA_MISSING, "до 09:00", "завтра"}, Logic.widgetFuture(now));
        assertFalse(Logic.heroDescription(now).contains(NEXT_DAY_MISSING));
    }

    @Test public void publishedDayWithUnknownCurrentSlotNamesTheGap() {
        Logic.Now now = Logic.now(AFTER_GAP + ON, OCT30, at(1, 0), false);
        assertEquals("Даних немає", now.title);
        assertEquals("до 02:00", now.big);
        assertEquals(GAP_HINT, now.hint);
        assertArrayEquals(new String[] {"Даних немає", "до 02:00", GAP_HINT}, Logic.widgetFuture(now));
        assertTrue(Logic.heroDescription(now).contains("до 02:00"));
        assertTrue(Logic.heroDescription(now).contains(GAP_HINT));
    }

    @Test public void summaryRespectsGapsAndOnlyPossibleOutages() {
        assertEquals("Графік неповний", Logic.intervalsSummary(AFTER_GAP));
        assertTrue(Logic.intervalsSummary(repeat('3', 2) + repeat('1', 46)).endsWith(" · лише можливі вимкнення"));
    }

    @Test public void lowerBoundPercentageRoundsDown() {
        assertEquals("≥91%", Logic.dayPercent(repeat('1', 44) + repeat('3', 4)));
        assertEquals("92%", Logic.dayPercent(repeat('1', 44) + repeat('0', 4)));
    }

    @Test public void tileKeepsTomorrowInBothClockFormats() {
        Logic.Now now = Logic.now(ON + repeat('1', 36) + repeat('0', 12), OCT30, at(20, 0), false);
        assertEquals(List.of("Є до 18:00 завтра", "до 18:00 завтра", "Є"), Logic.tileFormats(now));
    }

    @Test public void possibleRestorationUsesTheTurnOnLead() {
        String slots = repeat('0', 24) + repeat('3', 4) + repeat('1', 20);
        long now = at(11, 30);
        Logic.Alerts alerts = new Logic.Alerts();
        alerts.leadOn = 60;
        alerts.leadOff = 10;
        assertTrue(Logic.highlight(Logic.now(slots, OCT30, now, false), alerts, now));
    }

    @Test public void countdownKeepsMinutesUnderTwoDays() {
        assertEquals("через 24 год 59 хв", Logic.comingIn(24 * 3600L + 59 * 60L));
        assertEquals("через 2 дні", Logic.comingIn(48 * 3600L));
    }

    @Test public void secondAutumnHourUsesItsOwnUpcomingTransition() {
        LocalDate day = LocalDate.of(2026, 10, 25);
        String slots = repeat('1', 7) + repeat('0', 41);
        long first = day.atTime(3, 15).atZone(Logic.KYIV).toEpochSecond();
        for (long now : List.of(first, first + 3600)) {
            Logic.Now state = Logic.now(slots, day, now, false);
            assertEquals(now + 900, state.change);
            assertEquals("через 15 хв", Logic.heroCountdown(state));
            assertEquals(now + 900, Logic.events(firstPlace(), slots, day, now, new Logic.Alerts()).get(0).change);
        }
    }

    @Test public void rollbackItselfIsTheNextStateTransition() {
        LocalDate day = LocalDate.of(2026, 10, 25);
        long first = day.atTime(3, 45).atZone(Logic.KYIV).toEpochSecond();
        String slots = repeat('1', 7) + repeat('0', 41);
        Logic.Now now = Logic.now(slots, day, first, false);
        assertEquals(first + 900, now.change);
        assertEquals(Logic.ON, now.next);
        assertEquals(first + 900, Logic.nextIntervalChange(slots, day, first));
    }

    @Test public void springRunningIntervalEndsAtTheJumpEvenWhenItsWallClockWasSkipped() {
        LocalDate day = LocalDate.of(2026, 3, 29);
        long at0245 = day.atTime(2, 45).atZone(Logic.KYIV).toEpochSecond();
        assertEquals(at0245 + 900, Logic.intervalEnd(day, 7, at0245));
    }

    @Test public void statisticsUseActualDailyHoursOnBothClockChangeDays() {
        LocalDate spring = LocalDate.of(2026, 3, 29);
        LocalDate autumn = LocalDate.of(2026, 10, 25);
        String slots = repeat('1', 4) + repeat('0', 6) + repeat('1', 38);
        List<Logic.DayStat> springStat = Logic.window(Map.of(spring, slots), spring, 1);
        List<Logic.DayStat> autumnStat = Logic.window(Map.of(autumn, slots), autumn, 1);
        assertEquals(120, Logic.statAverageMinutes(springStat, Logic.OFF));
        assertEquals(91, Logic.statShare(springStat, Logic.ON));
        assertEquals(240, Logic.statAverageMinutes(autumnStat, Logic.OFF));
        assertEquals(84, Logic.statShare(autumnStat, Logic.ON));
    }

    @Test public void overlappingRemindersWaitForTheEarlierEvent() {
        Logic.Alerts alerts = new Logic.Alerts();
        alerts.leadOff = 60;
        alerts.leadOn = 60;
        String slots = repeat('1', 20) + "0" + repeat('1', 27);
        List<Logic.Event> events = Logic.events(firstPlace(), slots, OCT30, at(9, 35), alerts);
        assertEquals(at(9, 0), events.get(0).at);
        assertEquals(at(10, 0), events.get(1).at);
        assertEquals(at(10, 0), Logic.events(firstPlace(), slots, OCT30, at(10, 0), alerts).get(0).at);
    }

    @Test public void publicationNamesCertainAndPossibleOutages() {
        Logic.Notice notice = publication(OCT30.plusDays(1), repeat('1', 16) + repeat('0', 4)
                + repeat('1', 16) + repeat('3', 2) + repeat('1', 10));
        assertTrue(notice.brief, notice.brief.endsWith("1 вимкнення і можливі · ⚡ від 87%"));
        assertTrue("the light that is sure", notice.text.endsWith("⚡ Світло від 21 год"));
        // every hour may go: no light is promised
        assertEquals("Є можливі вимкнення", publication(OCT30.plusDays(1), repeat('3', 48)).brief);
    }

    @Test public void publicationNamesPossibleRestorationAfterOutage() {
        Logic.Notice notice = publication(OCT30.plusDays(1), repeat('1', 20) + repeat('0', 4)
                + repeat('3', 6) + repeat('1', 18));
        assertTrue(notice.text, notice.text.contains("12:00\u00a0–\u00a015:00 · " + POSSIBLE_ON));
    }

    @Test public void publicationNamesMidnightPossibilityFromThePreviousDay() {
        Logic.Place place = firstPlace();
        Logic.Data before = new Logic.Data();
        Logic.Data data = new Logic.Data();
        String today = repeat('1', 44) + "0000";
        before.days.put(OCT30, Map.of(place.group, today));
        data.days.put(OCT30, Map.of(place.group, today));
        data.days.put(OCT30.plusDays(1), Map.of(place.group, "3333" + repeat('1', 44)));
        Logic.Notice notice = Logic.scheduleNotice(place, Logic.notes(place, before, data, at(20, 0)));
        assertTrue(notice.text, notice.text.contains("00:00\u00a0–\u00a002:00 · " + POSSIBLE_ON));
    }

    @Test public void gridTipNamesPossibleRestorationAfterOutage() {
        assertEquals("12:00–15:00 · можливе увімкнення · 3 год",
                Logic.barTip(repeat('0', 24) + repeat('3', 6) + repeat('1', 18), 24, 30));
    }

    @Test public void previewKeepsTheDirectionAndUncertaintyOfTheEvent() {
        String pending = repeat('3', 6) + repeat('1', 18);
        for (char previous : new char[] {'0', '1'}) {
            Logic.Event event = Logic.events(firstPlace(), repeat(previous, 24) + pending, OCT30,
                    at(11, 30), new Logic.Alerts()).get(0);
            String direction = previous == '0' ? "увімкнення" : "вимкнення";
            assertEquals("За 15 хв до можливого " + direction + " о 12:00", Logic.alertSheetDetail(event));
        }
    }

    @Test public void reminderDistinguishesMidnightGapFromMissingDay() {
        String today = repeat('1', 45) + repeat('0', 3);
        String partial = reminder(today + AFTER_GAP, at(22, 15)).text;
        assertTrue(partial, partial.contains(NEXT_DATA_MISSING + " до 02:00"));
        assertFalse(partial.contains(NEXT_DAY_MISSING));
        assertTrue(reminder(today + repeat('2', 48), at(22, 15)).text.contains(NEXT_DAY_MISSING));
    }

    @Test public void reminderNamesAnInternalGapAndItsEnd() {
        String first = repeat('0', 12) + repeat('1', 8);
        String text = reminder(first + repeat('2', 4) + repeat('1', 24), at(5, 45)).text;
        assertTrue(text, text.contains(NEXT_DATA_MISSING + " до 12:00"));
        assertTrue(reminder(first + repeat('2', 28), at(5, 45)).text.endsWith(NEXT_DATA_MISSING));
    }

    @Test public void publicationUsesZeroHoursForTheDailyTotal() {
        assertTrue(publication(OCT30.plusDays(1), repeat('0', 48)).text.contains("Світло 0 год · 0%"));
    }

    @Test public void springPublicationUsesElapsedTimeForDurationsAndShare() {
        LocalDate day = LocalDate.of(2026, 3, 29);
        Logic.Notice notice = publication(day, repeat('1', 4) + repeat('0', 6) + repeat('1', 38));
        assertTrue(notice.text, notice.text.contains("02:00\u00a0–\u00a005:00 · 2 год"));
        assertTrue(notice.text, notice.text.contains("21 год · 91%"));
    }

    @Test public void explicitEmergencyNegationKeepsTheNoticeCalm() {
        for (String expression : List.of("немає", "нема", "відсутні", "не буде", "не очікується")) {
            assertEquals(expression, Logic.NOTICE_CALM, Logic.noticeLevel("Екстрених відключень " + expression + "."));
        }
        assertEquals(Logic.NOTICE_EMERGENCY, Logic.noticeLevel("Діють екстрені відключення."));
    }

    @Test public void oneReminderKindIsNamedInTheBellSummary() {
        Logic.Alerts alerts = new Logic.Alerts();
        alerts.on = false;
        assertEquals("вимкнення · за 15 хв", Logic.alertsShort(alerts));
        alerts.on = true;
        alerts.off = false;
        assertEquals("увімкнення · за 15 хв", Logic.alertsShort(alerts));
    }

    @Test public void shortPublicationDatePadsOnlyTheMonth() {
        Logic.Notice notice = publication(LocalDate.of(2027, 1, 5), ON);
        assertTrue(notice.groupText, notice.groupText.startsWith("5.01 · "));
    }

    @Test public void missingFirstDownloadDoesNotClaimNothingWasPublished() {
        assertEquals("Не вдалося завантажити графік. Перевірте інтернет.",
                Logic.missingSchedule(null, firstPlace().group, OCT30));
    }

    private static Logic.Notice publication(LocalDate date, String slots) {
        Logic.Place place = firstPlace();
        place.name = "";
        Logic.Data data = new Logic.Data();
        data.days.put(date, Map.of(place.group, slots));
        long now = date.minusDays(1).atTime(20, 0).atZone(Logic.KYIV).toEpochSecond();
        return Logic.scheduleNotice(place, Logic.notes(place, new Logic.Data(), data, now));
    }

    private static Logic.Notice reminder(String slots, long now) {
        Logic.Event event = Logic.events(firstPlace(), slots, OCT30, now, new Logic.Alerts()).get(0);
        return Logic.eventText(event, slots, OCT30, now);
    }
}
