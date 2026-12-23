package ua.abovsh.svitlo;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Every text and state of the app, on fixed clocks (Kyiv, winter time, UTC+2). */
public class LogicTest {
    // 2026-10-30 00:00 Kyiv and 2026-10-31 00:00 Kyiv: the day keys of the DTEK feed.
    static final long D30 = 1793311200L;
    static final long D31 = 1793397600L;
    static final LocalDate OCT30 = LocalDate.of(2026, 10, 30);

    static long at(int h, int m) {
        return D30 + h * 3600L + m * 60L;
    }

    // GPV1.1 on 30.10: on 00-06, off 06-08, on 08-14:30, off 14:30-18:30, on after.
    static final String HOURS_11 = "{\"1\":\"yes\",\"2\":\"yes\",\"3\":\"yes\",\"4\":\"yes\",\"5\":\"yes\",\"6\":\"yes\","
            + "\"7\":\"no\",\"8\":\"no\",\"9\":\"yes\",\"10\":\"yes\",\"11\":\"yes\",\"12\":\"yes\",\"13\":\"yes\",\"14\":\"yes\","
            + "\"15\":\"second\",\"16\":\"no\",\"17\":\"no\",\"18\":\"no\",\"19\":\"first\",\"20\":\"yes\",\"21\":\"yes\","
            + "\"22\":\"yes\",\"23\":\"yes\",\"24\":\"yes\"}";
    static final String DAY_11 = "111111111111000011111111111110000000011111111111";
    // 31.10: off 00-02 and 20-22.
    static final String HOURS_11_TOMORROW = "{\"1\":\"no\",\"2\":\"no\",\"3\":\"yes\",\"4\":\"yes\",\"5\":\"yes\",\"6\":\"yes\","
            + "\"7\":\"yes\",\"8\":\"yes\",\"9\":\"yes\",\"10\":\"yes\",\"11\":\"yes\",\"12\":\"yes\",\"13\":\"yes\",\"14\":\"yes\","
            + "\"15\":\"yes\",\"16\":\"yes\",\"17\":\"yes\",\"18\":\"yes\",\"19\":\"yes\",\"20\":\"yes\",\"21\":\"no\","
            + "\"22\":\"no\",\"23\":\"yes\",\"24\":\"yes\"}";

    static String feed(String days) {
        return "{\"lastUpdated\":1793311200,\"regionId\":\"kyiv-region\",\"fact\":{\"update\":\"29.10.2026 20:25\",\"today\":" + D30
                + ",\"data\":" + days + "},\"preset\":{\"sch_names\":{\"GPV1.1\":\"Черга 1.1\"}}}";
    }

    static final String TODAY_ONLY = feed("{\"" + D30 + "\":{\"GPV1.1\":" + HOURS_11 + "}}");
    static final String WITH_TOMORROW = feed("{\"" + D30 + "\":{\"GPV1.1\":" + HOURS_11 + "},\""
            + D31 + "\":{\"GPV1.1\":" + HOURS_11_TOMORROW + "}}");

    static Logic.Data data(String raw) throws Exception {
        return Logic.parse(raw);
    }

    static String tl(String raw) throws Exception {
        return Logic.timeline(data(raw), "GPV1.1", OCT30);
    }

    static Logic.Place home() {
        Logic.Place p = new Logic.Place();
        p.id = "p1";
        p.name = "Дім";
        p.region = "kyiv_region";
        p.group = "GPV1.1";
        return p;
    }

    static String repeat(char c, int n) {
        char[] a = new char[n];
        Arrays.fill(a, c);
        return new String(a);
    }

    // ---- parsing ---------------------------------------------------------------

    @Test
    public void hoursBecomeHalfHourSlots() throws Exception {
        assertEquals(DAY_11, Logic.day(data(TODAY_ONLY), "GPV1.1", OCT30));
    }

