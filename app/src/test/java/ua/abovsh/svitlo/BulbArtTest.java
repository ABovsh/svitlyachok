package ua.abovsh.svitlo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** The bulb tells its state by shape as well as by colour: rays, a cross, or neither. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class BulbArtTest {
    private static final int SIZE = 200;
    private static final int GLASS = Math.round(SIZE * .41f);
    private static final int CAP = Math.round(SIZE * .7225f);
    private static final int RAY = Math.round(SIZE * .08f);

    private static Bitmap bulb(Ui.Pal pal, int state, boolean disc) {
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(pal.card);
        Brush brush = new Brush(pal, pal.card).on(canvas);
        if (disc) BulbView.draw(brush, state, SIZE / 2f, SIZE / 2f, SIZE, 1f);
        else BulbView.plain(brush, state, SIZE / 2f, SIZE / 2f, SIZE);
        return out;
    }

    private static double distance(int one, int other) {
        return Math.abs(Color.red(one) - Color.red(other)) + Math.abs(Color.green(one) - Color.green(other)) + (double) Math.abs(Color.blue(one) - Color.blue(other));
    }

    private static Ui.Pal pal(String theme) {
        var app = RuntimeEnvironment.getApplication();
        Prefs.setTheme(app, theme);
        return Ui.pal(app);
    }

    @Test
    public void aLitBulbHasRaysAndACapQuieterThanItsGlass() {
        for (String theme : new String[] {"light", "dark"}) {
            Ui.Pal pal = pal(theme);
            for (boolean disc : new boolean[] {true, false}) {
                Bitmap on = bulb(pal, Logic.ON, disc);
                int glass = on.getPixel(SIZE / 2, GLASS);
                assertEquals(theme + " glass", 0, distance(pal.onText, glass), 12);
                assertEquals(theme + " rays", 0, distance(pal.onText, on.getPixel(SIZE / 2, RAY)), 12);
                assertTrue(theme + " the cap stands out no more than the glass",
                        distance(on.getPixel(SIZE / 2, CAP), pal.card) < distance(glass, pal.card));
            }
        }
    }

    @Test
    public void onlyAnOutageIsCrossedOut() {
        for (String theme : new String[] {"light", "dark"}) {
            Ui.Pal pal = pal(theme);
            for (boolean disc : new boolean[] {true, false}) {
                assertEquals(theme + " cross", 0, distance(pal.status(Logic.OFF), bulb(pal, Logic.OFF, disc).getPixel(SIZE / 2, SIZE / 2)), 12);
                for (int state : new int[] {Logic.OFF, Logic.MAYBE, Logic.UNKNOWN}) {
                    assertTrue(theme + " no rays in state " + state, distance(pal.onText, bulb(pal, state, disc).getPixel(SIZE / 2, RAY)) > 60);
                }
                for (int state : new int[] {Logic.ON, Logic.MAYBE, Logic.UNKNOWN}) {
                    assertTrue(theme + " no cross in state " + state,
                            distance(pal.status(Logic.OFF), bulb(pal, state, disc).getPixel(SIZE / 2 + SIZE / 5, SIZE / 2 + SIZE * 6 / 25)) > 60);
                }
            }
        }
    }
}
