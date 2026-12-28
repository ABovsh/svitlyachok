package ua.abovsh.svitlo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * Two independent information columns, measured as shared typographic rows. Every row stands one
 * gap from the next, from a baseline to the cap top of the row under it, and the same gap lies above
 * the first row and under the last: the card reads evenly whatever the fonts.
 */
final class HeroCard extends ViewGroup {
    private final Ui.Pal pal;
    private final String location;
    private final Logic.Now initial;
    private final boolean highlighted;
    private final BulbView bulb;
    private final TextView label;
    private final TextView currentTitle;
    private final TextView futureTitle;
    private final TextView currentClock;
    private final TextView futureClock;
    private final TextView currentSide;
    private final TextView futureSide;
    private final TextView elapsed;
    private final TextView remaining;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint measuring = new Paint();
    private final Paint.FontMetrics titleMetrics = new Paint.FontMetrics();
    private final android.graphics.Rect glyph = new android.graphics.Rect();
    private final RectF futureBounds = new RectF();
    private final RectF track = new RectF();
    private final int[] ends = new int[4];  // where the words end on the left and start on the right: titles, clocks
    private final android.graphics.Path arrow = new android.graphics.Path();
    private boolean horizontal;
    private int leftRoom;
    private int rightRoom;
    private int half;
    private int gap;
    private int[] baselines = new int[0];
    private final TextView[][] wideRows;
    private final TextView[][] narrowRows;
    private final int[][] wide = new int[3][4];    // cap heights, extra lines, room before: per row
    private final int[][] narrow = new int[3][7];
    private final int[] wideGaps = new int[5];     // before each row and under the last
    private final int[] narrowGaps = new int[8];
    private final String currentEnd;
    private boolean currentMoved;
    private int air;  // more room above the name, on a screen that has it to spare
    private Logic.Now last;
    private final String note;  // under the right clock when no countdown stands there

