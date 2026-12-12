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
