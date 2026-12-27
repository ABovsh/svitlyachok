package ua.abovsh.svitlo;

import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Common layout for scrollable panels at the bottom of the screen. */
final class BottomSheet {
    private BottomSheet() {}

    static void grip(Base a, LinearLayout col) {
        View grip = new View(a);
        grip.setBackground(Ui.round(a.pal.line, Ui.px(a, 4)));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.bottomMargin = Ui.dp(a, 12);
        col.addView(grip, gl);
    }

    /** A button of a question: its words and what it does after the panel closed. */
    record Choice(String words, Runnable run) {}

    static final Choice CANCEL = new Choice("Скасувати", () -> { });

    /** The heading of a panel, read as a heading aloud. */
    static void title(Base a, LinearLayout col, String words) {
        TextView t = Ui.text(a, 17, Ui.display(a), a.pal.text);
        t.setText(words);
        t.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);
        if (Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        col.addView(t, Base.fill());
    }

    /** The second, quiet button under the main one. */
    static TextView quiet(Base a, String words) {
        TextView t = Ui.text(a, 15, Ui.heavy(a), a.pal.accentText);
        t.setText(words);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(a, 48));
        Ui.button(t);
        return t;
    }

    /** A question in a panel of the app instead of a system window; `no` may be null: only one answer. */
    static Dialog ask(Base a, String title, String message, Choice yes, Choice no) {
        LinearLayout col = Ui.column(a);
        grip(a, col);
        title(a, col, title);
        TextView text = Ui.text(a, 15, Ui.body(a), a.pal.muted);
        text.setLineSpacing(0, 1.15f);
        text.setText(message);
        text.setPadding(Ui.dp(a, 6), Ui.dp(a, 8), Ui.dp(a, 6), 0);
        col.addView(text, Base.fill());
        Dialog[] shown = new Dialog[1];
        col.addView(a.primary(yes.words, v -> answer(shown[0], yes)), a.gapTop(16));
        if (no != null) {
            TextView second = quiet(a, no.words);
            second.setOnClickListener(v -> answer(shown[0], no));
            col.addView(second, a.gapTop(4));
        }
        shown[0] = show(a, col, () -> { });
        return shown[0];
    }

    /** A panel may stay open for hours: `said` is what it says now, and once that differs `build` draws it anew. */
    static void follow(Base a, Dialog d, java.util.function.Supplier<String> said, Runnable build) {
        String[] last = {said.get()};
        a.follow(d, () -> {
            if (!d.isShowing()) return;
            String now = said.get();
            if (now.equals(last[0])) return;
            last[0] = now;
            build.run();
        });
    }

    private static void answer(Dialog d, Choice c) {
        d.dismiss();
        c.run.run();
    }

    static Dialog show(Base a, LinearLayout col, Runnable closed) {
        return show(a, null, col, closed);
    }

    /** `top`, when given, stays in place above the scrolling `col`: a title and its close button never scroll away. */
    static Dialog show(Base a, LinearLayout top, LinearLayout col, Runnable closed) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv = new ScrollView(a);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        int side = Ui.dp(a, 16);
        col.setPadding(side, top == null ? Ui.dp(a, 10) : 0, side, Ui.dp(a, 18));
        sv.addView(col);
        View root = sv;
        if (top != null) {
            top.setPadding(side, Ui.dp(a, 10), side, 0);
            LinearLayout frame = new LinearLayout(a);
            frame.setOrientation(LinearLayout.VERTICAL);
            frame.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            // after the top: the scroll gets the height that is left, never more
            frame.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root = frame;
        }
        if (Build.VERSION.SDK_INT >= 30) {  // above the navigation bar, not under it
            root.setOnApplyWindowInsetsListener((v, in) -> {
                v.setPadding(0, 0, 0, in.getInsets(WindowInsets.Type.navigationBars()).bottom);
                return in;
            });
        }
        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            float r = Ui.px(a, 28);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(a.pal.bg);
            bg.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
            w.setBackgroundDrawable(bg);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        d.setOnDismissListener(x -> closed.run());
        d.show();
        return d;
    }
}
