package ua.abovsh.svitlo;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Shared fonts, compact surfaces and accessible state colours.
 */
final class Ui {
    /**
     * A palette: the app, the widget and the notifications draw from it. State colours are the
     * familiar ones: green power, red outage, amber possible outage, grey no schedule. The
     * firefly gold is only the accent of buttons and switches.
     */
    static final class Pal {
        final boolean dark;
        final int bg;
        final int card;
        final int raised;
        final int line;
        final int text;
        final int muted;
        final int dim;
        final int accent;
        final int accentText;
        final int accentInk;
        final int on;
        final int onText;
        final int off;
        final int offText;
        final int maybe;
        final int maybeText;
        final int unknown;
        final int ink;
        final int glow;
        /** How much of the card covers the past on a bar; white hours must still read through it. */
        final float veil;
        /** The change screen: how much of the background covers what did not move, light enough to read the day. */
        final float changeVeil;
        /** The stroke at now, one colour for both themes; its edge keeps it apart from a pale background. */
        static final int MARKER = 0xFFFFD000;
        static final int MARKER_EDGE = 0xFF22333A;
        /** Something switched off: plainly grey. */
        final int quiet;

        Pal(boolean dark) {
            this.dark = dark;
            veil = dark ? 0.68f : 0.30f;
            changeVeil = dark ? 0.45f : 0.30f;
            quiet = dark ? 0xFF7E8D87 : 0xFF87928C;
            if (dark) {
                bg = 0xFF10191B; card = 0xFF172428; raised = 0xFF203236; line = 0xFF334749;
                text = 0xFFEFF3EC; muted = 0xFFB3C1BB; dim = 0xFFB3C1BB;
                accent = 0xFFEDC25B; accentText = 0xFFEDC25B; accentInk = 0xFF30260B;
                on = 0xFF268B60; onText = 0xFF8AE8AE; off = 0xFFCC4C60; offText = 0xFFFFA3AF;
                maybe = 0xFFD6A544; maybeText = 0xFFF6D184; unknown = 0xFF293B3F; ink = 0xFFFFFFFF; glow = 0x28;
            } else {
                bg = 0xFFF5F4ED; card = 0xFFFFFEFA; raised = 0xFFECEEE6; line = 0xFFD6DED2;
                text = 0xFF1D2D2A; muted = 0xFF596A62; dim = 0xFF5A685F;
                accent = 0xFFE6B545; accentText = 0xFF96701B; accentInk = 0xFF30260B;
                on = 0xFF218657; onText = 0xFF176B47; off = 0xFFCF4054; offText = 0xFFB13945;
                maybe = 0xFFE3B550; maybeText = 0xFF835800; unknown = 0xFFE6EBE5; ink = 0xFFFFFFFF; glow = 0x18;
            }
        }

        /** The colour of a state: lines of text and the bulb. */
        int status(int state) {
            switch (state) {
                case Logic.ON: return onText;
                case Logic.OFF: return offText;
                case Logic.MAYBE: return maybeText;
                default: return muted;
            }
        }

        /** The fill of a state: bars, glows, chips. */
        int fill(int state) {
            switch (state) {
                case Logic.ON: return on;
                case Logic.OFF: return off;
                case Logic.MAYBE: return maybe;
                default: return unknown;
            }
        }

        int soft(int state) {
            if (state == Logic.ON) return dark ? 0xFF1A4334 : 0xFFDEF3E6;
            if (state == Logic.OFF) return dark ? 0xFF4B2B37 : 0xFFFDE5E9;
            if (state == Logic.MAYBE) return dark ? 0xFF413923 : 0xFFFFF1CB;
            return dark ? 0xFF293B3F : 0xFFE6EBE5;
        }

        /** What a change moved, stronger than the grid; in the light theme a darker green reads, a brighter one not. */
        int changedSlot(char c) {
            if (c == '1') return dark ? 0xFF1FB06C : 0xFF075C36;
            if (c == '0') return dark ? 0xFFF2405A : 0xFFE8283F;
            return gridSlot(c);
        }

        /** The words beside the name of a day: green counts hours of light, so a day without them or not known whole is quiet. */
        int dayTotal(String slots) {
            return slots == null || slots.indexOf('2') >= 0 ? muted : onText;
        }