    @Test
    public void zeroBasedHoursAndMaybeStates() throws Exception {
        StringBuilder h = new StringBuilder("{");
        for (int i = 0; i < 24; i++) {
            String v = i == 0 ? "mfirst" : i == 1 ? "msecond" : i == 2 ? "maybe" : "yes";
            h.append(i > 0 ? "," : "").append('"').append(i).append("\":\"").append(v).append('"');
        }
        h.append('}');
        Logic.Data d = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + h + "}}"));
        assertEquals("311333" + repeat('1', 42), Logic.day(d, "GPV1.1", OCT30));
    }

    @Test
    public void tomorrowNotPublishedIsUnknown() throws Exception {
        Logic.Data d = data(TODAY_ONLY);
        assertNull(Logic.day(d, "GPV1.1", OCT30.plusDays(1)));
        assertEquals(DAY_11 + repeat('2', 48), Logic.timeline(d, "GPV1.1", OCT30));
    }

    @Test
    public void emptyDataMeansNoOutages() throws Exception {
        Logic.Data d = data(feed("[]"));
        assertTrue(d.none);
        assertEquals(repeat('1', 96), Logic.timeline(d, "GPV1.1", OCT30));
    }

    @Test
    public void updateTimeIsKyivTime() throws Exception {
        assertEquals(1793298300L, data(TODAY_ONLY).updated);
        assertEquals("графік опубліковано вчора о 20:25", Logic.updated(1793298300L, at(9, 0)));
        assertEquals("графік опубліковано сьогодні о 07:10", Logic.updated(at(7, 10), at(9, 0)));
        assertEquals("графік опубліковано 27.10 о 07:10", Logic.updated(at(7, 10) - 3 * 86400, at(9, 0)));
    }

    @Test
    public void groupsComeFromTheData() throws Exception {
        assertEquals(Arrays.asList("GPV1.1"), data(TODAY_ONLY).groups);
        assertEquals("1.1", Logic.queue("GPV1.1"));
    }

    @Test(expected = Exception.class)
    public void garbageIsRejected() throws Exception {
        data("{\"fact\":{\"data\":{\"x\":1}}}");
    }

    @Test
    public void everyRegionHasAName() {
        assertTrue(Logic.regions().size() >= 10);
        assertEquals("Київська область", Logic.region("kyiv_region").name);
        assertNull(Logic.region("nowhere"));
    }

    // ---- now ---------------------------------------------------------------------

    @Test
    public void onWithAnOutageLater() throws Exception {
        Logic.Now n = Logic.now(tl(TODAY_ONLY), OCT30, at(10, 0), false);
        assertEquals(Logic.ON, n.state);
        assertEquals("Світло є", n.title);
        assertEquals("до 14:30", n.big);
        assertEquals("Вимкнуть о 14:30", n.hint);
        assertEquals("(через 4 год 30 хв)", n.hintIn);
        assertEquals(Logic.OFF, n.next);  // the hint takes the colour of what comes
        assertFalse(n.soon);
    }

    @Test
    public void soonOff() throws Exception {
        Logic.Now n = Logic.now(tl(TODAY_ONLY), OCT30, at(14, 10), false);
        assertTrue(n.soon);
        assertEquals("Вимкнуть о 14:30", n.hint);
        assertEquals("(через 20 хв)", n.hintIn);
    }

    @Test
    public void offUntilBack() throws Exception {
        Logic.Now n = Logic.now(tl(TODAY_ONLY), OCT30, at(15, 0), false);
        assertEquals(Logic.OFF, n.state);
        assertEquals("Світла немає", n.title);
        assertEquals("до 18:30", n.big);
        assertEquals("Увімкнуть о 18:30", n.hint);
        assertEquals(Logic.ON, n.next);
    }

    @Test
    public void onToTheEndOfTheDayWithoutTomorrow() throws Exception {
        Logic.Now n = Logic.now(tl(TODAY_ONLY), OCT30, at(20, 0), false);
        assertEquals(Logic.ON, n.state);
        assertEquals("до кінця дня", n.big);
        assertEquals("Графік на завтра ще не опубліковано", n.hint);
        assertEquals("", n.hintIn);
        assertEquals(Logic.UNKNOWN, n.next);
    }

    @Test
    public void untilMidnightAndTomorrow() throws Exception {
        Logic.Now n = Logic.now(tl(WITH_TOMORROW), OCT30, at(20, 0), false);
        assertEquals("до 24:00", n.big);
        assertEquals("Вимкнуть о 24:00", n.hint);
        String later = DAY_11 + repeat('1', 12) + repeat('0', 36);
        assertEquals("до 06:00", Logic.now(later, OCT30, at(20, 0), false).big);
    }

    @Test
    public void noOutagesAtAll() throws Exception {
        Logic.Now n = Logic.now(tl(feed("[]")), OCT30, at(12, 0), true);
        assertEquals(Logic.ON, n.state);
        assertEquals("без вимкнень", n.big);
        assertEquals("Вимкнень за графіком не заплановано", n.hint);
    }

    @Test
    public void unknownWithoutTodaysSchedule() {
        Logic.Now n = Logic.now(repeat('2', 96), OCT30, at(12, 0), false);
        assertEquals(Logic.UNKNOWN, n.state);
        assertEquals("Графіка немає", n.title);
        assertEquals("ще не опубліковано", n.big);
    }

    @Test
    public void possibleOutage() {
        String t = repeat('1', 20) + repeat('3', 8) + repeat('1', 20) + repeat('2', 48);
        Logic.Now n = Logic.now(t, OCT30, at(10, 30), false);
        assertEquals(Logic.MAYBE, n.state);
        assertEquals("Можливе вимкнення", n.title);
        assertEquals("до 14:00", n.big);
    }

    // ---- day lists ----------------------------------------------------------------

    @Test
    public void outagesOfADay() {
        List<Logic.Outage> o = Logic.outages(DAY_11, 20);
        assertEquals(2, o.size());
        assertEquals("06:00 – 08:00", o.get(0).label);
        assertEquals("2 год", o.get(0).length);
        assertEquals(Logic.Outage.PAST, o.get(0).when);
        assertEquals("14:30 – 18:30", o.get(1).label);
        assertEquals(Logic.Outage.LATER, o.get(1).when);
        assertEquals(Logic.Outage.NOW, Logic.outages(DAY_11, 30).get(1).when);
        assertEquals("22:00 – 24:00", Logic.outages(repeat('1', 44) + "0000", -1).get(0).label);
        assertEquals("30 хв", Logic.outages("0" + repeat('1', 47), -1).get(0).length);
    }

    @Test
    public void dayTotals() {
        assertEquals("без світла 6 год", Logic.dayTotal(DAY_11));
        assertEquals("без світла 1 год 30 хв", Logic.dayTotal("000" + repeat('1', 45)));
        assertEquals("без вимкнень", Logic.dayTotal(repeat('1', 48)));
        assertEquals("ще не опубліковано", Logic.dayTotal(null));
    }

    @Test
    public void remindersBeforeChanges() throws Exception {
        Logic.Alerts a = new Logic.Alerts();
        List<Logic.Event> ev = Logic.events(home(), tl(TODAY_ONLY), OCT30, at(10, 0), a);
        assertEquals(2, ev.size());
        assertEquals(Logic.Event.SOON_OFF, ev.get(0).kind);
        assertEquals(at(14, 15), ev.get(0).at);  // 15 minutes before
        assertEquals(at(14, 30), ev.get(0).change);
        assertEquals(Logic.Event.SOON_ON, ev.get(1).kind);
        assertEquals(at(18, 15), ev.get(1).at);
    }

    @Test
    public void reminderTexts() throws Exception {
        // what happens, then when; a coloured mark and the place in front
        String t = tl(TODAY_ONLY);
        Logic.Event e = Logic.events(home(), t, OCT30, at(10, 0), new Logic.Alerts()).get(0);
        Logic.Notice s = Logic.eventText(e, t, OCT30);
        // the place opens the second line: the title stays short enough for one line
        assertEquals("\uD83D\uDD34 Вимкнуть світло", s.title);
        assertEquals("📍 Дім\n🕒 14:30\u00a0–\u00a018:30 · 4 год без світла", s.text);
        assertFalse(s.on);
        assertEquals(at(14, 30), s.until);  // gone by itself once the power is back
        Logic.Event on = Logic.events(home(), t, OCT30, at(15, 0), new Logic.Alerts()).get(0);
        Logic.Notice n = Logic.eventText(on, t, OCT30);
        assertEquals("\uD83D\uDFE2 Увімкнуть світло", n.title);
        assertEquals("📍 Дім\n🕒 18:30\u00a0–\u00a024:00 · 5 год 30 хв світла\nГрафік на завтра ще не опубліковано", n.text);
        assertTrue(n.on);
        assertEquals(at(18, 30), n.until);
        String maybe = repeat('1', 20) + repeat('3', 8) + repeat('1', 20) + repeat('2', 48);
        Logic.Event m = Logic.events(home(), maybe, OCT30, at(9, 0), new Logic.Alerts()).get(0);
        assertEquals("\uD83D\uDFE0 Можливе вимкнення", Logic.eventText(m, maybe, OCT30).title);
    }

    @Test
    public void leadZeroMeansAtTheMoment() throws Exception {
        Logic.Alerts a = new Logic.Alerts();
        a.leadOff = 0;
        a.leadOn = 0;
        String t = tl(TODAY_ONLY);
        List<Logic.Event> ev = Logic.events(home(), t, OCT30, at(10, 0), a);
        assertEquals(2, ev.size());
        assertEquals(Logic.Event.AT_OFF, ev.get(0).kind);
        assertEquals(at(14, 30), ev.get(0).at);
        Logic.Notice off = Logic.eventText(ev.get(0), t, OCT30);
        assertEquals("\uD83D\uDD34 Вимкнення світла", off.title);
        assertEquals("📍 Дім\n🕒 14:30\u00a0–\u00a018:30 · 4 год без світла", off.text);
        assertEquals(Logic.Event.AT_ON, ev.get(1).kind);
        Logic.Notice on = Logic.eventText(ev.get(1), t, OCT30);
        assertEquals("\uD83D\uDFE2 Увімкнення світла", on.title);
        assertEquals("📍 Дім\n🕒 18:30\u00a0–\u00a024:00 · 5 год 30 хв світла\nГрафік на завтра ще не опубліковано", on.text);
    }

    @Test
    public void anOutageWithoutAKnownEndIsDroppedAfterFourHours() throws Exception {
        String open = repeat('1', 12) + repeat('0', 36) + repeat('2', 48);
        Logic.Alerts a = new Logic.Alerts();
        a.leadOff = 0;
        Logic.Event e = Logic.events(home(), open, OCT30, at(3, 0), a).get(0);
        Logic.Notice s = Logic.eventText(e, open, OCT30);
        assertEquals("📍 Дім\n🕒 06:00\u00a0–\u00a024:00 · 18 год без світла\nГрафік на завтра ще не опубліковано", s.text);
        assertEquals(at(10, 0), s.until);
    }

    // ---- 1.3: notifications per place, sharing, small fixes ------------------------

    @Test
    public void eachPlaceKeepsItsOwnNotifications() throws Exception {
        Logic.Alerts a = new Logic.Alerts();
        a.on = false;
        a.leadOff = 30;
        a.tomorrow = true;
        Logic.Alerts b = Logic.alertsFrom(Logic.alertsJson(a), null, false);
        assertFalse(b.on);
        assertTrue(b.off);
        assertEquals(30, b.leadOff);
        assertEquals(15, b.leadOn);
        assertTrue(b.tomorrow);
        assertFalse(b.changes);
    }

    @Test
    public void bothRemindersOfferTheSameLeads() {
        assertArrayEquals(new int[] {0, 10, 15, 30, 60}, Logic.LEADS);
        // 5 min before the light came only with the old row of "Перед увімкненням": it becomes 10
        Logic.Alerts a = Logic.alertsFrom("{\"leadOff\":10,\"leadOn\":5}", null, false);
        assertEquals(10, a.leadOn);
        assertEquals(10, a.leadOff);
        assertEquals(0, Logic.alertsFrom("{\"leadOn\":0}", null, false).leadOn);
        assertEquals(30, Logic.alertsFrom("{\"leadOn\":30}", null, false).leadOn);
        assertEquals(60, Logic.alertsFrom("{\"leadOff\":90}", null, false).leadOff);
        Logic.Alerts old = new Logic.Alerts(); old.leadOn = 5;
        assertEquals(10, Logic.alertsFrom(null, old, false).leadOn);
    }

    @Test
    public void aPlaceWithoutItsOwnSettingsTakesTheOldCommonOnes() {
        Logic.Alerts old = new Logic.Alerts();
        old.leadOff = 60;
        old.changes = true;
        Logic.Alerts a = Logic.alertsFrom(null, old, false);
        assertEquals(60, a.leadOff);
        assertTrue(a.off && a.on && a.changes);
        // the bell of 1.2 switched a place off: it stays off
        Logic.Alerts m = Logic.alertsFrom(null, old, true);
        assertFalse(m.any());
        assertEquals(60, m.leadOff);  // the chosen lead is kept for when it is switched on again
        // a new place, or a broken record: the defaults, two reminders 15 minutes ahead
        Logic.Alerts d = Logic.alertsFrom("{broken", null, false);
        assertTrue(d.off && d.on && !d.tomorrow && !d.changes);
        assertEquals(15, d.leadOff);
    }

    @Test
    public void notificationSummaryOfAPlace() {
        Logic.Alerts a = new Logic.Alerts();
        assertTrue(a.any());
        assertEquals("За 15 хв до вимкнення й увімкнення", Logic.alertsSummary(a));
        a.leadOff = 30;
        assertEquals("За 30 хв до вимкнення, за 15 хв до увімкнення", Logic.alertsSummary(a));
        a.leadOff = 0;
        a.on = false;
        a.tomorrow = true;
        assertEquals("У момент вимкнення · графік і його зміни", Logic.alertsSummary(a));
        a.off = false;
        a.tomorrow = false;
        a.changes = true;
        assertEquals("Графік і його зміни", Logic.alertsSummary(a));
        a.changes = false;
        assertFalse(a.any());
        assertEquals("Вимкнено", Logic.alertsSummary(a));
    }

    @Test
    public void aNotificationKeepsItsPlaceSlot() {
        assertEquals(Logic.slot("p1730000000000"), Logic.slot("p1730000000000"));
        assertTrue(Logic.slot("p1") != Logic.slot("p2"));
        assertTrue(Logic.slot("p1") >= 1000);  // clear of the two test notifications (998, 999)
    }

    @Test
    public void openingTheAppSkipsTheNetworkRightAfterACheck() {
        assertTrue(Logic.dueOnOpen(0, at(10, 0)));
        assertFalse(Logic.dueOnOpen(at(9, 59), at(10, 0)));
        assertTrue(Logic.dueOnOpen(at(9, 58), at(10, 0)));
        assertTrue(Logic.dueOnOpen(at(10, 5), at(10, 0)));  // a clock set back
    }

    @Test
    public void summerTimeDaysKeepTheirSlotsOnTheClock() {
        LocalDate spring = LocalDate.of(2027, 3, 28);  // 03:00 -> 04:00
        LocalDate autumn = LocalDate.of(2027, 10, 31);  // 04:00 -> 03:00
        assertEquals(java.time.ZonedDateTime.of(2027, 3, 28, 18, 0, 0, 0, Logic.KYIV).toEpochSecond(),
                Logic.slotStart(spring, 36));
        assertEquals(36, Logic.index(spring, Logic.slotStart(spring, 36)));
        assertEquals(java.time.ZonedDateTime.of(2027, 10, 31, 18, 0, 0, 0, Logic.KYIV).toEpochSecond(),
                Logic.slotStart(autumn, 36));
        assertEquals(36, Logic.index(autumn, Logic.slotStart(autumn, 36)));
        // the evening outage is reminded 15 minutes ahead by the clock, not an hour off
        String day = repeat('1', 36) + repeat('0', 8) + repeat('1', 4) + repeat('2', 48);
        Logic.Event e = Logic.events(home(), day, spring, Logic.slotStart(spring, 20), new Logic.Alerts()).get(0);
        assertEquals(Logic.slotStart(spring, 36) - 15 * 60, e.at);
    }

    @Test
    public void aSharedPictureSaysWhereToGetTheApp() {
        // the picture says everything; the words only where to get the app, no place
    }

    @Test
    public void aSwitchedOffKindIsNeverSent() throws Exception {
        String t = tl(TODAY_ONLY);
        Logic.Alerts a = new Logic.Alerts();
        a.off = false;
        List<Logic.Event> ev = Logic.events(home(), t, OCT30, at(10, 0), a);
        assertEquals(1, ev.size());
        assertEquals(Logic.Event.SOON_ON, ev.get(0).kind);
        a.off = true;
        a.on = false;
        ev = Logic.events(home(), t, OCT30, at(10, 0), a);
        assertEquals(1, ev.size());
        assertEquals(Logic.Event.SOON_OFF, ev.get(0).kind);
    }

    @Test
    public void clockTimesKeepLatinDigitsInAnyPhoneLanguage() {
        java.util.Locale was = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"));  // Arabic-Indic digits
            assertEquals("14:30", Logic.hm(at(14, 30)));
            assertEquals("1 год 05 хв", Logic.waitText(3900));
            assertEquals("06:00 – 08:00", Logic.outages(DAY_11, -1).get(0).label);
            assertEquals("графік опубліковано 27.10 о 07:10", Logic.updated(at(7, 10) - 3 * 86400, at(9, 0)));
        } finally {
            java.util.Locale.setDefault(was);
        }
    }

    @Test
    public void nestingIsMeasuredOutsideText() {
        // Android's own org.json has no depth limit: a deeply nested file would overflow its stack
        assertEquals(3, Logic.nesting("{\"a\":[{\"b\":1}]}"));
        assertEquals(1, Logic.nesting("{\"a\":\"[[[[{{{{\"}"));
        assertEquals(1, Logic.nesting("{\"a\":\"\\\"[[[\"}"));  // an escaped quote stays inside the text
        assertEquals(5, Logic.nesting(TODAY_ONLY));  // file, fact, data, day, queue
    }

    @Test(expected = Exception.class)
    public void deeplyNestedFileIsRejected() throws Exception {
        StringBuilder b = new StringBuilder("{\"fact\":{\"data\":");
        for (int i = 0; i < 100; i++) b.append('[');
        Logic.parse(b.toString());
    }

    @Test
    public void aBackgroundCheckRightAfterAnotherSkipsTheNetwork() {
        // the 15-minute alarm and the 15-minute job must not both wake the radio
        assertTrue(Logic.dueForFetch(0, at(10, 0), Logic.POLL_S));                // never checked
        assertFalse(Logic.dueForFetch(at(10, 0), at(10, 1), Logic.POLL_S));       // the job just after the alarm
        assertFalse(Logic.dueForFetch(at(10, 0), at(10, 12), Logic.POLL_S));
        assertTrue(Logic.dueForFetch(at(10, 0), at(10, 13), Logic.POLL_S));       // the next round
        assertTrue(Logic.dueForFetch(at(10, 0), at(14, 0), Logic.POLL_S));        // a failed region keeps its old time
        assertTrue(Logic.dueForFetch(at(10, 30), at(10, 0), Logic.POLL_S));       // the clock went back
    }

    // ---- updates -------------------------------------------------------------

    static final String LATEST = "https://github.com/ABovsh/svitlyachok/releases/tag/v1.3.0";

    @Test
    public void versionsCompareLikePeopleExpect() {
        assertTrue(Logic.newer("1.3.0", "1.2.0"));
        assertTrue(Logic.newer("1.10.0", "1.9.3"));
        assertTrue(Logic.newer("1.2.0", "1.2.0-rc.1"));  // the release after its candidate
        assertTrue(Logic.newer("v2.0", "1.9.9"));
        assertFalse(Logic.newer("1.2.0", "1.2.0"));
        assertFalse(Logic.newer("1.2.0-rc.2", "1.2.0"));
        assertFalse(Logic.newer("1.1.9", "1.2.0"));
        assertFalse(Logic.newer("not a version", "1.2.0"));
        assertFalse(Logic.newer("", "1.2.0"));
    }

    @Test
    public void latestReleaseIsReadFromWhereGitHubPoints() throws Exception {
        Logic.Release r = Logic.releaseAt(LATEST);
        assertEquals("1.3.0", r.version);
        assertEquals(LATEST, r.page);
    }

    @Test
    public void onlyAReleaseOfThisRepositoryIsOffered() {
        String[] refused = {
            "https://example.com/ABovsh/svitlyachok/releases/tag/v1.3.0",   // another site
            "https://github.com/someone/svitlyachok/releases/tag/v1.3.0",  // another repository
            "https://github.com/ABovsh/svitlyachok/releases",               // nothing published yet
            "https://github.com/ABovsh/svitlyachok/releases/tag/latest",   // not a version
            "https://github.com/ABovsh/svitlyachok/releases/tag/v1.3.0/../../x",
            "http://github.com/ABovsh/svitlyachok/releases/tag/v1.3.0",
        };
        for (String url : refused) {
            try {
                Logic.releaseAt(url);
                throw new AssertionError("accepted " + url);
            } catch (Logic.BadFile expected) {
                // refused, as it should be
            }
        }
    }

    @Test
    public void updatesAreCheckedTwiceADayAtMost() {
        assertTrue(Logic.dueForUpdateCheck(0, at(10, 0)));
        assertFalse(Logic.dueForUpdateCheck(at(10, 0), at(21, 59)));
        assertTrue(Logic.dueForUpdateCheck(at(10, 0), at(22, 0)));
        assertTrue(Logic.dueForUpdateCheck(at(10, 0), at(9, 0)));  // the clock went back
    }

    // ---- problem reports -----------------------------------------------------

    @Test
    public void aReportNamesRegionsAndQueuesButNotThePlaces() {
        Logic.Place p1 = home();
        Logic.Place p2 = place("p2");
        p2.name = "Вулиця Садова 5";  // the user's own words stay on the phone
        p2.group = "GPV3.2";
        String s = Logic.placesSummary(Arrays.asList(p1, p2));
        assertEquals("Київська область, черга 1.1; Київська область, черга 3.2", s);
        assertFalse(s.contains("Дім"));
        assertFalse(s.contains("Садова"));
    }

    @Test
    public void aReportSaysWhatAFixNeeds() {
        Logic.ReportInfo r = new Logic.ReportInfo();
        r.version = "1.2.0";
        r.android = "15";
        r.api = 35;
        r.phone = "Samsung SM-A155F";
        r.places = Arrays.asList(home());
        r.notifications = true;
        Logic.Alerts a = new Logic.Alerts();
        a.on = false;
        r.alerts = Arrays.asList(a);
        r.batteryUnlimited = false;
        r.checked = at(9, 0);
        r.now = at(10, 0);
        r.widgets = 2;
        assertEquals("""
                Світлячок 1.2.0
                Android 15 (API 35), Samsung SM-A155F
                Місця: Київська область, черга 1.1
                Сповіщення: дозволені
                Черга 1.1: за 15 хв до вимкнення
                Обмеження батареї: є
                Графік перевірено: сьогодні о 09:00
                Віджетів: 2""", Logic.reportText(r));
        r.checked = 0;
        r.notifications = false;
        a.leadOff = 0;
        String s = Logic.reportText(r);
        assertTrue(s.contains("Сповіщення: вимкнені в телефоні\nЧерга 1.1: у момент вимкнення"));
        assertTrue(s.contains("Графік перевірено: ще ні"));
    }

    @Test
    public void aReportOpensAPrefilledIssueOfThisRepository() {
        String url = Logic.issueLink("Світлячок 1.2.0\nAndroid 15");
        assertTrue(url.startsWith("https://github.com/ABovsh/svitlyachok/issues/new?template=problem.yml&details="));
        assertTrue(url.endsWith("%D0%A1%D0%B2%D1%96%D1%82%D0%BB%D1%8F%D1%87%D0%BE%D0%BA+1.2.0%0AAndroid+15"));
    }

    // ---- light in hours, history, statistics ---------------------------------

    @Test
    public void aDaySaysHowLongThereIsLight() {
        // a forecast, not a record: "очікується"
        assertEquals("очікується 18 год світла · 75%", Logic.dayLight(DAY_11));  // off 06-08 and 14:30-18:30
        assertEquals("очікується 22 год 30 хв світла · 94%", Logic.dayLight("000" + repeat('1', 45)));
        assertEquals("без вимкнень", Logic.dayLight(repeat('1', 48)));
        assertEquals("ще не опубліковано", Logic.dayLight(null));
        assertEquals("очікується 0 год світла · 0%", Logic.dayLight(repeat('0', 48)));
    }

    @Test
    public void historyKeepsAMonthAndTomorrow() {
        java.util.Map<LocalDate, String> h = new java.util.HashMap<>();
        h = Logic.remember(h, OCT30, DAY_11, OCT30);
        h = Logic.remember(h, OCT30.plusDays(1), repeat('1', 48), OCT30);     // tomorrow, planned
        h = Logic.remember(h, OCT30.plusDays(2), repeat('1', 48), OCT30);     // beyond tomorrow: not a schedule
        h = Logic.remember(h, OCT30, null, OCT30);                           // nothing published: kept
        h = Logic.remember(h, OCT30.minusDays(30), DAY_11, OCT30);            // 31 days ago, counting today: kept
        h = Logic.remember(h, OCT30.minusDays(31), DAY_11, OCT30);            // older: not kept
        assertEquals(3, h.size());
        assertEquals(DAY_11, h.get(OCT30));
        assertFalse(h.containsKey(OCT30.minusDays(31)));
        h = Logic.remember(h, OCT30, repeat('0', 48), OCT30);                // a change of today replaces it
        assertEquals(repeat('0', 48), h.get(OCT30));
    }

    @Test
    public void aWeekIsSevenBarsEndingToday() {
        java.util.Map<LocalDate, String> h = new java.util.HashMap<>();
        h.put(OCT30, DAY_11);                       // 18 h of light
        h.put(OCT30.minusDays(1), repeat('1', 48)); // 24 h
        h.put(OCT30.plusDays(1), repeat('0', 48));  // tomorrow is not in the past week
        List<Logic.DayStat> w = Logic.window(h, OCT30, 7);
        assertEquals(7, w.size());
        assertEquals(OCT30.minusDays(6), w.get(0).date);
        assertEquals(OCT30, w.get(6).date);
        assertFalse(w.get(0).known);
        assertEquals(36, w.get(6).on);               // halves
        assertEquals(12, w.get(6).off);
        assertEquals(31, Logic.window(h, OCT30, 40).size());  // a month at most
    }

    @Test
    public void onlyOffAndOnAreOnByDefault() {
        Logic.Alerts a = new Logic.Alerts();
        assertTrue(a.off);
        assertTrue(a.on);
        assertEquals(15, a.leadOff);  // 15 minutes before a blackout
        assertEquals(15, a.leadOn);
        assertFalse(Logic.DEFAULT_TOMORROW);
        assertFalse(Logic.DEFAULT_CHANGES);
        assertFalse(Logic.DEFAULT_QUIET);
    }

    static Logic.Place place(String id) {
        Logic.Place p = home();
        p.id = id;
        p.name = id;
        return p;
    }

    @Test
    public void aWidgetShowsItsOwnPlace() {
        List<Logic.Place> all = Arrays.asList(place("p1"), place("p2"), place("p3"));
        assertEquals("p2", Logic.widgetPlace(all, "p2").id);
        assertEquals("p1", Logic.widgetPlace(all, "").id);      // not chosen yet: the first place
        assertNull(Logic.widgetPlace(all, "gone"));  // its place was removed: say so, not show another
        assertNull(Logic.widgetPlace(Arrays.asList(), "p1"));   // no places at all
    }

    @Test
    public void aPlaceWithoutAWidgetIsOfferedOne() {
        List<Logic.Place> all = Arrays.asList(place("p1"), place("p2"));
        assertTrue(Logic.needsWidget("p2", Arrays.asList("p1")));
        assertFalse(Logic.needsWidget("p1", Arrays.asList("p1", "")));
        assertTrue(Logic.needsWidget("p1", Arrays.asList()));
        assertEquals(2, all.size());
    }

    static String ids(List<Logic.Place> ps) {
        List<String> out = new java.util.ArrayList<>();
        for (Logic.Place p : ps) out.add(p.id);
        return String.join(",", out);
    }

    @Test
    public void lateReminderKeptBriefly() throws Exception {
        String t = tl(TODAY_ONLY);
        // published at 14:24: the 14:15 reminder is 9 min late, still worth it
        assertEquals(at(14, 15), Logic.events(home(), t, OCT30, at(14, 24), new Logic.Alerts()).get(0).at);
        // at 14:26 it is 11 min late: dropped, the next one is the reminder before the power returns
        assertEquals(Logic.Event.SOON_OFF,
                Logic.events(home(), t, OCT30, at(14, 26), new Logic.Alerts()).get(0).kind);
        assertEquals(Logic.Event.SOON_ON,
                Logic.events(home(), t, OCT30, at(14, 30), new Logic.Alerts()).get(0).kind);
    }

    @Test
    public void tomorrowPublishedNote() throws Exception {
        List<Logic.Note> n = Logic.notes(home(), data(TODAY_ONLY), data(WITH_TOMORROW), at(19, 0));
        assertEquals(1, n.size());
        assertEquals(Logic.Note.PUBLISHED, n.get(0).kind);
        assertEquals("Графік на завтра", n.get(0).title);
        assertEquals("Дім · 31.10 · 2 вимкнення\n20 год світла · 83%", n.get(0).text);
    }

    @Test
    public void changedTodayNote() throws Exception {
        String changed = HOURS_11.replace("\"20\":\"yes\"", "\"20\":\"no\"");
        Logic.Data after = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + changed + "}}"));
        List<Logic.Note> n = Logic.notes(home(), data(TODAY_ONLY), after, at(12, 0));
        assertEquals(1, n.size());
        assertEquals(Logic.Note.CHANGED, n.get(0).kind);
        assertEquals("Графік змінено", n.get(0).title);
        assertEquals("Дім · 30.10 · 1 зміна\nСвітла на 1 год менше", n.get(0).text);
        assertEquals("🔴 19:00\u00a0–\u00a020:00 · Додано вимкнення\n⚡ Світло 17 год · 71% · −1 год", n.get(0).lines);
    }

    @Test
    public void noNoteForPastChangesSameDataOrFirstFetch() throws Exception {
        String pastOnly = HOURS_11.replace("\"1\":\"yes\"", "\"1\":\"no\"");
        Logic.Data after = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + pastOnly + "}}"));
        assertTrue(Logic.notes(home(), data(TODAY_ONLY), after, at(12, 0)).isEmpty());
        assertTrue(Logic.notes(home(), data(TODAY_ONLY), data(TODAY_ONLY), at(12, 0)).isEmpty());
        assertTrue(Logic.notes(home(), null, data(WITH_TOMORROW), at(12, 0)).isEmpty());
        // a source glitch that drops tomorrow says nothing
        assertTrue(Logic.notes(home(), data(WITH_TOMORROW), data(TODAY_ONLY), at(19, 0)).isEmpty());
    }

    @Test
    public void tomorrowWithoutOutages() throws Exception {
        String clean = HOURS_11_TOMORROW.replace("\"no\"", "\"yes\"");
        Logic.Data after = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + HOURS_11 + "},\"" + D31
                + "\":{\"GPV1.1\":" + clean + "}}"));
        assertEquals("Дім · 31.10 · без вимкнень\n24 год світла · 100%", Logic.notes(home(), data(TODAY_ONLY), after, at(19, 0)).get(0).text);
    }

    @Test
    public void quietNights() {
        assertTrue(Logic.quiet(at(23, 0)));
        assertTrue(Logic.quiet(at(6, 59)));
        assertFalse(Logic.quiet(at(7, 0)));
    }

    @Test
    public void nextRefreshIsTheNearestThresholdOrPoll() throws Exception {
        String t = tl(TODAY_ONLY);
        // 14:30 change: the "soon" threshold at 14:00 comes before the 15 min poll from 13:50
        assertEquals(at(14, 0), Logic.nextRefresh(Arrays.asList(t), OCT30, at(13, 50), at(13, 50)));
        assertEquals(at(10, 15), Logic.nextRefresh(Arrays.asList(t), OCT30, at(10, 0), at(10, 0)));
        assertEquals(at(10, 15), Logic.nextRefresh(Arrays.asList(t), OCT30, at(10, 0), 0));
    }

    @Test
    public void onlyThresholdsNeedAnExactAlarm() throws Exception {
        List<String> t = Arrays.asList(tl(TODAY_ONLY));
        assertTrue(Logic.exactRefresh(t, OCT30, at(13, 50), at(14, 0)));    // "soon" before 14:30
        assertTrue(Logic.exactRefresh(t, OCT30, at(14, 20), at(14, 30)));   // the change itself
        assertTrue(Logic.exactRefresh(t, OCT30, at(23, 50), D31));          // midnight
        assertFalse(Logic.exactRefresh(t, OCT30, at(10, 0), at(10, 15)));  // a plain poll
        // a poll just before a change must not drift past it
        assertTrue(Logic.exactRefresh(t, OCT30, at(13, 40), at(13, 55)));
    }

    @Test
    public void waitTexts() {
        assertEquals("42 хв", Logic.waitText(42 * 60));
        assertEquals("1 год 05 хв", Logic.waitText(3900));
    }

    // ---- 1.1: what comes next, safety, words for TalkBack, widget forms -------------

    @Test
    public void thenSaysWhatFollowsTheChange() throws Exception {
        assertEquals("потім без світла до 18:30", Logic.now(tl(TODAY_ONLY), OCT30, at(10, 0), false).then);
        // power after an outage with no known end says nothing new: no line
        assertEquals("", Logic.now(tl(TODAY_ONLY), OCT30, at(15, 0), false).then);
        assertEquals("потім світло до 24:00", Logic.now(tl(WITH_TOMORROW), OCT30, at(15, 0), false).then);
        // tomorrow not published: the outage after 06:00 has no known end
        String open = repeat('1', 12) + repeat('0', 36) + repeat('2', 48);
        assertEquals("потім без світла до 24:00", Logic.now(open, OCT30, at(3, 0), false).then);
        String maybe = repeat('1', 20) + repeat('3', 8) + repeat('1', 20) + repeat('2', 48);
        assertEquals("потім можливе вимкнення до 14:00", Logic.now(maybe, OCT30, at(9, 0), false).then);
        assertEquals("", Logic.now(tl(TODAY_ONLY), OCT30, at(20, 0), false).then);
        assertEquals("", Logic.now(tl(feed("[]")), OCT30, at(12, 0), true).then);
    }

    @Test(expected = Exception.class)
    public void absurdGroupNameIsRejected() throws Exception {
        data(feed("{\"" + D30 + "\":{\"<script>" + repeat('x', 60) + "\":" + HOURS_11 + "}}"));
    }

    @Test(expected = Exception.class)
    public void tooManyDaysAreRejected() throws Exception {
        StringBuilder b = new StringBuilder("{");
        for (int i = 0; i < 40; i++) b.append(i > 0 ? "," : "").append('"').append(D30 + i * 86400L).append("\":{}");
        data(feed(b.append('}').toString()));
    }

    @Test
    public void dayInWordsForScreenReaders() {
        assertEquals("Сьогодні: без світла 06:00 – 08:00, 14:30 – 18:30, 20:00 – 21:00",
                Logic.describe("Сьогодні", "111111111111000011111111111110000000011100111111"));
        assertEquals("Сьогодні: графік неповний", Logic.describe("Сьогодні", repeat('1', 32) + repeat('2', 16)));
        String m = repeat('1', 20) + repeat('3', 8) + repeat('1', 20);
        assertEquals("Завтра: без вимкнень; можливе вимкнення 10:00 – 14:00", Logic.describe("Завтра", m));
        assertEquals("Завтра: графік ще не опубліковано", Logic.describe("Завтра", null));
    }

    @Test
    public void widgetFormFollowsItsSize() {
        assertEquals(Logic.W_ROW, Logic.widgetForm(130, 60));    // 2 x 1
        assertEquals(Logic.W_ROW, Logic.widgetForm(300, 70));    // stretching the small widget never brings back 4 x 1
        assertEquals(Logic.W_FULL, Logic.widgetForm(300, 130));  // 4 x 2: with the next 24 hours
        assertEquals(Logic.W_ROW, Logic.widgetForm(130, 130));   // 2 x 2: too narrow for the bar
    }

    // ---- 1.3: the card says since when; one place needs no name in notifications ------

    @Test
    public void theCardSaysSinceWhenAndHowLong() throws Exception {
        Logic.Now on = Logic.now(tl(TODAY_ONLY), OCT30, at(10, 0), false, null);
        assertEquals("з 08:00", on.since);
        assertEquals("уже 2 год 00 хв", on.already);
        Logic.Now off = Logic.now(tl(TODAY_ONLY), OCT30, at(15, 0), false, null);
        assertEquals("з 14:30", off.since);
        assertEquals("уже 30 хв", off.already);
        // A known run from midnight remains visible; a missing preceding slot is a lower bound.
        Logic.Now early = Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, null);
        assertEquals("з 00:00", early.since);
        assertEquals("уже 3 год 00 хв", early.already);
        String lateOn = repeat('0', 44) + repeat('1', 4);
        Logic.Now fromYesterday = Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, lateOn);
        assertEquals("з 22:00 учора", fromYesterday.since);
        assertEquals("уже 5 год 00 хв", fromYesterday.already);
        assertEquals("з 00:00", Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, repeat('0', 48)).since);
        // yesterday has hours without a schedule right before the run: the start is not known
        assertEquals("з 22:00 учора", Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, repeat('2', 44) + repeat('1', 4)).since);
        assertEquals("з 00:00", Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, repeat('1', 40) + repeat('2', 8)).since);
        // the same all yesterday: longer than a day, the start is not known
        Logic.Now allDay = Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, repeat('1', 48));
        assertEquals("з 00:00 учора", allDay.since);
        assertEquals("уже 1 день 3 год", allDay.already);
        // no schedule, or no outages at all: nothing to count from
        assertEquals("", Logic.now(repeat('2', 96), OCT30, at(12, 0), false, null).since);
        assertEquals("з 00:00", Logic.now(tl(feed("[]")), OCT30, at(12, 0), true, null).since);
    }

    @Test
    public void theHintSaysTheClockTimeThenHowLong() throws Exception {
        String later = DAY_11 + repeat('1', 12) + repeat('0', 36);
        Logic.Now n = Logic.now(later, OCT30, at(20, 0), false);
        assertEquals("Вимкнуть завтра о 06:00", n.hint);
        assertEquals("(через 10 год 00 хв)", n.hintIn);
    }

    @Test
    public void onePlaceNeedsNoNameInNotifications() throws Exception {
        assertEquals("", Logic.inNotices(home(), 1).name);
        assertEquals("Дім", Logic.inNotices(home(), 2).name);
        assertEquals("Дім", home().name);  // the place itself keeps its name
        Logic.Place only = Logic.inNotices(home(), 1);
        String t = tl(TODAY_ONLY);
        Logic.Event e = Logic.events(only, t, OCT30, at(10, 0), new Logic.Alerts()).get(0);
        assertEquals("p1", e.place);
        Logic.Notice n = Logic.eventText(e, t, OCT30);
        assertEquals("\uD83D\uDD34 Вимкнуть світло", n.title);
        assertEquals("🕒 14:30\u00a0–\u00a018:30 · 4 год без світла", n.text);
        List<Logic.Note> tomorrow = Logic.notes(only, data(TODAY_ONLY), data(WITH_TOMORROW), at(19, 0));
        assertEquals("Графік на завтра", tomorrow.get(0).title);
        String changed = HOURS_11.replace("\"20\":\"yes\"", "\"20\":\"no\"");
        Logic.Data after = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + changed + "}}"));
        assertEquals("Графік змінено", Logic.notes(only, data(TODAY_ONLY), after, at(12, 0)).get(0).title);
    }

    // ---- 1.9.1: an update is downloaded from the site, not inside the app ----------------

    @Test
    public void anUpdateOpensTheSiteAndTheAppInstallsNothing() throws Exception {
        assertEquals("https://abovsh.github.io/svitlyachok/", Logic.SITE);
        assertTrue(Logic.opens(Logic.SITE));
        assertTrue(Logic.opens(Logic.REPO + "releases/tag/v1.9.1"));
        assertTrue(Logic.opens(Logic.CHANGELOG));
        assertFalse(Logic.opens("http://abovsh.github.io/svitlyachok/"));
        assertFalse(Logic.opens("https://abovsh.github.io/other/"));
        assertFalse(Logic.opens("https://abovsh.github.io.evil.example/svitlyachok/"));
        assertFalse(Logic.opens("https://github.com/someone/svitlyachok/"));
        assertFalse(Logic.opens(null));
        String manifest = new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("src/main/AndroidManifest.xml")), java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(manifest.contains("REQUEST_INSTALL_PACKAGES"));
    }

    // ---- 1.4: three lines in the place card, a bar with clock times ---------------------

    @Test
    public void theNextLineSaysWhatComesWithACapital() throws Exception {
        String t = DAY_11 + repeat('1', 48);
        // a possible outage ahead, and the end of one
        String maybe = repeat('1', 20) + repeat('3', 8) + repeat('1', 68);
        assertEquals("Можливо вимкнуть о 10:00", Logic.now(maybe, OCT30, at(9, 0), false).hint);
        assertEquals("Буде світло о 14:00", Logic.now(maybe, OCT30, at(11, 0), false).hint);
        assertEquals("(через 3 год 00 хв)", Logic.now(maybe, OCT30, at(11, 0), false).hintIn);
        assertEquals("Сьогодні й завтра вимкнень немає", Logic.now(repeat('1', 96), OCT30, at(9, 0), false).hint);
        assertEquals("За графіком і завтра", Logic.now(repeat('0', 96), OCT30, at(9, 0), false).hint);
        assertEquals("Увімкнуть о 18:30", Logic.now(t, OCT30, at(15, 0), false).hint);
    }

    @Test
    public void thePresentSaysSinceWhenAndHowLong() throws Exception {
        Logic.Now on = Logic.now(tl(TODAY_ONLY), OCT30, at(10, 0), false, null);
        assertEquals("з 08:00", on.since);
        assertEquals("уже 2 год 00 хв", on.already);
        Logic.Now allDay = Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, repeat('1', 48));
        assertEquals("з 00:00 учора", allDay.since);
        assertEquals("уже 1 день 3 год", allDay.already);
        Logic.Now unknown = Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false, null);
        assertEquals("з 00:00", unknown.since);
        assertEquals("уже 3 год 00 хв", unknown.already);
    }

    @Test
    public void hoursInsideTheBarToTenths() {
        assertEquals("3,5", Logic.barHours(7));
        assertEquals("4", Logic.barHours(8));
        assertEquals("0,5", Logic.barHours(1));
        assertEquals("24", Logic.barHours(48));
    }

    @Test
    public void theHighlightComesWithTheReminderOfThePlace() {
        Logic.Alerts a = new Logic.Alerts();
        a.leadOff = 15;
        a.leadOn = 10;
        assertEquals(15 * 60L, Logic.soonS(a, Logic.OFF));
        assertEquals(15 * 60L, Logic.soonS(a, Logic.MAYBE));
        assertEquals(10 * 60L, Logic.soonS(a, Logic.ON));
        a.on = false;  // no notification: a quarter of an hour, so the screen still warns
        assertEquals(15 * 60L, Logic.soonS(a, Logic.ON));
        a.leadOff = 0;  // a notification at the very moment: the same quarter of an hour ahead
        assertEquals(15 * 60L, Logic.soonS(a, Logic.OFF));
    }

    @Test
    public void barLabelsAlwaysShowTheNextChangeAndTheNextOutage() {
        // today: off 02-05:30, 09-13, 15:30-17, 18:30-22; now 10:30; 318 dp wide, labels 30 dp
        String day = repeat('1', 4) + repeat('0', 7) + repeat('1', 7) + repeat('0', 8) + repeat('1', 5)
                + repeat('0', 3) + repeat('1', 3) + repeat('0', 7) + repeat('1', 4);
        List<Logic.Label> l = Logic.barLabels(day, 21, 318, 30, 5);
        assertEquals(26, l.get(0).slot);  // 13:00, the next change
        assertEquals(Logic.ON, l.get(0).kind);
        assertEquals(31, l.get(1).slot);  // 15:30, the next outage: shown even 2.5 hours after 13:00
        assertEquals(Logic.OFF, l.get(1).kind);
        assertTrue(has(l, 34));           // 17:00, when it ends
        assertTrue(has(l, 4));            // 02:00, past: shown while there is room
        for (int i = 0; i < l.size(); i++) {  // never on top of each other, never past the edges
            assertTrue(l.get(i).x >= 15 && l.get(i).x <= 318 - 15);
            for (int j = i + 1; j < l.size(); j++) assertTrue(Math.abs(l.get(i).x - l.get(j).x) >= 35 - 0.01f);
        }
        // an outage to the end of the day: power back at 24:00; midnight itself is no change
        List<Logic.Label> t = Logic.barLabels(repeat('0', 4) + repeat('1', 36) + repeat('3', 8), -1, 318, 30, 5);
        assertFalse(has(t, 0));
        assertEquals(Logic.ON, kind(t, 4));
        assertEquals(Logic.MAYBE, kind(t, 40));
        assertEquals(Logic.ON, kind(t, 48));
        // no outages: nothing to say under the bar
        assertTrue(Logic.barLabels(repeat('1', 48), 10, 318, 30, 5).isEmpty());
    }

    @Test
    public void compactLinesPreserveStateAndKnownEnd() throws Exception {
        Logic.Now n = Logic.now(tl(TODAY_ONLY), OCT30, at(10, 0), false);
        assertEquals("Є до 14:30", Logic.tileLine(n));
        assertEquals("через 4 год 30 хв · світла не буде до 18:30", Logic.nextDetail(n));
        assertEquals(Arrays.asList("Вимкнуть", "14:30", "до 18:30"), Arrays.asList(Logic.widgetNext(n)));
        n = Logic.now(tl(TODAY_ONLY), OCT30, at(15, 0), false);
        assertEquals("Немає до 18:30", Logic.tileLine(n));
        assertEquals("через 3 год 30 хв", Logic.nextDetail(n));
        n = Logic.now(tl(feed("[]")), OCT30, at(10, 0), true);
        assertEquals("Світло є", Logic.tileLine(n));
        assertEquals(Arrays.asList("", "", ""), Arrays.asList(Logic.widgetNext(n)));
        Logic.Now unknown = new Logic.Now();
        unknown.title = "Графіка немає";
        assertEquals("Графіка немає", Logic.tileLine(unknown));
        assertEquals("", Logic.nextDetail(unknown));
        n.state = Logic.MAYBE;
        n.title = "Можливе вимкнення";
        assertEquals("Можливе вимкнення", Logic.tileLine(n));
    }

    @Test
    public void statisticsKeepOffPossibleUnknownAndZeroSeparate() {
        java.util.Map<LocalDate, String> h = new java.util.HashMap<>();
        h.put(OCT30.minusDays(2), repeat('1', 48));
        h.put(OCT30.minusDays(1), repeat('0', 48));
        h.put(OCT30, repeat('1', 33) + repeat('0', 12) + repeat('3', 3));
        List<Logic.DayStat> days = Logic.window(h, OCT30, 7);
        assertEquals(3, Logic.statKnownDays(days));
        assertEquals(810, Logic.statAverageMinutes(days, Logic.ON));
        assertEquals(600, Logic.statAverageMinutes(days, Logic.OFF));
        assertEquals(30, Logic.statAverageMinutes(days, Logic.MAYBE));
        assertEquals(56, Logic.statShare(days, Logic.ON));
        assertEquals(42, Logic.statShare(days, Logic.OFF));
        assertEquals("24", Logic.statNumber(days.get(4), Logic.ON));
        assertEquals("0", Logic.statNumber(days.get(4), Logic.OFF));
        assertEquals("—", Logic.statNumber(days.get(0), Logic.OFF));
        assertEquals("16,5", Logic.statNumber(days.get(6), Logic.ON));
        assertEquals(-1, Logic.statAverageMinutes(Logic.window(new java.util.HashMap<>(), OCT30, 7), Logic.ON));
        assertEquals(-1, Logic.statShare(Logic.window(new java.util.HashMap<>(), OCT30, 7), Logic.OFF));
    }

    @Test
    public void statisticsDescriptionKeepsUnknownDaysUnknown() {
        java.util.Map<LocalDate, String> h = new java.util.HashMap<>();
        for (int i = 0; i < 31; i++) h.put(OCT30.minusDays(i), repeat('1', 32) + repeat('0', 16));
        List<Logic.DayStat> days = Logic.window(h, OCT30, 31);
        assertTrue(Logic.describeStats(days).contains("без світла 8 год"));
        assertTrue(Logic.describeStats(Logic.window(new java.util.HashMap<>(), OCT30, 7)).contains("графіка немає"));
    }

    /** What follows every event has its end beside the clock (2026-12-13: «Увімкнуть 19:00» stood bare when the light
     *  ran to a midnight with tomorrow unpublished). Each kind of event, each kind of end. */
    @Test public void everyEventSaysUntilWhenWhatFollowsLasts() {
        String none = repeat('2', 48);
        // power back, light to an unpublished midnight
        Logic.Now n = Logic.now(repeat('1', 30) + repeat('0', 8) + repeat('1', 10) + none, OCT30, at(16, 0), false);
        assertEquals(Arrays.asList("Увімкнуть", "19:00", "до 24:00"), Arrays.asList(Logic.widgetNext(n)));
        assertTrue(Logic.heroDescription(n), Logic.heroDescription(n).contains("Світло до 24:00, графіка на завтра ще немає"));
        // an outage to an unpublished midnight
        n = Logic.now(repeat('1', 40) + repeat('0', 8) + none, OCT30, at(16, 0), false);
        assertEquals(Arrays.asList("Вимкнуть", "20:00", "до 24:00"), Arrays.asList(Logic.widgetNext(n)));
        // a possible outage to an unpublished midnight
        n = Logic.now(repeat('1', 40) + repeat('3', 8) + none, OCT30, at(16, 0), false);
        assertEquals("до 24:00", Logic.widgetNext(n)[2]);
        // power back, then a whole published day without a change: tomorrow's midnight, still just 24:00
        n = Logic.now(repeat('1', 30) + repeat('0', 8) + repeat('1', 10) + repeat('1', 48), OCT30, at(16, 0), false);
        assertEquals(Arrays.asList("Увімкнуть", "19:00", "до 24:00"), Arrays.asList(Logic.widgetNext(n)));
        // power back at midnight for all of tomorrow
        n = Logic.now(repeat('0', 48) + repeat('1', 48), OCT30, at(23, 30), false);
        assertEquals(Arrays.asList("Увімкнуть", "24:00", "до 24:00"), Arrays.asList(Logic.widgetNext(n)));
        // an event tomorrow whose state lasts to the end of tomorrow's data
        n = Logic.now(repeat('0', 48) + repeat('0', 12) + repeat('1', 36), OCT30, at(22, 0), false);
        assertEquals(Arrays.asList("Увімкнуть завтра", "06:00", "до 24:00"), Arrays.asList(Logic.widgetNext(n)));
        // an end on the next day is its clock alone, the day is never named (2026-12-13)
        n = Logic.now(repeat('1', 47) + repeat('0', 5) + repeat('1', 44), OCT30, at(22, 0), false);
        assertEquals(Arrays.asList("Вимкнуть", "23:30", "до 02:00"), Arrays.asList(Logic.widgetNext(n)));
        n = Logic.now(repeat('1', 38) + repeat('0', 50) + repeat('1', 8), OCT30, at(16, 0), false);
        assertEquals(Arrays.asList("Вимкнуть", "19:00", "до 20:00"), Arrays.asList(Logic.widgetNext(n)));
        // data that stops inside a day claims no end
        n = Logic.now(repeat('1', 40) + repeat('0', 7) + repeat('2', 49), OCT30, at(16, 0), false);
        assertEquals("", Logic.widgetNext(n)[2]);
    }

    @Test public void compactEventsKeepTomorrowMidnightAndPossibleOutagesExplicit() {
        String tl=repeat('1',60)+repeat('3',6)+repeat('1',30);
        Logic.Now n=Logic.now(tl,OCT30,at(22,0),false);
        assertEquals("через 8 год 00 хв · можливе вимкнення до 09:00",Logic.nextDetail(n));
        assertEquals(Arrays.asList("Можливо вимкнуть завтра","06:00","до 09:00"),Arrays.asList(Logic.widgetNext(n)));
        n=Logic.now(repeat('0',48)+repeat('1',48),OCT30,at(23,30),false);
        assertEquals(Arrays.asList("Увімкнуть","24:00","до 24:00"),Arrays.asList(Logic.widgetNext(n)));
        n.change=0;assertEquals(Arrays.asList("","",""),Arrays.asList(Logic.widgetNext(n)));
    }

    @Test
    public void incompleteStatisticsDoNotInventACompleteDay() {
        java.util.Map<LocalDate, String> history = new java.util.HashMap<>();
        history.put(OCT30, repeat('1', 12) + repeat('0', 10) + repeat('3', 3) + repeat('2', 23));
        history.put(OCT30.minusDays(1), repeat('2', 48));
        List<Logic.DayStat> days = Logic.window(history, OCT30, 7);
        // A part of a day supports neither a daily average nor a share: its hours would read as a whole day's.
        assertEquals(0, Logic.statKnownDays(days));
        assertEquals(-1, Logic.statAverageMinutes(days, Logic.ON));
        assertEquals(-1, Logic.statShare(days, Logic.ON));
        assertEquals("1,5", Logic.statNumber(days.get(6), Logic.MAYBE));
        assertEquals("5", Logic.statNumber(days.get(6), Logic.OFF));
        assertEquals("—", Logic.statNumber(days.get(5), Logic.ON));
        assertTrue(Logic.describeStats(days).contains("можливе вимкнення 1 год 30 хв"));
        history.put(OCT30.minusDays(2), repeat('1', 36) + repeat('0', 12));
        days = Logic.window(history, OCT30, 7);
        assertEquals(1, Logic.statKnownDays(days));
        assertEquals(1080, Logic.statAverageMinutes(days, Logic.ON));
        assertEquals(360, Logic.statAverageMinutes(days, Logic.OFF));
        assertEquals(75, Logic.statShare(days, Logic.ON));
    }

    @Test
    public void startWalksSavedDaysAndStopsAtUnknownHistory() {
        java.util.Map<LocalDate, String> history = new java.util.HashMap<>();
        history.put(OCT30.minusDays(1), repeat('1', 48));
        history.put(OCT30.minusDays(2), repeat('0', 36) + repeat('1', 12));
        Logic.Now n = Logic.nowWithHistory(repeat('1', 96), OCT30, at(12, 0), false, history);
        assertEquals("з 18:00 28.10", n.since);
        assertEquals("уже 1 день 18 год", n.already);
        history.put(OCT30.minusDays(2), repeat('2', 36) + repeat('1', 12));
        assertEquals("з 18:00 28.10", Logic.nowWithHistory(repeat('1', 96), OCT30, at(12, 0), false, history).since);
        history.remove(OCT30.minusDays(1));
        assertEquals("з 00:00", Logic.nowWithHistory(repeat('1', 96), OCT30, at(12, 0), false, history).since);
        history.put(OCT30.minusDays(1), repeat('0', 48));
        assertEquals("з 00:00", Logic.nowWithHistory(repeat('1', 96), OCT30, at(12, 0), false, history).since);
        assertEquals("", Logic.nowWithHistory(repeat('2', 96), OCT30, at(12, 0), false, history).since);
        assertEquals("з 10:00", Logic.nowWithHistory(repeat('2', 20) + repeat('1', 76), OCT30, at(12, 0), false, history).since);
    }

    @Test
    public void urgencyUsesTheExactReminderBoundaryAndEndsAtTheEvent() {
        Logic.Now n = new Logic.Now(); n.next = Logic.OFF; n.change = at(15, 30);
        Logic.Alerts alerts = new Logic.Alerts();
        assertFalse(Logic.highlight(n, alerts, at(15, 15) - 1));
        assertTrue(Logic.highlight(n, alerts, at(15, 15)));
        assertTrue(Logic.highlight(n, alerts, at(15, 30) - 1));
        assertFalse(Logic.highlight(n, alerts, at(15, 30)));
        assertFalse(Logic.highlight(n, alerts, at(16, 0)));
        alerts.leadOn = 10; n.next = Logic.ON;
        assertFalse(Logic.highlight(n, alerts, at(15, 19)));
        assertTrue(Logic.highlight(n, alerts, at(15, 20)));
        n.next = Logic.UNKNOWN;
        assertFalse(Logic.highlight(n, alerts, at(15, 25)));
    }

    @Test
    public void everyFullWidgetUsesTheTwoPartLayoutEvenWithALowLauncherHeight() {
        for (int[] size : new int[][] {{200,110},{250,120},{300,130},{300,160},{360,180},{420,220}}) {
            Logic.WidgetLayout w = Logic.widgetLayout(size[0], size[1], true);
            assertTrue(w.twoParts);
            assertTrue(w.columnWidth > 0);
            assertTrue(w.rowHeight > 0);
            assertTrue(w.rowTop + w.rowHeight <= w.barTop);
            assertTrue(w.barTop + w.barHeight + w.labelHeight <= size[1] - w.pad + .01f);
            assertTrue(w.headerSize >= 11 && w.headerSize <= 13);
            assertTrue(w.labelSize >= 10 && w.labelSize <= 13);
            assertEquals(size[1] - w.pad - w.tomorrowHeight, w.tomorrowTop, .01f);
            assertTrue(w.barTop + w.barHeight + w.labelHeight <= w.tomorrowTop + .01f);
        }
        assertFalse(Logic.widgetLayout(180,80,true).twoParts);
        assertFalse(Logic.widgetLayout(360,80,true).twoParts);
    }

    @Test
    public void aRoomyLargeWidgetGivesItsSpaceToALineAboutTomorrowAndALargerBar() {
        Logic.WidgetLayout low = Logic.widgetLayout(250, 120, true);
        assertEquals(0f, low.tomorrowHeight, 0f);
        Logic.WidgetLayout usual = Logic.widgetLayout(300, 176, true);
        assertTrue(usual.tomorrowHeight >= 16);
        assertTrue(usual.barHeight >= 16);
        assertTrue(usual.rowHeight >= 70);
        Logic.WidgetLayout tall = Logic.widgetLayout(360, 260, true);
        assertTrue(tall.barHeight > usual.barHeight);
        assertTrue(tall.rowHeight > usual.rowHeight);
    }

    @Test
    public void widgetTomorrowLineTellsTheDayInTheShortestHonestWords() {
        assertEquals(Arrays.asList("Завтра без вимкнень", "Завтра без вимкнень"),
                Arrays.asList(Logic.widgetTomorrow(repeat('1', 48))));
        assertEquals(Arrays.asList("Завтра: графіка ще немає", "Завтра: графіка ще немає"),
                Arrays.asList(Logic.widgetTomorrow(repeat('2', 48))));
        assertEquals(Arrays.asList("Завтра: графіка ще немає", "Завтра: графіка ще немає"),
                Arrays.asList(Logic.widgetTomorrow(null)));
        String two = repeat('1', 12) + repeat('0', 6) + repeat('1', 14) + repeat('0', 14) + repeat('1', 2);
        assertEquals(Arrays.asList("Завтра: 06:00–09:00, 16:00–23:00", "Завтра: 2 вимкнення · 10 год"),
                Arrays.asList(Logic.widgetTomorrow(two)));
        String possible = repeat('1', 20) + repeat('3', 10) + repeat('1', 18);
        assertEquals(Arrays.asList("Завтра можливо: 10:00–15:00", "Завтра можливо: 5 год"),
                Arrays.asList(Logic.widgetTomorrow(possible)));
        String partial = repeat('1', 24) + repeat('2', 24);
        assertEquals(Arrays.asList("Завтра: графік неповний", "Завтра: графік неповний"),
                Arrays.asList(Logic.widgetTomorrow(partial)));
    }

    @Test
    public void widgetTodaySaysHowMuchLightAsTheCardDoes() {
        assertEquals("24 год світла · 100%", Logic.widgetToday(repeat('1', 48)));
        assertEquals("", Logic.widgetToday(null));
        assertEquals("14 год світла · 58%",
                Logic.widgetToday(repeat('1', 12) + repeat('0', 6) + repeat('1', 14) + repeat('0', 14) + repeat('1', 2)));
    }

    @Test
    public void aNewWidgetIsNotMarkedAsAlreadyShowingAPlace() {
        Logic.Place home = new Logic.Place(); home.id = "p1";
        Logic.Place work = new Logic.Place(); work.id = "p2";
        List<Logic.Place> all = Arrays.asList(home, work);
        // the launcher has just added it: nothing saved, the other widget shows home
        assertEquals(Logic.WIDGET_HAS_OTHER, Logic.widgetMark(home, null, all, Arrays.asList("p1")));
        assertEquals(Logic.WIDGET_FREE, Logic.widgetMark(work, null, all, Arrays.asList("p1")));
        // reconfiguring an existing widget: its own place is marked
        assertEquals(Logic.WIDGET_THIS, Logic.widgetMark(work, "p2", all, Arrays.asList("p1")));
        assertEquals(Logic.WIDGET_HAS_OTHER, Logic.widgetMark(home, "p2", all, Arrays.asList("p1")));
        // saved empty: an old widget that always showed the first place
        assertEquals(Logic.WIDGET_THIS, Logic.widgetMark(home, "", all, Arrays.<String>asList()));
    }

    @Test
    public void aShownReminderStaysMatchedAfterItsLateWindowWhileTheScheduleKeepsIt() {
        Logic.Place p = new Logic.Place(); p.id = "p1"; p.name = "Дім";
        Logic.Alerts a = new Logic.Alerts(); a.off = true; a.leadOff = 0;
        String tl = repeat('1', 28) + repeat('0', 8) + repeat('1', 60);
        long change = at(14, 0);
        // two hours into the outage the event is no longer "upcoming", but the notice is still true
        boolean upcoming = false;
        for (Logic.Event e : Logic.events(p, tl, OCT30, at(16, 0), a)) upcoming |= e.change == change;
        assertFalse(upcoming);
        Logic.Event found = Logic.shownEvent(p, tl, OCT30, a, change, Logic.Event.AT_OFF, change);
        assertEquals(change, found.change);
        // the schedule moved the outage away: it is false now
        assertNull(Logic.shownEvent(p, repeat('1', 96), OCT30, a, change, Logic.Event.AT_OFF, change));
    }

    @Test
    public void aWidgetWithoutAScheduleNamesTheDayOfTheLastOne() {
        Logic.Data d = new Logic.Data();
        LocalDate today = LocalDate.of(2026, 10, 20);
        assertEquals("", Logic.lastScheduleDay(d, today));
        assertEquals("", Logic.lastScheduleDay(null, today));
        d.days.put(LocalDate.of(2026, 10, 3), new java.util.HashMap<>());
        d.days.put(LocalDate.of(2026, 10, 17), new java.util.HashMap<>());
        assertEquals("17.10", Logic.lastScheduleDay(d, today));
    }

    @Test
    public void aSmallWidgetFillsItsRightSegmentWithTheClockLeading() {
        // 190 x 100: name and event alike, the clock largest, the lines spread over the height
        float[] sized = Logic.widgetRowSizes(74, 40);
        assertEquals(37f, sized[2], .01f);
        assertEquals(sized[0], sized[1], 1f);
        assertTrue(sized[1] < sized[2]);
        assertTrue(Logic.widgetRowBlock(sized) <= 74.01f);
        assertTrue(Logic.widgetRowBlock(sized) >= 70);
        // a narrow widget: the width stops the clock, the words keep their size
        assertEquals(26f, Logic.widgetRowSizes(74, 26)[2], .01f);
        assertEquals(sized[0], Logic.widgetRowSizes(74, 26)[0], .01f);
        // a low widget shrinks everything alike rather than losing a line
        float[] low = Logic.widgetRowSizes(26, 40);
        assertTrue(Logic.widgetRowBlock(low) <= 26.01f);
        assertTrue(low[2] > low[1]);
    }

    @Test
    public void aSmallWidgetKeepsItsBulbSegmentNarrow() {
        assertEquals(59f, Logic.widgetBulbSegment(190), .5f);
        assertEquals(64f, Logic.widgetBulbSegment(360), .01f);  // a wide row does not grow it for nothing
        assertEquals(36f, Logic.widgetBulbSegment(110), .5f);
    }

    @Test
    public void aMissingTomorrowIsRecognisedSoItCanStayQuiet() {
        assertTrue(Logic.widgetTomorrowMissing(null));
        assertTrue(Logic.widgetTomorrowMissing(repeat('2', 48)));
        assertFalse(Logic.widgetTomorrowMissing(repeat('1', 48)));
        assertFalse(Logic.widgetTomorrowMissing(repeat('1', 24) + repeat('2', 24)));
    }

    @Test
    public void hoursOfAWindowStandInTheMiddleOfTheWholeWindow() {
        // the number is the length of all of it, wherever now is
        assertEquals(24f, Logic.barHoursCentre(0, 48), 0f);
        assertEquals(15f, Logic.barHoursCentre(10, 20), 0f);
    }

    @Test
    public void tomorrowGetsItsBarAsSoonAsItsScheduleExists() {
        Logic.WidgetLayout w = Logic.widgetLayout(300, 176, true);
        // the second bar takes the place of the line about tomorrow, the hours stay at the bottom
        assertEquals(w.barTop + w.barHeight + 2, w.tomorrowBarTop, .01f);
        assertEquals(w.tomorrowHeight - 2, w.tomorrowBarHeight, .01f);
        assertTrue(w.tomorrowBarHeight >= 12);
        assertEquals(176 - w.pad - w.labelHeight, w.tomorrowBarTop + w.tomorrowBarHeight, .01f);
    }

    @Test
    public void widgetPanesKeepTheKnownStartAndHonestFutureWhenNoChangeIsPublished() {
        Logic.Now n = Logic.now(repeat('1',96), OCT30, at(12,0), false);
        assertEquals(Arrays.asList("з 00:00", ""), Arrays.asList(Logic.widgetStart(n)));
        assertEquals(Arrays.asList("Сьогодні й завтра", "Без вимкнень", ""), Arrays.asList(Logic.widgetFuture(n)));
        n = Logic.now(repeat('1',48) + repeat('2',48), OCT30, at(12,0), false);
        assertEquals(Arrays.asList("Без вимкнень", "до 24:00", ""), Arrays.asList(Logic.widgetFuture(n)));
        n = Logic.now(repeat('2',96), OCT30, at(12,0), false);
        assertEquals(Arrays.asList("Далі", "Графіка немає", ""), Arrays.asList(Logic.widgetFuture(n)));
        n.since = "з 22:00 учора";
        assertEquals(Arrays.asList("з 22:00", "учора"), Arrays.asList(Logic.widgetStart(n)));
        n.since = "з 22:00 28.10";
        assertEquals(Arrays.asList("з 22:00", "28.10"), Arrays.asList(Logic.widgetStart(n)));
        n = Logic.now(repeat('0',96), OCT30, at(12,0), false);
        assertEquals(Arrays.asList("Далі", "Без змін", "до кінця графіка"), Arrays.asList(Logic.widgetFuture(n)));
    }

    @Test
    public void fourWeeksUseCompletedDaysAndPositiveDailyAverages() {
        java.util.Map<LocalDate,String> h = new java.util.HashMap<>();
        LocalDate today = LocalDate.of(2026, 11, 1);
        for (int i = 1; i <= 28; i++) h.put(today.minusDays(i), repeat('1', 36) + repeat('0', 12));
        // The repeated autumn hour is lit, so this day has 18 actual hours of light as well.
        h.put(LocalDate.of(2026, 10, 25), repeat('1', 34) + repeat('0', 14));
        h.put(today, repeat('0', 48)); // today is still changing; exclude it
        List<Logic.WeekStat> weeks = Logic.fourWeeks(h, today);
        assertEquals(4, weeks.size());
        assertEquals(LocalDate.of(2026,10,4), weeks.get(0).from);
        assertEquals(today.minusDays(1), weeks.get(3).to);
        for (Logic.WeekStat w : weeks) {
            assertEquals(7, w.known);
            assertEquals(1080, w.onMinutes);
            assertEquals(75, w.onPercent);
        }
        assertEquals(0, Logic.weekChange(weeks));
        h.put(today.minusDays(1), repeat('1',48));
        assertEquals(51, Logic.weekChange(Logic.fourWeeks(h,today)));
        h.put(today.minusDays(1), repeat('0',48));
        assertEquals(-154, Logic.weekChange(Logic.fourWeeks(h,today)));
    }

    @Test
    public void fourWeeksNeverTreatMissingOrPartialSchedulesAsZeroPower() {
        java.util.Map<LocalDate,String> h = new java.util.HashMap<>();
        LocalDate today = LocalDate.of(2027,1,2);
        for (int i = 1; i <= 28; i++) h.put(today.minusDays(i), repeat('1',48));
        h.remove(today.minusDays(2));
        h.put(today.minusDays(3), repeat('1',12) + repeat('2',36));
        List<Logic.WeekStat> weeks = Logic.fourWeeks(h,today);
        assertEquals(5, weeks.get(3).known);
        assertEquals(1440, weeks.get(3).onMinutes);
        assertEquals(100, weeks.get(3).onPercent);
        assertEquals(Integer.MIN_VALUE, Logic.weekChange(weeks));
        assertEquals(-1, Logic.fourWeeks(new java.util.HashMap<>(),today).get(0).onMinutes);
        h.put(today.minusDays(2), repeat('0',48));
        h.put(today.minusDays(3), repeat('1',46) + repeat('3',2));
        assertEquals(7, Logic.fourWeeks(h,today).get(3).known);
        assertEquals(Integer.MIN_VALUE, Logic.weekChange(Logic.fourWeeks(h,today)));
    }

    @Test
    public void daySummariesKeepHoursAndShareEvenWhenCompact() {
        assertEquals("18,5 год · 77%", Logic.daySummaries(repeat('1',37)+repeat('0',11)).get(2));
        assertEquals("0 год · 0%", Logic.daySummaries(repeat('0',48)).get(2));
        assertEquals("24 год · 100%", Logic.daySummaries(repeat('1',48)).get(2));
    }

    @Test
    public void wholeDayOfUnknownStatusesIsNotPublishedAndNotZeroPower() {
        Logic.Data d = new Logic.Data();
        java.util.Map<String, String> day = new java.util.HashMap<>();
        day.put("GPV1.1", repeat('2', 48));
        day.put("GPV2.1", repeat('2', 47) + '1');
        d.days.put(OCT30, day);
        assertNull(Logic.day(d, "GPV1.1", OCT30));
        assertEquals(repeat('2', 47) + '1', Logic.day(d, "GPV2.1", OCT30));
    }

    @Test
    public void zeroPowerReadsAsHoursLikeEveryOtherDay() {
        assertEquals("0 год світла · 0%", Logic.daySummaries(repeat('0', 48)).get(0));
        assertEquals("0 год", Logic.hoursMinutes(0));
        assertEquals("45 хв", Logic.hoursMinutes(45));
    }

    @Test
    public void barGapNarrowsOnlyWhenAHalfHourNumberWouldOtherwiseVanish() {
        assertEquals(10f, Logic.statGap(48, 10, 29, 3), 0.01f);   // roomy: as designed
        assertEquals(6f, Logic.statGap(35, 10, 29, 3), 0.01f);    // tight: the bar keeps the number
        assertEquals(3f, Logic.statGap(29, 10, 29, 3), 0.01f);    // never bars touching
    }

    @Test
    public void legendNamesMissingDataForAWeekWithoutAnyFullDay() {
        java.util.Map<LocalDate, String> h = new java.util.HashMap<>();
        for (int i = 1; i <= 28; i++) h.put(OCT30.minusDays(i), repeat('1', 48));
        assertFalse(Logic.weeksMissData(Logic.fourWeeks(h, OCT30)));
        for (int i = 22; i <= 28; i++) h.remove(OCT30.minusDays(i));
        assertTrue(Logic.weeksMissData(Logic.fourWeeks(h, OCT30)));
    }

    @Test
    public void anotherQueueIsAnotherHistory() {
        Logic.Place a = new Logic.Place();
        a.region = "kyiv_region"; a.group = "GPV1.1"; a.name = "Дім";
        Logic.Place b = new Logic.Place();
        b.region = "kyiv_region"; b.group = "GPV1.1"; b.name = "Дача";
        assertTrue(Logic.sameQueue(a, b));     // a new name keeps the history
        b.group = "GPV3.2";
        assertFalse(Logic.sameQueue(a, b));
        b.group = "GPV1.1"; b.region = "lvivska";
        assertFalse(Logic.sameQueue(a, b));
    }

    @Test
    public void largeWidgetIsLargeBeforeTheLauncherReportsItsCell() {
        assertEquals(Logic.W_FULL, Logic.widgetForm(Logic.widgetDefaultSize(true)[0], Logic.widgetDefaultSize(true)[1]));
        assertEquals(Logic.W_ROW, Logic.widgetForm(Logic.widgetDefaultSize(false)[0], Logic.widgetDefaultSize(false)[1]));
    }

    @Test
    public void spokenStateHasNoEmptyPauses() throws Exception {
        Logic.Now n = new Logic.Now();
        n.title = "Графіка немає"; n.hint = "Щойно обленерго його оприлюднить, він з'явиться тут";
        assertEquals("Зараз за графіком: Графіка немає. Щойно обленерго його оприлюднить, він з'явиться тут.", Logic.describeNow(n, ""));
        n = Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false);
        String spoken = Logic.describeNow(n, "через 2 год");
        assertTrue(spoken, spoken.startsWith("Зараз за графіком: " + n.title + " " + n.since + ", " + n.already + ". "));
        assertTrue(spoken, spoken.endsWith(". через 2 год."));
    }

    @Test
    public void onlyARealEventWithATimeIsShownBig() throws Exception {
        // a change with a clock: the big line of the card
        assertTrue(Logic.hintIsEvent(Logic.now(tl(TODAY_ONLY), OCT30, at(3, 0), false)));
        // statements about the schedule: a quiet line
        assertFalse(Logic.hintIsEvent(Logic.now(repeat('1', 48) + repeat('2', 48), OCT30, at(12, 0), false)));
        assertFalse(Logic.hintIsEvent(Logic.now(repeat('1', 96), OCT30, at(12, 0), false)));
        assertFalse(Logic.hintIsEvent(Logic.now(repeat('0', 96), OCT30, at(12, 0), false)));
        assertFalse(Logic.hintIsEvent(Logic.now(repeat('2', 96), OCT30, at(12, 0), false)));
        assertFalse(Logic.hintIsEvent(Logic.now(repeat('1', 96), OCT30, at(12, 0), true)));
    }

    @Test
    public void timePhrasesAreWhatPeopleSay() throws Exception {
        String tl = repeat('0', 20) + repeat('1', 76);
        assertEquals("менш ніж за хвилину", Logic.nextDetail(Logic.now(tl, OCT30, at(10, 0) - 30, false)));
        assertEquals("через 1 хв", Logic.nextDetail(Logic.now(tl, OCT30, at(10, 0) - 60, false)));
        assertEquals("щойно", Logic.now(tl, OCT30, at(10, 0) + 30, false).already);
        assertEquals("уже 1 хв", Logic.now(tl, OCT30, at(10, 1), false).already);
        assertEquals("1 день 3 год", Logic.waitText(86400 + 3 * 3600));
        assertEquals("2 дні 1 год", Logic.waitText(2 * 86400 + 3600));
        assertEquals("5 днів 1 год", Logic.waitText(5 * 86400 + 3600));
        assertEquals("11 днів 1 год", Logic.waitText(11 * 86400 + 3600));
        assertEquals("21 день 1 год", Logic.waitText(21 * 86400 + 3600));
        assertEquals("2 дні", Logic.waitText(2 * 86400 + 60));
    }

    @Test
    public void sharedPictureNamesTheSite() {
        assertEquals("Світлячок · abovsh.github.io/svitlyachok", Logic.SHARE_SIGNATURE);
    }

    private static boolean has(List<Logic.Label> l, int slot) {
        for (Logic.Label x : l) if (x.slot == slot) return true;
        return false;
    }

    private static int kind(List<Logic.Label> l, int slot) {
        for (Logic.Label x : l) if (x.slot == slot) return x.kind;
        return -99;
    }

    @Test public void missingHoursStayUnknown() throws Exception {
        String raw = feed("{\"" + D30 + "\":{\"GPV1.1\":{\"1\":\"no\"}}}");
        assertEquals("00" + repeat('2', 46), Logic.day(data(raw), "GPV1.1", OCT30));
    }
    @Test public void emptyHoursNeverMeanPower() throws Exception {
        assertNull(Logic.day(data(feed("{\"" + D30 + "\":{\"GPV1.1\":{}}}")), "GPV1.1", OCT30));
    }
    @Test public void emptyFeedCannotCreateFutureHistory() throws Exception {
        assertNull(Logic.day(data(feed("[]")), "GPV1.1", OCT30.plusDays(30)));
    }
    @Test public void internalGapHasAnExactBoundary() {
        Logic.Now n = Logic.now(repeat('1',20)+repeat('2',2)+repeat('1',26)+repeat('2',48), OCT30,at(9,0),false);
        assertEquals("до 10:00", n.big);
        assertEquals(Logic.UNKNOWN,n.next);
        assertEquals(Arrays.asList("Далі даних немає", "до 10:00", ""),Arrays.asList(Logic.widgetFuture(n)));
    }
    @Test public void anEndOfTheKnownHoursTomorrowIsCalledTomorrows() {
        Logic.Now n = Logic.now(repeat('1', 50) + repeat('2', 2) + repeat('1', 44), OCT30, at(20, 0), false);
        assertEquals(Arrays.asList("Далі даних немає", "до 01:00", "завтра"), Arrays.asList(Logic.widgetFuture(n)));
        assertTrue(Logic.heroDescription(n), Logic.heroDescription(n).contains("до 01:00 завтра"));
        Logic.Now gap = Logic.now(repeat('1', 46) + repeat('2', 6) + repeat('1', 44), OCT30, at(23, 20), false);
        assertTrue(Logic.heroDescription(gap), Logic.heroDescription(gap).contains("до 02:00 завтра"));
    }
    @Test public void overdueAdvanceReminderSurvivesUntilChange() throws Exception {
        Logic.Alerts a = new Logic.Alerts();a.leadOff=60;
        assertEquals(at(14,30),Logic.events(home(),tl(TODAY_ONLY),OCT30,at(14,20),a).get(0).change);
    }
    @Test public void midnightEventSurvivesTheBoundary() {
        Logic.Alerts a=new Logic.Alerts();a.leadOff=0;a.on=false;
        List<Logic.Event> events=Logic.events(home(),repeat('1',48)+repeat('0',48),OCT30,D31+1,a);
        assertEquals(1,events.size());assertEquals(D31,events.get(0).change);
    }
    @Test public void possibleOnlyPublicationKeepsUncertainty() throws Exception {
        String raw=feed("{\""+D31+"\":{\"GPV1.1\":{\"1\":\"maybe\"}}}");
        assertTrue(Logic.notes(home(),data(TODAY_ONLY),data(raw),at(19,0)).get(0).text.toLowerCase(java.util.Locale.ROOT).contains("можлив"));
    }
    @Test public void advanceReminderExpiresAtItsChange() throws Exception {
        Logic.Event e=Logic.events(home(),tl(TODAY_ONLY),OCT30,at(12,0),new Logic.Alerts()).get(0);
        assertEquals(e.change,Logic.eventText(e,tl(TODAY_ONLY),OCT30).until);
    }
    @Test public void lightNoticeGoesWithTheLightItToldOf() {
        String day = repeat('0', 12) + repeat('1', 1) + repeat('0', 83);
        assertEquals(at(6, 30), Logic.eventText(noticeEvent(Logic.Event.AT_ON, at(6, 0), 0), day, OCT30, at(6, 0)).until);
        day = repeat('0', 12) + repeat('1', 8) + repeat('0', 76);
        assertEquals(at(7, 0), Logic.eventText(noticeEvent(Logic.Event.AT_ON, at(6, 0), 0), day, OCT30, at(6, 0)).until);
    }
    @Test public void supportedRegionsIncludeCherkasyAndKharkiv() {
        assertEquals(23,Logic.regions().size());assertEquals("https://raw.githubusercontent.com/ABovsh/svitlyachok-data/main/data/chernivtsi.json",Logic.region("chernivtsi").urls[0]);assertTrue(Logic.region("cherkasy")!=null);assertTrue(Logic.region("kharkiv")!=null);
        assertEquals("Місто Київ",Logic.regions().get(0).name);assertEquals("kyiv",Logic.regions().get(0).id);
    }

    @Test public void kirovohradReadsTheOfficialChannelArchiveAfterIvanoFrankivsk() {
        Logic.Region k = Logic.region("kropyvnytskyi");
        assertEquals("Кіровоградська область", k.name);
        assertEquals("https://raw.githubusercontent.com/oldevnet/eos_ua/main/data/Kirovohradoblenerho.json", k.urls[0]);
        List<Logic.Region> all = Logic.regions();
        assertEquals("Івано-Франківська область", all.get(all.indexOf(k) - 1).name);
    }

    private static final String EOS = "https://raw.githubusercontent.com/oldevnet/eos_ua/main/data/";

    @Test public void mykolaivSumyVolynAndCekStandInTheListInAlphabeticalOrder() {
        List<String> names = new java.util.ArrayList<>();
        for (Logic.Region r : Logic.regions()) names.add(r.name.replace(" область", ""));
        assertEquals(Arrays.asList("Місто Київ", "Київська", "Вінницька", "Волинська", "Дніпропетровська",
                "Дніпропетровська (ЦЕК)", "Житомирська", "Закарпатська", "Запорізька", "Івано-Франківська",
                "Кіровоградська", "Львівська", "Миколаївська", "Одеська", "Полтавська", "Рівненська", "Сумська",
                "Тернопільська", "Харківська", "Хмельницька", "Черкаська", "Чернівецька", "Чернігівська"), names);
    }

    @Test public void sumyAndVolynComeFromEosUaWithTheCallCentresOfTheirSites() {
        Logic.Region mykolaiv = Logic.region("mykolaiv");
        Logic.Region sumy = Logic.region("sumy");
        Logic.Region volyn = Logic.region("lutsk");
        assertEquals(EOS + "Mykolaivoblenerho.json", mykolaiv.urls[1]);
        assertEquals(Arrays.asList(EOS + "Sumyoblenerho.json"), Arrays.asList(sumy.urls));
        assertEquals(Arrays.asList(EOS + "Volynoblenerho.json"), Arrays.asList(volyn.urls));
        assertEquals("https://off.energy.mk.ua/", mykolaiv.dso);
        assertEquals("https://www.soe.com.ua/", sumy.dso);
        assertEquals("https://energy.volyn.ua/spozhyvacham/perervy-u-elektropostachanni/hrafik-vidkliuchen/", volyn.dso);
        assertEquals("0 800 306 001", mykolaiv.phone);
        assertNull(sumy.phone);  // the site draws its contacts with a script: its help offers the site
        assertEquals("0 800 21 01 31", volyn.phone);
        for (Logic.Region r : new Logic.Region[] {mykolaiv, sumy, volyn}) assertFalse(r.id, r.notices());
    }

    @Test public void cekIsASecondOperatorOfDnipropetrovskWithItsOwnSiteAndQueues() {
        Logic.Region cek = Logic.region("dnipro_cek");
        assertEquals("Дніпропетровська область (ЦЕК)", cek.name);
        assertEquals(Arrays.asList("https://raw.githubusercontent.com/szheliab/DNIPRO_CEK_PARSER/main/out/cek.json"), Arrays.asList(cek.urls));
        assertEquals("https://cek.dp.ua/index.php/cpojivaham/pobutovi-spozhyvachi/viznachennya-chergy.html", cek.dso);
        assertEquals("0 800 300 015", cek.phone);
        assertFalse(cek.notices());
        assertEquals("Не знаєте свою чергу? Перевірте за адресою на сайті ЦЕК ›", Logic.queueHelp(cek));
        assertEquals("Сайт для Дніпропетровської області (ЦЕК) ›", Logic.helpSite(cek));
        assertEquals("Не знаєте свою чергу? Перевірте за адресою на сайті обленерго ›", Logic.queueHelp(Logic.region("dnipro")));
    }

    @Test public void chernivtsiReadsItsOwnCollectorFirstAndEosUaAsBackup() {
        assertEquals(Arrays.asList("https://raw.githubusercontent.com/ABovsh/svitlyachok-data/main/data/chernivtsi.json",
                EOS + "Chernivtsioblenerho.json"), Arrays.asList(Logic.region("chernivtsi").urls));
    }

    @Test public void chernivtsiBackupKeepsTheGroupNumbersOfThePlaces() throws Exception {
        String hours = "{\"1\":\"no\",\"2\":\"first\",\"3\":\"yes\",\"4\":\"yes\",\"5\":\"yes\",\"6\":\"yes\",\"7\":\"yes\",\"8\":\"yes\","
                + "\"9\":\"yes\",\"10\":\"yes\",\"11\":\"yes\",\"12\":\"yes\",\"13\":\"yes\",\"14\":\"yes\",\"15\":\"yes\",\"16\":\"yes\","
                + "\"17\":\"yes\",\"18\":\"yes\",\"19\":\"yes\",\"20\":\"yes\",\"21\":\"yes\",\"22\":\"yes\",\"23\":\"yes\",\"24\":\"yes\"}";
        long midnight = OCT30.atStartOfDay(Logic.KYIV).toEpochSecond();
        Logic.Data d = Logic.parse("{\"regionId\":\"chernivtsi\",\"fact\":{\"data\":{\"" + midnight + "\":{\"1\":" + hours + ",\"12\":" + hours + "}}}}");
        assertEquals(Arrays.asList("1", "12"), d.groups);
        assertEquals("000" + "1".repeat(45), Logic.day(d, "12", OCT30));
        assertTrue(Logic.defaultGroups("chernivtsi").containsAll(d.groups));
    }

    @Test public void everySourceStandsInItsPlace() {
        String first = "https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/";
        String twin = "https://raw.githubusercontent.com/osinniy/outage-data-ua-clean/main/data/";
        java.util.Map.of("kyiv", "kyiv.json", "kyiv_region", "kyiv-region.json", "dnipro", "dnipro.json", "odesa", "odesa.json").forEach((id, file) -> {
            assertEquals(Arrays.asList(first + file, twin + file), Arrays.asList(Logic.region(id).urls));
            assertTrue(Logic.region(id).twins());
        });
        // its former reserve shows no outages at all since 2026-12-19
        assertEquals(Arrays.asList("https://raw.githubusercontent.com/oldevnet/eos_ua/main/data/Vinnytsiaoblenerho.json"),
                Arrays.asList(Logic.region("vinnytsia").urls));
        for (String id : Arrays.asList("mykolaiv", "poltava", "ternopil")) {
            Logic.Region r = Logic.region(id);
            assertEquals(first + id + ".json", r.urls[0]);
            assertEquals(2, r.urls.length);
            assertFalse(r.twins() || r.notices() || r.steady());
            assertEquals("обленерго", Logic.noticeSource(id));
        }
    }

    @Test public void blockedNotificationsNameTheSwitchThatStopsThem() {
        Logic.Alerts both = Logic.alertsFrom(null, null, false);
        both.off = true; both.on = true; both.schedule(true);
        assertNull(Logic.blocked(both, false, false, false, false, false));
        Logic.Blocked app = Logic.blocked(both, true, false, false, false, false);
        assertEquals("Вимкнено в налаштуваннях телефона", app.reason);
        assertNull(app.channel);
        Logic.Blocked remind = Logic.blocked(both, false, true, false, false, false);
        assertEquals("Вимкнено «Перед вимкненням і увімкненням» у налаштуваннях телефона", remind.reason);
        assertEquals("remind", remind.channel);
        Logic.Alerts off = Logic.alertsFrom(null, null, false);
        off.off = true; off.on = false; off.schedule(false);
        assertEquals("Вимкнено «Перед вимкненням» у налаштуваннях телефона", Logic.blocked(off, false, true, false, false, false).reason);
        // a channel nobody here asked for stops nothing
        assertNull(Logic.blocked(off, false, false, false, false, true));
        Logic.Blocked schedule = Logic.blocked(both, false, false, false, false, true);
        assertEquals("Вимкнено «Графік і його зміни» у налаштуваннях телефона", schedule.reason);
        assertEquals("schedule", schedule.channel);
        assertEquals("Вимкнено «Уночі без звуку» у налаштуваннях телефона", Logic.blocked(both, false, false, true, true, false).reason);
        assertNull(Logic.blocked(both, false, false, true, false, false));   // quiet nights not chosen
        // two switches: the app page, where both are
        Logic.Blocked two = Logic.blocked(both, false, true, false, false, true);
        assertEquals("Вимкнено в налаштуваннях телефона", two.reason);
        assertNull(two.channel);
        Logic.Alerts none = Logic.alertsFrom(null, null, false);
        none.off = false; none.on = false; none.schedule(false);
        assertNull(Logic.blocked(none, true, true, true, true, true));
    }

    @Test public void theLastIntervalSaysWhereItEndsTomorrow() {
        String today = repeat('0', 18) + repeat('1', 13) + repeat('0', 8) + repeat('1', 9);
        assertEquals("світло є до 08:00 завтра", Logic.carryOver(today, repeat('1', 16) + repeat('0', 32)));
        assertEquals("світла немає до 02:30 завтра", Logic.carryOver(repeat('1', 40) + repeat('0', 8), repeat('0', 5) + repeat('1', 43)));
        assertEquals("світло є і весь завтрашній день", Logic.carryOver(today, repeat('1', 48)));
        assertNull(Logic.carryOver(today, repeat('0', 48)));     // the state changes at midnight
        assertNull(Logic.carryOver(today, null));                // tomorrow not published
        assertNull(Logic.carryOver(repeat('1', 44) + repeat('3', 4), repeat('3', 4) + repeat('1', 44)));
        assertNull(Logic.carryOver(today, repeat('2', 48)));
    }

    @Test public void shortcutsListThePlacesAndShareWhileThereIsRoom() {
        Logic.Place home = new Logic.Place(); home.id = "p1"; home.name = "Дім"; home.region = "kyiv_region"; home.group = "GPV1.1";
        Logic.Place work = new Logic.Place(); work.id = "p2"; work.name = "Черга 3.2"; work.region = "kyiv_region"; work.group = "GPV3.2";
        List<String[]> two = Logic.shortcuts(Arrays.asList(home, work));
        assertEquals(3, two.size());
        assertArrayEquals(new String[] {"place-p1", "Дім", "Дім · черга 1.1"}, two.get(0));
        assertArrayEquals(new String[] {"place-p2", "Черга 3.2", "Черга 3.2"}, two.get(1));   // named by its queue: said once
        assertArrayEquals(new String[] {"share", "Поділитися", "Поділитися графіком"}, two.get(2));
        List<String[]> four = Logic.shortcuts(Arrays.asList(home, work, home, work));
        assertEquals(4, four.size());                       // launchers often show no more than four
        for (String[] item : four) assertNotEquals("share", item[0]);
        assertTrue(Logic.shortcuts(java.util.Collections.emptyList()).isEmpty());
        // pinned on the home screen: one of a deleted place goes off, others and "share" stay
        assertEquals(Arrays.asList("place-p9"), Logic.goneShortcuts(Arrays.asList("place-p1", "place-p9", "share"), Arrays.asList(home, work)));
    }

    @Test public void aSpokenDayTellsWhichWayAPossibleSwitchGoes() {
        LocalDate day = LocalDate.of(2026, 11, 20);
        String afterOutage = repeat('1', 22) + "00" + "33" + repeat('1', 22);
        assertEquals("Сьогодні: без світла 11:00 – 12:00; можливе увімкнення 12:00 – 13:00",
                Logic.describe("Сьогодні", afterOutage, day, java.util.Map.of()));
        String both = afterOutage.substring(0, 40) + "33" + repeat('1', 6);
        assertEquals("Сьогодні: без світла 11:00 – 12:00; можливе увімкнення 12:00 – 13:00; можливе вимкнення 20:00 – 21:00",
                Logic.describe("Сьогодні", both, day, java.util.Map.of()));
        // from midnight on, the evening before decides
        String morning = "33" + repeat('1', 46);
        assertEquals("Завтра: без вимкнень; можливе увімкнення 00:00 – 01:00",
                Logic.describe("Завтра", morning, day, java.util.Map.of(day.minusDays(1), repeat('1', 46) + "00")));
        assertEquals("Завтра: без вимкнень; можливе вимкнення 00:00 – 01:00",
                Logic.describe("Завтра", morning, day, java.util.Map.of(day.minusDays(1), repeat('1', 48))));
    }

    @Test public void aCancelledEmergencyIsCalm() {
        for (String calm : Arrays.asList("Екстрені відключення скасували.", "Обленерго скасувало екстрені відключення.",
                "Екстрені відключення завершили о 14:00."))
            assertEquals(calm, Logic.NOTICE_CALM, Logic.noticeLevel(calm));
        for (String on : Arrays.asList("Діють екстрені відключення.", "Екстрені відключення скасують о 20:00.",
                "Екстрені відключення завершаться о 20:00."))
            assertEquals(on, Logic.NOTICE_EMERGENCY, Logic.noticeLevel(on));
    }

    /** A change of yesterday stayed in the shade; a notice of two days lives as long as the later one. */
    @Test public void aChangeGoesWithTheLastDayItTellsOf() {
        String cut = repeat('1', 40) + repeat('0', 8);
        Logic.Note today = change(repeat('1', 48), cut, 0, true);
        Logic.Note tomorrow = change(repeat('1', 48), cut, 0, false);
        assertEquals(at(24, 0), Logic.scheduleNotice(home(), List.of(today)).until);
        assertEquals(at(48, 0), Logic.scheduleNotice(home(), List.of(today, tomorrow)).until);
    }

    @Test public void helpStatesTheFactsBeforeTheAdvice() {
        Logic.Place p = new Logic.Place(); p.id = "p1"; p.name = "Робота"; p.region = "kyiv_region"; p.group = "GPV3.2";
        Logic.Now on = new Logic.Now(); on.state = Logic.ON; on.big = "до 15:30"; on.since = "з 09:00";
        long now = at(13, 0);
        List<String[]> fresh = Logic.helpFacts(on, p, Logic.NOTICE_NONE, now - 600, now - 3600, null, now);
        assertArrayEquals(new String[] {"on", "За графіком світло є до 15:30", "черга 3.2 · з 09:00"}, fresh.get(0));
        assertArrayEquals(new String[] {"fresh", "Графік свіжий", "перевірено 12:50 · отримано 12:00"}, fresh.get(1));
        assertArrayEquals(new String[] {"calm", "Екстрені відключення не оголошено", "на сайті обленерго"}, fresh.get(2));
        // beside an old schedule "no emergency was announced" would be as old
        String[] old = {"stale", "Графік не оновлюється з 09:12", "останній отримано о 08:40"};
        List<String[]> stale = Logic.helpFacts(on, p, Logic.NOTICE_CALM, now - 600, 0, old, now);
        assertEquals(2, stale.size());
        assertArrayEquals(old, stale.get(1));
        List<String[]> grave = Logic.helpFacts(on, p, Logic.NOTICE_EMERGENCY, now - 600, 0, old, now);
        assertArrayEquals(new String[] {"emergency", "Діють екстрені відключення", "за повідомленням обленерго"}, grave.get(2));
        // a region whose source has no notices: no claim about emergencies at all
        assertEquals(2, Logic.helpFacts(on, p, Logic.NOTICE_UNTOLD, now - 600, 0, null, now).size());
        Logic.Now off = new Logic.Now(); off.state = Logic.OFF; off.big = "до 18:00"; off.since = "";
        assertArrayEquals(new String[] {"off", "За графіком світла немає до 18:00", "черга 3.2"}, Logic.helpFacts(off, p, Logic.NOTICE_UNTOLD, now, 0, null, now).get(0));
        off.big = "до 08:00"; off.tomorrow = true;  // both lines of the panel name the day
        assertEquals("За графіком світла немає до 08:00 завтра", Logic.helpFacts(off, p, Logic.NOTICE_UNTOLD, now, 0, null, now).get(0)[1]);
        assertEquals("Світло можуть вимкнути будь-коли до 08:00 завтра.", Logic.helpNote(off));
        Logic.Now none = new Logic.Now(); none.big = Logic.NO_SCHEDULE;
        assertEquals("Графіка для цієї черги немає", Logic.helpFacts(none, p, Logic.NOTICE_UNTOLD, now, 0, null, now).get(0)[1]);
    }

    @Test public void callCentreNumbersComeOnlyFromTheOfficialSites() {
        assertEquals("0 800 30 95 95", Logic.region("vinnytsia").phone);
        assertEquals("0 800 210 310", Logic.region("chernihiv").phone);
        assertNull(Logic.region("kyiv").phone);          // not confirmed on the site: the site button stays
        assertEquals("tel:0800309595", Logic.dialUri(Logic.region("vinnytsia").phone));
        int with = 0;
        for (Logic.Region r : Logic.regions()) if (r.phone != null) with++;
        assertEquals(16, with);
    }

    /** The texts agreed on 2026-12-08 (round mockups, diff.py): eleven ways a schedule changes. */
    @Test public void aChangeIsToldAsWhatHappensThenEachRangeAndTheLight() {
        check("000000000000000000111111111111100000000111111111", "000000000000000000111111111111110000000011111111", 26, true, "1 зміна", "🔴 16:00\u00a0–\u00a020:00 · було 15:30\u00a0–\u00a019:30\n", "46%, як і було");
        check("000000000000000000111111111111100000000111111111", "000000000000000000111111111111100000000000011111", 26, true, "1 зміна", "Додано вимкнення", "−2 год");
        check("000000000000000000111111111111100000000111111111", "000000000000000000111111111111100000000111110000", 26, true, "1 зміна", "Додано вимкнення", "−2 год");
        check("000000000000000000111111111111100000000111111111", "000000000000000000111111111111111111111111111111", 26, true, "1 зміна", "Додано світло", "+4 год");
        check("111111111111111100000011111111111111000000111111", "111111111111111111000000111111111111000000001111", 0, false, "2 зміни", "21:00\u00a0–\u00a022:00", "17 год · 71% · −1 год");
        check("111111111111000000111111111100000011111111111111", "111111111111110000001111111100000000111111110000", 0, false, "3 зміни", "17:00\u00a0–\u00a018:00", "15 год · 63% · −3 год");
        check("000000111111111100000011111111110000001111111111", "111111110000001111000011111111000000111111000011", 0, false, " змін", "21:00\u00a0–\u00a023:00", "14 год · 58% · −1 год");
        check("111111111111111111111111000000001111111111111111", "111111111111111111111111000000000000111111111111", 26, true, "1 зміна", "Додано вимкнення", "−2 год");
        check("111111111111111100000000000011111111111111111111", "111111111111111100001111000011111111111111111111", 0, false, "1 зміна", "Додано світло", "20 год · 83% · +2 год");
        check("111111111111111111111111111111111111333311111111", "111111111111111111111111111111111111000011111111", 26, true, "1 зміна", "Раніше було можливим", "22 год · 92%");
        check("111111111111111100000000111111111111111111111111", "111111111111111111111111111100000000111111111111", 0, false, "2 зміни", "14:00\u00a0–\u00a018:00", "20 год · 83%, як і було");
        assertFalse(Logic.outagesChanged(repeat('1', 48), repeat('1', 47) + "2", 0));
        assertFalse(Logic.outagesChanged(repeat('0', 4) + repeat('1', 44), repeat('0', 6) + repeat('1', 42), 26));
    }

    private static Logic.Note change(String old, String neu, int from, boolean today) {
        Logic.Note n = new Logic.Note();
        n.today = today;
        n.day = OCT30.plusDays(today ? 0 : 1).toString();
        n.key = neu;
        n.from = from;
        assertTrue(Logic.told(n, home(), old));
        return n;
    }

    private static void check(String old, String neu, int from, boolean today, String brief, String line, String total) {
        Logic.Note note = change(old, neu, from, today);
        Logic.Notice n = Logic.scheduleNotice(home(), List.of(note));
        assertEquals("Графік змінено", n.title);
        assertTrue(n.brief, n.brief.contains(brief));
        assertTrue(n.text, n.text.contains(line));
        assertTrue(n.text, n.text.endsWith(total));
    }

    /** A cancelled outage reads verb first, as an added one; the short form of a long name too. */
    @Test public void aCancelledHalfHourReadsVerbFirstAndALongNameKeepsTheScheme() throws Exception {
        Logic.Place place = home();
        place.name = "МайстерняВеликогоБудинку";
        Logic.Note change = new Logic.Note();
        change.today = true; change.day = OCT30.toString();
        change.key = repeat('1', 24) + "1" + repeat('1', 23);
        String before = repeat('1', 24) + "0" + repeat('1', 23);
        assertTrue(Logic.told(change, place, before));
        Logic.Notice notice = Logic.scheduleNotice(place, List.of(change));
        assertTrue(notice.text, notice.text.contains("12:00\u00a0–\u00a012:30 · Додано світло"));
        assertEquals("МайстерняВеликогоБудинку\n30.10 · 1 зміна · Світла на 30 хв більше", notice.brief);
    }

    @Test public void aNotificationListsEachChangeOnceAndTotalsTheSameHours() throws Exception {
        Logic.Place place = home();
        Logic.Note change = new Logic.Note();
        change.today = true; change.day = OCT30.toString();
        change.from = 2;  // 01:22, comparing the schedule from the current half hour
        change.key = "00" + repeat('1', 18) + repeat('0', 14) + repeat('1', 6) + "00011111";
        String before = repeat('0', 9) + repeat('1', 13) + repeat('0', 12) + repeat('1', 6) + "00011111";
        assertTrue(Logic.told(change, place, before));
        Logic.Notice notice = Logic.scheduleNotice(place, List.of(change));
        assertEquals("Дім · 30.10 · 2 зміни\nСвітла на 2 год 30 хв більше", notice.brief);
        assertEquals("""
                📍 Дім
                30 жовтня · 2 зміни
                🟢 01:00\u00a0–\u00a004:30 · Додано світло
                🔴 10:00\u00a0–\u00a011:00 · Додано вимкнення
                ⚡ Світло 14 год 30 хв · 60% · +2 год 30 хв""", notice.text);

        Logic.Note published = Logic.notes(place, data(TODAY_ONLY), data(WITH_TOMORROW), at(1, 22)).get(0);
        Logic.Notice mixed = Logic.scheduleNotice(place, List.of(change, published));
        assertEquals("Оновлення графіка", mixed.title);
        assertTrue(mixed.text, mixed.text.contains("31 жовтня · опубліковано"));
        assertTrue(mixed.text.endsWith("🔴 00:00\u00a0–\u00a002:00 · 2 год\n🔴 20:00\u00a0–\u00a022:00 · 2 год\n⚡ Світло 20 год · 83%"));

        Logic.Data oldSchedule = new Logic.Data();
        Logic.Data newSchedule = new Logic.Data();
        LocalDate nextDay = OCT30.plusDays(1);
        oldSchedule.days.put(nextDay, java.util.Map.of(place.group, before));
        newSchedule.days.put(nextDay, java.util.Map.of(place.group, change.key));
        assertFalse(Logic.notes(place, oldSchedule, newSchedule, at(23, 59)).get(0).today);
        Logic.Note atMidnight = Logic.notes(place, oldSchedule, newSchedule, at(23, 59) + 60).get(0);
        assertTrue(atMidnight.today);
        assertEquals(0, atMidnight.from);

        String earlier = repeat('1', 30) + repeat('0', 10) + repeat('1', 8);
        String later = repeat('1', 32) + repeat('0', 8) + repeat('1', 8);
        int afternoon = Logic.index(OCT30, at(14, 54));
        assertEquals("🟢 15:00\u00a0–\u00a016:00 · Додано світло\n⚡ Світло 20 год · 83% · +1 год",
                change(earlier, later, afternoon, true).lines);
    }

    @Test public void possibleAndUnknownHoursNeverBecomeCertainInChangeNotices() {
        String on = repeat('1', 48);
        String possible = "331111".repeat(4) + repeat('1', 24);
        Logic.Note rewritten = change(on, possible, 0, false);
        assertEquals("4 зміни\nЄ можливі вимкнення", rewritten.summary);
        assertTrue(rewritten.lines.contains("🟠 03:00\u00a0–\u00a004:00 · Можливе вимкнення"));
        assertFalse(rewritten.lines.contains("%"));
        String off = repeat('0', 4) + repeat('1', 44);
        String partial = repeat('2', 4) + repeat('1', 44);
        assertFalse(Logic.outagesChanged(off, partial, 0));
        String anotherOutage = partial.substring(0, 8) + "00" + partial.substring(10);
        Logic.Note known = change(off, anotherOutage, 0, true);
        assertEquals("1 зміна\nБракує даних для порівняння", known.summary);
        assertEquals("Бракує даних для порівняння", known.display.balance);
        assertFalse(Logic.changedSlots(off, anotherOutage, 0)[0]);
        String oldPossible = "113333" + repeat('1', 42);
        String newPossible = "11113333" + repeat('1', 40);
        assertTrue(change(oldPossible, newPossible, 0, false).lines.contains("Додано світло"));
        assertEquals("2 зміни\nЄ можливі вимкнення", change(off, newPossible, 0, false).summary);
    }

    @Test public void possibleRestorationAndImmediateOnHaveUnambiguousHeadings() {
        String tl = "0".repeat(12) + "3".repeat(2) + "1".repeat(34);
        Logic.Event event = noticeEvent(Logic.Event.AT_ON, at(6, 0), 0);
        assertEquals("🕒 06:00\u00a0–\u00a007:00 · До 1 год світла", Logic.eventText(event, tl, OCT30).text);
        event.name = "Квартира батьків у Києві";
        Logic.Notice n = Logic.eventText(event, tl.replace('3', '1'), OCT30);
        assertEquals("🟢 Увімкнення світла", n.title);
        assertTrue(n.brief.startsWith(event.name + "\n"));
        assertTrue(n.text.contains("🕒 06:00\u00a0–\u00a024:00 · 18 год світла\nГрафік на завтра ще не опубліковано"));
    }

    @Test public void bothDaysAndMidnightKeepIndependentTotals() {
        String on = "1".repeat(48);
        Logic.Note first = change(on, "1".repeat(44) + "0000", 26, true);
        Logic.Note last = change(on, "000" + "1".repeat(45), 0, false);
        assertEquals("30.10 22:00 — 31.10 01:30", Logic.overnight(first.display, last.display));
        Logic.Notice pair = Logic.scheduleNotice(home(), List.of(first, last));
        assertTrue(pair.text.contains("⚡ Світло 22 год · 92% · −2 год"));
        assertTrue(pair.text.endsWith("⚡ Світло 22 год 30 хв · 94% · −1 год 30 хв"));
        String snapshot = Logic.changedRecord(first, at(13,0)) + "\n" + Logic.changedRecord(last, at(13,0));
        Logic.Changed both = Logic.notifiedChange(snapshot, at(14,0));
        assertEquals(last.day, both.next.day);
        assertEquals(last.day, Logic.notifiedChange(snapshot, D31 + 60).day);
        assertEquals("22:00–24:00", both.display.rows.get(0).label());
        assertEquals("Ще 1 год без світла", change("1".repeat(44)+"0011", first.key, 0, true).display.rows.get(0).action);
    }

    /** 2026-12-09: the notification carries its change; it opens for today and tomorrow only. */
    @Test public void aNotifiedChangeOpensForTodayAndTomorrowOnly() {
        java.time.LocalDate today = java.time.LocalDate.of(2026, 12, 9);
        long now = today.atTime(15, 0).atZone(Logic.KYIV).toEpochSecond();
        String a = "0".repeat(20) + "1".repeat(28), b = "0".repeat(22) + "1".repeat(26);
        Logic.Changed c = Logic.notifiedChange(today + "|" + a + "|" + b + "|" + (now - 600) + "|20", now);
        assertTrue(c != null && c.day.equals(today.toString()) && c.old.equals(a) && c.neu.equals(b) && c.from == 20);
        assertNotNull("tomorrow, told yesterday evening", Logic.notifiedChange(today.plusDays(1) + "|" + a + "|" + b + "|" + (now - 80_000) + "|20", now));
        assertNull("a day gone", Logic.notifiedChange(today.minusDays(1) + "|" + a + "|" + b + "|" + (now - 90_000) + "|20", now));
        assertNull("not yet told", Logic.notifiedChange(today + "|" + a + "|" + b + "|" + (now + 600) + "|20", now));
        assertNull(Logic.notifiedChange("2026-12-09", now));
        assertNull(Logic.notifiedChange(null, now));
        assertNull(Logic.notifiedChange("x|" + a + "|" + b + "|1|20", now));
    }

    @Test public void onlyTheHalfHoursWhoseStateChangedAreHighlighted() {
        String old = repeat('0', 18) + repeat('1', 13) + repeat('0', 8) + repeat('1', 9);
        // the outage longer by two hours: 19:30–21:30 only, the rest of it stays as it was
        boolean[] longer = Logic.changedSlots(old, repeat('0', 18) + repeat('1', 13) + repeat('0', 12) + repeat('1', 5), 26);
        StringBuilder on = new StringBuilder();
        for (int i = 0; i < 48; i++) if (longer[i]) on.append(i).append(' ');
        assertEquals("39 40 41 42 ", on.toString());
        // moved by half an hour: two half hours, one became light, one dark
        boolean[] moved = Logic.changedSlots(old, repeat('0', 18) + repeat('1', 14) + repeat('0', 8) + repeat('1', 8), 26);
        int count = 0;
        for (boolean b : moved) if (b) count++;
        assertEquals(2, count);
        assertTrue(moved[31] && moved[39]);
        // before `from` nothing is a change: the past is not compared
        assertFalse(Logic.changedSlots(repeat('1', 48), repeat('0', 48), 26)[25]);
        assertFalse(Logic.changedSlots(repeat('1', 48), repeat('2', 48), 0)[10]);
    }

    @Test public void aChangeIsToldAgainstTheDayLastToldAndLivesUntilItsDayEnds() {
        Logic.Place p = home();
        String told = repeat('0', 18) + repeat('1', 13) + repeat('0', 8) + repeat('1', 9);
        String now = repeat('0', 18) + repeat('1', 14) + repeat('0', 8) + repeat('1', 8);
        Logic.Note n = new Logic.Note();
        n.key = now; n.today = true; n.from = 26; n.day = OCT30.toString();
        assertTrue(Logic.told(n, p, told));
        assertEquals("Графік змінено", n.title);
        assertEquals("Дім · 30.10 · 1 зміна\nСвітла стільки ж", n.text);
        assertFalse(Logic.told(n, p, now));                      // as told before: nothing new
        assertEquals(told, Logic.toldDay(Logic.rememberNote("", OCT30.toString(), told), OCT30.toString()));
        assertNull(Logic.toldDay("", OCT30.toString()));

        Logic.told(n, p, told);
        String raw = Logic.changedRecord(n, at(12, 40));
        Logic.Changed c = Logic.changed(raw, OCT30, at(18, 0));
        assertEquals(told, c.old);
        assertEquals(now, c.neu);
        assertEquals("змінено 12:40 ›", Logic.changedLine(c));
        assertNull(Logic.changed(raw, OCT30.plusDays(1), at(18, 0)));      // another day's section
        assertNull(Logic.changed(raw, OCT30, at(23, 59) + 120));          // the day it came on is over
        assertNull(Logic.changed("", OCT30, at(18, 0)));
    }

    @Test public void todayAndTomorrowChangedInOneNotification() {
        Logic.Place p = home();
        Logic.Note today = new Logic.Note();
        today.key = repeat('0', 18) + repeat('1', 14) + repeat('0', 8) + repeat('1', 8); today.today = true; today.from = 26; today.day = "2026-10-30";
        Logic.told(today, p, repeat('0', 18) + repeat('1', 13) + repeat('0', 8) + repeat('1', 9));
        Logic.Note tomorrow = new Logic.Note();
        tomorrow.key = repeat('1', 18) + repeat('0', 6) + repeat('1', 12) + repeat('0', 8) + repeat('1', 4); tomorrow.day = "2026-10-31";
        Logic.told(tomorrow, p, repeat('1', 16) + repeat('0', 6) + repeat('1', 14) + repeat('0', 6) + repeat('1', 6));
        Logic.Notice n = Logic.scheduleNotice(p, Arrays.asList(today, tomorrow));
        assertEquals("Графік змінено", n.title);
        assertEquals("Дім · 30.10 · 1 зміна · стільки ж\n31.10 · 2 зміни · −1 год", n.brief);
        assertEquals("""
                📍 Дім
                30 жовтня · 1 зміна
                🔴 16:00\u00a0–\u00a020:00 · було 15:30\u00a0–\u00a019:30
                ⚡ Світло 11 год · 46%, як і було

                31 жовтня · 2 зміни
                🔴 09:00\u00a0–\u00a012:00 · було 08:00\u00a0–\u00a011:00
                🔴 21:00\u00a0–\u00a022:00 · Додано вимкнення
                ⚡ Світло 17 год · 71% · −1 год""", n.text);
        assertEquals("2026-10-30", n.changeDay);
        Logic.Notice one = Logic.scheduleNotice(p, Arrays.asList(tomorrow));
        assertEquals("Графік змінено", one.title);
        assertEquals("Дім · 31.10 · 2 зміни\nСвітла на 1 год менше", one.brief);
        assertEquals("📍 Дім\n" + n.text.substring(n.text.indexOf("31 жовтня")), one.text);
    }

    @Test public void aDayWhoseOutagesStayTheSameIsNotAChange() {
        String day = repeat('1', 28) + repeat('0', 8) + repeat('1', 12);
        // a slot that only became known or unknown moves no outage
        assertFalse(Logic.outagesChanged(day, repeat('1', 28) + repeat('0', 8) + repeat('2', 12), 0));
        assertFalse(Logic.outagesChanged(day, day, 0));
        // a real move, a possible outage, an outage ahead that appeared
        assertTrue(Logic.outagesChanged(day, repeat('1', 30) + repeat('0', 8) + repeat('1', 10), 0));
        assertTrue(Logic.outagesChanged(day, repeat('1', 28) + repeat('3', 8) + repeat('1', 12), 0));
        // a change in what has already passed says nothing
        assertFalse(Logic.outagesChanged(repeat('0', 4) + repeat('1', 44), repeat('1', 48), 10));
    }

    @Test public void theSameNoticeForTheSameDayIsNotRepeated() {
        String memory = Logic.rememberNote("", "2026-10-30", "Дім · 1 вимкнення: 14:00 – 18:00");
        assertTrue(Logic.noteSeen(memory, "2026-10-30", "Дім · 1 вимкнення: 14:00 – 18:00"));
        assertFalse(Logic.noteSeen(memory, "2026-10-31", "Дім · 1 вимкнення: 14:00 – 18:00"));
        assertFalse(Logic.noteSeen(memory, "2026-10-30", "Дім · 2 вимкнення"));
        // only the newest notice of a day and the two latest days are kept
        memory = Logic.rememberNote(memory, "2026-10-30", "інше");
        assertFalse(Logic.noteSeen(memory, "2026-10-30", "Дім · 1 вимкнення: 14:00 – 18:00"));
        memory = Logic.rememberNote(Logic.rememberNote(memory, "2026-10-31", "а"), "2026-11-01", "б");
        assertFalse(Logic.noteSeen(memory, "2026-10-30", "інше"));
        assertTrue(Logic.noteSeen(memory, "2026-10-31", "а"));
    }

    @Test public void queuesGoInTheOrderPeopleCount() throws Exception {
        String hours=HOURS_11;
        Logic.Data d=Logic.parse("{\"fact\":{\"data\":{\""+D30+"\":{\"GPV10.1\":"+hours+",\"GPV2.1\":"+hours+",\"GPV1.2\":"+hours+",\"GPV1.1\":"+hours+"}}}}");
        assertEquals(Arrays.asList("GPV1.1","GPV1.2","GPV2.1","GPV10.1"),d.groups);
    }

    @Test public void liveNewRegionFixturesParse() throws Exception {
        for (String region : new String[] {"cherkasy","kharkiv","kyiv"}) {
            try (java.io.InputStream input=getClass().getResourceAsStream("/"+region+".json")) {
                assertTrue(input!=null);
                Logic.Data d=Logic.parse(new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
                assertTrue(!d.days.isEmpty());assertTrue(!d.groups.isEmpty());
                assertEquals(48,Logic.day(d,d.groups.get(0),Logic.latestDay(d)).length());
            }
        }
    }
    @Test public void emptyFeedExpiresAtFortyEightHours() throws Exception {
        Logic.Data d=data(feed("[]"));
        assertTrue(Logic.noneFresh(d,D30+48*3600));assertFalse(Logic.noneFresh(d,D30+48*3600+1));
        assertTrue(Logic.validAt(d,D30+100).none);assertFalse(Logic.validAt(d,D30+49*3600).none);
        assertNull(Logic.day(Logic.validAt(d,D30+49*3600),"GPV1.1",OCT30.plusDays(2)));
    }
    @Test public void primaryStaleDataNeverHidesCurrentFallback() throws Exception {
        Logic.Data current=data(TODAY_ONLY),old=data(TODAY_ONLY.replace(String.valueOf(D30),String.valueOf(D30-86400*300L)));
        assertTrue(Logic.currentData(current,at(12,0)));assertFalse(Logic.currentData(old,at(12,0)));
        assertTrue(Logic.preferData(current,old,at(12,0)));assertFalse(Logic.preferData(old,current,at(12,0)));
    }
    @Test public void sourceTimesAcceptIsoSecondsAndMilliseconds() {
        assertEquals(D30,Logic.sourceTime("2026-10-29T22:00:00Z"));
        assertEquals(D30,Logic.sourceTime(String.valueOf(D30)));assertEquals(D30,Logic.sourceTime(String.valueOf(D30*1000)));
        assertEquals(0,Logic.sourceTime("bad"));
    }
    @Test public void oldTimezoneDatabaseUsesKyivAlias() {
        assertEquals(java.time.ZoneId.of("Europe/Kiev"),Logic.kyivZone(id -> {
            if (id.equals("Europe/Kyiv")) throw new java.time.DateTimeException("old database");
            return java.time.ZoneId.of(id);
        }));
    }
    @Test public void springMissingWallTimeDoesNotCreateAnAlarm() {
        LocalDate spring=LocalDate.of(2027,3,28);
        assertEquals(-1,Logic.slotStart(spring,6));assertEquals(-1,Logic.slotStart(spring,7));
        assertTrue(Logic.slotStart(spring,8)>Logic.slotStart(spring,5));
    }

    @Test public void springJumpUsesFirstRealStateAfterTheGap() {
        LocalDate day=LocalDate.of(2027,3,28);
        long now=day.atTime(2,45).atZone(Logic.KYIV).toEpochSecond();
        String tl=repeat('1',6)+repeat('0',42)+repeat('1',48);
        Logic.Alerts a=new Logic.Alerts();a.leadOff=0;a.on=false;
        assertEquals(day.atTime(4,0).atZone(Logic.KYIV).toEpochSecond(),Logic.events(home(),tl,day,now,a).get(0).change);
        assertEquals("до 04:00",Logic.now(tl,day,now,false).big);
    }

    @Test
    public void tileLineKeepsOneShortForm() {
        Logic.Now n = new Logic.Now();
        n.state = Logic.OFF;
        n.title = "Світла немає";
        n.big = "до кінця дня";
        assertEquals("Немає до 24:00", Logic.tileLine(n));
        n.big = "до 08:00"; n.tomorrow = true;
        assertEquals("Немає до 08:00 завтра", Logic.tileLine(n));
        n.state = Logic.ON;
        n.big = "до 06:30";
        assertEquals("Є до 06:30 завтра", Logic.tileLine(n));
    }

    @Test
    public void numberOfTheRunUnderNowIsActive() {
        assertTrue(Logic.barHoursActive(10, 20, 10f));
        assertTrue(Logic.barHoursActive(10, 20, 19.5f));
        assertFalse(Logic.barHoursActive(10, 20, 20f));
        assertFalse(Logic.barHoursActive(10, 20, 9.5f));
        assertFalse(Logic.barHoursActive(10, 20, -1f));
    }

    @Test
    public void alertsLabelSaysWhenThePlaceHasNone() {
        Logic.Alerts a = new Logic.Alerts();
        assertEquals("Сповіщення", Logic.alertsLabel(a));
        a.off = false;
        a.on = false;
        assertEquals("Без сповіщень", Logic.alertsLabel(a));
        a.tomorrow = true;
        assertEquals("Сповіщення", Logic.alertsLabel(a));
    }

    @Test
    public void widgetGlowsFromEachEdge() {
        int red = 0xFF4B2B37;
        int green = 0xFF1A4334;
        int card = 0xFF172428;
        assertEquals(red, Logic.widgetGlow(red, green, card, .33f, 0f));
        assertEquals(green, Logic.widgetGlow(red, green, card, .33f, 1f));
        assertEquals(red, Logic.widgetGlow(red, red, card, .33f, .33f));  // one state: one colour
        int middle = Logic.widgetGlow(red, green, card, .33f, .33f);
        int gap = Math.abs(((middle >> 16) & 0xFF) - 0x17);
        assertTrue("the middle stays near the card: " + gap, gap < 8);
    }

    @Test
    public void rightOfTheWidgetShowsWhatComesNext() {
        Logic.Now n = new Logic.Now();
        n.state = Logic.ON;
        n.next = Logic.OFF;
        assertEquals(Logic.OFF, Logic.widgetRightState(n, "16:00"));
        n.next = Logic.UNKNOWN;
        assertEquals(Logic.ON, Logic.widgetRightState(n, "Без вимкнень"));
        assertEquals(Logic.ON, Logic.widgetRightState(n, "Без змін"));
        assertEquals(Logic.UNKNOWN, Logic.widgetRightState(n, "Графіка ще немає"));
    }

    @Test
    public void wordsInsteadOfAClockStandAtEqualDistances() {
        // caps .74: name 20, event 10, value 20 in a block of 67: 30 free, half of it above the event
        assertEquals(29.8f, Logic.widgetEventTop(67f, 20f, 10f, 20f), .01f);
    }

    @Test
    public void kyivQueueIsFoundOnASiteThatShowsIt() {
        Logic.Region kyiv = null;
        Logic.Region other = null;
        for (Logic.Region r : Logic.regions()) {
            if (r.id.equals("kyiv")) kyiv = r;
            if (r.id.equals("kyiv_region")) other = r;
        }
        assertEquals("https://bezsvitla.com.ua/kyiv#street-search-widget", kyiv.dso);
        assertEquals("Не знаєте свою чергу? Знайдіть її за адресою на сайті «Без світла» ›", Logic.queueHelp(kyiv));
        assertEquals("Не знаєте свою чергу? Перевірте за адресою на сайті обленерго ›", Logic.queueHelp(other));
    }

    private static Logic.Place place(String id, String name, String region, String group) {
        Logic.Place p = new Logic.Place();
        p.id = id;
        p.name = name;
        p.region = region;
        p.group = group;
        return p;
    }

    @Test
    public void aQueueOfARegionCanBeAddedOnlyOnce() {
        Logic.Place home = place("a", "Дім", "kyiv_region", "GPV3.1");
        List<Logic.Place> places = Arrays.asList(home, place("b", "Дача", "kyiv", "GPV3.1"));
        assertEquals(home, Logic.duplicateOf(places, place("n", "Дім", "kyiv_region", "GPV3.1"), null));
        assertEquals(home, Logic.duplicateOf(places, place("n", "Батьки", "kyiv_region", "GPV3.1"), null));
        assertNull(Logic.duplicateOf(places, place("n", "Батьки", "kyiv_region", "GPV3.2"), null));
        assertNull(Logic.duplicateOf(places, place("n", "Батьки", "odesa", "GPV3.1"), null));
    }

    @Test
    public void editingAPlaceIsNotADuplicateOfItself() {
        Logic.Place home = place("a", "Дім", "kyiv_region", "GPV3.1");
        Logic.Place other = place("b", "Дача", "kyiv_region", "GPV1.1");
        List<Logic.Place> places = Arrays.asList(home, other);
        assertNull(Logic.duplicateOf(places, place("a", "Хата", "kyiv_region", "GPV3.1"), home));
        assertEquals(home, Logic.duplicateOf(places, place("b", "Дача", "kyiv_region", "GPV3.1"), other));
    }

    @Test
    public void aDuplicateSavedByAnOlderVersionCanStillBeRenamed() {
        Logic.Place home = place("a", "Дім", "kyiv_region", "GPV3.1");
        Logic.Place twin = place("b", "Дім", "kyiv_region", "GPV3.1");
        assertNull(Logic.duplicateOf(Arrays.asList(home, twin), place("b", "Батьки", "kyiv_region", "GPV3.1"), twin));
    }

    @Test
    public void theDuplicateMessageNamesThePlaceAlreadyAdded() {
        assertEquals("Черга 3.1, Київська область, уже додана як «Дім».",
                Logic.duplicateMessage(place("a", "Дім", "kyiv_region", "GPV3.1")));
    }

    @Test
    public void statLineGivesShareAndHoursOnEqualTerms() {
        assertEquals("69% · 16,5 год", Logic.statLine(69, 16 * 60 + 40));
        assertEquals("31% · 7,5 год", Logic.statLine(31, 7 * 60 + 20));
        assertEquals("100% · 24 год", Logic.statLine(100, 24 * 60));
        assertEquals("0% · 0 год", Logic.statLine(0, 0));
    }

    @Test
    public void statLineRoundsToTheHalfHourTheScheduleIsMadeOf() {
        assertEquals("50% · 12 год", Logic.statLine(50, 12 * 60 + 14));
        assertEquals("50% · 12,5 год", Logic.statLine(50, 12 * 60 + 15));
        assertEquals("50% · 12,5 год", Logic.statLine(50, 12 * 60 + 44));
        assertEquals("50% · 13 год", Logic.statLine(50, 12 * 60 + 45));
    }

    @Test
    public void statLineSaysSoWithoutData() {
        assertEquals("—", Logic.statLine(-1, -1));
        assertEquals("—", Logic.statLine(50, -1));
        assertEquals("—", Logic.statLine(-1, 60));
    }

    @Test
    public void hoursOnTheBarAreWhiteExceptWhereWhiteCannotRead() {
        // the light theme: white on every power and outage section, past or not
        assertEquals(Logic.INK_WHITE, Logic.barHoursInk('1', true, false, false));
        assertEquals(Logic.INK_WHITE, Logic.barHoursInk('0', true, true, false));
        assertEquals(Logic.INK_WHITE, Logic.barHoursInk('0', false, false, false));
        // the dark theme: a window that is over stays quiet, the one going on is white
        assertEquals(Logic.INK_QUIET, Logic.barHoursInk('1', true, false, true));
        assertEquals(Logic.INK_WHITE, Logic.barHoursInk('1', true, true, true));
        assertEquals(Logic.INK_WHITE, Logic.barHoursInk('0', false, false, true));
        // a possible outage is pale amber: white would not read on it
        assertEquals(Logic.INK_DARK, Logic.barHoursInk('3', false, false, true));
        assertEquals(Logic.INK_DARK, Logic.barHoursInk('3', true, false, false));
        assertEquals(Logic.INK_QUIET, Logic.barHoursInk('3', true, false, true));
    }

    @Test
    public void theScreenChecksAtTheStartOfEveryMinute() {
        assertEquals(60_000L, Logic.toNextMinute(1_793_311_200_000L));
        assertEquals(59_999L, Logic.toNextMinute(1_793_311_200_001L));
        assertEquals(1L, Logic.toNextMinute(1_793_311_259_999L));
        assertEquals(30_000L, Logic.toNextMinute(1_793_311_230_000L));
    }

    // ---- what a check costs -------------------------------------------------------

    static final String FULL_FILE = "{\n  \"regionId\": \"kyiv-region\",\n  \"lastUpdated\": \"2026-11-03T08:51:26.602Z\",\n"
            + "  \"fact\": {\"data\": {\"" + D30 + "\": {\"GPV1.1\": " + HOURS_11 + "}}, \"update\": \"29.10.2026 20:25\", \"today\": " + D30 + "},\n"
            + "  \"preset\": {\"days\": {\"1\": \"Понеділок\"}, \"sch_names\": {\"GPV1.1\": \"Черга 1.1\", \"GPV9.9\": \"Черга 9.9\"}, \"data\": {\"GPV1.1\": {\"1\": " + HOURS_11 + "}}},\n"
            + "  \"lastUpdateStatus\": {\"status\": \"parsed\", \"ok\": true, \"code\": 200, \"message\": null, \"at\": \"2026-11-03T08:51:26.602Z\", \"attempt\": 50934},\n"
            + "  \"meta\": {\"schemaVersion\": \"1.0.0\", \"contentHash\": \"1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5\"},\n"
            + "  \"regionAffiliation\": \"Київська обл.\"\n}";

    @Test
    public void onlyWhatTheAppReadsIsKept() throws Exception {
        String kept = Logic.compactFile(FULL_FILE);
        assertFalse(kept.contains("Понеділок"));
        assertFalse(kept.contains("regionAffiliation"));
        assertTrue(kept.length() < FULL_FILE.length() * 0.8);
        Logic.Data a = Logic.parse(FULL_FILE);
        Logic.Data b = Logic.parse(kept);
        assertEquals(a.days, b.days);
        assertEquals(a.groups, b.groups);
        assertEquals(a.updated, b.updated);
        assertEquals(a.sourceTime, b.sourceTime);
        assertEquals(a.sourceOk, b.sourceOk);
        assertEquals("1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5", b.hash);
    }

    @Test
    public void aFileWithNoOutagesKeepsItsQueues() throws Exception {
        String raw = "{\"lastUpdated\": \"2026-11-03T08:51:26Z\", \"fact\": {\"data\": []}, \"preset\": {\"data\": {}, \"sch_names\": {\"GPV1.1\": \"Черга 1.1\"}}, \"lastUpdateStatus\": {\"ok\": false}}";
        Logic.Data d = Logic.parse(Logic.compactFile(raw));
        assertTrue(d.none);
        assertEquals(Arrays.asList("GPV1.1"), d.groups);
        assertFalse(d.sourceOk);
        assertEquals("", d.hash);
    }

    @Test
    public void aFileWithoutTheOptionalPartsIsStillKept() throws Exception {
        Logic.Data d = Logic.parse(Logic.compactFile("{\"fact\": {\"data\": {\"" + D30 + "\": {\"GPV1.1\": " + HOURS_11 + "}}}}"));
        assertEquals(DAY_11, Logic.day(d, "GPV1.1", OCT30));
    }

    @Test(expected = Logic.BadFile.class)
    public void garbageIsNotKept() throws Exception {
        Logic.compactFile("{\"no\": 1}");
    }

    static final String TAIL_B42 = """
            24": "maybe"
                    }
                  }
                },
                "updateFact": "03.11.2026 02:39"
              },
              "lastUpdateStatus": {
                "status": "parsed",
                "ok": true,
                "code": 200,
                "message": null,
                "at": "2026-11-03T08:51:26.602Z",
                "attempt": 50934
              },
              "meta": {
                "schemaVersion": "1.0.0",
                "contentHash": "1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5"
              },
              "regionAffiliation": "Київська обл."
            }""";
    static final String TAIL_VINNYTSIA = ", \"message\": null, \"at\": 1793696303, \"attempt\": 1 }, \"regionAffiliation\": \"Вінницька область\", \"meta\": { \"schemaVersion\": \"1.0.0\", "
            + "\"contentHash\": \"711bec96f6fcc1bd1127a6ed08a5fe5d8c9eacccbd3432a1118448da92b8541e\" } }";

    @Test
    public void theEndOfAFileSaysWhetherTheScheduleChanged() {
        Logic.Tail t = Logic.tail(TAIL_B42);
        assertEquals("1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5", t.hash);
        assertEquals(1793695886L, t.at);
        assertTrue(t.ok);
    }

    @Test
    public void aFailedAttemptOfTheCollectorIsReadFromTheTailAlone() {
        // the schedule is the one already stored: the 68 KB file is not needed to learn the site failed
        Logic.Tail t = Logic.tail(TAIL_B42.replace("\"ok\": true", "\"ok\": false"));
        assertFalse(t.ok);
        assertEquals("1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5", t.hash);
    }

    @Test
    public void aTailThatDoesNotProveItAsksForTheWholeFile() {
        assertNull(Logic.tail(TAIL_B42.replace("contentHash", "other")));
        assertNull(Logic.tail(TAIL_B42.replace("\"at\": \"2026-11-03T08:51:26.602Z\"", "\"at\": null")));
        assertNull(Logic.tail(TAIL_VINNYTSIA));  // cut before its status: "ok" did not fit
        assertNull(Logic.tail("garbage"));
    }

    @Test
    public void aNewerAnswerFromTheSourceKeepsANoneFileFresh() throws Exception {
        Logic.Data d = Logic.parse(Logic.compactFile("{\"lastUpdated\": \"2026-10-30T00:00:00Z\", \"fact\": {\"data\": []}, \"meta\": {\"contentHash\": \"abcdef0123456789\"}}"));
        long later = d.sourceTime + 72 * 3600L;
        assertFalse(Logic.noneFresh(d, later));
        Logic.touch(d, later - 60);
        assertTrue(Logic.noneFresh(d, later));
        assertEquals("abcdef0123456789", Logic.validAt(d, later + 72 * 3600L).hash);
        Logic.touch(d, 5);  // an older answer changes nothing
        assertEquals(later - 60, d.sourceTime);
    }

    // ---- the oblenergo's own notice -------------------------------------------------

    static final String KYIV_REGION_NOTICE = "За наказом НЕК Укренерго 19.11 з 6:00 до 23:59 діють стабілізаційні відключення електроенергії.\n"
            + "Будь ласка, розумно споживайте електроенергію — це допоможе зменшити навантаження на мережу та уникнути екстрених відключень.";
    static final String DNIPRO_NOTICE = "За наказом НЕК Укренерго в м. Дніпро, Кам'янське, Самар, Павлоград, Дніпровський, Самарівський, "
            + "Павлоградський, Солонянський, Царичанський р-ни діють екстрені відключення.";
    static final String NOTICE_HASH = "10b3b79505da495769ee25ebcb5f3dc2c20b397c3d2763b5471451d4ae46e885";

    static String withNotice(String file, String attention, String hash) {
        return file.replace("  \"lastUpdateStatus\"", "  \"attention\": " + attention + ",\n  \"lastUpdateStatus\"")
                .replace("\"contentHash\": \"1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5\"",
                        "\"contentHash\": \"1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5\", \"attentionHash\": " + hash);
    }

    @Test
    public void theNoticeOfTheOblenergoIsKeptWithItsHash() throws Exception {
        String raw = withNotice(FULL_FILE, "{\"text\": " + org.json.JSONObject.quote(KYIV_REGION_NOTICE) + "}", "\"" + NOTICE_HASH + "\"");
        Logic.Data d = Logic.parse(Logic.compactFile(raw));
        assertEquals(KYIV_REGION_NOTICE, d.notice);
        assertEquals(NOTICE_HASH, d.noticeHash);
        // the schedule's own hash does not change with the notice
        assertEquals("1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5", d.hash);
        assertEquals(KYIV_REGION_NOTICE, Logic.withoutDraft(d, "odesa", kyiv(11, 19, 20, 0)).notice);
    }

    @Test
    public void noNoticeIsAnEmptyOne() throws Exception {
        Logic.Data none = Logic.parse(Logic.compactFile(withNotice(FULL_FILE, "null", "null")));
        assertEquals("", none.notice);
        assertEquals("", none.noticeHash);
        Logic.Data old = Logic.parse(Logic.compactFile(FULL_FILE));  // a collector without notices
        assertEquals("", old.notice);
        assertEquals(Logic.NOTICE_NONE, Logic.noticeLevel(old.notice));
        Logic.Data blank = Logic.parse(Logic.compactFile(withNotice(FULL_FILE, "{\"text\": \"  \\n \"}", "\"" + NOTICE_HASH + "\"")));
        assertEquals("", blank.notice);
    }

    @Test
    public void aNoticeIsPlainTextOfABoundedLength() {
        assertEquals("Перший рядок.\nДругий рядок.", Logic.cleanNotice("  Перший \t рядок.\u0007\r\n\n\n\n  Другий рядок.  "));
        String longOne = Logic.cleanNotice("слово ".repeat(1000));
        assertTrue(longOne.length() <= Logic.NOTICE_MAX + 1);
        assertTrue(longOne.endsWith("слово…"));
    }

    @Test
    public void theEndOfAFileSaysWhetherTheNoticeChanged() {
        String tail = TAIL_B42.replace("\"contentHash\": \"1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5\"",
                "\"contentHash\": \"1489d8de74b14ccd4e2fe88c34c4287b3069d136612e2a8fe96ab46c3f55c7f5\",\n    \"attentionHash\": \"" + NOTICE_HASH + "\"");
        assertEquals(NOTICE_HASH, Logic.tail(tail).noticeHash);
        assertEquals("", Logic.tail(tail.replace("\"" + NOTICE_HASH + "\"", "null")).noticeHash);
        assertEquals("", Logic.tail(TAIL_B42).noticeHash);
    }

    @Test
    public void onlyANoticeThatSaysEmergencyOutagesAreOnIsAnEmergency() {
        assertEquals(Logic.NOTICE_CALM, Logic.noticeLevel(KYIV_REGION_NOTICE));  // "to avoid emergency outages"
        assertEquals(Logic.NOTICE_EMERGENCY, Logic.noticeLevel(DNIPRO_NOTICE));
        assertEquals(Logic.NOTICE_EMERGENCY, Logic.noticeLevel("В Білоцерківському, Бучанському, Фастівському та Обухівському районах введені екстрені відключення. "
                + "В інших районах області діють стабілізаційні відключення електроенергії."));
        assertEquals(Logic.NOTICE_EMERGENCY, Logic.noticeLevel("У зв'язку з атакою застосовано графіки аварійних відключень."));
        assertEquals(Logic.NOTICE_EMERGENCY, Logic.noticeLevel("Екстрені відключення застосовуються в Києві."));
        assertEquals(Logic.NOTICE_CALM, Logic.noticeLevel("Екстрені відключення скасовано. Діють графіки стабілізаційних відключень."));
        assertEquals(Logic.NOTICE_CALM, Logic.noticeLevel("Увечері можуть бути застосовані екстрені відключення."));
        assertEquals(Logic.NOTICE_CALM, Logic.noticeLevel("Екстрені відключення не застосовуються."));
        assertEquals(Logic.NOTICE_CALM, Logic.noticeLevel("Тривають аварійно-відновлювальні роботи."));
        assertEquals(Logic.NOTICE_NONE, Logic.noticeLevel(""));
    }

    @Test
    public void theLineOfANoticeSaysOnlyWhatItIs() {
        long now = kyiv(11, 19, 21, 0);
        assertEquals("Стабілізаційні відключення", Logic.noticeTitle(KYIV_REGION_NOTICE, "kyiv_region"));
        assertEquals("Екстрені відключення в області", Logic.noticeTitle(DNIPRO_NOTICE, "dnipro"));
        assertEquals("Екстрені відключення в місті", Logic.noticeTitle(DNIPRO_NOTICE, "kyiv"));
        assertEquals("Повідомлення ДТЕК", Logic.noticeTitle("Шановні споживачі! Сайт працює в штатному режимі.", "odesa"));
        assertEquals("Київська область · станом на 19:26", Logic.noticeWhere("kyiv_region", kyiv(11, 19, 19, 26), now));
        assertEquals("Київська область · станом на 18.11, 19:26", Logic.noticeWhere("kyiv_region", kyiv(11, 18, 19, 26), now));
        assertEquals("https://www.dtek-kem.com.ua/ua/shutdowns", Logic.noticeSite("kyiv"));
        assertEquals("https://www.dtek-dnem.com.ua/ua/shutdowns", Logic.noticeSite("dnipro"));
        assertEquals("Екстрені", Logic.noticeChip(DNIPRO_NOTICE));
        assertEquals("Стабілізаційні", Logic.noticeChip(KYIV_REGION_NOTICE));
        assertEquals("Повідомлення", Logic.noticeChip("Сайт працює в штатному режимі."));
    }

    @Test
    public void aPlaceWithoutTodaysScheduleWaitsForIt() throws Exception {
        Logic.Data d = data(TODAY_ONLY);
        assertFalse(Logic.waitingForToday(d, "GPV1.1", OCT30));
        assertTrue(Logic.waitingForToday(d, "GPV1.1", OCT30.plusDays(1)));
        assertTrue(Logic.waitingForToday(d, "GPV9.9", OCT30));  // the region has no schedule of this queue today
        assertFalse(Logic.waitingForToday(null, "GPV1.1", OCT30));  // nothing loaded yet: the card says why
    }

    @Test
    public void aWaitingWidgetSaysWhatThereIsInstead() {
        assertEquals("на завтра графік є", Logic.waitingLine("19.11", true));
        assertEquals("останній — 19.11", Logic.waitingLine("19.11", false));
        assertEquals("", Logic.waitingLine("", false));
        assertEquals("Останній — 19.11 · перевірено 08:15", Logic.waitingDetail("19.11", false, kyiv(11, 20, 8, 15)));
        assertEquals("На завтра графік є · перевірено 08:15", Logic.waitingDetail("19.11", true, kyiv(11, 20, 8, 15)));
        assertEquals("Перевірено 08:15", Logic.waitingDetail("", false, kyiv(11, 20, 8, 15)));
        assertEquals("", Logic.waitingDetail("", false, 0));
    }

    @Test
    public void theEndOfAFileIsEnoughOnlyWithAHashAndNotForLong() {
        long now = 1_793_700_000L;
        assertFalse(Logic.needsWholeFile("abc", now - 3600, now));
        assertTrue(Logic.needsWholeFile("", now - 3600, now));  // this source has no hash
        assertTrue(Logic.needsWholeFile("abc", now - 6 * 3600, now));
        assertTrue(Logic.needsWholeFile("abc", now + 60, now));  // the clock was moved back
    }

    @Test
    public void onlyTheRegionsInUseStayCached() {
        java.util.Set<String> keys = new java.util.HashSet<>(Arrays.asList("json_kyiv", "checked_kyiv", "etag_kyiv", "url_kyiv", "full_kyiv", "source_kyiv", "notice_kyiv", "noticed_kyiv",
                "json_kyiv_region", "checked_kyiv_region", "other"));
        java.util.Set<String> gone = new java.util.HashSet<>(Logic.cacheKeysOutside(keys, java.util.Collections.singleton("kyiv_region")));
        assertEquals(new java.util.HashSet<>(Arrays.asList("json_kyiv", "checked_kyiv", "etag_kyiv", "url_kyiv", "full_kyiv", "source_kyiv",
                "notice_kyiv", "noticed_kyiv")), gone);
    }

    // ---- places ---------------------------------------------------------------------

    @Test
    public void whatWasShownForAPlaceIsForgottenWithItsOldQueue() {
        java.util.Set<String> fired = new java.util.HashSet<>(Arrays.asList("p1|0|100", "p11|0|100"));
        assertEquals(java.util.Collections.singleton("p11|0|100"), Logic.firedWithout(fired, "p1"));
    }

    @Test
    public void aQueueStaysChosenOnlyIfTheRegionHasIt() {
        List<String> groups = Arrays.asList("GPV1.1", "GPV1.2");
        assertTrue(Logic.queueOffered("GPV1.1", groups, ""));
        assertFalse(Logic.queueOffered("GPV5.2", groups, ""));
        assertTrue(Logic.queueOffered("GPV5.2", groups, "GPV5.2"));  // the place's own, while it is edited
        assertTrue(Logic.queueOffered("", groups, ""));
    }

    @Test
    public void aQueueTheScheduleDoesNotHaveIsNamed() throws Exception {
        Logic.Data d = Logic.parse(feed("{\"" + D30 + "\":{\"GPV1.1\":" + HOURS_11 + "}}"));
        assertEquals("Черги 5.2 немає в останньому графіку області. Перевірте чергу в налаштуваннях.", Logic.missingSchedule(d, "GPV5.2", OCT30.plusDays(2)));
        assertEquals("Нового графіка немає · останній був 30.10.", Logic.missingSchedule(d, "GPV1.1", OCT30.plusDays(2)));
    }

    private static Logic.Place place(String name, String group) {
        Logic.Place p = new Logic.Place();
        p.name = name;
        p.group = group;
        return p;
    }

    @Test
    public void aPlaceWithoutItsOwnNameIsCalledByItsQueue() {
        assertTrue(Logic.autoNamed(place("Черга 3.2", "GPV3.2")));
        assertFalse(Logic.autoNamed(place("Дім", "GPV3.2")));
        assertFalse(Logic.autoNamed(place("Черга 3.2", "GPV4.1")));
        assertEquals("Черга 3.2", Logic.placeName("", null, "GPV3.2"));
        assertEquals("Дім", Logic.placeName("  Дім ", null, "GPV3.2"));
        assertEquals("Черга 4.1", Logic.placeName("Черга 3.2", place("Черга 3.2", "GPV3.2"), "GPV4.1"));  // follows the queue
        assertEquals("Дім", Logic.placeName("Дім", place("Дім", "GPV3.2"), "GPV4.1"));
        assertEquals("Дача", Logic.placeName("Дача", place("Черга 3.2", "GPV3.2"), "GPV4.1"));
    }

    @Test
    public void aWidgetSaysTheQueueOnce() {
        assertEquals("Дім · черга 3.2", Logic.withQueue(place("Дім", "GPV3.2"), "Дім"));
        assertEquals("⚠ Черга 3.2", Logic.withQueue(place("Черга 3.2", "GPV3.2"), "⚠ Черга 3.2"));
    }

    // ---- the two halves, the compact sections, the hint on the bar ---------------------------

    @Test
    public void theCardCountsDownInWordsAPersonWouldSay() {
        Logic.Now n = Logic.now(DAY_11 + repeat('1', 48), OCT30, at(5, 0), false);
        assertEquals("через 1 год 00 хв", Logic.heroCountdown(n));
        n = Logic.now(DAY_11 + repeat('1', 48), OCT30, at(13, 1), false);
        assertEquals("через 1 год 29 хв", Logic.heroCountdown(n));
        assertEquals("", Logic.heroCountdown(new Logic.Now()));
    }

    @Test
    public void aRunOfTheBarWritesItsHoursWhenThereIsRoom() {
        assertEquals("4 год", Logic.barHoursWord(8));
        assertEquals("6,5 год", Logic.barHoursWord(13));
        assertEquals("0,5 год", Logic.barHoursWord(1));
    }

    @Test
    public void aTouchFindsTheWholeRun() {
        String day = repeat('0', 18) + repeat('1', 13) + repeat('0', 8) + repeat('1', 9);
        assertEquals(Arrays.asList(0, 18), asList(Logic.barRun(day, 0)));
        assertEquals(Arrays.asList(0, 18), asList(Logic.barRun(day, 17)));
        assertEquals(Arrays.asList(18, 31), asList(Logic.barRun(day, 18)));
        assertEquals(Arrays.asList(39, 48), asList(Logic.barRun(day, 47)));
        assertEquals(Arrays.asList(39, 48), asList(Logic.barRun(day, 60)));  // past the edge: the last run
        assertEquals(Arrays.asList(0, 18), asList(Logic.barRun(day, -3)));
    }

    private static List<Integer> asList(int[] run) {
        return Arrays.asList(run[0], run[1]);
    }

    @Test
    public void theHintNamesStartEndWhatAndHowLong() {
        String day = repeat('0', 18) + repeat('1', 13) + repeat('0', 8) + repeat('3', 1) + repeat('2', 8);
        assertEquals("00:00–09:00 · без світла · 9 год", Logic.barTip(day, 0, 18));
        assertEquals("09:00–15:30 · зі світлом · 6 год 30 хв", Logic.barTip(day, 18, 31));
        assertEquals("19:30–20:00 · можливе увімкнення · 30 хв", Logic.barTip(day, 39, 40));
        assertEquals("20:00–24:00 · графіка немає · 4 год", Logic.barTip(day, 40, 48));
    }

    @Test
    public void underTheBarOnlyChangesAndInTwoRowsWhenTheyDoNotFitInOne() {
        String calm = repeat('0', 18) + repeat('1', 13) + repeat('0', 8) + repeat('1', 9);
        List<Logic.Label> one = Logic.barLabelRows(calm, 26, 357, 36, 5);
        assertEquals(3, one.size());
        for (Logic.Label l : one) assertEquals(0, l.row);
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 5; i++) many.append(repeat('0', 4)).append(repeat('1', 6));
        String crowded = many.substring(0, 48);
        List<Logic.Label> two = Logic.barLabelRows(crowded, -1, 357, 36, 5);
        for (int slot : new int[] {4, 10, 14, 20, 24, 30, 34, 40, 44}) assertTrue("slot " + slot, has(two, slot));
        for (Logic.Label l : two) assertEquals(l.kind == Logic.ON ? 1 : 0, l.row);
        for (int i = 0; i < two.size(); i++) for (int j = i + 1; j < two.size(); j++) {
            if (two.get(i).row == two.get(j).row) assertTrue(Math.abs(two.get(i).x - two.get(j).x) >= 41 - .01f);
        }
        assertEquals(2, Logic.barLabelLines(two));
        assertEquals(1, Logic.barLabelLines(one));
        assertEquals(0, Logic.barLabelLines(Logic.barLabelRows(repeat('1', 48), -1, 357, 36, 5)));
    }

    @Test
    public void theNextNotificationIsSaidWithItsDay() {
        Logic.Place p = new Logic.Place(); p.id = "p1"; p.name = "Дім"; p.group = "GPV1.1";
        Logic.Alerts a = new Logic.Alerts();
        String tl = DAY_11 + repeat('1', 20) + repeat('0', 4) + repeat('1', 24);
        Logic.Event e = Logic.nextAlert(Logic.events(p, tl, OCT30, at(13, 1), a), at(13, 1));
        assertEquals("наступне о 14:15", Logic.alertButtonLine(e, at(13, 1)));
        assertEquals("Наступне сповіщення: сьогодні о 14:15", Logic.alertSheetTitle(e, at(13, 1)));
        assertEquals("За 15 хв до вимкнення о 14:30", Logic.alertSheetDetail(e));
        e = Logic.nextAlert(Logic.events(p, tl, OCT30, at(18, 20), a), at(18, 20));
        assertEquals("наступне о 18:15".replace("18:15", "18:15"), Logic.alertButtonLine(Logic.nextAlert(Logic.events(p, tl, OCT30, at(18, 0), a), at(18, 0)), at(18, 0)));
        assertEquals("За 15 хв до увімкнення о 18:30", Logic.alertSheetDetail(Logic.nextAlert(Logic.events(p, tl, OCT30, at(18, 0), a), at(18, 0))));
        assertEquals("завтра о 09:45", Logic.alertButtonLine(e, at(18, 20)));
        assertEquals("Наступне сповіщення: завтра о 09:45", Logic.alertSheetTitle(e, at(18, 20)));
        a.leadOff = 0;
        e = Logic.nextAlert(Logic.events(p, tl, OCT30, at(13, 1), a), at(13, 1));
        assertEquals("У момент вимкнення о 14:30", Logic.alertSheetDetail(e));
        assertNull(Logic.nextAlert(java.util.Collections.emptyList(), at(13, 1)));
        // one a little late is on its way already: the line names what is still to come
        a = new Logic.Alerts();
        e = Logic.nextAlert(Logic.events(p, tl, OCT30, at(14, 20), a), at(14, 20));
        assertEquals("наступне о 18:15", Logic.alertButtonLine(e, at(14, 20)));
    }

    @Test
    public void thePlaceRowSaysItsNotificationsInTwoWords() {
        Logic.Alerts a = new Logic.Alerts();
        assertEquals("за 15 хв", Logic.alertsShort(a));
        a.leadOn = 30;
        assertEquals("за 15 і 30 хв", Logic.alertsShort(a));
        a.leadOff = 0; a.leadOn = 0;
        assertEquals("одразу", Logic.alertsShort(a));
        a.leadOff = 0; a.leadOn = 15;
        assertEquals("одразу, за 15 хв", Logic.alertsShort(a));
        a = new Logic.Alerts(); a.on = false;
        assertEquals("вимкнення · за 15 хв", Logic.alertsShort(a));
        a.off = false; a.tomorrow = true;
        assertEquals("графік", Logic.alertsShort(a));
        a.tomorrow = false;
        assertEquals("вимкнено", Logic.alertsShort(a));
    }

    @Test
    public void theScheduleHeaderSaysWhenCheckedAndPublishedInOneLine() {
        // beside «ГРАФІК»: the word is already there, so the line starts with the time itself
        assertEquals("перевірено 13:00 · отримано 12:00", Logic.checkedLine(at(13, 0), at(12, 0), at(13, 5)));
        assertEquals("перевірено 13:00", Logic.checkedLine(at(13, 0), 0, at(13, 5)));
        assertEquals("", Logic.checkedLine(0, 0, at(13, 5)));
        assertEquals("перевірено 13:00 · отримано вчора 22:00", Logic.checkedLine(at(13, 0), at(-2, 0), at(13, 5)));
    }

    @Test
    public void theHelpButtonNamesTheSiteItOpens() {
        assertEquals("Сайт «Без світла» ›", Logic.helpSite(Logic.region("kyiv")));
        assertEquals("Сайт для Київської області ›", Logic.helpSite(Logic.region("kyiv_region")));
    }

    @Test
    public void thePlacesTableComparesWeeksInWords() {
        assertEquals("↑ 1 год 30 хв", Logic.changeWords(90));
        assertEquals("↓ 30 хв", Logic.changeWords(-30));
        assertEquals("без змін", Logic.changeWords(0));
        assertEquals("—", Logic.changeWords(Integer.MIN_VALUE));
    }

    @Test
    public void aLargeWidgetKeepsItsHalvesAsTheyWereWhileItShowsTheDaysInSections() {
        Logic.WidgetLayout compact = Logic.widgetLayout(360, 150, true);
        assertFalse(compact.sections);
        for (int[] size : new int[][] {{360, 190}, {420, 220}, {300, 190}}) {
            Logic.WidgetLayout w = Logic.widgetLayout(size[0], size[1], true);
            assertTrue(w.sections);
            assertTrue(w.rowHeight >= 69);
            assertTrue(w.rowTop + w.rowHeight <= w.barTop);
            assertTrue(w.tomorrowBarTop + w.tomorrowBarHeight + w.labelHeight <= size[1] - w.pad + .01f);
            assertTrue(w.tomorrowTitleTop >= w.barTop + w.barHeight + w.labelHeight - .01f);
            assertTrue(w.tomorrowBarTop >= w.tomorrowTitleTop + w.tomorrowHeight - .01f);
        }
        assertFalse(Logic.widgetLayout(250, 120, true).sections);
    }

    @Test
    public void stretchingTheSmallWidgetKeepsTheSmallLayout() {
        assertEquals(Logic.W_ROW, Logic.widgetForm(250, 56));
        assertEquals(Logic.W_ROW, Logic.widgetForm(360, 72));
        assertEquals(Logic.W_FULL, Logic.widgetForm(300, 130));
    }

    @Test
    public void aWidgetIsRedrawnWhenItsEventLightsUp() {
        String tl = DAY_11 + repeat('1', 48);
        // 14:30 is the change: its half hour and its quarter hour both wake the refresh
        assertEquals(at(14, 15), Logic.nextRefresh(Arrays.asList(tl), OCT30, at(14, 5), at(14, 5)));
        assertTrue(Logic.exactRefresh(Arrays.asList(tl), OCT30, at(14, 5), at(14, 15)));
    }

    @Test
    public void anUnknownCardNamesOnlyItsLastPublishedDay() {
        Logic.Now n = new Logic.Now();
        assertEquals(Arrays.asList("Останній графік", "29.10", ""), Arrays.asList(Logic.heroFuture(n, "29.10")));
        assertEquals(Arrays.asList("Далі", "Графіка немає", ""), Arrays.asList(Logic.heroFuture(n, "")));
        n = Logic.now(DAY_11, OCT30, at(13, 0), false);
        assertEquals(Arrays.asList("Вимкнуть", "14:30", "до 18:30"), Arrays.asList(Logic.heroFuture(n, "29.10")));
    }

    /** Queue 4.2 at 23:36: tomorrow 05:00–09:30 without light; the card used to show no end. */
    @Test
    public void tomorrowOutageShowsItsEndBesideTheStart() {
        String today = halves("011111110000011110000001");
        String tomorrow = halves("111110000") + "01" + halves("11110000001111");
        Logic.Now n = Logic.now(today + tomorrow, OCT30, at(23, 36), false);
        assertEquals(Arrays.asList("Вимкнуть завтра", "05:00", "до 09:30"), Arrays.asList(Logic.heroFuture(n, "")));
        assertTrue(Logic.heroDescription(n).contains("до 09:30"));
    }

    /** The percent sign stays with its number, "44%", everywhere in the app. */
    @Test
    public void percentSignStaysWithItsNumber() {
        String day = repeat('1', 22) + repeat('0', 26);
        assertEquals("46%", Logic.tilePercent(day));
        for (String s : Logic.daySummaries(day)) assertFalse(s, s.contains(" %") || s.contains("\u00A0%"));
        assertFalse(Logic.dayLight(day).contains(" %"));
    }

    private static String halves(String hours) {
        StringBuilder b = new StringBuilder();
        for (char c : hours.toCharArray()) b.append(c).append(c);
        return b.toString();
    }

    @Test
    public void tomorrowEventNamesItsDayOnceWithoutLosingTheEndClock() {
        String timeline = repeat('1', 48) + repeat('1', 12) + repeat('0', 8) + repeat('1', 28);
        Logic.Now n = Logic.now(timeline, OCT30, at(21, 0), false);
        assertTrue(n.tomorrow);
        assertEquals(Arrays.asList("Вимкнуть завтра", "06:00", "до 10:00"), Arrays.asList(Logic.heroFuture(n, "")));
        assertEquals("до 10:00", Logic.widgetFuture(n)[2]);
        // Endpoints stay compact across midnight; only a future start names its day.
        n = Logic.now(repeat('1', 44) + repeat('0', 16) + repeat('1', 36), OCT30, at(21, 0), false);
        assertFalse(n.tomorrow);
        assertEquals("до 06:00", Logic.widgetFuture(n)[2]);
        assertEquals("до 06:00", Logic.heroFuture(n, "")[2]);  // the card shows every known end, as the widget
    }

    @Test
    public void countdownWordsLoseOnlyACompletePairOfBrackets() {
        Logic.Now n = new Logic.Now();
        n.hintIn = "(менш ніж за хвилину)";
        assertEquals("менш ніж за хвилину", Logic.heroCountdown(n));
        n.hintIn = "(час ще невідомий";
        assertEquals("(час ще невідомий", Logic.heroCountdown(n));
        n.hintIn = "час ще невідомий)";
        assertEquals("час ще невідомий)", Logic.heroCountdown(n));
    }

    @Test
    public void aReminderBeyondTomorrowNamesItsActualDate() {
        Logic.Event e = new Logic.Event();
        e.at = at(48 + 8, 0); e.change = e.at; e.kind = Logic.Event.AT_ON;
        assertEquals("1.11 о 08:00", Logic.alertButtonLine(e, at(13, 0)));
        assertEquals("Наступне сповіщення: 1.11 о 08:00", Logic.alertSheetTitle(e, at(13, 0)));
        assertEquals("У момент увімкнення о 08:00", Logic.alertSheetDetail(e));
    }

    @Test
    public void onlyAnEnabledReturnOfPowerReminderIsSummarized() {
        Logic.Alerts a = new Logic.Alerts();
        a.off = false; a.leadOn = 30;
        assertEquals("увімкнення · за 30 хв", Logic.alertsShort(a));
        a.leadOn = 0;
        assertEquals("увімкнення · одразу", Logic.alertsShort(a));
        a.off = true; a.leadOff = 15;
        assertEquals("за 15 хв, одразу", Logic.alertsShort(a));
    }

    @Test
    public void crowdedBarTimesStayWithinTheirRowsWithoutOverlap() {
        String day = "01".repeat(24);
        List<Logic.Label> labels = Logic.barLabelRows(day, 12, 90, 36, 5);
        assertFalse(labels.isEmpty());
        assertTrue(labels.size() < 47);
        for (int i = 0; i < labels.size(); i++) {
            Logic.Label a = labels.get(i);
            assertTrue(a.x >= 18 && a.x <= 72);
            for (int j = i + 1; j < labels.size(); j++) {
                Logic.Label b = labels.get(j);
                if (a.row == b.row) assertTrue(Math.abs(a.x - b.x) >= 41 - .01f);
            }
        }
    }

    @Test
    public void aPossibleOutageNeverBecomesADefiniteTileState() {
        Logic.Now n = new Logic.Now();
        n.state = Logic.MAYBE; n.title = "Можливе вимкнення"; n.big = "до 18:30";
        assertEquals("Можливе вимкнення", Logic.tileLine(n));
    }
    @Test public void scheduleNoticeIsShortAndNamesTheDay() throws Exception {
        Logic.Note n = Logic.notes(home(), data(TODAY_ONLY), data(WITH_TOMORROW), at(19, 0)).get(0);
        assertEquals("Графік на завтра", n.title);
        assertTrue(n.text, n.text.startsWith("Дім · "));
        assertEquals("Дім · 31.10 · 2 вимкнення\n20 год світла · 83%", n.text);  // since rc.4 the share is in the collapsed text too
        assertFalse(n.text, n.text.contains(" – "));
    }

    @Test public void theCheckTimeComesFirstThenWhenTheScheduleWasReceived() {
        assertEquals("перевірено 13:00 · отримано 12:00", Logic.checkedLine(at(13, 0), at(12, 0), at(13, 0)));
        assertEquals("перевірено 13:00", Logic.checkedLine(at(13, 0), 0, at(13, 0)));
    }

    /** Since 2026-12-08: a change still news replaces «отримано» in the heading, in yellow, and opens what moved. */
    @Test public void aChangeStillNewsStandsInTheHeadingInsteadOfReceived() {
        String was = repeat('1', 30) + repeat('0', 8) + repeat('1', 10);
        String now = repeat('1', 30) + repeat('0', 10) + repeat('1', 8);
        String raw = OCT30 + "|" + was + "|" + now + "|" + at(12, 40) + "|26";
        java.util.Map<LocalDate, String> days = new java.util.HashMap<>();
        days.put(OCT30, now);
        Logic.Changed c = Logic.changeShown(raw, days::get, at(13, 0));
        assertEquals(at(12, 40), c.at);
        assertEquals("перевірено 13:00 · змінено 12:40 ›", Logic.checkedLine(at(13, 0), at(12, 0), c, at(13, 0)));
        assertEquals("перевірено 13:00 · отримано 12:00", Logic.checkedLine(at(13, 0), at(12, 0), null, at(13, 0)));
        assertEquals("змінено 12:40 ›", Logic.checkedLine(0, 0, c, at(13, 0)));
        // tomorrow's change is in the heading too: it is the one change of the place
        String rawTomorrow = OCT30.plusDays(1) + "|" + was + "|" + now + "|" + at(12, 40) + "|0";
        days.put(OCT30.plusDays(1), now);
        assertEquals(OCT30.plusDays(1).toString(), Logic.changeShown(rawTomorrow, days::get, at(13, 0)).day);
        // the schedule moved again without a new change, the change came yesterday, nothing stored: «отримано»
        days.put(OCT30, was);
        assertNull(Logic.changeShown(raw, days::get, at(13, 0)));
        days.put(OCT30, now);
        assertNull(Logic.changeShown(raw, days::get, at(23, 59) + 120));
        assertNull(Logic.changeShown("", days::get, at(13, 0)));
        assertNull(Logic.changeShown("junk", days::get, at(13, 0)));
    }

    @Test public void helpLinkNamesTheSelectedRegion() {
        assertEquals("Сайт для Київської області ›", Logic.helpSite(Logic.region("kyiv_region")));
        assertEquals("Сайт для Львівської області ›", Logic.helpSite(Logic.region("lviv")));
    }
    @Test public void percentagesKeepZeroUncertaintyAndUnknownDistinct() {
        assertEquals("0%", Logic.dayPercent(repeat('0', 48)));
        assertEquals("100%", Logic.dayPercent(repeat('1', 48)));
        assertEquals("46%", Logic.dayPercent(repeat('1', 22) + repeat('0', 26)));
        assertEquals("≥50%", Logic.dayPercent(repeat('1', 24) + repeat('3', 24)));
        assertEquals("—", Logic.dayPercent(null));
        assertEquals("—", Logic.dayPercent(""));
        assertEquals("—", Logic.dayPercent(repeat('1', 47) + "2"));
        assertEquals("46%", Logic.tilePercent(repeat('1', 22) + repeat('0', 26)));
        assertEquals("≥50%", Logic.tilePercent(repeat('1', 24) + repeat('3', 24)));
        assertEquals("—", Logic.tilePercent(null));
        assertEquals(java.util.Collections.nCopies(3, "Графік неповний"), Logic.daySummaries(repeat('1', 47) + "2"));
    }

    @Test public void twoRowsCoverEveryHalfHourIncludingBothEdges() {
        for (int slot = 0; slot < 48; slot++) {
            float x = ((float) (slot / 2% 12) + (slot % 2 == 0 ? .25f : .75f)) * 25;
            float y = slot < 24 ? 12f : 42f;
            assertEquals(slot, Logic.hourGridSlot(x, y, 300, 55));
        }
        assertEquals(0, Logic.hourGridSlot(-1, 0, 300, 55));
        assertEquals(47, Logic.hourGridSlot(300, 55, 300, 55));
        assertEquals(23, Logic.hourGridSlot(300, 0, 300, 55));
        assertTrue(Logic.hourGridSlot(0, 0, 0, 0) >= 0);
    }

    @Test public void widgetChangesDaysOnlyAfterNoonWithPublishedTomorrow() {
        String published = repeat('1', 48);
        for (int height : new int[] {140, 150, 190, 260}) {
            assertFalse(Logic.widgetSplitTomorrow(height, published, 23));
            assertTrue(Logic.widgetSplitTomorrow(height, published, 24));
            assertTrue(Logic.widgetSplitTomorrow(height, published, 47));
            assertFalse(Logic.widgetSplitTomorrow(height, published, 48));
            assertFalse(Logic.widgetSplitTomorrow(height, published, 0));
            assertFalse(Logic.widgetSplitTomorrow(height, null, 42));
            assertFalse(Logic.widgetSplitTomorrow(height, repeat('2', 48), 42));
            assertTrue(Logic.widgetSplitTomorrow(height, repeat('0', 48), 42));
            assertTrue(Logic.widgetSplitTomorrow(height, repeat('3', 48), 42));
            assertTrue(Logic.widgetSplitTomorrow(height, repeat('2', 24) + repeat('1', 24), 42));
        }
        assertFalse(Logic.widgetSplitTomorrow(120, published, 42));
    }

    @Test public void fullDayTitlesNeverShowRedundantHourRanges() {
        assertEquals("Сьогодні", Logic.widgetDayTitle(false, false));
        assertEquals("Завтра", Logic.widgetDayTitle(true, false));
        assertEquals("Сьогодні · 12–23", Logic.widgetDayTitle(false, true));
        assertEquals("Завтра · 00–11", Logic.widgetDayTitle(true, true));
    }

    @Test public void widgetDayRowsKeepPanesAndHourNumbersReadable() {
        for (int height : new int[] {110, 120, 140, 150, 176, 190, 220, 260}) {
            for (boolean split : new boolean[] {false, true}) {
                if (split && height < 140) continue;
                float[] box = Logic.widgetGridLayout(height, split);
                assertTrue(box[1] >= 40);
                assertEquals(height - 8, box[0] + box[1] + box[3] * (split ? 2 : 1), .01f);
                if (split) assertTrue(box[3] >= 32);
            }
        }
        assertEquals(47, Logic.widgetGridLayout(150, true)[1], .01f);
        assertEquals(34, Logic.widgetGridLayout(150, true)[3], .01f);
    }

    @Test public void aMovedScheduleWithTheSameSummaryKeepsItsOwnIdentity() throws Exception {
        Logic.Note a = Logic.notes(home(), data(TODAY_ONLY), data(WITH_TOMORROW), at(19, 0)).get(0);
        Logic.Data moved = data(WITH_TOMORROW);
        String day = Logic.day(moved, home().group, OCT30.plusDays(1));
        String rotated = day.substring(2) + day.substring(0, 2);
        // The same number of hours at a different time must still produce a different notification key.
        assertEquals(Logic.daySummaries(day), Logic.daySummaries(rotated));
        String memory = Logic.rememberNote("", a.day, a.key);
        assertTrue(Logic.noteSeen(memory, a.day, a.key));
        moved.days.get(OCT30.plusDays(1)).put(home().group, rotated);
        Logic.Note next = Logic.notes(home(), data(WITH_TOMORROW), moved, at(19, 0)).get(0);
        assertEquals(Logic.Note.CHANGED, next.kind);   // told as a change, not as the same summary again
        assertFalse(Logic.noteSeen(memory, next.day, next.key));
    }

    @Test public void outageStateShortensOnlyWhenItsNormalTypeDoesNotFit() {
        assertEquals("Немає", Logic.fittedState("Світла немає", 150, 130));
        assertEquals("Світла немає", Logic.fittedState("Світла немає", 150, 150));
        assertEquals("Світло є", Logic.fittedState("Світло є", 150, 130));
    }

    @Test public void narrowTilesKeepTheExactKnownEndForBothPowerStates() {
        Logic.Now on = Logic.now(repeat('1', 28) + repeat('0', 68), OCT30, at(13, 0), false);
        Logic.Now off = Logic.now(repeat('0', 28) + repeat('1', 68), OCT30, at(13, 0), false);
        assertEquals(Arrays.asList("Є до 14:00", "до 14:00"), Logic.tileFormats(on));
        assertEquals(Arrays.asList("Немає до 14:00", "до 14:00"), Logic.tileFormats(off));
    }

    @Test public void possibleTileKeepsUncertaintyAndItsEndWhenSpaceIsLimited() {
        Logic.Now possible = Logic.now(repeat('1', 26) + repeat('3', 8) + repeat('1', 62), OCT30, at(13, 0), false);
        assertEquals(Arrays.asList("Можливо\nдо 17:00"), Logic.tileFormats(possible));
        assertTrue(Logic.heroDescription(possible).contains("Можливе вимкнення"));
        Logic.Now unknown = Logic.now(repeat('2', 96), OCT30, at(13, 0), false);
        assertEquals(Arrays.asList("Графіка немає"), Logic.tileFormats(unknown));
    }

    @Test public void screenReaderRetainsTheOptionalEndOfTheNextLightInterval() {
        Logic.Now n = Logic.now(repeat('0', 28) + repeat('1', 24) + repeat('0', 44), OCT30, at(13, 0), false);
        String spoken = Logic.heroDescription(n);
        assertTrue(spoken, spoken.contains("Увімкнуть о 14:00"));
        assertTrue(spoken, spoken.contains("Світло до 02:00"));
        n = Logic.now(repeat('0', 28) + repeat('1', 20), OCT30, at(13, 0), false);
        assertTrue(Logic.heroDescription(n).contains("Світло до 24:00, графіка на завтра ще немає"));
    }

    private static Logic.Event noticeEvent(int kind, long change, int lead) {
        Logic.Event event = new Logic.Event();
        event.kind = kind; event.change = change; event.at = change - lead * 60L;
        return event;
    }

    @Test public void onNoticeShowsOnlyTheContinuousKnownLightInterval() {
        String day = repeat('0', 12) + repeat('1', 8) + repeat('3', 4) + repeat('0', 72);
        Logic.Notice n = Logic.eventText(noticeEvent(Logic.Event.SOON_ON, at(6, 0), 15), day, OCT30, at(5, 45));
        assertEquals("\uD83D\uDFE2 Увімкнуть світло", n.title);
        assertEquals("🕒 06:00\u00a0–\u00a010:00 · 4 год світла", n.text);
        // A missing interval breaks certainty; later known power must not bridge it.
        day = repeat('0', 12) + repeat('1', 8) + repeat('2', 4) + repeat('1', 8) + repeat('0', 64);
        n = Logic.eventText(noticeEvent(Logic.Event.AT_ON, at(6, 0), 0), day, OCT30, at(6, 0));
        assertEquals("🕒 06:00\u00a0–\u00a010:00 · 4 год світла\nДалі даних немає до 12:00", n.text);
    }

    @Test public void noticeDatesFollowDeliveryAcrossMidnight() {
        String timeline = repeat('1', 49) + repeat('0', 8) + repeat('1', 39);
        Logic.Event event = noticeEvent(Logic.Event.SOON_OFF, D31 + 1800, 60);
        assertEquals("🕒 завтра 00:30\u00a0–\u00a004:30 · 4 год без світла", Logic.eventText(event, timeline, OCT30, at(23, 30)).text);
        // Delayed delivery after midnight must no longer call today's event "tomorrow".
        assertEquals("🕒 00:30\u00a0–\u00a004:30 · 4 год без світла", Logic.eventText(event, timeline, OCT30, D31 + 60).text);
        event = noticeEvent(Logic.Event.AT_OFF, at(22, 30), 0);
        timeline = repeat('1', 45) + repeat('0', 8) + repeat('1', 43);
        assertEquals("🕒 22:30\u00a0–\u00a002:30 · 4 год без світла", Logic.eventText(event, timeline, OCT30, at(22, 30)).text);
        timeline = repeat('1', 45) + repeat('0', 3) + repeat('1', 48);
        assertEquals("🕒 22:30\u00a0–\u00a024:00 · 1 год 30 хв без світла", Logic.eventText(event, timeline, OCT30, at(22, 30)).text);
    }

    @Test public void nightOnIntervalKeepsBothClocksWithoutRepeatingTheEndDay() {
        String timeline = repeat('0', 43) + repeat('1', 6) + repeat('0', 47);
        Logic.Event event = noticeEvent(Logic.Event.SOON_ON, at(21, 30), 15);
        assertEquals("🕒 21:30\u00a0–\u00a000:30 · 3 год світла", Logic.eventText(event, timeline, OCT30, at(21, 15)).text);
        Logic.Now n = Logic.now(timeline, OCT30, at(21, 20), false);
        assertEquals(Arrays.asList("Увімкнуть", "21:30", "до 00:30"), Arrays.asList(Logic.widgetFuture(n)));
        assertEquals("до 00:30", Logic.heroFuture(n, "")[2]);
    }

    @Test public void possibleNoticeKeepsUncertaintyForKnownAndUnknownEnds() {
        Logic.Event event = noticeEvent(Logic.Event.AT_OFF, at(6, 0), 0);
        String timeline = repeat('1', 12) + repeat('3', 8) + repeat('1', 76);
        Logic.Notice n = Logic.eventText(event, timeline, OCT30, at(6, 0));
        assertEquals("\uD83D\uDFE0 Можливе вимкнення", n.title);
        assertEquals("🕒 06:00\u00a0–\u00a010:00 · До 4 год без світла", n.text);
        timeline = repeat('1', 12) + repeat('3', 8) + repeat('2', 76);
        assertEquals("🕒 06:00\u00a0–\u00a010:00 · До 4 год без світла\nДалі даних немає", Logic.eventText(event, timeline, OCT30, at(6, 0)).text);
    }

    @Test public void immediateAndAdvanceUseTheSameClearHeadingsAndKeepPlaceRules() {
        String timeline = repeat('1', 12) + repeat('0', 8) + repeat('1', 8) + repeat('0', 68);
        for (int kind : new int[] {Logic.Event.SOON_OFF, Logic.Event.AT_OFF}) {
            Logic.Event event = noticeEvent(kind, at(6, 0), kind == Logic.Event.SOON_OFF ? 15 : 0);
            event.name = Logic.inNotices(home(), 1).name;
            Logic.Notice single = Logic.eventText(event, timeline, OCT30, at(5, 45));
            assertEquals(kind == Logic.Event.AT_OFF ? "🔴 Вимкнення світла" : "🔴 Вимкнуть світло", single.title);
            assertEquals("🕒 06:00\u00a0–\u00a010:00 · 4 год без світла", single.text);
            event.name = Logic.inNotices(home(), 2).name;
            assertEquals("📍 Дім\n" + single.text, Logic.eventText(event, timeline, OCT30, at(5, 45)).text);
        }
    }

    private static String published(String day) {
        Logic.Data after = new Logic.Data();
        after.days.put(OCT30.plusDays(1), java.util.Map.of("GPV1.1", day));
        return Logic.notes(home(), new Logic.Data(), after, at(20, 0)).get(0).summary;
    }

    @Test public void scheduleSummariesDoNotInventPowerForMissingOrPossibleHours() {
        assertEquals("без вимкнень\n24 год світла · 100%", published(repeat('1', 48)));
        assertEquals("1 вимкнення\n0 год світла · 0%", published(repeat('0', 48)));
        assertEquals("Графік неповний", published(repeat('1', 24) + repeat('2', 24)));
        assertEquals("Графік неповний · можливі вимкнення", published(repeat('3', 24) + repeat('2', 24)));
        assertEquals("Є можливі вимкнення", published(repeat('3', 48)));
        assertEquals("1 вимкнення і можливі", published(repeat('0', 24) + repeat('3', 24)));
        assertEquals("Є можливі вимкнення\nВід 12 год 30 хв світла", published(repeat('1', 25) + repeat('3', 23)));
        assertEquals("1 вимкнення\n17 год 30 хв світла · 73%", published(repeat('1', 35) + repeat('0', 13)));
    }

    @Test public void combinedDayNoticeDoesNotRepeatThePlaceAndKeepsBothDays() throws Exception {
        Logic.Data before = data(WITH_TOMORROW);
        Logic.Data after = data(WITH_TOMORROW);
        after.days.get(OCT30).put(home().group, repeat('0', 48));
        after.days.get(OCT30.plusDays(1)).put(home().group, repeat('1', 48));
        List<Logic.Note> notes = Logic.notes(home(), before, after, at(10, 0));
        assertEquals(2, notes.size());
        assertTrue(notes.get(0).title.equals("Графік змінено"));
        assertTrue(notes.get(1).title.equals("Графік змінено"));
        Logic.Notice combined = Logic.scheduleNotice(home(), notes);
        assertEquals("Графік змінено", combined.title);
        assertTrue(combined.text, combined.text.startsWith("📍 Дім\n30 жовтня · 1 зміна\n"));
        assertTrue(combined.text, combined.text.contains("31 жовтня · 2 зміни\n") && combined.text.endsWith("Світло 24 год · 100% · +4 год"));
        assertEquals(notes.get(1).title, Logic.scheduleNotice(home(), notes.subList(1, 2)).title);
        assertNull(Logic.scheduleNotice(home(), java.util.Collections.emptyList()));
        Logic.Place single = Logic.inNotices(home(), 1);
        assertFalse(Logic.scheduleNotice(single, notes).text.contains("Дім"));
    }

    @Test public void probeNoticeIsClearlyAProbeWithoutAFakeCountdown() {
        Logic.Notice off = Logic.probeNotice("", false, at(19, 0));
        assertEquals("\uD83D\uDD34 Пробне сповіщення", off.title);
        assertEquals("🕒 18:00\u00a0–\u00a020:00 · 2 год без світла", off.text);
        assertEquals(0, off.change);
        Logic.Notice on = Logic.probeNotice("Дім", true, at(19, 0));
        assertEquals("\uD83D\uDFE2 Пробне сповіщення", on.title);
        assertEquals("📍 Дім\n🕒 20:00\u00a0–\u00a023:00 · 3 год світла", on.text);
        assertEquals(at(19, 0), on.until);
    }

    @Test public void scheduleIdsCannotReplaceAnyReminderId() {
        for (String a : new String[] {"p1", "p2", "probe", "long-place-id"}) {
            assertEquals(Logic.slot(a), Logic.noticeSlot(a, true));
            for (String b : new String[] {"p1", "p2", "probe", "long-place-id"}) {
                assertTrue(Logic.noticeSlot(a, true) != Logic.noticeSlot(b, false));
            }
        }
    }

    @Test public void aMixedDefiniteAndPossibleWindowDoesNotPromiseTheWholeDurationWithoutPower() {
        String timeline = repeat('1', 12) + repeat('0', 4) + repeat('3', 4) + repeat('1', 76);
        Logic.Event event = noticeEvent(Logic.Event.SOON_OFF, at(6, 0), 15);
        Logic.Notice note = Logic.eventText(event, timeline, OCT30, at(5, 45));
        assertEquals("\uD83D\uDD34 Вимкнуть світло", note.title);
        assertEquals("🕒 06:00\u00a0–\u00a010:00 · До 4 год без світла", note.text);
    }

    // ---- 1.9.0: the DTEK draft of tomorrow, tomorrow's revisions, compact texts ----------------

    static Logic.Data real(String name) throws Exception {
        try (java.io.InputStream in = LogicTest.class.getResourceAsStream("/kyiv-region-" + name + ".json")) {
            return Logic.parse(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    static long kyiv(int month, int day, int h, int m) {
        return java.time.ZonedDateTime.of(2026, month, day, h, m, 0, 0, Logic.KYIV).toEpochSecond();
    }

    static final LocalDate NOV8 = LocalDate.of(2026, 11, 8);
    static final String KYIV_REGION = "kyiv_region";
    static final LocalDate NOV7 = LocalDate.of(2026, 11, 7);

    static Logic.Place queue(String group) {
        Logic.Place p = home(); p.group = group; return p;
    }

    @Test public void dtekDraftOfTomorrowIsNotASchedule() throws Exception {
        long now = kyiv(11, 7, 21, 10);
        Logic.Data draft = Logic.withoutDraft(real("2026-11-07-2103"), KYIV_REGION, now);
        assertNull(Logic.day(draft, "GPV4.2", NOV8));  // the draft says 24 h of light
        assertNull(Logic.day(draft, "GPV5.1", NOV8));
        assertEquals(Logic.day(real("2026-11-07-2103"), "GPV4.2", NOV7), Logic.day(draft, "GPV4.2", NOV7));
        long later = kyiv(11, 6, 19, 10);
        assertNull(Logic.day(Logic.withoutDraft(real("2026-11-06-1907"), KYIV_REGION, later), "GPV4.2", NOV7));
    }

    @Test public void realScheduleOfTomorrowStays() throws Exception {
        assertEquals("111111111100000000000000011111100000000000000011",
                Logic.day(Logic.withoutDraft(real("2026-11-07-2218"), KYIV_REGION, kyiv(11, 7, 22, 20)), "GPV4.2", NOV8));
        assertEquals("001111111100000000000000011111100000000000000011",
                Logic.day(Logic.withoutDraft(real("2026-11-07-2326"), KYIV_REGION, kyiv(11, 7, 23, 30)), "GPV4.2", NOV8));
        assertTrue(Logic.day(Logic.withoutDraft(real("2026-11-06-1928"), KYIV_REGION, kyiv(11, 6, 19, 30)), "GPV4.2", NOV7) != null);
    }

    @Test public void draftShownWhenItStandsThreeHours() throws Exception {
        // today with daytime outages, tomorrow only a night one, published 30.10 20:25
        String night = HOURS_11_TOMORROW.replace("\"21\":\"no\"", "\"21\":\"yes\"").replace("\"22\":\"no\"", "\"22\":\"yes\"");
        Logic.Data d = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + HOURS_11 + "},\"" + D31 + "\":{\"GPV1.1\":" + night + "}}")
                .replace("29.10.2026 20:25", "30.10.2026 20:25").replace("\"lastUpdated\":1793311200", "\"lastUpdated\":1793385000"));
        LocalDate tomorrow = OCT30.plusDays(1);
        assertNull(Logic.day(Logic.withoutDraft(d, KYIV_REGION, at(23, 0)), "GPV1.1", tomorrow));
        assertEquals("000011111111111111111111111111111111111111111111", Logic.day(Logic.withoutDraft(d, KYIV_REGION, at(23, 30)), "GPV1.1", tomorrow));
    }

    @Test public void lightAllDayIsNotADraftWithoutOutagesToday() throws Exception {
        String light = HOURS_11.replace("\"no\"", "\"yes\"").replace("\"second\"", "\"yes\"").replace("\"first\"", "\"yes\"");
        Logic.Data d = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + light + "},\"" + D31 + "\":{\"GPV1.1\":" + light + "}}"));
        assertEquals(repeat('1', 48), Logic.day(Logic.withoutDraft(d, KYIV_REGION, at(20, 30)), "GPV1.1", OCT30.plusDays(1)));
    }

    @Test public void eveningOfSevenNovemberGivesOneFirstAndOneRevision() throws Exception {
        Logic.Data before = real("2026-11-07-2103");
        before.days.remove(NOV8);  // the file of 21:00 had only today
        Logic.Alerts tomorrowOnly = new Logic.Alerts(); tomorrowOnly.tomorrow = true; tomorrowOnly.changes = false;
        Logic.Data draft = Logic.withoutDraft(real("2026-11-07-2103"), KYIV_REGION, kyiv(11, 7, 21, 10));
        assertTrue(Logic.notes(queue("GPV4.2"), before, draft, kyiv(11, 7, 21, 10)).isEmpty());
        Logic.Data first = Logic.withoutDraft(real("2026-11-07-2218"), KYIV_REGION, kyiv(11, 7, 22, 20));
        List<Logic.Note> n = Logic.notes(queue("GPV4.2"), draft, first, kyiv(11, 7, 22, 20));
        assertEquals(1, n.size());
        assertEquals(Logic.Note.PUBLISHED, n.get(0).kind);
        assertEquals("Графік на завтра", n.get(0).title);
        assertEquals("2 вимкнення\n9 год світла · 38%", n.get(0).summary);
        assertTrue(tomorrowOnly.schedule());
        Logic.Data revised = Logic.withoutDraft(real("2026-11-07-2326"), KYIV_REGION, kyiv(11, 7, 23, 30));
        List<Logic.Note> r = Logic.notes(queue("GPV4.2"), first, revised, kyiv(11, 7, 23, 30));
        assertEquals(1, r.size());
        assertTrue(r.get(0).title.equals("Графік змінено"));
        assertTrue(r.get(0).lines, r.get(0).lines.endsWith("Світло 8 год · 33% · −1 год"));
        assertTrue(tomorrowOnly.schedule());
        assertTrue(Logic.notes(queue("GPV5.1"), first, revised, kyiv(11, 7, 23, 30)).isEmpty());
    }

    @Test public void oneSwitchCoversTheScheduleAndEveryChange() {
        Logic.Alerts a = new Logic.Alerts(); a.tomorrow = true; a.changes = false;  // saved by 1.8.0: one of the two
        assertTrue(a.schedule());
        a.tomorrow = false; a.changes = true;
        assertTrue(a.schedule());
        a.schedule(false);
        assertFalse(a.tomorrow || a.changes);
        assertFalse(a.schedule());
        a.schedule(true);
        assertTrue(a.tomorrow && a.changes);
    }

    @Test public void statisticsHideZero() {
        Logic.DayStat d = new Logic.DayStat(); d.date = OCT30; d.known = true; d.on = 0; d.off = 48;
        assertEquals("", Logic.statLabel(d, Logic.ON));
        assertEquals("24", Logic.statLabel(d, Logic.OFF));
        d.on = 11; d.off = 37;
        assertEquals("5,5", Logic.statLabel(d, Logic.ON));
    }

    @Test public void versionLineAtTheBottom() {
        assertEquals("Версія 1.9.0 · що нового ›", Logic.versionLine("1.9.0", null));
        assertEquals("Версія 1.9.0 · що нового ›", Logic.versionLine("1.9.0", "1.9.0"));
        assertEquals("Версія 1.8.0 · є нова 1.9.0, завантажити ›", Logic.versionLine("1.8.0", "1.9.0"));
        assertEquals("Версія 1.9.0-rc.2 · що нового ›", Logic.versionLine("1.9.0-rc.2", null));
        assertTrue(Logic.CHANGELOG.startsWith(Logic.REPO));  // Updates.open opens nothing else
        assertEquals("https://github.com/ABovsh/svitlyachok/blob/main/CHANGELOG.md", Logic.CHANGELOG);
    }

    @Test public void shareChipsNameOnlyTheTime() {
        Logic.Outage o = new Logic.Outage(); o.label = "05:00 – 13:30"; o.when = Logic.Outage.NOW;
        assertEquals("05:00–13:30", Logic.shareChip(o));
        o.maybe = true;
        assertEquals("можливо 05:00–13:30", Logic.shareChip(o));
    }

    @Test public void onlyDtekKyivRegionPostsADraft() throws Exception {
        // the same file elsewhere: a real tomorrow without daytime outages is shown at once
        Logic.Data elsewhere = Logic.withoutDraft(real("2026-11-07-2103"), "khmelnytskyi", kyiv(11, 7, 21, 10));
        assertEquals(Logic.day(real("2026-11-07-2103"), "GPV4.2", NOV8), Logic.day(elsewhere, "GPV4.2", NOV8));
        assertTrue(Logic.day(elsewhere, "GPV4.2", NOV8) != null);
    }

    @Test public void publishedTimeIsNeverAfterTheSourceFile() throws Exception {
        // Khmelnytskyi, 08.11: "update" 23:32 in a file written at 00:02 that day
        Logic.Data d = data(feed("{\"" + D30 + "\":{\"GPV1.1\":" + HOURS_11 + "}}").replace("29.10.2026 20:25", "30.10.2026 23:32"));
        assertEquals(d.sourceTime, d.updated);
        Logic.Data ok = data(TODAY_ONLY);
        assertTrue(ok.updated < ok.sourceTime);
        String noSource = TODAY_ONLY.replace("\"lastUpdated\":1793311200,", "");
        assertTrue(data(noSource).updated > 0);  // nothing to compare with: kept as the source says
    }

    @Test public void newPlaceHasEveryNotification() {
        Logic.Alerts a = Logic.newPlaceAlerts();
        assertTrue(a.off && a.on && a.tomorrow && a.changes);
        assertEquals(15, a.leadOff);
        assertEquals(15, a.leadOn);
        // a place saved before keeps what it had, even switched off; one never saved keeps the old defaults
        Logic.Alerts saved = Logic.alertsFrom("{\"off\":false,\"on\":false,\"tomorrow\":false,\"changes\":false}", null, false);
        assertFalse(saved.any());
        assertFalse(Logic.alertsFrom(null, null, false).tomorrow);
    }

    @Test public void chosenRunIsFramedPerRowOfTheGridToTheHalfHour() {
        // 15:30–22:00: one frame from the middle of hour 15, so the frame itself says 15:30
        assertEquals("[[31, 44]]", Arrays.deepToString(Logic.barFrames(31, 44)));
        // 11:00–13:00 crosses the rows: the end of the first row and the start of the second
        assertEquals("[[22, 24], [24, 26]]", Arrays.deepToString(Logic.barFrames(22, 26)));
        assertEquals("[[21, 24], [24, 27]]", Arrays.deepToString(Logic.barFrames(21, 27)));
        assertEquals("[[0, 24], [24, 48]]", Arrays.deepToString(Logic.barFrames(0, 48)));
        assertEquals("[[24, 25]]", Arrays.deepToString(Logic.barFrames(24, 25)));
        assertEquals("[[23, 24]]", Arrays.deepToString(Logic.barFrames(23, 24)));
        assertEquals("[]", Arrays.deepToString(Logic.barFrames(-1, -1)));
    }

    @Test public void tipPointsAtTheFirstRowOfTheRun() {
        assertEquals(37.5f, Logic.barTipSlot(31, 44), 0f);
        assertEquals(23f, Logic.barTipSlot(22, 26), 0f);   // above hour 11, not above 00
        assertEquals(6f, Logic.barTipSlot(0, 12), 0f);
        assertEquals(24.5f, Logic.barTipSlot(24, 25), 0f);
    }

    @Test public void heroRowsKeepOneGap() {
        // gap 10; rows with cap heights 8, 20, 30 and 12; the third row has a second line 15 lower
        int[] b = Logic.rhythm(10, new int[] {8, 20, 30, 12}, new int[] {0, 0, 15, 0}, new int[] {0, 0, 0, 0});
        assertEquals("[18, 48, 88, 125, 135]", Arrays.toString(b));
        // extra room before a row (the second panel of a narrow card)
        int[] v = Logic.rhythm(10, new int[] {8, 20}, new int[] {0, 0}, new int[] {0, 6});
        assertEquals("[18, 54, 64]", Arrays.toString(v));
        // a row with nothing in it takes no room: the card gives it minus one gap
        int[] e = Logic.rhythm(10, new int[] {8, 0, 12}, new int[] {0, 0, 0}, new int[] {0, -10, 0});
        assertEquals("[18, 18, 40, 50]", Arrays.toString(e));
    }

    // ---- 1.9.1-rc.2: the approved look -------------------------------------------------

    @Test
    public void progressOfTheRunningInterval() throws Exception {
        // light since 08:00, off at 14:30: at 10:00 two of six and a half hours have gone
        Logic.Now n = Logic.now(tl(TODAY_ONLY), OCT30, at(10, 0), false);
        assertEquals(at(8, 0), n.started);
        assertEquals(2 / 6.5f, Logic.progress(n, at(10, 0)), 1e-4f);
        assertEquals(0f, Logic.progress(n, at(8, 0)), 1e-6f);
    }

    @Test
    public void noProgressWithoutAKnownEnd() throws Exception {
        // 20:00 on the last day published: light to the end of the data, no change to count to
        Logic.Now n = Logic.now(tl(TODAY_ONLY), OCT30, at(20, 0), false);
        assertEquals(-1f, Logic.progress(n, at(20, 0)), 0f);
        Logic.Now none = Logic.now(tl(TODAY_ONLY), OCT30, at(10, 0), true);
        assertEquals(-1f, Logic.progress(none, at(10, 0)), 0f);
    }

    @Test
    public void gridRunsJoinHoursOfOneStateWithinARow() {
        // DAY_11 at 13:00: the hours to 12 have passed, a run never crosses into the other row
        List<int[]> runs = Logic.gridRuns(DAY_11, 26, 0, 24);
        StringBuilder b = new StringBuilder();
        for (int[] r : runs) b.append(r[0]).append('-').append(r[1]).append(' ');
        assertEquals("0-12 12-16 16-24 24-26 26-29 29-37 37-48 ", b.toString());
    }

    @Test
    public void gridRunsOfOneWidgetRow() {
        List<int[]> runs = Logic.gridRuns(DAY_11, -1, 12, 12);
        StringBuilder b = new StringBuilder();
        for (int[] r : runs) b.append(r[0]).append('-').append(r[1]).append(' ');
        assertEquals("24-29 29-37 37-48 ", b.toString());
    }

    @Test
    public void aShortSegmentTakesItsNumberAbove() {
        assertTrue(Logic.numberInside(30f, 15f, 5f));
        assertFalse(Logic.numberInside(16f, 15f, 5f));  // 3,5 h of a week bar: the number would cross into the next colour
    }

    @Test
    public void possibleOutagesInOneLegendLine() {
        assertEquals("Можливе вимкнення · 9 хв на день", Logic.possibleLegend(9));
        assertEquals("Можливе вимкнення", Logic.possibleLegend(0));
    }

    @Test
    public void aLowLargeWidgetShowsOneReadableRow() {
        assertTrue(Logic.widgetOneRow(110, false));   // two rows there were digits of about 4 sp
        assertFalse(Logic.widgetOneRow(120, false));
        assertFalse(Logic.widgetOneRow(150, false));
        assertFalse(Logic.widgetOneRow(110, true));
        float[] two = Logic.widgetGridLayout(110, false);
        float[] one = Logic.widgetGridLayout(110, false, true);
        assertTrue(one[3] < two[3]);
        assertTrue(one[1] > two[1]);  // the halves get the room the second row gave up
    }

    @Test
    public void theSmallestWidgetKeepsOnlyWhatReads() {
        assertFalse(Logic.widgetSmallWords(29.6f));  // 110×40: the name came out at 3 sp
        assertTrue(Logic.widgetSmallWords(59f));
    }

    @Test
    public void theRowOfALowWidgetIsNamedByItsHalf() {
        assertEquals("Сьогодні · 00–11", Logic.widgetHalfTitle(false, 0));
        assertEquals("Сьогодні · 12–23", Logic.widgetHalfTitle(false, 12));
        assertEquals(Logic.widgetDayTitle(true, true), Logic.widgetHalfTitle(true, 0));
    }

    @Test
    public void noProgressForAnImpossibleInterval() {
        Logic.Now n = new Logic.Now();
        n.state = Logic.ON; n.started = 200; n.change = 100;
        assertEquals(-1f, Logic.progress(n, 150), 0f);
        n.change = 0;
        assertEquals(-1f, Logic.progress(n, 150), 0f);
        n.change = 400; n.started = 0;
        assertEquals(-1f, Logic.progress(n, 150), 0f);
        n.started = 200;
        assertEquals(1f, Logic.progress(n, 900), 0f);  // past the change, before the next refresh: the line is full
    }

    @Test
    public void gridRunsPastTheDataAreUnknown() {
        List<int[]> runs = Logic.gridRuns("1111", -1, 0, 12);
        assertEquals(2, runs.size());
        assertEquals(4, runs.get(1)[0]);
        assertEquals(24, runs.get(1)[1]);
    }

    @Test
    public void anIncompleteDayWithOutagesSaysBoth() {
        assertEquals("Сьогодні: без світла 06:00 – 08:00. Графік неповний",
                Logic.describe("Сьогодні", "111111111111000011111111" + repeat('2', 24)));
    }

    // ---- 1.10.0-rc.2 ------------------------------------------------------------------

    /** A day: light till 06:00, none till 08:30, light till 14:00, none till 17:30, light. */
    private static final String TWO_OUTAGES = repeat('1', 12) + repeat('0', 5) + repeat('1', 11) + repeat('0', 7) + repeat('1', 13);

    @Test public void stateWordsAreTheAppsAndShortenOnlyWhenTheyDoNotFit() {
        assertEquals("Світла немає", Logic.stateWords("Світла немає", Logic.OFF, true));
        assertEquals("Немає", Logic.stateWords("Світла немає", Logic.OFF, false));
        assertEquals("Світло є", Logic.stateWords("Світло є", Logic.ON, false));  // never a bare «Є»
        assertEquals("Можливо", Logic.stateWords("Можливе вимкнення", Logic.MAYBE, false));
        assertEquals("Невідомо", Logic.stateWords("Графіка немає", Logic.UNKNOWN, false));
        assertEquals("Графіка немає", Logic.stateWords("Графіка немає", Logic.UNKNOWN, true));
    }

    @Test public void heroRowsTakeTheirOwnGaps() {
        // above the name 3, then 13, 13, 9 between the rows and 14 under the last
        int[] b = Logic.rhythm(new int[] {3, 13, 13, 9, 14}, new int[] {8, 20, 30, 12}, new int[] {0, 0, 15, 0}, new int[] {0, 0, 0, 0});
        assertEquals("[11, 44, 87, 123, 137]", Arrays.toString(b));
        // a row with nothing in it gives back its own gap
        int[] e = Logic.rhythm(new int[] {3, 13, 9, 14}, new int[] {8, 0, 12}, new int[] {0, 0, 0}, new int[] {0, -13, 0});
        assertEquals("[11, 11, 32, 46]", Arrays.toString(e));
        // one gap everywhere is the old rhythm
        assertEquals(Arrays.toString(Logic.rhythm(10, new int[] {8, 20}, new int[] {0, 0}, new int[] {0, 6})),
                Arrays.toString(Logic.rhythm(new int[] {10, 10, 10}, new int[] {8, 20}, new int[] {0, 0}, new int[] {0, 6})));
    }

    @Test public void theListOfADaySumsItsLightAndCountsItsOutages() {
        assertEquals("18 год світла · 75% · вимкнень: 2", Logic.intervalsSummary(TWO_OUTAGES));
        assertEquals("24 год світла · 100% · без вимкнень", Logic.intervalsSummary(repeat('1', 48)));
    }

    @Test public void theOpenListMovesOnAtTheNextChangeAndAtMidnight() {
        LocalDate d = LocalDate.of(2026, 11, 19);
        long at0829 = Logic.slotStart(d, 16) + 29 * 60;
        assertEquals(Logic.slotStart(d, 17), Logic.nextIntervalChange(TWO_OUTAGES, d, at0829));
        long at2359 = Logic.slotStart(d, 47) + 29 * 60;
        assertEquals(Logic.slotStart(d, 48), Logic.nextIntervalChange(TWO_OUTAGES, d, at2359));
        // tomorrow's list: its "now" begins at its midnight
        assertEquals(Logic.slotStart(d.plusDays(1), 0), Logic.nextIntervalChange(TWO_OUTAGES, d.plusDays(1), at0829));
        // a day gone by has nothing to move
        assertEquals(-1, Logic.nextIntervalChange(TWO_OUTAGES, d.minusDays(1), at0829));
    }

    @Test public void theRunningIntervalSaysHowLongItLasts() {
        LocalDate d = LocalDate.of(2026, 11, 19);
        long at0759 = Logic.slotStart(d, 15) + 29 * 60;
        assertEquals("ще 31 хв", Logic.intervalLeft(Logic.slotStart(d, 17), at0759));
        assertEquals("ще 1 год 31 хв", Logic.intervalLeft(Logic.slotStart(d, 19), at0759));
        assertEquals("ще 1 хв", Logic.intervalLeft(Logic.slotStart(d, 17), Logic.slotStart(d, 17) - 20));
    }

    @Test public void theArrowStandsOnlyWhereTheClocksLeaveItRoom() {
        // the circle at 50 with radius 10, 2 of air on each side: the clocks must end by 38 and start from 62
        assertTrue(Logic.arrowFits(50, 10, 2, 38, 62));
        assertFalse(Logic.arrowFits(50, 10, 2, 39, 62));
        assertFalse(Logic.arrowFits(50, 10, 2, 38, 61));
    }

    @Test public void theWidgetKeepsAColumnForItsArrow() {
        for (float s : new float[] {1f, 2.625f, 3.5f}) {
            for (float room : new float[] {40, 60, 90, 140}) {
                float[] a = Logic.paneArrow(s, room * s);
                if (a[1] == 0) { assertEquals(0f, a[0], 0f); continue; }
                float divider = 3.5f * s;  // from the end of the left column; the right one starts at 8 s
                assertTrue(Logic.arrowFits(divider, a[1], s, -a[0], 8 * s + a[0]));
            }
        }
        assertEquals(0f, Logic.paneArrow(1f, 30)[1], 0f);  // too low a widget: no arrow at all
        // the panes of an ordinary large widget (about 50 dp high) keep their arrow
        assertTrue(Logic.paneArrow(2.625f, 50 * 2.625f)[1] >= 6 * 2.625f);
    }

    @Test public void theSharedOutagesStandThreeARowWhileTheyFit() {
        assertEquals(3, Logic.trayColumns(90, 300, 5, 3));   // 3 × 90 + 2 × 5 = 280
        assertEquals(2, Logic.trayColumns(100, 300, 5, 3));  // 3 × 100 + 10 > 300
        assertEquals(1, Logic.trayColumns(200, 300, 5, 3));
        assertEquals(1, Logic.trayColumns(400, 300, 5, 3));  // never none
    }

    @Test public void aScheduleOfTomorrowIsNeverCalledTheLastOneBefore() throws Exception {
        // today, 30.10, has nothing; tomorrow, 31.10, is published
        Logic.Data d = Logic.parse(feed("{\"" + D31 + "\":{\"GPV1.1\":" + HOURS_11 + "}}"));
        assertEquals("", Logic.lastScheduleDay(d, OCT30));
        assertEquals("", Logic.lastScheduleDay(d, OCT30.plusDays(1)));  // today's own is not "the last one" either
        assertEquals("Графіка на сьогодні немає.", Logic.missingSchedule(d, "GPV1.1", OCT30));
        // two days later 31.10 is the past
        assertEquals("31.10", Logic.lastScheduleDay(d, OCT30.plusDays(2)));
        assertEquals("Нового графіка немає · останній був 31.10.", Logic.missingSchedule(d, "GPV1.1", OCT30.plusDays(2)));
    }

    @Test public void aListOfADayGoneByHasEveryIntervalOver() {
        LocalDate d = LocalDate.of(2026, 11, 1);
        long at1000 = Logic.slotStart(d, 20);
        assertEquals(20, Logic.listNow(d, at1000));
        assertEquals(48, Logic.listNow(d, Logic.slotStart(d, 48) + 60));  // past midnight the whole day is over
        assertEquals(-1, Logic.listNow(d.plusDays(1), at1000));          // tomorrow has not begun
    }

    @Test public void theRunningIntervalEndsAtTheRealInstantAcrossClockChanges() {
        // 29.03.2026: the clocks go from 03:00 straight to 04:00
        LocalDate spring = LocalDate.of(2026, 3, 29);
        long at0245 = java.time.ZonedDateTime.of(2026, 3, 29, 2, 45, 0, 0, Logic.KYIV).toEpochSecond();
        long jump = java.time.ZonedDateTime.of(2026, 3, 29, 4, 0, 0, 0, Logic.KYIV).toEpochSecond();
        assertEquals(at0245 + 15 * 60, jump);
        assertEquals(jump, Logic.intervalEnd(spring, 6, at0245));
        assertEquals(jump, Logic.nextIntervalChange(repeat('0', 6) + repeat('1', 42), spring, at0245));
        assertEquals("ще 15 хв", Logic.intervalLeft(Logic.intervalEnd(spring, 6, at0245), at0245));
        // 25.10.2026: 03:00–04:00 comes twice; each 03:15 has 15 minutes to its own 03:30
        LocalDate autumn = LocalDate.of(2026, 10, 25);
        java.time.ZonedDateTime first = java.time.ZonedDateTime.of(2026, 10, 25, 3, 15, 0, 0, Logic.KYIV).withEarlierOffsetAtOverlap();
        long firstAt = first.toEpochSecond();
        long secondAt = first.withLaterOffsetAtOverlap().toEpochSecond();
        assertEquals(firstAt + 3600, secondAt);
        String run = repeat('1', 7) + repeat('0', 41);  // light until 03:30
        for (long at : new long[] {firstAt, secondAt}) {
            assertEquals(at + 15 * 60, Logic.intervalEnd(autumn, 7, at));
            assertEquals(at + 15 * 60, Logic.nextIntervalChange(run, autumn, at));
            assertEquals("ще 15 хв", Logic.intervalLeft(Logic.intervalEnd(autumn, 7, at), at));
        }
        // an ordinary day is unchanged
        LocalDate d = LocalDate.of(2026, 11, 19);
        assertEquals(Logic.slotStart(d, 17), Logic.intervalEnd(d, 17, Logic.slotStart(d, 16)));
    }

    @Test public void anUnknownTodayPointsToTheScheduleOfTomorrow() {
        Logic.Now n = Logic.now(repeat('2', 48) + DAY_11, OCT30, at(10, 0), false);
        assertEquals(Arrays.asList("Завтра", "Графік є", ""), Arrays.asList(Logic.heroFuture(n, "", true)));
        assertEquals(Arrays.asList("Далі", "Графіка немає", ""), Arrays.asList(Logic.heroFuture(n, "", false)));
        Logic.Data d = new Logic.Data();
        java.util.Map<String, String> queues = new java.util.HashMap<>();
        queues.put("GPV1.1", DAY_11);
        d.days.put(OCT30.plusDays(1), queues);
        assertTrue(Logic.scheduleAhead(d, "GPV1.1", OCT30));
        assertFalse(Logic.scheduleAhead(d, "GPV2.1", OCT30));  // another queue's tomorrow is not this one's
        assertFalse(Logic.scheduleAhead(d, "GPV1.1", OCT30.plusDays(1)));
        assertFalse(Logic.scheduleAhead(null, "GPV1.1", OCT30));
    }

    // ---- 1.11: a possible window after an outage, the colour of the right, a day without tomorrow ----

    @Test public void possibleWindowAfterAnOutageIsAPossibleSwitchOn() {
        // no power till 12:00, possible 12:00-15:00, power after
        String tl = repeat('0', 24) + repeat('3', 6) + repeat('1', 66);
        Logic.Now before = Logic.now(tl, OCT30, at(11, 0), false);
        assertEquals("Можливо увімкнуть о 12:00", before.hint);
        assertEquals(Arrays.asList("Можливо увімкнуть", "12:00", "до 15:00"), Arrays.asList(Logic.widgetNext(before)));
        assertEquals("через 1 год 00 хв · можливе увімкнення до 15:00", Logic.nextDetail(before));
        assertEquals("потім можливе увімкнення до 15:00", before.then);
        assertEquals("Можливо", Logic.compactEvent(before));
        Logic.Now during = Logic.now(tl, OCT30, at(13, 0), false);
        assertEquals(Logic.MAYBE, during.state);
        assertEquals("Можливе увімкнення", during.title);
        assertEquals("Увімкнуть о 15:00", during.hint);
        assertEquals("Увімкнуть", Logic.widgetNext(during)[0]);
        assertEquals("Увімкнуть", Logic.compactEvent(during));
        assertTrue(Logic.heroDescription(during).contains("Можливе увімкнення"));
        // the window began at midnight, after yesterday's outage
        Logic.Now midnight = Logic.now(repeat('3', 6) + repeat('1', 90), OCT30, at(1, 0), false, repeat('0', 48));
        assertEquals("Можливе увімкнення", midnight.title);
        assertEquals("Увімкнуть о 03:00", midnight.hint);
    }

    @Test public void possibleWindowWithPowerKeepsItsWords() {
        String tl = repeat('1', 24) + repeat('3', 6) + repeat('1', 66);
        assertEquals("Можливо вимкнуть о 12:00", Logic.now(tl, OCT30, at(11, 0), false).hint);
        Logic.Now during = Logic.now(tl, OCT30, at(13, 0), false);
        assertEquals("Можливе вимкнення", during.title);
        assertEquals("Буде світло о 15:00", during.hint);
        assertEquals("Буде світло", Logic.compactEvent(during));
        Logic.Now unknown = Logic.now(repeat('3', 6) + repeat('1', 90), OCT30, at(1, 0), false);
        assertEquals("Можливе вимкнення", unknown.title);
        assertEquals("Вимкнуть", Logic.compactEvent(Logic.now(repeat('1', 24) + repeat('0', 72), OCT30, at(11, 0), false)));
    }

    @Test public void possibleWindowAndItsDefiniteSuccessorUseOneDirectionRule() {
        for (char previous : new char[] {'0', '1'}) {
            boolean restored = previous == '0';
            String label = restored ? "Можливе увімкнення" : "Можливе вимкнення";
            String upcoming = restored ? "Можливо увімкнуть" : "Можливо вимкнуть";
            for (char next : new char[] {'0', '1'}) {
                String tl = repeat(previous, 24) + repeat('3', 4) + repeat(next, 20);
                String definite = next == '1' ? "Увімкнуть" : "Вимкнуть";
                Logic.Now before = Logic.now(tl, OCT30, at(10, 0), false);
                assertEquals(upcoming, Logic.heroFuture(before, "")[0]);
                assertEquals(upcoming, Logic.widgetFuture(before)[0]);
                Logic.Now during = Logic.now(tl, OCT30, at(13, 0), false);
                assertEquals(label, during.title);
                assertEquals(label, Logic.intervalTitle(tl, 24, OCT30, java.util.Map.of()));
                assertEquals(List.of("Можливо\nдо 14:00"), Logic.tileFormats(during));
                String display = definite;
                if (next == '1' && !restored) display = "Буде світло";
                assertEquals(display, Logic.heroFuture(during, "")[0]);
                assertEquals(display, Logic.widgetFuture(during)[0]);

                Logic.Alerts settings = new Logic.Alerts();
                settings.leadOn = 10;
                settings.leadOff = 30;
                List<Logic.Event> events = Logic.events(home(), tl, OCT30, at(10, 0), settings);
                assertEquals(2, events.size());
                assertNotEquals(events.get(0).key(), events.get(1).key());
                Logic.Event possibleEvent = events.get(0);
                assertEquals(at(12, 0) - (restored ? 600 : 1800), possibleEvent.at);
                Logic.Notice notice = Logic.eventText(possibleEvent, tl, OCT30);
                assertEquals(Logic.MAYBE, notice.state);
                assertTrue(notice.title.endsWith(label));
                assertEquals(at(14, 0) - (next == '1' ? 600 : 1800), events.get(1).at);
                assertTrue(Logic.eventText(events.get(1), tl, OCT30).title.endsWith(definite + " світло"));

                settings.on = false;
                List<Logic.Event> offOnly = Logic.events(home(), tl, OCT30, at(10, 0), settings);
                assertEquals((restored ? 0 : 1) + (next == '0' ? 1 : 0), offOnly.size());
                assertTrue(offOnly.stream().allMatch(event -> event.kind == Logic.Event.SOON_OFF));
                settings.on = true;
                settings.off = false;
                List<Logic.Event> onOnly = Logic.events(home(), tl, OCT30, at(10, 0), settings);
                assertEquals((restored ? 1 : 0) + (next == '1' ? 1 : 0), onOnly.size());
                assertTrue(onOnly.stream().allMatch(event -> event.kind == Logic.Event.SOON_ON));
            }
        }
    }

    @Test public void anImmediatePossibleReminderExpiresAtTheDefiniteChange() {
        Logic.Alerts settings = new Logic.Alerts();
        settings.leadOn = 0;
        settings.leadOff = 0;
        for (char previous : new char[] {'0', '1'}) {
            String tl = repeat(previous, 24) + repeat('3', 4) + repeat('0', 20);
            Logic.Event possible = Logic.events(home(), tl, OCT30, at(10, 0), settings).get(0);
            assertEquals(at(12, 0), possible.at);
            assertEquals(at(14, 0), Logic.eventText(possible, tl, OCT30).until);
        }
    }

    @Test public void possibleIntervalUsesHistoryAcrossMidnightAndStopsAtUnknown() {
        String day = repeat('3', 6) + repeat('1', 42);
        LocalDate yesterday = OCT30.minusDays(1);
        assertEquals("Можливе увімкнення",
                Logic.intervalTitle(day, 0, OCT30, java.util.Map.of(yesterday, repeat('0', 47) + '3')));
        assertEquals("Можливе вимкнення", Logic.intervalTitle(day, 0, OCT30, java.util.Map.of()));
        String gap = repeat('0', 23) + '2' + repeat('3', 4) + repeat('0', 20);
        assertEquals("Можливе вимкнення", Logic.intervalTitle(gap, 24, OCT30, java.util.Map.of()));
        assertEquals(1, Logic.events(home(), gap, OCT30, at(10, 0), new Logic.Alerts()).size());
    }

    @Test public void everyEventThroughTheDataMidnightGetsTheLimit() {
        String light = repeat('1', 45);
        String today = light + "000";
        String missing = repeat('2', 48);
        long now = at(22, 0);
        for (String tl : List.of(today, today + missing)) {
            Logic.Now n = Logic.now(tl, OCT30, now, false);
            assertEquals(List.of("Вимкнуть", "22:30", "до 24:00"), Arrays.asList(Logic.heroFuture(n, "")));
            assertEquals("до 24:00", Logic.widgetFuture(n)[2]);
            assertEquals(0, n.confirmedEnd);
            assertTrue(Logic.heroDescription(n).contains("світла не буде до 24:00, графіка на завтра ще немає"));
        }
        Logic.Now known = Logic.now(today + repeat('1', 48), OCT30, now, false);
        assertEquals(D31, known.confirmedEnd);
        assertFalse(Logic.heroDescription(known).contains("графіка на завтра ще немає"));
        // every event lasting to the data's midnight says so (2026-12-13); data that stops inside a day claims nothing
        java.util.Map<String, String> ends = new java.util.LinkedHashMap<>();
        ends.put(light + "022" + missing, "");
        ends.put(light + "333" + missing, "до 24:00");
        ends.put(repeat('0', 45) + "111" + missing, "до 24:00");
        ends.put(repeat('3', 45) + "000" + missing, "до 24:00");
        ends.put(today + "22" + repeat('1', 46), "до 24:00");
        ends.put(today + repeat('0', 48), "до 24:00");
        for (var e : ends.entrySet()) {
            Logic.Now other = Logic.now(e.getKey(), OCT30, now, false);
            assertEquals(e.getKey(), e.getValue(), Logic.heroFuture(other, "")[2]);
            assertEquals(e.getKey(), e.getValue(), Logic.widgetFuture(other)[2]);
            assertFalse("only an outage is the widget's outage to midnight", other.outageToMidnight && other.next != Logic.OFF);
        }
        Logic.Now during = Logic.now(today + missing, OCT30, at(23, 0), false);
        assertEquals(List.of("Без увімкнень", "до 24:00", "графіка на завтра ще немає"),
                Arrays.asList(Logic.heroFuture(during, "")));
    }

    @Test public void dayWithoutTomorrowSaysNoChangeUntilMidnight() {
        String on = repeat('1', 48) + repeat('2', 48);
        Logic.Now n = Logic.now(on, OCT30, at(12, 0), false);
        // the widget has no room for the reason; the card says it under the clock
        assertEquals(Arrays.asList("Без вимкнень", "до 24:00", ""), Arrays.asList(Logic.widgetFuture(n)));
        assertEquals(Arrays.asList("Без вимкнень", "до 24:00", "графіка на завтра ще немає"), Arrays.asList(Logic.heroFuture(n, "", false)));
        assertEquals(Logic.ON, Logic.widgetRightState(n, "до 24:00"));
        assertEquals(Logic.ON, Logic.futureTitleState(n));
        assertTrue(Logic.heroDescription(n).contains("Без вимкнень до 24:00, графіка на завтра ще немає"));
        Logic.Now off = Logic.now(repeat('0', 48) + repeat('2', 48), OCT30, at(12, 0), false);
        assertEquals(Arrays.asList("Без увімкнень", "до 24:00", ""), Arrays.asList(Logic.widgetFuture(off)));
        assertEquals(Logic.OFF, Logic.widgetRightState(off, "до 24:00"));
        Logic.Now maybe = Logic.now(repeat('3', 48) + repeat('2', 48), OCT30, at(12, 0), false);
        assertEquals(Arrays.asList("Без змін", "до 24:00", ""), Arrays.asList(Logic.widgetFuture(maybe)));
    }

    @Test public void unknownIsGreyOnTheRightEvenWithPower() {
        // known till 18:00, nothing after: the words about the unknown stay grey
        Logic.Now n = Logic.now(repeat('1', 36) + repeat('2', 60), OCT30, at(12, 0), false);
        assertEquals(Arrays.asList("Далі даних немає", "до 18:00", ""), Arrays.asList(Logic.widgetFuture(n)));
        assertEquals(Logic.UNKNOWN, Logic.widgetRightState(n, "до 18:00"));
        assertEquals(Logic.UNKNOWN, Logic.futureTitleState(n));
        Logic.Now none = Logic.now(repeat('1', 96), OCT30, at(12, 0), false);
        assertEquals(Logic.UNKNOWN, Logic.futureTitleState(none));  // "Сьогодні й завтра" names no state
        assertEquals(Logic.ON, Logic.widgetRightState(none, "Без вимкнень"));
    }
}
