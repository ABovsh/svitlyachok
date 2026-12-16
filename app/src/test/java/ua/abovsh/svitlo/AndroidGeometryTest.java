package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;

@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AndroidGeometryTest extends AndroidRegressionFixture {
    private static final String SHARE = "69%";
    private static final boolean[] THEMES = {false, true};

    @Test
    public void threeTilesKeepTheirNamesAndSharesInsideSeparateInkBounds() {
        for (boolean dark : THEMES) {
            Context sized = profile(360, dark);
            Ui.Pal palette = new Ui.Pal(dark);
            AdaptiveGrid grid = new AdaptiveGrid(sized, 2, 8);
            for (String name : new String[] {"Бібліотека", "Клуб", "Музей"}) {
                grid.addView(new PlaceTile(sized, palette, place("p1", name), powerNow(),
                        false, false, SHARE));
            }
            layOut(grid, Ui.dp(sized, 328));
            assertEquals(3, grid.getChildCount());
            assertEquals(grid.getChildAt(0).getWidth(), grid.getChildAt(1).getWidth());
            assertEquals(grid.getChildAt(0).getTop(), grid.getChildAt(1).getTop());
            assertTrue(grid.getChildAt(2).getTop() >= grid.getChildAt(0).getBottom());
            ViewGroup tile = (ViewGroup) grid.getChildAt(0);
            TextView name = text(tile, "Бібліотека");
            TextView share = text(tile, SHARE);
            assertEquals(1, name.getLineCount());
            assertComplete(name);
            assertComplete(share);
            assertFalse("Name and percentage ink must not overlap",
                    RectF.intersects(inkBounds(name), inkBounds(share)));
        }
    }

    @Test
    public void tileStateStartsUnderTheNameAndTheShareKeepsTheBulbMargin() {
        for (boolean dark : THEMES) {
            Context sized = profile(360, dark);
            AdaptiveGrid grid = new AdaptiveGrid(sized, 2, 8);
            grid.addView(new PlaceTile(sized, new Ui.Pal(dark), place("p1", "Дім"), powerNow(), false, false, "50%"));
            grid.addView(new PlaceTile(sized, new Ui.Pal(dark), place("p2", "Дача"), powerNow(), false, false, "50%"));
            layOut(grid, Ui.dp(sized, 328));
            ViewGroup tile = (ViewGroup) grid.getChildAt(0);
            TextView name = text(tile, "Дім");
            TextView state = (TextView) tile.getChildAt(tile.getChildCount() - 1);
            View bulb = tile.getChildAt(0);
            assertEquals("state text starts where the name starts", inkBounds(name).left, inkBounds(state).left, Ui.dp(sized, 1));
            float right = tile.getWidth() - inkBounds(text(tile, "50%")).right;
            assertEquals("share keeps the margin of the bulb", bulb.getLeft(), right, Ui.dp(sized, 1.5f));
        }
    }

    @Test
    public void heroFitsPairedClocksAndTitlesAtBothWidthsAndThemes() {
        String until = "до 19:30";
        for (boolean dark : THEMES) {
            for (int width : new int[] {360, 280}) {
                Context sized = profile(width, dark);
                Logic.Now now = powerNow();
                String future = "Вимкнуть";
                HeroCard card = new HeroCard(sized, new Ui.Pal(dark), "Музей", now,
                        new String[] {future, until, ""}, false);
                layOut(card, Ui.dp(sized, width - 32));
                TextView leftClock = text(card, now.since);
                TextView rightClock = text(card, until);
                TextView leftTitle = text(card, now.title);
                TextView rightTitle = text(card, future);
                assertEquals(leftClock.getTextSize(), rightClock.getTextSize(), 0.01f);
                assertEquals(leftTitle.getTextSize(), rightTitle.getTextSize(), 0.01f);
                for (TextView view : new TextView[] {leftClock, rightClock, leftTitle, rightTitle}) {
                    assertComplete(view);
                    assertTrue("Text must lie within the card", view.getLeft() >= 0 && view.getRight() <= card.getWidth());
                }
            }
        }
    }

    @Test
    public void onePictureCarriesTomorrowWhenItIsPublished() throws Exception {
        Logic.Place place = place("p1", "Музей");
        String outages = "0011".repeat(12);
        for (boolean dark : THEMES) {
            Context sized = profile(360, dark);
            var prefs = sized.getSharedPreferences(FEED, Context.MODE_PRIVATE);
            prefs.edit().putString(STORED_FEED, feed(DAY, outages)).apply();
            Bitmap today = Share.draw(sized, place, DAY, NOW);
            prefs.edit().putString(STORED_FEED, new org.json.JSONObject(feed(DAY, outages)).put("days",
                    new org.json.JSONObject().put(DAY.toString(), new org.json.JSONObject().put("1.1", outages))
                            .put(DAY.plusDays(1).toString(), new org.json.JSONObject().put("1.1", outages))).toString()).apply();
            Bitmap both = Share.draw(sized, place, DAY, NOW);
            try {
                assertEquals(today.getWidth(), both.getWidth());
                // the second day brings its title, grid and tray of outages
                assertTrue("tomorrow is on the same picture: " + today.getHeight() + " → " + both.getHeight(),
                        both.getHeight() > today.getHeight() + 400);
            } finally {
                today.recycle();
                both.recycle();
            }
        }
    }

    @Test
    public void pictureGrowsForTwentyFourOutagesAndKeepsTheFooter() throws Exception {
        String slots = "31".repeat(24);
        assertEquals(24, Logic.outages(slots, -1).size());
        Logic.Place place = place("p1", "Музей");
        for (boolean dark : THEMES) {
            Context sized = profile(360, dark);
            var prefs = sized.getSharedPreferences(FEED, Context.MODE_PRIVATE);
            prefs.edit().putString(STORED_FEED, feed(DAY, ALL_LIGHT)).apply();
            Bitmap single = Share.draw(sized, place, DAY, NOW);
            prefs.edit().putString(STORED_FEED, feed(DAY, slots)).apply();
            Bitmap many = Share.draw(sized, place, DAY, NOW);
            try {
                assertEquals(single.getWidth(), many.getWidth());
                assertTrue("The outage tray needs additional rows", many.getHeight() > single.getHeight() + 150);
                int signature = Ui.pal(sized).accentText;
                int count = 0;
                for (int y = Math.max(0, many.getHeight() - 100); y < many.getHeight(); y++) {
                    for (int x = many.getWidth() / 2; x < many.getWidth(); x++) {
                        int pixel = many.getPixel(x, y);
                        if (Color.alpha(pixel) == 255 && pixel == signature) count++;
                    }
                }
                assertTrue("The signature must still be painted near the bottom", count > 10);
            } finally {
                single.recycle();
                many.recycle();
            }
        }
    }

    @Test
    public void intervalListNamesPossibleRestorationAfterAnOutage() {
        String slots = "0".repeat(24) + "3".repeat(4) + "1".repeat(20);
        var controller = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).create();
        try {
            DayIntervals.show(controller.get(), place("p1", "Музей"), DAY, d -> d.equals(DAY) ? slots : null,
                    controller.get()::finish);
            Dialog dialog = ShadowDialog.getLatestDialog();
            assertNotNull(dialog);
            try {
                View row = findInterval(dialog.getWindow().getDecorView(), "12:00–14:00");
                assertNotNull("Missing the interval after the outage", row);
                assertTrue("Expected possible restoration in: " + row.getContentDescription(),
                        containsText(row, "Можливе увімкнення"));
            } finally {
                dialog.dismiss();
            }
        } finally {
            controller.destroy();
        }
    }

    private static View findInterval(View root, String interval) {
        CharSequence description = root.getContentDescription();
        if (description != null && description.toString().startsWith(interval)) return root;
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View row = findInterval(group.getChildAt(i), interval);
                if (row != null) return row;
            }
        }
        return null;
    }

    private static boolean containsText(View root, String expected) {
        if (root instanceof TextView label) return label.getText().toString().contains(expected);
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (containsText(group.getChildAt(i), expected)) return true;
            }
        }
        return false;
    }

    private Context profile(int width, boolean dark) {
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.screenWidthDp = width;
        configuration.fontScale = 2.0f;
        configuration.uiMode &= ~Configuration.UI_MODE_NIGHT_MASK;
        configuration.uiMode |= dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
        return context.createConfigurationContext(configuration);
    }

    private static Logic.Now powerNow() {
        Logic.Now now = new Logic.Now();
        now.state = Logic.ON;
        now.title = "Світло є";
        now.since = "з 18:00";
        now.next = Logic.OFF;
        now.already = "уже годину";
        return now;
    }

    private static void layOut(View view, int width) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    private static TextView text(ViewGroup view, String exact) {
        for (int i = 0; i < view.getChildCount(); i++) {
            if (view.getChildAt(i) instanceof TextView visible && exact.contentEquals(visible.getText())) return visible;
        }
        throw new AssertionError("Text missing from view: " + exact);
    }

    private static void assertComplete(TextView view) {
        assertEquals(View.VISIBLE, view.getVisibility());
        Layout layout = view.getLayout();
        assertNotNull(layout);
        assertTrue(layout.getLineCount() > 0);
        assertEquals(view.getText().length(), layout.getLineEnd(layout.getLineCount() - 1));
        for (int i = 0; i < layout.getLineCount(); i++) {
            assertEquals(0, layout.getEllipsisCount(i));
            assertTrue(layout.getLineWidth(i) <= view.getWidth() + 1f);
        }
    }

    private static RectF inkBounds(TextView view) {
        Layout layout = view.getLayout();
        float x = view.getLeft() + view.getCompoundPaddingLeft();
        float y = view.getTop() + view.getTotalPaddingTop();
        return new RectF(x + layout.getLineLeft(0), y + layout.getLineTop(0),
                x + layout.getLineRight(0), y + layout.getLineBottom(0));
    }

    /**
     * A change reads at a glance in both themes (rc.4, 2026-12-13): what moved takes a stronger red or green
     * than the grid (in the light theme a darker green, a brighter one hardly stood out), a bar in the colour
     * of the text lies under it, and the rest stays readable under a light veil of the background.
     */
    @Test
    public void aChangeStandsOutInStrongerColoursWithABarUnderIt() {
        boolean[] moved = new boolean[48];
        moved[30] = moved[31] = true;  // 15:00-16:00 changed, the rest did not
        String day = "1".repeat(28) + "0".repeat(12) + "1".repeat(8);
        BarView.Range range = new BarView.Range(0, 24, moved);
        assertTrue(range.singled() && range.in(30) && range.in(31) && !range.in(29) && !range.in(34));
        int w = 1000;
        for (boolean dark : new boolean[] {true, false}) {
            Ui.Pal pal = new Ui.Pal(dark);
            Bitmap sheet = drawFocused(day, moved, w, -1, dark);
            int cellH = BarView.focusCellHeight(context);
            int rowTop = sheet.getHeight() - BarView.focusUnder(context) - cellH;  // the second row
            int mid = rowTop + cellH * 3 / 4;
            int x = (int) slotX(w, 30) - w / 96;
            int rest = (int) slotX(w, 34) - w / 96;
            int light = (int) slotX(w, 44) - w / 96;
            assertNear("dark=" + dark + ": what moved, a stronger colour", pal.changedSlot('0'), sheet.getPixel(x, mid));
            assertNear("dark=" + dark + ": the rest under a light veil",
                    Ui.blend(pal.gridSlot('0'), Ui.fade(pal.bg, pal.changeVeil)), sheet.getPixel(rest, mid));
            assertNear("dark=" + dark + ": light that did not move, the same veil",
                    Ui.blend(pal.gridSlot('1'), Ui.fade(pal.bg, pal.changeVeil)), sheet.getPixel(light, mid));
            int under = rowTop + cellH + BarView.focusUnder(context) / 2;
            assertNear("dark=" + dark + ": a bar under what moved", pal.text, sheet.getPixel(x, under));
            assertTrue("dark=" + dark + ": no bar under the rest", sheet.getPixel(rest, under) != pal.text);
        }
        assertEquals(0xFF075C36, new Ui.Pal(false).changedSlot('1'));  // light theme: a darker green
    }

    /** What moved keeps its stronger colour once past; the rest takes the same light veil, past or not. */
    @Test
    public void aChangeKeepsItsColourOncePastAndTheRestOneVeil() {
        boolean[] moved = new boolean[48];
        moved[40] = moved[41] = true;  // 20:00-21:00 added to an outage from 16:30
        String day = "1".repeat(33) + "0".repeat(9) + "1".repeat(6);
        int w = 1000;
        Ui.Pal pal = new Ui.Pal(true);
        Bitmap sheet = drawFocused(day, moved, w, 43, true);  // 21:30: the outage and its change are past
        int y = sheet.getHeight() - BarView.focusUnder(context) - Ui.dp(context, 3);
        int quarter = w / 48;
        assertNear("what moved keeps its colour though past", pal.changedSlot('0'), sheet.getPixel((int) slotX(w, 40) - quarter, y));
        int veil = Ui.fade(pal.bg, pal.changeVeil);
        assertNear("an unchanged past outage", Ui.blend(pal.gridSlot('0'), veil), sheet.getPixel((int) slotX(w, 34) - quarter, y));
        assertNear("an unchanged past light", Ui.blend(pal.gridSlot('1'), veil), sheet.getPixel((int) slotX(w, 28) - quarter, y));
        assertNear("an unchanged hour still to come", Ui.blend(pal.gridSlot('1'), veil), sheet.getPixel((int) slotX(w, 44) - quarter, y));
    }

    private static void assertNear(String what, int expected, int actual) {
        for (int shift = 0; shift <= 16; shift += 8) {
            int d = Math.abs(((expected >> shift) & 0xFF) - ((actual >> shift) & 0xFF));
            assertTrue(what + ": expected " + Integer.toHexString(expected) + " but was " + Integer.toHexString(actual), d <= 2);
        }
    }

    private float slotX(int w, int slot) {
        BarView probe = new BarView(context, new Ui.Pal(true));
        probe.layout(0, 0, w, Ui.dp(context, 55));
        return probe.slotX(slot);
    }

    /**
     * Whatever the grid singles out stands apart from the same state beside it at any time of the day, in both
     * themes: a change seen once it was past was lost under the veil of the past (rc.2, 2026-12-09). The matrix:
     * a chosen run and the change screen, with no "now", at noon and after the whole day.
     */
    @Test
    public void whatIsSingledOutStandsApartAtAnyTimeOfTheDay() {
        String day = "1".repeat(12) + "0".repeat(6) + "1".repeat(15) + "0".repeat(9) + "1".repeat(6);
        boolean[] moved = new boolean[48];
        moved[40] = moved[41] = true;
        int w = 1000;
        BarView probe = new BarView(context, new Ui.Pal(true));
        probe.layout(0, 0, w, Ui.dp(context, 55));
        int quarter = w / 48;
        int top = Ui.dp(context, 3), bottom = Ui.dp(context, 55) - Ui.dp(context, 3);
        for (boolean dark : new boolean[] {true, false}) {
            for (float now : new float[] {-1, 24, 48}) {
                Bitmap chosen = drawChosen(day, 33, 42, w, now, dark);
                assertApart("chosen run, dark=" + dark + ", now=" + now,
                        chosen.getPixel((int) probe.slotX(36) - quarter, bottom), chosen.getPixel((int) probe.slotX(14) - quarter, top));
                Bitmap sheet = drawFocused(day, moved, w, now, dark);
                assertApart("change screen, dark=" + dark + ", now=" + now,
                        sheet.getPixel((int) probe.slotX(40) - quarter, bottom), sheet.getPixel((int) probe.slotX(34) - quarter, bottom));
            }
        }
    }

    private static void assertApart(String what, int singled, int rest) {
        double gap = Math.abs(luma(singled) - luma(rest));
        assertTrue(what + ": singled out " + Integer.toHexString(singled) + " vs " + Integer.toHexString(rest) + ", luma gap " + gap,
                gap >= 25);
    }

    private static double luma(int c) {
        return .299 * ((c >> 16) & 0xFF) + .587 * ((c >> 8) & 0xFF) + .114 * (c & 0xFF);
    }

    private Bitmap drawChosen(String day, int from, int to, int w, float nowRel, boolean dark) {
        BarView bar = new BarView(context, new Ui.Pal(dark));
        bar.set(day, nowRel);
        bar.choose(from, to);
        return render(bar, w);
    }

    private Bitmap drawFocused(String day, boolean[] focus, int w, float nowRel, boolean dark) {
        BarView bar = new BarView(context, new Ui.Pal(dark));
        bar.set(day, nowRel);
        bar.focus(focus);
        return render(bar, w);
    }

    private Bitmap render(BarView bar, int w) {
        bar.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int h = bar.getMeasuredHeight();
        bar.layout(0, 0, w, h);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bar.draw(new android.graphics.Canvas(out));
        return out;
    }

    @Test
    public void splitGridUsesMidpointColoursEvenAfterTheChange() {
        String slots = "1".repeat(37) + "0".repeat(11);
        boolean[] moved = new boolean[48];
        moved[36] = moved[37] = true;
        int width = 1200;
        int y = Ui.dp(context, 55) - Ui.dp(context, 3);
        for (boolean dark : THEMES) {
            BarView grid = new BarView(context, new Ui.Pal(dark));
            grid.set(slots, 26);
            Bitmap main = render(grid, width);
            int marker = (int) grid.slotX(26);
            boolean yellow = false;
            for (int row = main.getHeight() / 2; row < main.getHeight(); row++) {
                if (main.getPixel(marker, row) == Ui.Pal.MARKER) yellow = true;
            }
            assertTrue("current hour outline", yellow);
            int middle = (int) grid.slotX(36);
            int green = dark ? 0xFF157B50 : 0xFF12794E;
            int red = dark ? 0xFFC2394F : 0xFFC1364C;
            assertEquals(green, main.getPixel(middle - 23, y));
            assertEquals(red, main.getPixel(middle + 23, y));
            for (float at : new float[] {26, 42}) {
                Bitmap sheet = drawFocused(slots, moved, width, at, dark);  // what moved, in its stronger colours
                Ui.Pal pal = new Ui.Pal(dark);
                assertNear("moved light", pal.changedSlot('1'), sheet.getPixel(middle - 23, y));
                assertNear("moved outage", pal.changedSlot('0'), sheet.getPixel(middle + 23, y));
                assertApart("unchanged", red, sheet.getPixel((int) grid.slotX(46) - 23, y));
            }
        }
    }

    /** Issue 10: the 18 queues of Dnipropetrovsk leave two in the last row, and that row had no height. */
    @Test
    public void aShortLastRowOfQueuesStandsAsTallAsTheFullOnes() throws Exception {
        org.json.JSONObject hours = new org.json.JSONObject();
        for (int h = 1; h <= 24; h++) hours.put(String.valueOf(h), "yes");
        org.json.JSONObject queues = new org.json.JSONObject();
        for (int q = 1; q <= 18; q++) queues.put("GPV" + q + ".1", hours);
        long midnight = Logic.today(Sync.now()).atStartOfDay(Logic.KYIV).toEpochSecond();
        String file = new org.json.JSONObject().put("fact", new org.json.JSONObject()
                .put("data", new org.json.JSONObject().put(String.valueOf(midnight), queues))).toString();
        org.json.JSONObject home = new org.json.JSONObject().put("id", "d").put("name", "Дім").put("region", "dnipro").put("group", "GPV1.1");
        context.getSharedPreferences("prefs", 0).edit().putString("places", new org.json.JSONArray().put(home).toString())
                .putString("current", "d").commit();
        context.getSharedPreferences(FEED, 0).edit().putString("json_dnipro", file).commit();
        context.getSharedPreferences("feed_state", 0).edit().putLong("checked_dnipro", Sync.now()).commit();
        android.content.Intent edit = new android.content.Intent(context, SetupActivity.class).putExtra("id", "d");
        try (var setup = Robolectric.buildActivity(SetupActivity.class, edit).setup()) {
            View root = setup.get().findViewById(android.R.id.content);
            ViewGeometry.layout(root, Ui.dp(context, 360), Ui.dp(context, 3000), View.MeasureSpec.EXACTLY);
            View first = ViewGeometry.one(root, TextView.class, v -> "1.1".contentEquals(v.getText()), "queue 1.1");
            assertTrue("queue 1.1 has a height", first.getHeight() > 0);
            for (String queue : new String[] {"16.1", "17.1", "18.1"}) {
                View pill = ViewGeometry.one(root, TextView.class, v -> queue.contentEquals(v.getText()), "queue " + queue);
                assertEquals("queue " + queue + " as tall as 1.1", first.getHeight(), pill.getHeight());
            }
        }
    }
}
