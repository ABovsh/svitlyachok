package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowDialog;
import ua.abovsh.svitlo.MainScreenGeometryFixture.Scenario;

/** Words that stay whole and readable, help that follows the state, and questions in the app's own panels. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, instrumentedPackages = "ua.abovsh.svitlo", shadows = CanvasGeometry.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PanelsAndWordsTest {
    private static final int DPI = 420;
    private static final String LIGHT = "light";
    private static final String DARK = "dark";
    private static final String NO_LIGHT_HELP = "Світла немає, хоча за графіком є";
    private static final String LIGHT_HELP = "Світло є, хоча за графіком немає";
    private static final String MAY_DIFFER = "Графік може не діяти";
    private static final String CANCEL = "Скасувати";

    static void press(Dialog dialog, String words) {
        View button = labelled(dialog.getWindow().getDecorView(), words);
        assertNotNull("a button «" + words + "»", button);
        assertTrue(button.performClick());
    }

    private static List<TextView> texts(View v) {
        List<TextView> out = new ArrayList<>();
        if (v instanceof TextView t) out.add(t);
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) out.addAll(texts(g.getChildAt(i)));
        return out;
    }

    private static TextView labelled(View root, String words) {
        return texts(root).stream().filter(t -> words.contentEquals(t.getText())).findFirst().orElse(null);
    }

    private static <V extends View> V first(View v, Class<V> type) {
        if (type.isInstance(v)) return type.cast(v);
        if (v instanceof ViewGroup g) for (int i = 0; i < g.getChildCount(); i++) {
            V found = first(g.getChildAt(i), type);
            if (found != null) return found;
        }
        return null;
    }

    private static Context screen(int width, float font, String theme, Scenario scenario) throws Exception {
        Context app = MainScreenGeometryFixture.profile(width, font, theme, DPI);
        MainScreenGeometryFixture.seed(app, theme, scenario, 15);
        return app;
    }

    @Test
    public void aStateNeverBreaksInsideAWord() throws Exception {
        for (Scenario scenario : new Scenario[] {Scenario.POSSIBLE, Scenario.NEXT_POSSIBLE, Scenario.NORMAL, Scenario.ALL_OFF}) {
            for (int width : new int[] {280, 320, 360, 393, 411, 480}) {
                for (float font : new float[] {1f, 1.3f, 2f}) {
                    Context app = screen(width, font, DARK, scenario);
                    try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
                        View root = host.get().getWindow().getDecorView();
                        ViewGeometry.layout(root, Ui.dp(app, width), Ui.dp(app, 891), View.MeasureSpec.EXACTLY);
                        for (TextView t : texts(first(root, HeroCard.class))) wholeWords(scenario + " " + width + "dp/" + font, t);
                    }
                }
            }
        }
    }

    private static void wholeWords(String label, TextView t) {
        if (t.getVisibility() == View.GONE || t.getLayout() == null) return;
        String words = t.getText().toString();
        for (int line = 1; line < t.getLayout().getLineCount(); line++) {
            int at = t.getLayout().getLineStart(line);
            assertTrue(label + ": «" + words + "» breaks at " + at, at >= words.length() || Character.isWhitespace(words.charAt(at - 1)));
        }
    }

    @Test
    public void aPossibleStateIsShortenedOnlyWhereItsWordsHaveNoRoom() throws Exception {
        assertEquals("Можливо", Logic.shortState("Можливе увімкнення"));
        assertEquals("Світло є", Logic.shortState("Світло є"));
        for (int width : new int[] {360, 411}) {
            Context app = screen(width, width == 360 ? 2f : 1f, DARK, Scenario.POSSIBLE);
            try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
                View root = host.get().getWindow().getDecorView();
                ViewGeometry.layout(root, Ui.dp(app, width), Ui.dp(app, 891), View.MeasureSpec.EXACTLY);
                HeroCard card = first(root, HeroCard.class);
                assertNotNull(labelled(card, width == 360 ? "Можливо" : "Можливе вимкнення"));
                assertTrue("the whole state is still spoken", card.getContentDescription().toString().contains("Можливе вимкнення"));
            }
        }
    }

    @Test
    public void theBellOfAPlaceKeepsItsWordsOffTheEdge() throws Exception {
        Context app = screen(411, 1f, LIGHT, Scenario.NORMAL);
        try (var host = Robolectric.buildActivity(SettingsActivity.class).setup()) {
            List<TextView> bells = texts(host.get().page).stream()
                    .filter(t -> t.getContentDescription() != null && t.getContentDescription().toString().startsWith("Сповіщення, ")).toList();
            assertEquals(4, bells.size());
            for (TextView bell : bells) {
                assertEquals("left", Ui.dp(app, 10), bell.getPaddingLeft());
                assertEquals("right", Ui.dp(app, 13), bell.getPaddingRight());
                assertTrue("the finger's size", bell.getMinHeight() >= Ui.dp(app, 48));
            }
        }
    }

    @Test
    public void theLargeWidgetKeepsItsNameApartFromTheState() throws Exception {
        for (float font : new float[] {1f, 1.15f, 1.3f, 2f}) {
            for (int[] size : new int[][] {{360, 190}, {330, 160}, {250, 140}, {250, 110}}) {
                Context app = screen(411, font, DARK, Scenario.NORMAL);
                CanvasGeometry.start();
                WidgetArt.draw(app, WidgetArt.model(app, Sync.now(), "p3"), Sync.now(), size[0], size[1]);
                CanvasGeometry.Frame frame = CanvasGeometry.stop().get(0);
                float unit = (float) frame.width / size[0];
                RectF name = ink(frame, "Батьки");
                RectF state = ink(frame, "Світло є");
                assertTrue(font + " " + size[0] + "x" + size[1] + ": " + (state.top - name.bottom) / unit + " dp between the name and the state",
                        state.top - name.bottom >= 2.5f * unit);
            }
        }
    }

    private static RectF ink(CanvasGeometry.Frame frame, String words) {
        return frame.text.stream().filter(t -> t.value().startsWith(words)).findFirst().orElseThrow().ink();
    }

    @Test
    public void thePhonesListOfWidgetsNamesASizeOnce() {
        Context app = MainScreenGeometryFixture.profile(411, 1f, DARK, DPI);
        assertEquals("Малий", app.getString(R.string.widget_small));
        assertEquals("Великий", app.getString(R.string.widget_large));
    }

    @Test
    public void theHelpAsksWhatTheScheduleDoesNotExplain() throws Exception {
        for (Scenario scenario : new Scenario[] {Scenario.NORMAL, Scenario.ALL_OFF}) {
            boolean off = scenario == Scenario.ALL_OFF;
            screen(411, 1f, LIGHT, scenario);
            try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
                View root = host.get().getWindow().getDecorView();
                assertNull(labelled(root, (off ? NO_LIGHT_HELP : LIGHT_HELP) + "? ›"));
                assertTrue(labelled(root, (off ? LIGHT_HELP : NO_LIGHT_HELP) + "? ›").performClick());
                View sheet = ShadowDialog.getLatestDialog().getWindow().getDecorView();
                assertNotNull(labelled(sheet, off ? LIGHT_HELP : NO_LIGHT_HELP));
                assertEquals(!off, labelled(sheet, "Якщо світла немає лише у вас — зверніться до електрика.") != null);
                assertTrue(texts(sheet).stream().anyMatch(t -> t.getText().toString().contains(off ? "скасувати, відкласти" : "аварія, ремонт")));
                ShadowDialog.getLatestDialog().dismiss();
            }
        }
        Logic.Now outage = new Logic.Now();
        outage.state = Logic.OFF;
        outage.big = "до 16:00";
        assertEquals("Світло можуть вимкнути будь-коли до 16:00.", Logic.helpNote(outage));
        outage.tomorrow = true;
        assertEquals("Світло можуть вимкнути будь-коли до 16:00 завтра.", Logic.helpNote(outage));
        outage.big = "";
        assertEquals("Світло можуть вимкнути будь-коли.", Logic.helpNote(outage));
        assertEquals(NO_LIGHT_HELP, Logic.helpTitle(Logic.ON));
        // only a possible outage, or no schedule: it does not say there is power
        assertEquals("Немає світла", Logic.helpTitle(Logic.MAYBE));
        assertEquals("Немає світла", Logic.helpTitle(Logic.UNKNOWN));
        assertEquals("У ці години світло можуть вимкнути, а можуть і не вимикати.", Logic.helpWhy(Logic.MAYBE));
        assertTrue(Logic.helpWhy(Logic.UNKNOWN).contains("аварія"));
    }

    @Test
    public void emergencyOutagesSayWhatTheyMeanForTheSchedule() throws Exception {
        String emergency = "Діють екстрені відключення.";
        String calm = "Застосовуються стабілізаційні відключення.";
        assertEquals(MAY_DIFFER, Logic.noticeMeaning(emergency));
        assertEquals("", Logic.noticeMeaning(calm));
        for (String notice : List.of(emergency, calm)) {
            Context app = screen(360, 1f, LIGHT, Scenario.NORMAL);
            var feed = app.getSharedPreferences("feed", 0);
            JSONObject file = new JSONObject(feed.getString("json_kyiv_region", ""));
            feed.edit().putString("json_kyiv_region", file.put("attention", new JSONObject().put("text", notice)).toString()).commit();
            try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
                View strip = Notices.strip(host.get(), Store.data(app, "kyiv_region"), "kyiv_region");
                ViewGeometry.layout(strip, Ui.dp(app, 328), 0, View.MeasureSpec.UNSPECIFIED);
                boolean told = notice.equals(emergency);
                assertEquals(told, texts(strip).stream().anyMatch(t -> t.getText().toString().endsWith("\n" + MAY_DIFFER)));
                assertEquals(told, strip.getContentDescription().toString().contains(". " + MAY_DIFFER + ". "));
                int lines = texts(strip).stream().mapToInt(TextView::getLineCount).max().orElse(0);
                assertEquals(told ? 2 : 1, lines);
            }
        }
    }

    @Test
    public void theCardOfTheStateTakesAirOnlyFromFreeHeight() throws Exception {
        Context app = screen(411, 1f, DARK, Scenario.NORMAL);
        int[] heights = new int[2];
        int[] tops = new int[2];
        for (int i = 0; i < 2; i++) {
            try (var host = Robolectric.buildActivity(MainActivity.class).create().start().resume()) {
                View root = host.get().getWindow().getDecorView();
                ViewGeometry.layout(root, Ui.dp(app, 411), Ui.dp(app, i == 0 ? 480 : 1000), View.MeasureSpec.EXACTLY);
                HeroCard card = first(root, HeroCard.class);
                heights[i] = card.getHeight();
                tops[i] = texts(card).stream().filter(t -> t.getText().toString().startsWith("Робота")).findFirst().orElseThrow().getTop();
            }
        }
        assertEquals("the name moves down", Ui.dp(app, 6.5f), tops[1] - tops[0]);
        assertEquals("the card grows by that air alone", tops[1] - tops[0], heights[1] - heights[0]);
        HeroCard card = new HeroCard(app, Ui.pal(app), "Дім", new Logic.Now(), new String[] {"", "", ""}, false);
        assertTrue(card.air(5));
        assertFalse("no second layout for the same air", card.air(5));
    }

    /** TalkBack says "button", as it did for the buttons of the system windows. */
    private static void assertButton(View view) {
        assertEquals(android.widget.Button.class.getName(), String.valueOf(view.createAccessibilityNodeInfo().getClassName()));
    }

    @Test
    public void theTitleOfADayIsAButtonThatOpensItsIntervals() throws Exception {
        screen(411, 1f, LIGHT, Scenario.NORMAL);
        try (var host = Robolectric.buildActivity(MainActivity.class).setup()) {
            TextView title = texts(first(host.get().getWindow().getDecorView(), DayHeader.class)).get(0);
            assertEquals("Сьогодні. Показати інтервали", String.valueOf(title.getContentDescription()));
            assertButton(title);
            assertTrue(title.performClick());
            assertTrue(ShadowDialog.getLatestDialog().isShowing());
            ShadowDialog.getLatestDialog().dismiss();
        }
    }

    /** Large letters on a narrow screen: the summary takes a line of its own and wraps, its beginning is never cut off. */
    @Test
    public void aLongSummaryOfADayStaysOnTheScreen() throws Exception {
        screen(280, 2f, LIGHT, Scenario.NORMAL);
        Context app = org.robolectric.RuntimeEnvironment.getApplication();
        DayHeader head = new DayHeader(app, Ui.pal(app), "Завтра", List.of("ще не опубліковано, зазвичай о 20–22 год"), Color.BLACK, null);
        int width = Ui.dp(app, 200);
        head.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        head.layout(0, 0, width, head.getMeasuredHeight());
        TextView summary = texts(head).get(1);
        assertTrue("begins at " + summary.getLeft(), summary.getLeft() >= 0);
        assertTrue("under the title", summary.getTop() >= texts(head).get(0).getBottom());
        assertTrue("to its last line", summary.getBottom() <= head.getHeight());
    }

    @Test
    public void aQuestionStandsInAPanelOfTheApp() throws Exception {
        for (String theme : new String[] {DARK, LIGHT}) {
            screen(360, 2f, theme, Scenario.NORMAL);
            try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
                List<String> told = new ArrayList<>();
                Dialog asked = BottomSheet.ask(host.get(), "Питання?", "Пояснення.",
                        new BottomSheet.Choice("Так", () -> told.add("yes")), new BottomSheet.Choice("Ні", () -> told.add("no")));
                assertFalse("no system window", asked instanceof android.app.AlertDialog);
                assertNotNull(labelled(asked.getWindow().getDecorView(), "Пояснення."));
                assertTrue(labelled(asked.getWindow().getDecorView(), "Питання?").isAccessibilityHeading());
                for (String answer : new String[] {"Так", "Ні"}) assertButton(labelled(asked.getWindow().getDecorView(), answer));
                press(asked, "Так");
                assertFalse("an answer closes the panel", asked.isShowing());
                asked = BottomSheet.ask(host.get(), "Питання?", "Пояснення.",
                        new BottomSheet.Choice("Так", () -> told.add("yes")), new BottomSheet.Choice("Ні", () -> told.add("no")));
                press(asked, "Ні");
                assertEquals(List.of("yes", "no"), told);
                asked = BottomSheet.ask(host.get(), "Питання?", "Пояснення.", new BottomSheet.Choice("Зрозуміло", () -> { }), null);
                assertNull(labelled(asked.getWindow().getDecorView(), CANCEL));
                press(asked, "Зрозуміло");
            }
        }
    }

    @Test
    public void aWidgetIsChosenByItsPicture() throws Exception {
        for (int width : new int[] {320, 411}) {
            Context app = screen(width, width == 320 ? 2f : 1f, LIGHT, Scenario.NORMAL);
            try (var host = Robolectric.buildActivity(AndroidNoticesTest.NoticeHost.class).setup()) {
                Widgets.offer(host.get(), Prefs.place(app, "p4"));
                Dialog offer = ShadowDialog.getLatestDialog();
                View sheet = offer.getWindow().getDecorView();
                ViewGeometry.layout(sheet, Ui.dp(app, width), Ui.dp(app, 891), View.MeasureSpec.EXACTLY);
                assertNotNull(labelled(sheet, "Віджет для «Робота»"));
                for (String size : new String[] {"Малий", "Великий"}) {
                    View card = (View) labelled(sheet, size).getParent();
                    assertTrue(card.isClickable());
                    assertButton(card);
                    assertTrue(card.getContentDescription().toString().startsWith(size + ": "));
                    View picture = ((ViewGroup) card).getChildAt(0);
                    assertTrue(width + " " + size + ": the whole picture", picture.getWidth() <= card.getWidth() - card.getPaddingLeft() - card.getPaddingRight());
                    assertTrue(picture.getLeft() >= card.getPaddingLeft());
                    TextView name = labelled(sheet, size);
                    assertEquals("the name in the middle under the picture", card.getWidth() / 2f,
                            name.getLeft() + (name.getLayout().getLineLeft(0) + name.getLayout().getLineRight(0)) / 2, 2f);
                }
                press(offer, CANCEL);
                assertFalse(offer.isShowing());
                Widgets.offer(host.get(), Prefs.place(app, "p4"), "Пропустити");
                offer = ShadowDialog.getLatestDialog();
                assertTrue(((View) labelled(offer.getWindow().getDecorView(), "Великий").getParent()).performClick());
                assertFalse("the choice closes the panel", offer.isShowing());
            }
        }
    }

    @Test
    public void onlyKnownLightIsCountedInGreen() {
        for (boolean dark : new boolean[] {true, false}) {
            Ui.Pal pal = new Ui.Pal(dark);
            assertEquals(pal.onText, pal.dayTotal("0".repeat(20) + "1".repeat(28)));
            assertEquals("a part of the day is not known", pal.muted, pal.dayTotal("1".repeat(40) + "2".repeat(8)));
            assertEquals("no schedule", pal.muted, pal.dayTotal(null));
        }
    }

    @Test
    public void theHourOfAPossibleOutageIsReadable() {
        for (boolean dark : new boolean[] {true, false}) {
            Ui.Pal pal = new Ui.Pal(dark);
            Brush b = new Brush(pal, pal.card);
            int amber = Ui.blend(pal.card, pal.gridSlot('3'));
            int stripe = Ui.blend(amber, Ui.fade(pal.maybe, .85f));
            BarView.Range whole = new BarView.Range(0, 24, -1, -1);
            if (!dark) {
                int ink = BarView.digit(b, '3', whole, false, false);
                contrast("now", ink, amber, 4.5);
                contrast("on a stripe", ink, stripe, 4.5);
                contrast("aside of a chosen run", BarView.digit(b, '3', new BarView.Range(0, 24, 0, 4), false, false),
                        Ui.blend(amber, Ui.fade(pal.card, BarView.ASIDE_VEIL)), 3);
                contrast("past", BarView.digit(b, '3', whole, false, true), Ui.blend(amber, Ui.fade(0xFF172428, BarView.PAST_VEIL)), 3);
                contrast("on the change screen", BarView.digit(b, '3', new BarView.Range(0, 24, new boolean[48]), false, false),
                        Ui.blend(amber, Ui.fade(pal.bg, pal.changeVeil)), 4.5);
            } else {
                assertEquals("the dark theme stays", 0xFFFFFFFF, BarView.digit(b, '3', whole, false, false));
            }
            for (char state : new char[] {'0', '1'}) assertEquals("known hours stay white", 0xFFFFFFFF, BarView.digit(b, state, whole, false, false));
        }
    }

    private static void contrast(String label, int ink, int fill, double least) {
        double a = Color.luminance(ink) + .05;
        double b = Color.luminance(fill) + .05;
        double ratio = Math.max(a, b) / Math.min(a, b);
        assertTrue(label + ": contrast " + ratio, ratio >= least);
    }

    /** What is possible has stripes and not only a colour of its own, on the bar of a day and in a small one. */
    @Test
    public void aPossibleOutageIsStripedAndNotOnlyColoured() throws Exception {
        Context app = screen(411, 1f, LIGHT, Scenario.NORMAL);
        BarView bar = new BarView(app, Ui.pal(app));
        int plain = colourChanges(bar, "1".repeat(48));
        int striped = colourChanges(bar, "3".repeat(48));
        assertTrue(plain + " changes of colour in a plain day, " + striped + " in a possible one", striped > 2 * plain);
    }

    private static int colourChanges(BarView bar, String slots) {
        bar.set(slots, -1);
        ViewGeometry.layout(bar, 1000, 400, View.MeasureSpec.AT_MOST);
        android.graphics.Bitmap drawn = android.graphics.Bitmap.createBitmap(bar.getWidth(), bar.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
        bar.draw(new android.graphics.Canvas(drawn));
        int changes = 0;
        for (int y = 0; y < drawn.getHeight(); y++) for (int x = 1; x < drawn.getWidth(); x++) if (drawn.getPixel(x, y) != drawn.getPixel(x - 1, y)) changes++;
        return changes;
    }
}