        /** Only the hour grids have white digits over these fills. */
        int gridSlot(char c) {
            if (c == '1') return dark ? 0xFF157B50 : 0xFF12794E;
            if (c == '0') return dark ? 0xFFC2394F : 0xFFC1364C;
            return slot(c);
        }

        /** A half hour on a bar: a possible outage is a paler amber, striped on top. */
        int slot(char c) {
            int state = Logic.state(c);
            return state == Logic.MAYBE ? Ui.fade(maybe, 0.45f) : fill(state);
        }
    }

    private static final String UNBOUNDED = "Unbounded.ttf";
    private static final String MANROPE = "Manrope.ttf";
    private static Typeface display;
    private static Typeface displayMid;
    private static Typeface body;
    private static Typeface bold;
    private static Typeface heavy;

    private Ui() {}

    static Pal pal(Context c) {
        String t = Prefs.theme(c);
        boolean dark = "dark".equals(t) || !"light".equals(t)
                && (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES;
        return new Pal(dark);
    }

    /** TalkBack calls this view a button. */
    static void button(View v) {
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
    }

    private static Typeface variable(Context c, String file, int weight) {
        return new Typeface.Builder(c.getAssets(), "fonts/" + file)
                .setFontVariationSettings("'wght' " + weight).build();
    }

    static Typeface display(Context c) {
        if (display == null) display = variable(c, UNBOUNDED, 700);
        return display;
    }

    static Typeface displayMid(Context c) {
        if (displayMid == null) displayMid = variable(c, UNBOUNDED, 500);
        return displayMid;
    }

    static Typeface body(Context c) {
        if (body == null) body = variable(c, MANROPE, 600);
        return body;
    }

    static Typeface bold(Context c) {
        if (bold == null) bold = variable(c, MANROPE, 700);
        return bold;
    }

    static Typeface heavy(Context c) {
        if (heavy == null) heavy = variable(c, MANROPE, 800);
        return heavy;
    }

    /** dp as exact pixels, for drawing. */
    static float px(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    /** sp as exact pixels: text drawn by hand grows with the system font size too. */
    static float sp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, c.getResources().getDisplayMetrics());
    }

    /** Local compact typography: modest growth, with the normal large-font range still available. */
    static float compactSp(Context c, float value, float growth) {
        float allowed = growth + Math.max(0, c.getResources().getConfiguration().fontScale - 1.3f);
        return Math.min(sp(c, value), px(c, value * allowed));
    }

    /** dp as whole pixels, for layout. */
    static int dp(Context c, int v) {
        return dp(c, (float) v);
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static TextView text(Context c, float sp, Typeface tf, int colour) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(tf);
        t.setTextColor(colour);
        t.setIncludeFontPadding(false);
        return t;
    }

    static GradientDrawable round(int colour, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(colour);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static GradientDrawable outline(int stroke, float radiusPx, int widthPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0);
        d.setCornerRadius(radiusPx);
        d.setStroke(widthPx, stroke);
        return d;
    }

