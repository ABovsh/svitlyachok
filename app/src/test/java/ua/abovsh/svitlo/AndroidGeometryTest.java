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
    private static final String SHARE = "69 %";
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
            grid.addView(new PlaceTile(sized, new Ui.Pal(dark), place("p1", "Дім"), powerNow(), false, false, "50\u00A0%"));
            grid.addView(new PlaceTile(sized, new Ui.Pal(dark), place("p2", "Дача"), powerNow(), false, false, "50\u00A0%"));
            layOut(grid, Ui.dp(sized, 328));
            ViewGroup tile = (ViewGroup) grid.getChildAt(0);
            TextView name = text(tile, "Дім");
            TextView state = (TextView) tile.getChildAt(tile.getChildCount() - 1);
            View bulb = tile.getChildAt(0);
            assertEquals("state text starts where the name starts", inkBounds(name).left, inkBounds(state).left, Ui.dp(sized, 1));
            float right = tile.getWidth() - inkBounds(text(tile, "50\u00A0%")).right;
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

    @Test
    public void aChangeVeilsEveryHalfHourItDidNotMove() {
        boolean[] moved = new boolean[48];
        moved[30] = moved[31] = true;  // 15:00-16:00 changed, the rest did not
        String day = "1".repeat(28) + "0".repeat(12) + "1".repeat(8);
        BarView.Range range = new BarView.Range(0, 24, moved);
        assertTrue(range.singled() && range.in(30) && range.in(31) && !range.in(29) && !range.in(34));
        int w = 1000;
        Bitmap plain = drawBar(day, null, w);
        Bitmap focused = drawBar(day, moved, w);
        BarView probe = new BarView(context, new Ui.Pal(true));
        probe.layout(0, 0, w, Ui.dp(context, 55));
        int y = Ui.dp(context, 55) - Ui.dp(context, 3);
        int inside = (int) probe.slotX(30), outside = (int) probe.slotX(34);
        assertEquals("the changed hour keeps its colour", plain.getPixel(inside, y), focused.getPixel(inside, y));
        assertTrue("an unchanged hour is veiled", plain.getPixel(outside, y) != focused.getPixel(outside, y));
    }

    /**
     * The change screen veils everything but what moved, with the veil of the past, and what moved keeps its
     * colour even once it is past: rc.2 on a phone at 21:xx showed 20:30-21:00 added to 16:30-21:00 under the
     * veil of the past run, hardly apart from the hours around it.
     */
    @Test
    public void aChangeKeepsItsColourOncePastAndTheRestTakesTheVeilOfThePast() {
        boolean[] moved = new boolean[48];
        moved[40] = moved[41] = true;  // 20:00-21:00 added to an outage from 16:30
        String day = "1".repeat(33) + "0".repeat(9) + "1".repeat(6);
        int w = 1000;
        float late = 43;  // 21:30: the outage and its change are past
        Bitmap future = drawBar(day, null, w, -1);
        Bitmap allPast = drawBar(day, null, w, 48);
        Bitmap sheet = drawBar(day, moved, w, late);
        BarView probe = new BarView(context, new Ui.Pal(true));
        probe.layout(0, 0, w, Ui.dp(context, 55));
        int y = Ui.dp(context, 55) - Ui.dp(context, 3);
        int quarter = w / 48;
        int changed = (int) probe.slotX(40) - quarter, pastOutage = (int) probe.slotX(34) - quarter;
        int pastLight = (int) probe.slotX(28) - quarter, laterLight = (int) probe.slotX(44) - quarter;
        assertEquals("what moved keeps its colour though past", future.getPixel(changed, y), sheet.getPixel(changed, y));
        assertEquals("an unchanged past outage takes the veil of the past", allPast.getPixel(pastOutage, y), sheet.getPixel(pastOutage, y));
        assertEquals("an unchanged past light, the same veil", allPast.getPixel(pastLight, y), sheet.getPixel(pastLight, y));
        assertEquals("an unchanged hour still to come, the same veil", allPast.getPixel(laterLight, y), sheet.getPixel(laterLight, y));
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
        int h = Ui.dp(context, 55);
        bar.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, w, h);
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bar.draw(new android.graphics.Canvas(out));
        return out;
    }

    private Bitmap drawBar(String day, boolean[] focus, int w) {
        return drawBar(day, focus, w, -1);
    }

    private Bitmap drawBar(String day, boolean[] focus, int w, float nowRel) {
        BarView bar = new BarView(context, new Ui.Pal(true));
        bar.set(day, nowRel);
        if (focus != null) bar.focus(focus);
        int h = Ui.dp(context, 55);
        bar.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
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
                Bitmap sheet = drawFocused(slots, moved, width, at, dark);
                assertEquals(green, sheet.getPixel(middle - 23, y));
                assertEquals(red, sheet.getPixel(middle + 23, y));
                assertApart("unchanged", red, sheet.getPixel((int) grid.slotX(46) - 23, y));
            }
        }
    }
}
