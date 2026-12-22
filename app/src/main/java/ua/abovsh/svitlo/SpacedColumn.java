package ua.abovsh.svitlo;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * A column of sections whose gaps grow from their compact size only by height the screen has spare.
 * A tall screen gets the agreed air between sections; a short one keeps the compact page, so the
 * room never pushes anything off a screen that could show it all.
 * <p>
 * The scroll view passes its own height to the page even while it lets it grow, and the page passes
 * what is left under the header: that is the height this column may fill.
 */
final class SpacedColumn extends LinearLayout {
    /** One gap of a view anywhere inside this column, from its compact size to its full one. */
    private record Spring(View owner, Gap gap, int min, int max) {}

    /** Takes a new size; true when it differs from the one before. */
    private interface Gap {
        boolean set(int pixels);
    }

    private final List<Spring> springs = new ArrayList<>();

    SpacedColumn(Context c) {
        super(c);
        setOrientation(VERTICAL);
    }

    /** The margin above {@code view} (when {@code top}) or under it grows from minDp to maxDp. */
    void spring(View view, boolean top, float minDp, float maxDp) {
        if (!(view.getLayoutParams() instanceof MarginLayoutParams lp)) return;
        add(new Spring(view, margin -> {
            if ((top ? lp.topMargin : lp.bottomMargin) == margin) return false;
            if (top) lp.topMargin = margin; else lp.bottomMargin = margin;
            return true;
        }, Ui.dp(getContext(), minDp), Ui.dp(getContext(), maxDp)));
    }

    /** The room above the name inside the card of the state grows from nothing to maxDp. */
    void air(HeroCard card, float maxDp) {
        add(new Spring(card, card::air, 0, Ui.dp(getContext(), maxDp)));
    }

    private void add(Spring s) {
        springs.add(s);
        set(s, 0);
    }

    @Override
    public void removeAllViews() {
        springs.clear();
        super.removeAllViews();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        for (Spring s : springs) set(s, 0);
        super.onMeasure(widthSpec, heightSpec);
        int room = MeasureSpec.getSize(heightSpec);
        int range = 0;
        for (Spring s : springs) range += s.max - s.min;
        int spare = room - getMeasuredHeight();
        if (room <= 0 || range <= 0 || spare <= 0) return;
        float share = Math.min(1f, spare / (float) range);
        for (Spring s : springs) set(s, share);
        super.onMeasure(widthSpec, heightSpec);
    }

    private void set(Spring s, float share) {
        if (!s.gap.set(Math.round(s.min + (s.max - s.min) * share))) return;
        // a nested margin is read only when its container measures again: mark the way up to here
        for (View v = s.owner; v != null && v != this; v = v.getParent() instanceof ViewGroup g ? g : null) {
            v.forceLayout();
        }
    }
}