    HeroCard(Context c, Ui.Pal colours, String name, Logic.Now now, String[] next, boolean lit) {
        super(c); pal = colours; location = name; initial = now; highlighted = lit;
        setPadding(Ui.dp(c, 11), 0, Ui.dp(c, 11), 0);  // the vertical room is the gap of the rows
        setWillNotDraw(false); setFocusable(true);
        if (Build.VERSION.SDK_INT >= 28) setScreenReaderFocusable(true);
        String[] start = Logic.widgetStart(now);
        currentEnd = start[1]; last = now;
        // one colour a column: the state now on the left; on the right what comes, grey when unknown
        int nextInk = pal.status(Logic.futureTitleState(now));
        int valueInk = pal.status(Logic.widgetRightState(now, next[1]));
        if (lit) nextInk = valueInk = now.next == Logic.MAYBE ? pal.accentInk : pal.ink;
        // what comes after the event stands beside its clock for every event, not only an outage
        boolean beside = !now.currentGap && (now.next == Logic.OFF || next[1].contains(":"));
        note = beside ? "" : next[2];
        FitText place = new FitText(c, 13, 12, 1, Ui.heavy(c), pal.text).compact(1.1f);
        place.setText(name); place.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); addView(place); label = place;
        currentTitle = text(now.title, 20, Ui.heavy(c), pal.status(now.state));
        futureTitle = text(now.currentGap ? "" : next[0], 20, Ui.heavy(c), nextInk);
        currentClock = text(start[0], 27, clockFace(c, start[0]), pal.status(now.state));
        futureClock = text(next[1], 27, clockFace(c, next[1]), valueInk);
        currentSide = text(start[1], 13, Ui.bold(c), pal.muted);
        String gapEnds = now.currentGap && now.tomorrow ? Logic.TOMORROW_WORD : "";
        futureSide = text(beside && !now.dayEnd ? next[2] : gapEnds, 13, Ui.bold(c), lit ? nextInk : pal.muted);
        elapsed = text(now.already, 13.5f, Ui.body(c), pal.muted);
        // "уже…" and "через…" read alike; a highlighted event keeps its own
        remaining = text(Logic.heroCountdown(now), 13.5f, lit ? Ui.bold(c) : Ui.body(c), lit ? nextInk : pal.muted);
        bulb = new BulbView(c, pal); bulb.bare(); bulb.still(); bulb.set(now.state);
        bulb.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); addView(bulb, 0);  // under the words: its glow must not tint them
        setClipChildren(false);
        setBackground(glow(now.state, Logic.widgetRightState(now, next[1])));
        wideRows = new TextView[][] {{label}, {currentTitle, futureTitle}, {currentClock, currentSide, futureClock, futureSide}, {elapsed, remaining}};
        narrowRows = new TextView[][] {{label}, {currentTitle}, {currentClock, currentSide}, {elapsed}, {futureTitle}, {futureClock, futureSide}, {remaining}};
        update(now);
    }

    /** The light of the state now on the left passing into the light of what comes. */
    private GradientDrawable glow(int left, int right) {
        int[] glow = new int[17];
        for (int i = 0; i < glow.length; i++) glow[i] = Logic.widgetGlow(pal.soft(left), pal.soft(right), pal.card, .5f, i / 16f);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, glow);
        bg.setCornerRadius(Ui.px(getContext(), 18));
        return bg;
    }

    /** Room above the name beyond the compact card; the page gives it only from height left free. */
    boolean air(int pixels) {
        if (air == pixels) return false;
        air = pixels;
        return true;
    }

    /** A clock in the display face, a word in bold. */
    private static android.graphics.Typeface clockFace(Context c, String value) {
        return value.contains(":") ? Ui.display(c) : Ui.bold(c);
    }

    private TextView text(String value, float sp, android.graphics.Typeface face, int colour) {
        TextView t = Ui.text(getContext(), sp, face, colour); t.setText(value);
        t.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        t.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); addView(t); return t;
    }

    void update(Logic.Now now) {
        last = now;
        details();
        invalidate();  // the line of the interval moves on
        setContentDescription(location + ". " + Logic.heroDescription(now));
    }

    /** The duration rows; the day of a start that has no room beside its clock goes under the duration. */
    private void details() {
        String left = under(last.already, currentMoved ? currentEnd : "");
        String right = Logic.heroCountdown(last);
        if (right.isEmpty()) right = note;
        if (!android.text.TextUtils.equals(elapsed.getText(), left)) elapsed.setText(left);
        if (!android.text.TextUtils.equals(remaining.getText(), right)) remaining.setText(right);
    }

    private static String under(String first, String second) {
        if (android.text.TextUtils.isEmpty(second)) return first;
        return android.text.TextUtils.isEmpty(first) ? second : first + "\n" + second;
    }

    private void size(TextView t, float pixels) { t.setTextSize(TypedValue.COMPLEX_UNIT_PX, pixels); }

    private float width(TextView t, float pixels) {
        Paint p = measuring; p.set(t.getPaint()); p.setTextSize(pixels);
        float widest = 0;
        for (String line : t.getText().toString().split("\n")) widest = Math.max(widest, p.measureText(line));
        return widest;
    }

    private float sideWidth(TextView side) {
        return side.getVisibility() == GONE ? 0 : (float) Math.ceil(width(side, side.getTextSize())) + 1 + Ui.px(getContext(), 6);
    }

    private boolean clockFits(TextView clock, TextView side, float pixels, int room) {
        return !clock.getText().toString().contains(":") || Math.ceil(width(clock, pixels)) + 1 + sideWidth(side) <= room;
    }

    private boolean primaryFits(TextView clock, float pixels, int room) {
        return !clock.getText().toString().contains(":") || Math.ceil(width(clock, pixels)) + 1 <= room;
    }

    /** The clock at this size and its side text, however the side is shown now, fit the room. */
    private boolean withSide(TextView clock, TextView side, float pixels, int room) {
        if (android.text.TextUtils.isEmpty(side.getText())) return primaryFits(clock, pixels, room);
        float extra = (float) Math.ceil(width(side, side.getTextSize())) + 1 + Ui.px(getContext(), 6);
        return !clock.getText().toString().contains(":") || Math.ceil(width(clock, pixels)) + 1 + extra <= room;
    }

    private void optionalSide(TextView clock, TextView side, float pixels, int room) {
        float extra = (float) Math.ceil(width(side, side.getTextSize())) + 1 + Ui.px(getContext(), 6);
        boolean visible = !android.text.TextUtils.isEmpty(side.getText()) && Math.ceil(width(clock, pixels)) + 1 + extra <= room;
        side.setVisibility(visible ? VISIBLE : GONE);
    }

    private void measureText(TextView t, int room, boolean intrinsic) {
        if (android.text.TextUtils.isEmpty(t.getText()) || t.getVisibility() == GONE) {
            t.setVisibility(GONE); return;
        }
        // intrinsic: as wide as its words and a little slack, never wider than its room; so a centred text
        // stays inside its half and still never breaks into a second line
        int w = intrinsic ? Math.min(room, (int) Math.ceil(width(t, t.getTextSize())) + 1 + Ui.dp(getContext(), 2)) : room;
        t.measure(MeasureSpec.makeMeasureSpec(Math.max(1, w), MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
    }

    private float fitPair(TextView left, TextView right, float preferred, float minimum, int lw, int rw) {
        float low = minimum;
        float high = preferred;
        if (width(left, high) <= lw && width(right, high) <= rw) return high;
        for (int i = 0; i < 9; i++) {
            float mid = (low + high) / 2;
            if (width(left, mid) <= lw && width(right, mid) <= rw) low = mid; else high = mid;
        }
        return low;
    }

    @Override protected void onMeasure(int width, int height) {
        Context c = getContext();
        int inner = Math.max(1, MeasureSpec.getSize(width) - getPaddingLeft() - getPaddingRight());
        // the divider stands a little left of the middle: what comes has its clock and its end beside it
        half = Math.round(inner * .47f);
        int proposedLeft = Math.max(1, half - Ui.dp(c, 8));
        int proposedRight = Math.max(1, inner - half - Ui.dp(c, 14));
        float minimumClock = Ui.compactSp(c, 17, 1.1f);
        horizontal = primaryFits(currentClock, minimumClock, proposedLeft)
                && primaryFits(futureClock, minimumClock, proposedRight);
        leftRoom = horizontal ? proposedLeft : Math.max(1, inner - Ui.dp(c, 8));
        rightRoom = horizontal ? proposedRight : Math.max(1, inner - Ui.dp(c, 14));
        configureClocks();
        configureHeadings();
        centre(horizontal);
        measureWords(inner);
        int icon = Ui.dp(c, 25); bulb.measure(MeasureSpec.makeMeasureSpec(icon, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(icon, MeasureSpec.EXACTLY));
        int[] gaps = gaps();
        TextView[][] rows = horizontal ? wideRows : narrowRows;
        int[][] metrics = horizontal ? wide : narrow;
        rowMetrics(rows, metrics, gaps);
        baselines = Logic.rhythm(gaps, metrics[0], metrics[1], metrics[2]);
        setMeasuredDimension(resolveSize(inner + getPaddingLeft() + getPaddingRight(), width), resolveSize(baselines[rows.length], height));
    }

    /**
     * Little room above the name, an even rhythm between the rows, a shorter step from the clocks to the
     * durations under them (a clock has no descender) and room under the last row for the line.
     */
    private int[] gaps() {
        Context c = getContext();
        gap = Math.round(Ui.compactSp(c, 13, 1.1f));
        int clockStep = Math.round(Ui.compactSp(c, 13.5f, 1.1f));
        int detailStep = Math.round(Ui.compactSp(c, 9.5f, 1.1f));
        int[] gaps = horizontal ? wideGaps : narrowGaps;
        gaps[0] = Math.round(Ui.compactSp(c, 3.5f, 1.1f));
        for (int i = 1; i < gaps.length - 1; i++) {
            int step = i % 3;
            if (step == 1) gaps[i] = gap;
            else if (step == 2) gaps[i] = clockStep;
            else gaps[i] = detailStep;
        }
        gaps[gaps.length - 1] = Math.round(Ui.compactSp(c, 14, 1.1f));
        return gaps;
    }

    /** Cap heights, extra lines and room before, per row; a row with nothing in it takes no room. */
    private void rowMetrics(TextView[][] rows, int[][] metrics, int[] gaps) {
        int[] caps = metrics[0];
        int[] extra = metrics[1];
        int[] before = metrics[2];
        for (int i = 0; i < rows.length; i++) {
            caps[i] = 0; extra[i] = 0; before[i] = 0;
            for (TextView t : rows[i]) if (t.getVisibility() != GONE) {
                caps[i] = Math.max(caps[i], cap(t)); extra[i] = Math.max(extra[i], lastLine(t));
            }
        }
        if (!horizontal) before[4] = Ui.dp(getContext(), 8);  // the second panel of a narrow card stands apart
        clear(rows, caps, gaps);
        gaps[0] += air;
        for (int i = 0; i < rows.length; i++) if (caps[i] == 0) before[i] = -gaps[i];
    }

    /** A row never comes so close that its line reaches into the line above it, nor the name past the top. */
    private void clear(TextView[][] rows, int[] caps, int[] gaps) {
        int under = 0;
        for (int i = 0; i < rows.length; i++) {
            if (caps[i] == 0) continue;
            int over = 0;
            int below = 0;
            for (TextView t : rows[i]) {
                if (t.getVisibility() == GONE) continue;
                over = Math.max(over, t.getBaseline() - cap(t));
                below = Math.max(below, t.getMeasuredHeight() - t.getBaseline() - lastLine(t));
            }
            gaps[i] = Math.max(gaps[i], under + over);
            under = below;
        }
    }

    /** The height of a capital in this text's font: what the eye takes for the top of a row. */
    private int cap(TextView t) {
        t.getPaint().getTextBounds("Н", 0, 1, glyph);
        return -glyph.top;
    }

    /** How far the last line of a wrapped text lies under its first. */
    private static int lastLine(TextView t) {
        android.text.Layout layout = t.getLayout();
        return layout == null || layout.getLineCount() < 2 ? 0 : layout.getLineBaseline(layout.getLineCount() - 1) - layout.getLineBaseline(0);
    }

    private void configureClocks() {
        Context c = getContext();
        size(currentSide, Ui.sp(c, 13));
        float minimumClock = Ui.compactSp(c, 17, 1.1f);
        float preferredClock = Ui.compactSp(c, 27, 1.1f);
        // The day of a start shows beside its clock while the clock may shrink to 80 %, else under the duration.
        optionalSide(currentClock, currentSide, preferredClock * .8f, leftRoom);
        currentMoved = !android.text.TextUtils.isEmpty(currentEnd) && currentSide.getVisibility() == GONE;
        details();
        // What follows the event stays beside its clock: both clocks may shrink to 80 % to make room for it.
        size(futureSide, Ui.sp(c, 13));
        boolean end = withSide(futureClock, futureSide, preferredClock * .8f, rightRoom);
        float roomy = fittedClock(false, minimumClock, preferredClock);
        float low = end && !withSide(futureClock, futureSide, roomy, rightRoom) ? fittedClock(true, minimumClock, roomy) : roomy;
        sizeClocks(low);
        optionalSide(futureClock, futureSide, futureClock.getTextSize(), rightRoom);
    }

    /** The largest common clock size that fits, with the end beside the coming clock or without it. */
    private float fittedClock(boolean end, float low, float high) {
        for (int i = 0; i < 10; i++) {
            float mid = (low + high) / 2;
            boolean future = end ? withSide(futureClock, futureSide, mid, rightRoom) : primaryFits(futureClock, mid, rightRoom);
            if (clockFits(currentClock, currentSide, mid, leftRoom) && future) low = mid;
            else high = mid;
        }
        return low;
    }

    private void sizeClocks(float pixels) {
        Context c = getContext();
        size(currentClock, currentClock.getText().toString().contains(":") ? pixels : Ui.compactSp(c, 15, 1.1f));
        size(futureClock, futureClock.getText().toString().contains(":") ? pixels : Ui.compactSp(c, 15, 1.1f));
    }

    private void measureClocks() {
        measureText(currentClock, Math.max(1, leftRoom - (int) Math.ceil(sideWidth(currentSide))), horizontal || currentClock.getText().toString().contains(":"));
        measureText(futureClock, rightRoom, horizontal || futureClock.getText().toString().contains(":"));
    }

    private void configureHeadings() {
        Context c = getContext();
        int titleRoom = Math.max(1, leftRoom - Ui.dp(c, 30));
        float titleMax = Ui.compactSp(c, 20, 1.1f);
        Paint titlePaint = measuring; titlePaint.set(currentTitle.getPaint()); titlePaint.setTextSize(titleMax);
        String title = Logic.fittedState(initial.title, titlePaint.measureText(initial.title), (float) titleRoom);
        if (!android.text.TextUtils.equals(currentTitle.getText(), title)) currentTitle.setText(title);
        float titleMin = Ui.compactSp(c, 14, 1);
        if (wordSize(currentTitle, titleMin, titleRoom) < titleMin) {  // wrapped, a word would break inside
            title = Logic.shortState(title);
            if (!android.text.TextUtils.equals(currentTitle.getText(), title)) currentTitle.setText(title);
        }
        titleMin = Math.min(wordSize(currentTitle, titleMin, titleRoom), wordSize(futureTitle, titleMin, rightRoom));
        float titleSize = fitPair(currentTitle, futureTitle, titleMax, titleMin, titleRoom, rightRoom);
        size(currentTitle, titleSize); size(futureTitle, titleSize);
        float detail = fitPair(elapsed, remaining, Ui.sp(c, 13.5f), Ui.compactSp(c, 12.5f, 1), leftRoom, rightRoom);
        size(elapsed, detail); size(remaining, detail);
    }

    /** This size, or the smaller one at which the longest word of the text fits the room whole. */
    private float wordSize(TextView t, float pixels, int room) {
        Paint p = measuring; p.set(t.getPaint()); p.setTextSize(pixels);
        float widest = 0;
        for (String word : t.getText().toString().split("\\s")) widest = Math.max(widest, p.measureText(word));
        float inside = room - 2f;  // the view is a pixel wider than its words
        return widest <= inside ? pixels : pixels * inside / widest;
    }

    /** Side by side, each state stands in the middle of its half; stacked, everything starts at the left. */
    private void centre(boolean middle) {
        int g = middle ? android.view.Gravity.CENTER_HORIZONTAL : android.view.Gravity.START;
        for (TextView t : new TextView[] {label, elapsed, remaining}) {
            if ((t.getGravity() & android.view.Gravity.HORIZONTAL_GRAVITY_MASK) != g) t.setGravity(g | android.view.Gravity.TOP);
        }
    }

    private void measureWords(int inner) {
        int titleRoom = Math.max(1, leftRoom - Ui.dp(getContext(), 30));
        measureText(label, inner, false);
        measureText(currentTitle, titleRoom, horizontal); measureText(futureTitle, rightRoom, horizontal);
        measureText(currentSide, leftRoom, true);
        measureText(futureSide, rightRoom, true);
        measureClocks();
        measureText(elapsed, leftRoom, false); measureText(remaining, rightRoom, false);
    }

    /** A text whose first baseline is at `baseline`. */
    private void place(TextView text, int x, int baseline) {
        if (text.getVisibility() == GONE) return;
        int top = baseline - text.getBaseline();
        text.layout(x, top, x + text.getMeasuredWidth(), top + text.getMeasuredHeight());
    }

    /** The width the words of a one-line text take, never more than its view: what centring goes by. */
    private int inked(TextView t) {
        if (t.getVisibility() == GONE) return 0;
        return Math.min(t.getMeasuredWidth(), (int) Math.ceil(width(t, t.getTextSize())) + 1);
    }

    /**
     * One panel from its row of titles: `row` is the index of that row in the baselines; `column` its width
     * when its states stand centred. The views keep the width they were measured with (no new line ever
     * appears); only where they start moves, by the width of their words.
     */
    private void panel(boolean future, int x, int row, int column) {
        TextView title = future ? futureTitle : currentTitle;
        TextView clock = future ? futureClock : currentClock;
        int icon = future ? 0 : Ui.dp(getContext(), 30);
        int titleX = x + icon + (column > 0 ? Math.max(0, (column - icon - inked(title)) / 2) : 0);
        place(title, titleX, baselines[row]);
        ends[future ? 1 : 0] = future ? titleX : titleX + inked(title);
        if (!future) {
            Paint.FontMetrics fm = titleMetrics; currentTitle.getPaint().getFontMetrics(fm);
            int top = Math.round(baselines[row] + (fm.ascent + fm.descent) / 2 - bulb.getMeasuredHeight() / 2f);
            int bx = titleX - icon;
            bulb.layout(bx, top, bx + bulb.getMeasuredWidth(), top + bulb.getMeasuredHeight());
        }
        TextView beside = future ? futureSide : currentSide;
        int side = beside.getVisibility() == GONE ? 0 : inked(beside) + Ui.dp(getContext(), 6);
        int clockW = inked(clock);
        int clockX = x + (column > 0 ? Math.max(0, (column - clockW - side) / 2) : 0);
        place(clock, clockX, baselines[row + 1]);
        ends[future ? 3 : 2] = future ? clockX : clockX + clockW + side;
        place(beside, clockX + clockW + Ui.dp(getContext(), 6), baselines[row + 1]);
        TextView detail = future ? remaining : elapsed;  // its lines are centred within its own width
        place(detail, x + (column > 0 ? Math.max(0, (column - detail.getMeasuredWidth()) / 2) : 0), baselines[row + 2]);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int x = getPaddingLeft();
        place(label, x, baselines[0]);
        float edge = (float) right - left - getPaddingRight();
        int height = baselines[baselines.length - 1];
        if (horizontal) {
            panel(false, x, 1, half);
            panel(true, x + half, 1, Math.round(edge) - x - half);
            futureBounds.set((float) x + half, baselines[0] + gap / 2f, edge, height - gap / 2f);
        } else {
            panel(false, x, 1, 0);
            panel(true, x + Ui.dp(getContext(), 9), 4, 0);
            float apart = (float) gap + Ui.dp(getContext(), 8);  // the room between the panels, as measured
            futureBounds.set((float) x, (float) baselines[4] - cap(futureTitle) - apart / 2f, edge, height - gap / 2f);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (highlighted) {
            fill.setColor(pal.fill(initial.next));
            canvas.drawRoundRect(futureBounds, Ui.px(getContext(), 14), Ui.px(getContext(), 14), fill);
        } else if (horizontal) {
            fill.setColor(Ui.fade(pal.text, .16f));
            canvas.drawRect(futureBounds.left, futureBounds.top, futureBounds.left + Ui.px(getContext(), 1), futureBounds.bottom, fill);
            float row = arrowRow(futureBounds.left);
            if (row >= 0) arrow(canvas, futureBounds.left + Ui.px(getContext(), .5f), row);
        }
        progress(canvas);
    }

    /** Between the clocks, as in the widget, when they leave room for the mark; -1: no mark. */
    private float arrowRow(float divider) {
        Context c = getContext();
        if (!Logic.arrowFits(divider, Ui.px(c, 11), Ui.px(c, 2), (float) ends[2], (float) ends[3])) return -1;
        return baselines[2] - cap(currentClock) / 2f;
    }

    /** "now, then": a quiet round mark on the line between the halves, in the colour of what comes. */
    private void arrow(Canvas canvas, float cx, float cy) {
        Context c = getContext();
        int ink = pal.status(Logic.widgetRightState(last, futureClock.getText().toString()));
        float r = Ui.px(c, 11);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(pal.card);
        canvas.drawCircle(cx, cy, r, fill);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(Ui.px(c, 1.3f));
        fill.setColor(Ui.fade(ink, .45f));
        canvas.drawCircle(cx, cy, r - fill.getStrokeWidth() / 2, fill);
        float a = Ui.px(c, 4.6f);
        float h = Ui.px(c, 3.6f);
        arrow.reset();
        arrow.moveTo(cx - a, cy); arrow.lineTo(cx + a, cy);
        arrow.moveTo(cx + a - h, cy - h); arrow.lineTo(cx + a, cy); arrow.lineTo(cx + a - h, cy + h);
        fill.setStrokeWidth(Ui.px(c, 2f));
        fill.setStrokeCap(Paint.Cap.ROUND);
        fill.setStrokeJoin(Paint.Join.ROUND);
        fill.setColor(ink);
        canvas.drawPath(arrow, fill);
        fill.setStyle(Paint.Style.FILL);
    }

    /** How much of the state now on has gone: a thin line along the bottom, a yellow mark at now. */
    private void progress(Canvas canvas) {
        float done = Logic.progress(last, Sync.now());
        if (done < 0) return;
        Context c = getContext();
        float y = getHeight() - Ui.px(c, 5.5f);
        float h = Ui.px(c, 4);
        float right = (float) getWidth() - getPaddingRight();
        track.set((float) getPaddingLeft(), y - h / 2, right, y + h / 2);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(Ui.fade(pal.fill(last.state), .18f));
        canvas.drawRoundRect(track, h / 2, h / 2, fill);
        float at = track.left + track.width() * done;
        fill.setColor(pal.fill(last.state));
        track.right = Math.max(track.left + h, at);
        canvas.drawRoundRect(track, h / 2, h / 2, fill);
        if (last.next != Logic.UNKNOWN) {
            fill.setColor(pal.fill(last.next));
            canvas.drawCircle(right - h / 2, y, h, fill);
        }
        float knob = Ui.px(c, 4.5f);
        fill.setColor(Ui.Pal.MARKER_EDGE);
        canvas.drawCircle(at, y, knob + Ui.px(c, 1), fill);
        fill.setColor(Ui.Pal.MARKER);
        canvas.drawCircle(at, y, knob, fill);
    }
}
