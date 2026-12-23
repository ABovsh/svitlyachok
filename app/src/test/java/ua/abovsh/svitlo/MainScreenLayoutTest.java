package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import ua.abovsh.svitlo.MainScreenGeometryFixture.Scenario;

/**
 * The main screen as agreed on 2026-11-23 and 2026-11-30: the schedule under its own «ГРАФІК» heading
 * with one time line, one share button for both days, and the room between sections taken only
 * from height the screen has spare, so a short screen keeps the compact page.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MainScreenLayoutTest {
    private static final int DPI = 420;
    private static final String CHECKED = "перевірено 13:00 · отримано 12:00";

    /** What one layout pass of the main screen gave, in dp. */
    private record Page(float heroToHeading, float cardToButtons, float content, float viewport,
                        int shares, String shareDescription, boolean heading, boolean checkedInHeading,
                        boolean oldLine) {}

    private static float dp(int px) {
        return px * 160f / DPI;
    }

    private static Page open(int widthDp, int heightDp, int places) throws Exception {
        MainScreenGeometryFixture.profile(widthDp, 1f, "dark", DPI);
        MainScreenGeometryFixture.seed(RuntimeEnvironment.getApplication(), "dark", Scenario.NORMAL, 15, places);
        try (var controller = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
            MainActivity activity = controller.get();
            View root = activity.getWindow().getDecorView();
            int w = Math.round(widthDp * DPI / 160f);
            int h = Math.round(heightDp * DPI / 160f);
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, w, h);
            HeroCard hero = descendants(root, HeroCard.class).get(0);
            TextView heading = text(root, "ГРАФІК");
            TextView checked = text(root, CHECKED);
            DayHeader today = descendants(root, DayHeader.class).get(0);
            ViewGroup card = (ViewGroup) today.getParent().getParent().getParent();
            View buttons = descendants(root, ActionButton.class).get(0);
            List<View> shares = new ArrayList<>();
            for (View v : descendants(root, View.class)) {
                CharSequence d = v.getContentDescription();
                if (visible(v, root) && d != null && d.toString().startsWith("Поділитися")) shares.add(v);
            }
            boolean oldLine = descendants(root, TextView.class).stream()
                    .anyMatch(t -> t.getText().toString().startsWith("Графік оновлено"));
            return new Page(dp(top(heading != null ? heading : today, root) - bottom(hero, root)),
                    dp(top(buttons, root) - bottom(card, root)),
                    dp(activity.page.getHeight()),
                    dp(activity.scroll.getHeight() - activity.scroll.getPaddingTop() - activity.scroll.getPaddingBottom()),
                    shares.size(), shares.isEmpty() ? "" : shares.get(0).getContentDescription().toString(),
                    heading != null, checked != null && top(checked, root) < top(today, root), oldLine);
        }
    }

    @Test
    public void oneShareButtonSendsBothDays() throws Exception {
        Page page = open(393, 891, 4);
        assertEquals("one share button on the schedule", 1, page.shares);
        assertTrue(page.shareDescription, page.shareDescription.contains("сьогодні й завтра"));
    }

    @Test
    public void theScheduleHasItsHeadingWithTheOnlyTimeLine() throws Exception {
        Page page = open(393, 891, 4);
        assertTrue("«ГРАФІК» above the days", page.heading);
        assertTrue("the checked time stands in the heading, above the days", page.checkedInHeading);
        assertFalse("no second time line under the grid", page.oldLine);
    }

    @Test
    public void aTallScreenSpendsItsSpareHeightOnTheAgreedGaps() throws Exception {
        Page page = open(393, 891, 4);
        assertEquals("hero → «ГРАФІК» as agreed", 20, page.heroToHeading, 1.5f);
        assertEquals("schedule → buttons as agreed", 20, page.cardToButtons, 1.5f);
        assertTrue("the page still fits: " + page.content + " > " + page.viewport, page.content <= page.viewport + 1);
    }

    @Test
    public void aShortScreenKeepsTheCompactGapsAndGivesNoExtraHeight() throws Exception {
        Page small = open(360, 600, 4);
        Page smaller = open(360, 420, 4);
        assertEquals("hero → «ГРАФІК» stays compact", 6, small.heroToHeading, 1.5f);
        assertEquals("schedule → buttons stays compact", 8, small.cardToButtons, 1.5f);
        assertEquals("no room is added once the page scrolls anyway", smaller.content, small.content, 0.5f);
    }

    @Test
    public void aPageThatCanFitIsNotPushedPastTheScreen() throws Exception {
        Page one = open(360, 600, 1);
        assertTrue("one place fits on a small screen: " + one.content + " > " + one.viewport, one.content <= one.viewport + 1);
        assertTrue("its spare height goes to the gaps", one.heroToHeading > 7);
    }

    /** Since 2026-12-08: a change sits in the heading as yellow «змінено 12:40 ›», no line over the grid, and opens what moved. */
    @Test
    public void aChangeStandsInTheHeadingInYellowAndOpensWhatMoved() throws Exception {
        var app = RuntimeEnvironment.getApplication();
        MainScreenGeometryFixture.profile(393, 1f, "dark", DPI);
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15, 4);
        Logic.Place p = Prefs.place(app, Prefs.current(app));
        long now = Sync.now();
        java.time.LocalDate today = Logic.today(now);
        String shown = Logic.day(Store.data(app, p.region), p.group, today);
        String was = shown.charAt(40) == '1' ? shown.substring(0, 40) + "0" + shown.substring(41) : shown.substring(0, 40) + "1" + shown.substring(41);
        Prefs.setChange(app, p.id, today + "|" + was + "|" + shown + "|" + (now - 1200) + "|26");
        try (var controller = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
            View root = controller.get().getWindow().getDecorView();
            root.measure(View.MeasureSpec.makeMeasureSpec(1032, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2339, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1032, 2339);
            String line = "перевірено 13:00 · змінено 12:40 ›";
            TextView heading = text(root, line);
            assertTrue("the change replaces «отримано» in the heading", heading != null);
            assertTrue("above the days", top(heading, root) < top(descendants(root, DayHeader.class).get(0), root));
            android.text.Spanned words = (android.text.Spanned) heading.getText();
            var yellow = words.getSpans(0, words.length(), android.text.style.ForegroundColorSpan.class);
            assertEquals(1, yellow.length);
            assertEquals("only «змінено 12:40 ›» is yellow", line.indexOf("змінено"), words.getSpanStart(yellow[0]));
            assertEquals(new Ui.Pal(true).accentText, yellow[0].getForegroundColor());
            assertFalse("no line over the grid any more", descendants(root, TextView.class).stream()
                    .anyMatch(t -> t.getText().toString().contains("що змінилося")));
            // a finger's room around the link without growing its row: a tap 8 dp above the text opens it;
            // an attached window, as a click is posted to the view's handler
            controller.visible();
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            heading = text(root, line);
            View owner = (View) heading.getParent();
            while (owner.getTouchDelegate() == null && owner.getParent() instanceof View up) owner = up;
            assertTrue("the link has a touch delegate", owner.getTouchDelegate() != null);
            android.graphics.Rect area = new android.graphics.Rect();
            heading.getDrawingRect(area);
            ((ViewGroup) owner).offsetDescendantRectToMyCoords(heading, area);
            float x = area.centerX(), y = area.top - 8 * DPI / 160f;
            boolean down = owner.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, x, y, 0));
            boolean lifted = owner.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 10, android.view.MotionEvent.ACTION_UP, x, y, 0));
            org.robolectric.shadows.ShadowLooper.idleMainLooper();
            android.app.Dialog near = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue("a tap just above the link opens what moved; touched " + down + "/" + lifted + " at " + y + " of "
                    + ((MainActivity.FingerRoom) owner.getTouchDelegate()).area(), near != null && near.isShowing());
            near.dismiss();
            org.robolectric.shadows.ShadowDialog.reset();
            assertEquals("Графік перевірено о 13:00. Змінено о 12:40. Що змінилося", heading.getContentDescription().toString());
            assertTrue(heading.performClick());
            android.app.Dialog sheet = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue("the tap opens what moved", sheet != null && sheet.isShowing() && descendants(sheet.getWindow().getDecorView(), TextView.class)
                    .stream().anyMatch(t -> t.getText().toString().contains("Що змінилося · " + today.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.forLanguageTag("uk"))))));
            sheet.dismiss();
        }
    }

    /**
     * 2026-12-09, rc.2 on a phone: a place with «змінено 15:33 ›» had «ГРАФІК» and the grid lower than
     * a place with «отримано» — the link's 40 dp touch height grew the row. Switching places keeps every
     * element where it was: the same top for the heading and the days, wide and narrow, with and without.
     */
    @Test
    public void aChangeInTheHeadingMovesNothingOnTheScreen() throws Exception {
        for (int[] screen : new int[][] {{393, 100}, {360, 130}}) {
            int[] plain = headingAndDays(screen[0], screen[1] / 100f, false);
            int[] changed = headingAndDays(screen[0], screen[1] / 100f, true);
            String where = screen[0] + " dp, font " + screen[1] + " %";
            assertEquals(where + ": «ГРАФІК» at the same height", plain[0], changed[0]);
            assertEquals(where + ": the days at the same height", plain[1], changed[1]);
            assertEquals(where + ": the buttons at the same height", plain[2], changed[2]);
        }
    }

    private static int[] headingAndDays(int widthDp, float font, boolean change) throws Exception {
        var app = RuntimeEnvironment.getApplication();
        MainScreenGeometryFixture.profile(widthDp, font, "dark", DPI);
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15, 4);
        Logic.Place p = Prefs.place(app, Prefs.current(app));
        long now = Sync.now();
        java.time.LocalDate today = Logic.today(now);
        String shown = Logic.day(Store.data(app, p.region), p.group, today);
        String was = shown.charAt(40) == '1' ? shown.substring(0, 40) + "0" + shown.substring(41) : shown.substring(0, 40) + "1" + shown.substring(41);
        Prefs.setChange(app, p.id, change ? today + "|" + was + "|" + shown + "|" + (now - 1200) + "|26" : "");
        try (var controller = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
            View root = controller.get().getWindow().getDecorView();
            int width = Math.round(widthDp * DPI / 160f);
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2339, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, 2339);
            TextView word = text(root, "ГРАФІК");
            View buttons = descendants(root, View.class).stream().filter(v -> v.getContentDescription() != null
                    && v.getContentDescription().toString().startsWith("Сповіщення, ")).findFirst().orElseThrow();
            assertTrue(change ? "the change is shown" : "no change is shown",
                    change == descendants(root, TextView.class).stream().anyMatch(t -> t.getText().toString().contains("змінено")));
            return new int[] {top(word, root), top(descendants(root, DayHeader.class).get(0), root), top(buttons, root)};
        }
    }

    /**
     * 2026-12-09: the notification of a change opens what it moved from what it carries, even when the
     * place no longer keeps it (a new day came after), and a notification of a day gone opens nothing.
     */
    @Test
    public void aChangeNotificationOpensWhatItMovedFromItsOwnRecord() throws Exception {
        var app = RuntimeEnvironment.getApplication();
        MainScreenGeometryFixture.profile(393, 1f, "dark", DPI);
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15, 4);
        Logic.Place p = Prefs.place(app, Prefs.current(app));
        long now = Sync.now();
        java.time.LocalDate today = Logic.today(now);
        String shown = Logic.day(Store.data(app, p.region), p.group, today);
        String was = shown.charAt(40) == '1' ? shown.substring(0, 40) + "0" + shown.substring(41) : shown.substring(0, 40) + "1" + shown.substring(41);
        Prefs.setChange(app, p.id, "");
        android.content.Intent tap = new android.content.Intent(app, MainActivity.class)
                .putExtra(MainActivity.EXTRA_PLACE, p.id)
                .putExtra(MainActivity.EXTRA_CHANGE, today + "|" + was + "|" + shown + "|" + (now - 1200) + "|26");
        try (var controller = Robolectric.buildActivity(MainActivity.class, tap).create().start().resume()) {
            android.app.Dialog sheet = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue("the tap on the notification opens what moved", sheet != null && sheet.isShowing()
                    && descendants(sheet.getWindow().getDecorView(), TextView.class).stream()
                    .anyMatch(t -> t.getText().toString().contains("Що змінилося · " + today.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.forLanguageTag("uk"))))));
            sheet.dismiss();
        }
        org.robolectric.shadows.ShadowDialog.reset();
        java.time.LocalDate yesterday = today.minusDays(1);
        tap.putExtra(MainActivity.EXTRA_CHANGE, yesterday + "|" + was + "|" + shown + "|" + (now - 86_400) + "|26");
        try (var controller = Robolectric.buildActivity(MainActivity.class, tap).create().start().resume()) {
            assertTrue("a day gone: the app opens as usual", org.robolectric.shadows.ShadowDialog.getLatestDialog() == null);
        }
    }

    @Test
    public void outageEndFitsBesideTheClockWithoutMovingTheCard() throws Exception {
        for (int width : new int[] {280, 360, 393, 411, 480}) {
            for (float scale : new float[] {1f, 2f}) {
                var app = MainScreenGeometryFixture.profile(width, scale, "dark", DPI);
                MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15);
                Logic.Now n = WidgetArt.model(app, Sync.now(), "p4").now;
                Ui.Pal pal = Ui.pal(app);
                String[] next = Logic.heroFuture(n, "");
                HeroCard card = new HeroCard(app, pal, "Робота", n, next, false);
                // A gap before midnight leaves the reference clock without any side label.
                String partial = "0".repeat(18) + "1".repeat(13) + "0".repeat(16) + "2".repeat(49);
                Logic.Now unknown = Logic.now(partial, Logic.today(Sync.now()), Sync.now(), false);
                assertEquals("", Logic.heroFuture(unknown, "")[2]);
                HeroCard plain = new HeroCard(app, pal, "Робота", unknown, Logic.heroFuture(unknown, ""), false);
                int room = Ui.dp(app, width - 32);
                ViewGeometry.layout(card, room, 0, View.MeasureSpec.UNSPECIFIED);
                ViewGeometry.layout(plain, room, 0, View.MeasureSpec.UNSPECIFIED);
                TextView start = text(card, "15:30");
                TextView end = text(card, "до 19:30");
                assertTrue(card.getHeight() <= plain.getHeight());
                // the clock may give up to a fifth of its size for the end, never more
                assertTrue(start.getTextSize() >= text(plain, "15:30").getTextSize() * .8f - 0.5f);
                assertTrue(card.getContentDescription().toString().contains("до 19:30"));
                if (width > 280 && scale == 1) assertTrue(width + ": known end beside the clock", end != null);
                if (scale == 1) GeometryEvidence.saveView("hero/" + width + ".png", card);
                assertSidePlacement(start, end);
            }
        }
    }

    /** Quarter of an hour before a change the card is lit up: a colour, and nothing in it moves. */
    @Test
    public void aLitCardStandsAsItStoodBefore() throws Exception {
        for (int width : new int[] {320, 360, 411}) {
            for (float scale : new float[] {1f, 1.3f}) {
                var app = MainScreenGeometryFixture.profile(width, scale, "light", DPI);
                MainScreenGeometryFixture.seed(app, "light", Scenario.NORMAL, 15);
                Logic.Now n = WidgetArt.model(app, Sync.now(), "p4").now;
                int[] calm = rows(app, n, false, width);
                int[] lit = rows(app, n, true, width);
                assertEquals(calm.length, lit.length);
                for (int i = 0; i < calm.length; i++) assertEquals(width + "/" + scale + " row " + i, calm[i], lit[i], Ui.dp(app, 1));
            }
        }
    }

    /** The height of the card and where every line of it stands. */
    private static int[] rows(android.content.Context app, Logic.Now n, boolean lit, int width) {
        HeroCard card = new HeroCard(app, Ui.pal(app), "Робота", n, Logic.heroFuture(n, ""), lit);
        ViewGeometry.layout(card, Ui.dp(app, width - 32), 0, View.MeasureSpec.UNSPECIFIED);
        return java.util.stream.IntStream.concat(java.util.stream.IntStream.of(card.getHeight()),
                descendants(card, TextView.class).stream().mapToInt(t -> t.getTop() + t.getBaseline())).toArray();
    }

    /**
     * What follows the event stands beside its clock for a switch-on as for an outage, and on a
     * narrow phone the clocks give up to a fifth of their size rather than hide it (2026-12-13:
     * the card showed «Увімкнуть 12:30» with no «до 14:00»).
     */
    @Test
    public void everyEventKeepsItsEndBesideTheClock() throws Exception {
        String today = "1".repeat(10) + "0".repeat(8) + "11" + "0000" + "01" + "11" + "0".repeat(10) + "1".repeat(10);
        String tl = today + "2".repeat(48);
        java.time.ZoneId kyiv = java.time.ZoneId.of("Europe/Kyiv");
        String[][] cases = {{"11:21", "12:30", "до 14:00"}, {"13:05", "14:00", "до 19:00"}};
        for (int width : new int[] {360, 393, 411, 480}) {
            var app = MainScreenGeometryFixture.profile(width, 1f, "dark", DPI);
            for (String[] c : cases) {
                String[] at = c[0].split(":");
                long now = java.time.ZonedDateTime.of(2026, 12, 13, Integer.parseInt(at[0]), Integer.parseInt(at[1]), 0, 0, kyiv).toEpochSecond();
                Logic.Now n = Logic.now(tl, Logic.today(now), now, false);
                String[] next = Logic.heroFuture(n, "");
                assertEquals(c[0], c[2], next[2]);
                HeroCard card = new HeroCard(app, Ui.pal(app), "Дача · Київська область · черга 4.2", n, next, false);
                HeroCard plain = new HeroCard(app, Ui.pal(app), "Дача · Київська область · черга 4.2", n, new String[] {next[0], next[1], ""}, false);
                int room = Ui.dp(app, width - 32);
                ViewGeometry.layout(card, room, 0, View.MeasureSpec.UNSPECIFIED);
                ViewGeometry.layout(plain, room, 0, View.MeasureSpec.UNSPECIFIED);
                TextView clock = text(card, c[1]);
                TextView end = text(card, c[2]);
                assertTrue(width + " " + c[0] + ": «" + c[2] + "» beside " + c[1], end != null);
                assertSidePlacement(clock, end);
                assertTrue(width + " " + c[0] + ": the end stays inside the card", end.getRight() <= card.getWidth() - card.getPaddingRight());
                assertTrue("the clock keeps at least 80 %", clock.getTextSize() >= text(plain, c[1]).getTextSize() * .8f - 0.5f);
                assertTrue("the end never makes the card taller", card.getHeight() <= plain.getHeight());
            }
        }
    }

    /**
     * An event whose state lasts to the data's midnight keeps its end too (2026-12-13: «Увімкнуть 19:00» stood bare
     * before a light that ran to an unpublished midnight), today's midnight or tomorrow's alike, never hidden.
     */
    @Test
    public void anEndAtTheDataMidnightStaysBesideTheClock() throws Exception {
        String today = "1".repeat(10) + "0".repeat(8) + "1".repeat(12) + "0".repeat(8) + "1".repeat(10);
        long now = java.time.ZonedDateTime.of(2026, 12, 13, 16, 1, 0, 0, java.time.ZoneId.of("Europe/Kyiv")).toEpochSecond();
        String[][] cases = {{today + "2".repeat(48), "до 24:00"}, {today + "1".repeat(48), "до 24:00"}};
        for (int width : new int[] {360, 393, 411, 480}) {
            var app = MainScreenGeometryFixture.profile(width, 1f, "dark", DPI);
            for (String[] c : cases) {
                Logic.Now n = Logic.now(c[0], Logic.today(now), now, false);
                String[] next = Logic.heroFuture(n, "");
                HeroCard card = new HeroCard(app, Ui.pal(app), "Дача · Київська область · черга 4.2", n, next, false);
                ViewGeometry.layout(card, Ui.dp(app, width - 32), 0, View.MeasureSpec.UNSPECIFIED);
                TextView clock = text(card, "19:00");
                TextView end = text(card, c[1]);
                assertTrue(width + ": «" + c[1] + "» beside 19:00", end != null);
                assertTrue(clock.getRight() <= end.getLeft());
                android.text.Layout layout = end.getLayout();
                int last = end.getTop() + layout.getLineBaseline(layout.getLineCount() - 1);
                assertEquals(width + ": the end's last line stands on the clock's baseline", clock.getTop() + clock.getBaseline(), last);
                assertTrue(width + ": the end stays inside the card", end.getRight() <= card.getWidth() - card.getPaddingRight());
                assertTrue(width + ": the end stays under the title", end.getTop() >= text(card, "Увімкнуть").getBottom());
            }
        }
    }

    private static void assertSidePlacement(TextView start, TextView side) {
        if (side == null) return;
        assertTrue(start.getRight() <= side.getLeft());
        assertEquals(start.getTop() + start.getBaseline(), side.getTop() + side.getBaseline());
    }

    @Test
    public void midnightLimitKeepsTheClockRowAndTheNoRoomFallback() {
        long now = Scenario.NORMAL.now;
        String prefix = "0".repeat(18) + "1".repeat(13);
        String missing = "2".repeat(48);
        Logic.Now limited = Logic.now(prefix + "0".repeat(17) + missing, Logic.today(now), now, false);
        Logic.Now confirmed = Logic.now(prefix + "0".repeat(8) + "1".repeat(9) + missing, Logic.today(now), now, false);
        for (int width : new int[] {280, 360, 393, 411, 480}) {
            for (float scale : new float[] {1f, 2f}) {
                var app = MainScreenGeometryFixture.profile(width, scale, "dark", DPI);
                HeroCard reference = new HeroCard(app, Ui.pal(app), "Дім", confirmed, Logic.heroFuture(confirmed, ""), false);
                HeroCard card = new HeroCard(app, Ui.pal(app), "Дім", limited, Logic.heroFuture(limited, ""), false);
                int room = Ui.dp(app, width - 32);
                ViewGeometry.layout(reference, room, 0, View.MeasureSpec.UNSPECIFIED);
                ViewGeometry.layout(card, room, 0, View.MeasureSpec.UNSPECIFIED);
                TextView clock = text(card, "15:30");
                TextView start = text(reference, "15:30");
                // the midnight limit stands like any known end: beside the clock, which may give up a fifth
                assertTrue(clock.getTextSize() >= start.getTextSize() * .8f - 0.5f);
                TextView side = text(card, "до 24:00");
                TextView known = text(reference, "до 19:30");
                if (width > 280 && scale == 1) assertTrue(width + ": both ends beside the clock", side != null && known != null);
                if (side != null && known != null) assertEquals(known.getTextSize(), side.getTextSize(), 0);
                assertSidePlacement(clock, side);
                assertTrue(text(card, "графіка на завтра ще немає") == null);
                assertTrue(card.getContentDescription().toString().contains("до 24:00, графіка на завтра ще немає"));
            }
        }
    }

    @Test
    public void urgentTileNamesTheEventWithoutChangingRowHeight() {
        long now = Scenario.NORMAL.now + 1200;
        for (String theme : List.of("dark", "light")) {
            for (int width : new int[] {186, 220, 128, 160}) {
                var app = MainScreenGeometryFixture.profile(411, width == 128 ? 2f : 1f, theme, DPI);
                for (char after : new char[] {'0', '1', '3'}) {
                    String day = (after == '1' ? "0" : "1").repeat(27) + String.valueOf(after).repeat(21);
                    Logic.Now n = Logic.now(day, Logic.today(now), now, false);
                    Logic.Place p = AndroidRegressionFixture.place("p4", "Робота");
                    PlaceTile plain = new PlaceTile(app, Ui.pal(app), p, n, true, false, "83%");
                    PlaceTile lit = new PlaceTile(app, Ui.pal(app), p, n, true, true, "83%");
                    ViewGeometry.layout(plain, Ui.dp(app, width), 0, View.MeasureSpec.UNSPECIFIED);
                    ViewGeometry.layout(lit, Ui.dp(app, width), 0, View.MeasureSpec.UNSPECIFIED);
                    assertEquals(plain.getHeight(), lit.getHeight());
                    String event = after == '1' ? "Увімкнуть о 13:30" : "Вимкнуть о 13:30";
                    assertTrue(text(plain, event) == null);
                    if (after == '3' || width == 128) assertTrue(text(lit, event) == null);
                    else if (width >= 186) assertTrue(event, text(lit, event) != null);
                    String spoken = lit.getContentDescription().toString();
                    assertTrue(spoken, spoken.contains(n.title) && spoken.contains(n.hint));
                }
            }
        }
    }

    @Test
    public void urgentTileAndHeroKeepThePageStillWithFourPlacesAndANotice() throws Exception {
        for (int width : new int[] {360, 411}) {
            List<Integer> plain = null;
            for (int lead : new int[] {10, 30}) {
                var app = MainScreenGeometryFixture.profile(width, 1, "dark", DPI);
                MainScreenGeometryFixture.seed(app, "dark", Scenario.SOON_OFF, lead);
                var feed = app.getSharedPreferences("feed", 0);
                String key = "json_kyiv_region";
                var data = new org.json.JSONObject(feed.getString(key, ""));
                data.put("attention", new org.json.JSONObject().put("text", "Діють стабілізаційні відключення."));
                feed.edit().putString(key, data.toString()).apply();
                try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
                    MainActivity a = host.get();
                    View root = a.getWindow().getDecorView();
                    ViewGeometry.layout(root, Ui.dp(a, width), Ui.dp(a, 640), View.MeasureSpec.EXACTLY);
                    var tiles = descendants(root, PlaceTile.class);
                    assertEquals(4, tiles.size());
                    assertEquals(1, descendants(root, Notices.SignView.class).size());
                    HeroCard hero = descendants(root, HeroCard.class).get(0);
                    if (width == 411) {
                        assertEquals(lead == 30, text(tiles.get(3), "Вимкнуть о 17:30") != null);
                        assertTrue(text(hero, "до 19:30") != null);
                    }
                    List<Integer> positions = List.of(tiles.get(3).getHeight(), hero.getHeight(),
                            top(text(root, "ГРАФІК"), root), top(descendants(root, BarView.class).get(0), root),
                            top(descendants(root, ActionButton.class).get(0), root), a.page.getHeight());
                    if (plain == null) plain = positions;
                    else assertEquals(plain, positions);
                    GeometryEvidence.saveView("overview/" + width + "-" + lead + ".png", a.page);
                }
            }
        }
    }

    @Test
    public void changeIntervalHasItsOwnTintAndNoAction() throws Exception {
        var app = MainScreenGeometryFixture.profile(411, 1f, "dark", DPI);
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15);
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            long now = Sync.now();
            var day = Logic.today(now);
            String was = "1".repeat(48);
            String added = "1".repeat(37) + "00" + "1".repeat(9);
            for (boolean cancel : new boolean[] {false, true}) {
                String pair = cancel ? added + "|" + was : was + "|" + added;
                ChangeSheet.show(host.get(), Logic.changed(day + "|" + pair + "|" + now + "|26", day, now));
                var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
                View root = dialog.getWindow().getDecorView();
                TextView time = text(root, "18:30–19:30");
                assertTrue("separate interval", time != null && time.getBackground() != null);
                ViewGeometry.layout(root, Ui.dp(app, 411), Ui.dp(app, 891), View.MeasureSpec.EXACTLY);
                GeometryEvidence.saveView("change/" + cancel + ".png", (View) time.getParent().getParent());
                assertFalse(time.isClickable());
                assertEquals(cancel ? host.get().pal.onText : host.get().pal.offText, time.getCurrentTextColor());
                assertTrue(text(root, cancel ? "Додано світло" : "Додано вимкнення") != null);
                assertTrue(text(root, "Світла на 1 год " + (cancel ? "більше" : "менше")) != null);
                dialog.dismiss();
            }
        }
    }

    @Test
    public void changeIntervalWrapsByDateAndKeepsBothSummaries() throws Exception {
        var app = MainScreenGeometryFixture.profile(280, 2f, "light", DPI);
        MainScreenGeometryFixture.seed(app, "light", Scenario.NORMAL, 15);
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            long now = Sync.now();
            var day = Logic.today(now);
            String was = "1".repeat(48);
            String pair = day + "|" + was + "|" + "1".repeat(44) + "0000|" + now + "|26\n"
                    + day.plusDays(1) + "|" + was + "|00" + "1".repeat(46) + "|" + now + "|0";
            ChangeSheet.show(host.get(), Logic.changed(pair, day, now));
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            View root = dialog.getWindow().getDecorView();
            ViewGeometry.layout(root, Ui.dp(app, 280), Ui.dp(app, 800), View.MeasureSpec.EXACTLY);
            assertTrue(text(root, "Світла на 2 год менше") != null);
            assertTrue(text(root, "Світла на 1 год менше") != null);
            int intervals = 0;
            for (TextView t : descendants(root, TextView.class)) {
                if (!t.getText().toString().contains("22:00")) continue;
                assertEquals("1.11 22:00 — 2.11 01:00", t.getText().toString().replace('\u00a0', ' '));
                assertEquals(2, t.getLineCount());
                assertTrue(t.getLayout().getLineEnd(0) >= 11 && t.getLayout().getLineEnd(0) <= 14);
                intervals++;
            }
            assertEquals(2, intervals);
            dialog.dismiss();
        }
    }

    @Test
    public void pencilUsesFreeSpaceAndLeavesPlaceAndBellAtTheSameHeight() throws Exception {
        for (int width : new int[] {280, 360, 411, 480}) {
            var app = MainScreenGeometryFixture.profile(width, width == 280 ? 2f : 1f, "dark", DPI);
            MainScreenGeometryFixture.seed(app, "dark", width == 280 ? Scenario.LONG : Scenario.NORMAL, 15);
            try (var host = Robolectric.buildActivity(SettingsActivity.class).setup()) {
                View root = host.get().getWindow().getDecorView();
                String name = Prefs.place(app, "p4").name;
                ViewGeometry.layout(root, Ui.dp(app, width), Ui.dp(app, 800), View.MeasureSpec.EXACTLY);
                FlowRow title = (FlowRow) text(root, name).getParent();
                ViewGroup row = (ViewGroup) title.getParent().getParent();
                assertTrue(((View) title.getParent()).isClickable());
                assertTrue(row.getChildAt(2).isClickable());
                if (width >= 360) assertTrue("accent pencil after the queue", pencilInk(title));
                int height = row.getHeight();
                int bell = row.getChildAt(2).getTop();
                assertTrue(text(root, "Змінити порядок ›").performClick());
                ViewGeometry.layout(root, Ui.dp(app, width), Ui.dp(app, 800), View.MeasureSpec.EXACTLY);
                FlowRow sorting = (FlowRow) text(root, name).getParent();
                ViewGroup sorted = (ViewGroup) sorting.getParent().getParent();
                assertFalse(pencilInk(sorting));
                assertEquals(height, sorted.getHeight());
                assertEquals(bell, sorted.getChildAt(2).getTop());
            }
        }
    }

    private static boolean pencilInk(FlowRow title) {
        var bitmap = android.graphics.Bitmap.createBitmap(title.getWidth(), title.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        title.draw(new android.graphics.Canvas(bitmap));
        int accent = Ui.pal(title.getContext()).accentText;
        View queue = title.getChildAt(1);
        for (int x = queue.getRight() + 1; x < title.getWidth(); x++) {
            for (int y = queue.getTop(); y < queue.getBottom(); y++) {
                if (bitmap.getPixel(x, y) == accent) return true;
            }
        }
        return false;
    }

    @Test
    public void newPlaceExplainsTheAutomaticNameAndOpensAnEmptyEditor() throws Exception {
        var app = MainScreenGeometryFixture.profile(360, 1f, "dark", DPI);
        MainScreenGeometryFixture.seed(app, "dark", Scenario.NORMAL, 15);
        for (boolean first : new boolean[] {false, true}) {
            if (first) Prefs.savePlaces(app, List.of());
            try (var host = Robolectric.buildActivity(SetupActivity.class).setup()) {
                View root = host.get().getWindow().getDecorView();
                assertTrue("automatic name", text(root, "Назва за номером черги") != null);
                TextView action = text(root, "Ввести свою назву");
                assertEquals(host.get().pal.accentText, action.getCurrentTextColor());
                if (first) {
                    assertTrue(text(root, "3.2").performClick());
                    assertTrue(text(root, "Черга 3.2") != null);
                    assertTrue(text(root, "Ввести свою назву") == null);
                }
                assertTrue(((View) action.getParent().getParent()).performClick());
                var editor = descendants(root, android.widget.EditText.class).get(0);
                assertTrue(visible(editor, root));
                assertEquals("", editor.getText().toString());
                assertTrue(descendants(root, TextView.class).stream().filter(v -> visible(v, root) && v.isClickable()
                        && "Дім".contentEquals(v.getText())).findFirst().orElseThrow().performClick());
                assertEquals("Дім", editor.getText().toString());
            }
        }
    }

    @Test
    public void helpShowsClockAndMessageWithSpokenFacts() throws Exception {
        var app = MainScreenGeometryFixture.profile(360, 1f, "light", DPI);
        MainScreenGeometryFixture.seed(app, "light", Scenario.NORMAL, 15);
        try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
            AlertsSheet.help(host.get(), Prefs.place(app, "p4"));
            var dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog();
            View root = dialog.getWindow().getDecorView();
            ViewGeometry.layout(root, Ui.dp(app, 360), Ui.dp(app, 800), View.MeasureSpec.EXACTLY);
            GeometryEvidence.saveView("help.png", (View) text(root, "Графік свіжий").getParent().getParent().getParent());
            for (String label : List.of("Графік свіжий", "Екстрені відключення не оголошено")) {
                ViewGroup row = (ViewGroup) text(root, label).getParent().getParent();
                assertTrue(row.getContentDescription().toString().startsWith(label + ". "));
                assertTrue(label, row.getChildAt(0) instanceof android.widget.ImageView icon && icon.getDrawable() != null);
            }
            dialog.dismiss();
        }
    }

    private static int top(View v, View root) {
        int y = 0;
        while (v != root && v.getParent() instanceof View parent) {
            y += v.getTop() - parent.getScrollY();
            v = parent;
        }
        return y;
    }

    private static int bottom(View v, View root) {
        return top(v, root) + v.getHeight();
    }

    /** The window of a test is never attached, so isShown() is always false: walk the parents. */
    private static boolean visible(View v, View root) {
        for (View at = v; at != null; at = at.getParent() instanceof View parent ? parent : null) {
            if (at.getVisibility() != View.VISIBLE) return false;
            if (at == root) return true;
        }
        return false;
    }

    private static TextView text(View root, String value) {
        for (TextView t : descendants(root, TextView.class)) {
            if (visible(t, root) && value.contentEquals(t.getText())) return t;
        }
        return null;
    }

    private static <T extends View> List<T> descendants(View view, Class<T> type) {
        List<T> found = new ArrayList<>();
        collect(view, type, found);
        return found;
    }

    private static <T extends View> void collect(View view, Class<T> type, List<T> found) {
        if (type.isInstance(view)) found.add(type.cast(view));
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), type, found);
        }
    }
}