    /** A card; with a tint, a soft glow of that colour from the top. */
    static Drawable card(Context c, Pal p, int tint) {
        float r = px(c, 20);
        GradientDrawable base = round(p.card, r);
        if (!p.dark) base.setStroke(dp(c, 1), p.line);
        if (tint == 0) return base;
        GradientDrawable glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.5f, 0f);
        glow.setGradientRadius(px(c, 340));
        glow.setColors(new int[] {(tint & 0x00FFFFFF) | (p.glow << 24), 0x00000000});
        glow.setCornerRadius(r);
        return new LayerDrawable(new Drawable[] {base, glow});
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** A rounded label: filled for the chosen option, quiet otherwise. */
    static TextView pill(Context c, Pal p, String s, boolean chosen, float sp) {
        TextView t = text(c, sp, chosen ? heavy(c) : bold(c), chosen ? p.accentInk : p.text);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 48));
        t.setPadding(dp(c, 13), dp(c, 8), dp(c, 13), dp(c, 8));
        t.setBackground(round(chosen ? p.accent : p.raised, px(c, 13)));
        t.setSelected(chosen);  // TalkBack tells it as the colour does
        return t;
    }

    static int fade(int colour, float alpha) {
        int a = Math.round(((colour >>> 24) & 0xFF) * alpha);
        return (colour & 0x00FFFFFF) | (a << 24);
    }

    /** `top` (with alpha) laid over an opaque `under`. */
    static int blend(int under, int top) {
        float a = ((top >>> 24) & 0xFF) / 255f;
        int r = Math.round(((top >> 16) & 0xFF) * a + ((under >> 16) & 0xFF) * (1 - a));
        int g = Math.round(((top >> 8) & 0xFF) * a + ((under >> 8) & 0xFF) * (1 - a));
        int b = Math.round((top & 0xFF) * a + (under & 0xFF) * (1 - a));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** A small sample of a bar colour for the legend, striped for a possible outage. */
    static android.view.View swatch(Context c, Pal p, char slot) {
        android.view.View v = new android.view.View(c);
        v.setBackground(new Drawable() {
            private final Brush b = new Brush(p, p.card);
            private final android.graphics.RectF box = new android.graphics.RectF();

            @Override
            public void draw(android.graphics.Canvas cv) {
                box.set(getBounds());
                BarView.runs(b.on(cv), String.valueOf(slot), 0, 1, 0, box, 0);
            }

            @Override
            public void setAlpha(int a) {
                // a legend sample is always drawn opaque
            }

            @Override
            public void setColorFilter(android.graphics.ColorFilter f) {
                // the sample shows the real bar colours, never tinted
            }

            @Override
            public int getOpacity() {
                return android.graphics.PixelFormat.TRANSLUCENT;
            }
        });
        v.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    static final java.util.Locale UK = java.util.Locale.forLanguageTag("uk-UA");

    static final String[] MONTHS = {"січня", "лютого", "березня", "квітня", "травня", "червня",
        "липня", "серпня", "вересня", "жовтня", "листопада", "грудня"};
    static final String[] WEEK = {"пн", "вт", "ср", "чт", "пт", "сб", "нд"};
    static final String[] DAYS = {"понеділок", "вівторок", "середа", "четвер", "п'ятниця", "субота", "неділя"};

    /** "п'ятниця, 30 жовтня" */
    static String date(java.time.LocalDate d) {
        return DAYS[d.getDayOfWeek().getValue() - 1] + ", " + d.getDayOfMonth() + " " + MONTHS[d.getMonthValue() - 1];
    }

    /** The same date where the whole day of the week has no room. */
    static String shortDate(java.time.LocalDate d) {
        return WEEK[d.getDayOfWeek().getValue() - 1] + ", " + d.getDayOfMonth() + " " + MONTHS[d.getMonthValue() - 1];
    }

    /** An icon on a tinted disc, as the buttons and rows show a state or a section. */
    static android.graphics.drawable.Drawable toned(Context c, android.graphics.drawable.Drawable icon, int disc, float discDp, float iconDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(disc);
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {d, icon});
        int inset = dp(c, (discDp - iconDp) / 2);
        l.setLayerInset(1, inset, inset, inset, inset);
        l.setBounds(0, 0, dp(c, discDp), dp(c, discDp));
        return l;
    }

    static android.graphics.drawable.Drawable toned(Context c, int icon, int ink, int disc, float discDp, float iconDp) {
        android.graphics.drawable.Drawable i = c.getDrawable(icon);
        if (i == null) i = new android.graphics.drawable.ColorDrawable(0);
        i = i.mutate();
        i.setTint(ink);
        return toned(c, i, disc, discDp, iconDp);
    }

    /** Seven small bars, a day each: the hours of light, green from half a day, red under it; grey when unknown. */
    static final class WeekBars extends android.graphics.drawable.Drawable {
        private final float[] shares;
        private final Pal pal;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF bar = new android.graphics.RectF();

        WeekBars(Pal pal, float[] shares) { this.pal = pal; this.shares = shares; }

        @Override public void draw(android.graphics.Canvas cv) {
            android.graphics.Rect r = getBounds();
            float step = r.width() / 7f;
            float w = step * .62f;
            for (int i = 0; i < 7; i++) {
                float share = i < shares.length ? shares[i] : -1;
                float h = share < 0 ? w : Math.max(w, (float) r.height() * share);
                float x = r.left + i * step + (step - w) / 2;
                float bottom = (float) r.bottom;
                bar.set(x, bottom - h, x + w, bottom);
                paint.setColor(colour(share));
                cv.drawRoundRect(bar, w / 2, w / 2, paint);
            }
        }

        private int colour(float share) {
            if (share < 0) return pal.quiet;
            return share >= .5f ? pal.on : pal.off;
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
