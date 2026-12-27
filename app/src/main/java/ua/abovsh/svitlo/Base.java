package ua.abovsh.svitlo;

import android.app.Activity;
import android.graphics.PorterDuff;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A scrolling page in the chosen palette, edge to edge, redrawn at each minute while visible. */
abstract class Base extends Activity {
    final Handler handler = new Handler(Looper.getMainLooper());
    Ui.Pal pal;
    ScrollView scroll;
    LinearLayout page;
    /** Open panels that name what is true now, one over another: asked when the page is, see BottomSheet.follow. */
    private final java.util.Map<android.app.Dialog, Runnable> panels = new java.util.LinkedHashMap<>();
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            onTick();
            followPanels();
            handler.postDelayed(this, Logic.toNextMinute(System.currentTimeMillis()));
        }
    };

    void follow(android.app.Dialog d, Runnable refresh) {
        panels.keySet().removeIf(open -> !open.isShowing());
        panels.put(d, refresh);
    }

    final void followPanels() {
        for (Runnable refresh : new java.util.ArrayList<>(panels.values())) refresh.run();
    }

    abstract void render();

    boolean hasClock() { return true; }

    /** Each minute while visible; a page that knows when nothing changed skips the work. */
    void onTick() {
        render();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        pal = Ui.pal(this);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(pal.bg));
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(pal.bg);
        scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        page = Ui.column(this);
        int side = Ui.dp(this, 16);
        page.setPadding(side, 0, side, Ui.dp(this, 28));
        scroll.addView(page);
        root.addView(scroll);
        if (Build.VERSION.SDK_INT >= 35) {  // edge-to-edge is forced from Android 15
            root.setOnApplyWindowInsetsListener((v, in) -> {
                android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars());
                scroll.setPadding(b.left, b.top, b.right, b.bottom);
                return in;
            });
        } else {
            getWindow().setStatusBarColor(pal.bg);
            getWindow().setNavigationBarColor(pal.bg);
        }
        setContentView(root);
        systemBars();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) systemBars();  // the theme's own bar colours may be applied after onCreate
    }

    /** Dark icons in the status bar on the light palette, light icons on the dark one. */
    @SuppressWarnings("deprecation")
    private void systemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) c.setSystemBarsAppearance(pal.dark ? 0 : light, light);
        } else if (!pal.dark) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Ui.pal(this).dark != pal.dark) {  // the theme changed while away
            recreate();
            return;
        }
        onTick();
        followPanels();
        if (hasClock()) handler.postDelayed(tick, Logic.toNextMinute(System.currentTimeMillis()));
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    /** A round 48 dp button with a tinted icon. */
    ImageView iconButton(int icon, String desc, View.OnClickListener l) {
        ImageView b = new ImageView(this);
        b.setImageResource(icon);
        b.setColorFilter(pal.text, PorterDuff.Mode.SRC_IN);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackground(Ui.round(pal.raised, Ui.px(this, 100)));
        b.setContentDescription(desc);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        return b;
    }

    /** A small grey line under a box. */
    TextView note(String s) {
        TextView t = Ui.text(this, 13, Ui.body(this), pal.dim);
        t.setLineSpacing(0, 1.1f);
        t.setText(s);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), 0);
        return t;
    }

    /** A switch row: a title, a line under it, the switch. */
    View toggle(String title, String desc, boolean on, ToggleView.Listener l) {
        return toggle(title, desc, on, null, l);
    }

    /** lead: the tinted icon before the words (Ui.toned), or null for none. */
    View toggle(String title, String desc, boolean on, android.graphics.drawable.Drawable lead, ToggleView.Listener l) {
        LinearLayout r = Ui.row(this);
        r.setGravity(android.view.Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(this, desc.isEmpty() ? 7 : 11), 0, Ui.dp(this, desc.isEmpty() ? 7 : 11));
        View words = label(title, desc);
        if (lead != null) {
            android.widget.ImageView icon = new android.widget.ImageView(this);
            icon.setImageDrawable(lead);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(lead.getBounds().width(), lead.getBounds().height());
            il.rightMargin = Ui.dp(this, 10);
            r.addView(icon, il);
        }
        r.addView(words, weight());
        ToggleView tv = new ToggleView(this, pal, on, l::changed);
        tv.setContentDescription(title);
        LinearLayout.LayoutParams tl = wrap();
        tl.leftMargin = Ui.dp(this, 12);
        r.addView(tv, tl);
        r.setOnClickListener(v -> tv.performClick());
        return r;
    }

    View label(String title, String desc) {
        LinearLayout t = Ui.column(this);
        TextView n = Ui.text(this, 16, Ui.heavy(this), pal.text);
        n.setText(title);
        t.addView(n);
        TextView d = Ui.text(this, 13, Ui.body(this), pal.muted);
        d.setText(desc);
        d.setLineSpacing(0, 1.1f);
        d.setPadding(0, Ui.dp(this, 4), 0, 0);
        if (!desc.isEmpty()) t.addView(d);
        return t;
    }

    /** How early: "Одразу" and minutes as a row of equal pills, wrapped when a large font needs it. */
    View leads(int[] leads, int lead, java.util.function.IntConsumer chosen) {
        AdaptiveGrid row = new AdaptiveGrid(this, leads.length, 3);
        for (int value : leads) {
            FitText pill = new FitText(this, 13.5f, 13, 1, value == lead ? Ui.heavy(this) : Ui.bold(this), value == lead ? pal.accentInk : pal.text);
            pill.formats(value == 0 ? new CharSequence[] {"Одразу", "0 хв"} : new CharSequence[] {value + " хв"});
            pill.setContentDescription(value == 0 ? "у момент зміни" : "за " + value + " хвилин до зміни");
            pill.setGravity(Gravity.CENTER); pill.setMinHeight(Ui.dp(this, 48)); pill.setMinimumWidth(Ui.dp(this, 48));
            pill.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            pill.setBackground(Ui.round(value == lead ? pal.accent : pal.raised, Ui.px(this, 13)));
            pill.setSelected(value == lead);
            pill.setOnClickListener(c -> chosen.accept(value)); row.addView(pill);
        }
        LinearLayout box = Ui.column(this);
        box.setPadding(0, 0, 0, Ui.dp(this, 10)); box.addView(row, fill()); return box;
    }

    /** Back button + title for the inner pages. */
    LinearLayout topBar(String title) {
        LinearLayout r = Ui.row(this);
        r.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
        r.addView(iconButton(R.drawable.ic_back, "Назад", v -> finish()));
        FitText t = new FitText(this, 21, 17, 1, Ui.display(this), pal.text).compact(1.1f);
        t.setText(title);
        t.setGravity(Gravity.CENTER_VERTICAL);
        android.graphics.Paint minimum = new android.graphics.Paint(t.getPaint());
        minimum.setTextSize(Ui.compactSp(this, 17, 1.1f));
        boolean separate = minimum.measureText(title) > Ui.px(this,
                getResources().getConfiguration().screenWidthDp - 94f);
        if (separate) r.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(separate ? 0 : Ui.dp(this, 14), 0, 0, 0);
        r.addView(t, separate ? fill() : weight());
        return r;
    }

    /** A small caps heading over a card. */
    TextView heading(String s) {
        TextView t = Ui.text(this, 13, Ui.heavy(this), pal.muted);
        t.setText(s.toUpperCase(Ui.UK));
        t.setLetterSpacing(0.12f);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 14), 0, Ui.dp(this, 6));
        return t;
    }

    LinearLayout box() {
        LinearLayout l = Ui.column(this);
        l.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4));
        l.setBackground(Ui.card(this, pal, 0));
        return l;
    }

    View divider() {
        View v = new View(this);
        v.setBackgroundColor(pal.line);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        return v;
    }

    /** The big amber button. */
    TextView primary(String s, View.OnClickListener l) {
        TextView b = Ui.text(this, 16, Ui.heavy(this), pal.accentInk);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(Ui.dp(this, 54));
        b.setBackground(Ui.round(pal.accent, Ui.px(this, 100)));
        b.setOnClickListener(l);
        Ui.button(b);
        return b;
    }

    static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    LinearLayout.LayoutParams gapTop(int topDp) {
        LinearLayout.LayoutParams lp = fill();
        lp.topMargin = Ui.dp(this, topDp);
        return lp;
    }

    LinearLayout.LayoutParams gap(int bottomDp) {
        LinearLayout.LayoutParams lp = fill();
        lp.bottomMargin = Ui.dp(this, bottomDp);
        return lp;
    }

    static String placeWhere(Logic.Place p) {
        Logic.Region r = Logic.region(p.region);
        return Logic.withQueue(p, Logic.named(p.name, r == null ? "" : r.name));
    }

    /** "Київська область · черга 1.1" */
    static String where(Logic.Place p) {
        Logic.Region r = Logic.region(p.region);
        return (r == null ? "" : r.name + " · ") + "черга " + Logic.queue(p.group);
    }
}
