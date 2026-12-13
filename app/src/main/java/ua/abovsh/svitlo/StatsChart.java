package ua.abovsh.svitlo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Positive charts: green power hours rise from zero; missing data is never a zero bar. */
final class StatsChart extends View {
    private static final float LEAST_GAP = 3;
    private static final String[] WEEKDAYS = {"пн", "вт", "ср", "чт", "пт", "сб", "нд"};
    private final Ui.Pal pal;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint value = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bar = new RectF();
    private final Path clip = new Path();
    private final Brush brush;
    private final float chartH;
    private final float top;
    private final float axis;
    private final DashPathEffect averageDash;
    private List<Logic.DayStat> days = new ArrayList<>();
    private List<Logic.WeekStat> weeks = new ArrayList<>();
    private static final float NORMAL_DAY = 1440f;
    private float average = -1f;
    private float minutesScale = NORMAL_DAY;

    StatsChart(Context c, Ui.Pal pal) {
        super(c); this.pal = pal;
        brush = new Brush(pal, pal.card);
        chartH = Ui.px(c, 112);
        value.setTypeface(Ui.heavy(c)); value.setTextSize(Ui.compactSp(c, 13, 1.1f)); value.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Ui.bold(c)); label.setTextSize(Ui.compactSp(c, 11, 1.1f)); label.setTextAlign(Paint.Align.CENTER);
        top = value.getFontSpacing() + Ui.px(c, 2);
        axis = 0;
        averageDash = new DashPathEffect(new float[] {Ui.px(c,5), Ui.px(c,4)}, 0);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void set(List<Logic.DayStat> data) {
        days = new ArrayList<>(data); weeks.clear();
        minutesScale = NORMAL_DAY;
        for (Logic.DayStat day : days) minutesScale = Math.max(minutesScale, (float) Logic.dayMinutes(day.date));
        average = (float) Logic.statAverageMinutes(days, Logic.ON);
        setContentDescription(Logic.describeStats(days)); invalidate();
    }

    void setWeeks(List<Logic.WeekStat> data) {
        weeks = new ArrayList<>(data); days.clear();
        StringBuilder desc = new StringBuilder("Середній час зі світлом на день за графіком. ");
        List<Logic.DayStat> known = new ArrayList<>();
        minutesScale = NORMAL_DAY;
        for (Logic.WeekStat w : weeks) {
            minutesScale = Math.max(minutesScale, (float) w.onMinutes);
            known.addAll(w.days);
            desc.append(date(w.from)).append(" — ").append(date(w.to)).append(": ")
                    .append(w.onMinutes < 0 ? "немає даних" : Logic.hoursMinutes(w.onMinutes) + ", " + Logic.spokenPercent(w.onPercent))
                    .append(", повних днів із графіком ").append(w.known).append(" із 7. ");
        }
        average = (float) Logic.statAverageMinutes(known, Logic.ON);
        setContentDescription(desc); invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        // Only the minimum: the scroll view stretches a narrower chart to exactly its own width.
        float minimum = axis + (weeks.isEmpty()
                ? 7 * (numberRoom() + Ui.px(getContext(), LEAST_GAP))
                : 4 * (value.measureText("100%") + Ui.px(getContext(), 12)));
        int width = (int) Math.ceil(minimum);
        if (MeasureSpec.getMode(w) == MeasureSpec.EXACTLY) width = MeasureSpec.getSize(w);
        float bottom = (weeks.isEmpty() ? 1 : 2) * label.getFontSpacing() + Ui.px(getContext(), 8);
        setMeasuredDimension(width, Math.round(top + chartH + bottom));
    }

    /** The bar width any half-hour number needs: the digits differ in width, 0 is the widest. */
    private float numberRoom() {
        return value.measureText("00,5") + Ui.px(getContext(), 2);
    }

    @Override protected void onDraw(Canvas cv) {
        int count = weeks.isEmpty() ? days.size() : weeks.size();
        if (count == 0) return;
        float slot = (getWidth() - axis) / count;
        float gap = weeks.isEmpty()
                ? Logic.statGap(slot, Ui.px(getContext(), 10), numberRoom(), Ui.px(getContext(), LEAST_GAP))
                : Math.min(slot * .25f, Ui.px(getContext(), 10));
        label.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < count; i++) {
            place(i, slot, gap);
            if (weeks.isEmpty()) dayBar(cv, days.get(i)); else weekBar(cv, weeks.get(i));
        }
        if (average >= 0) {
            float y = top + chartH * (1 - average / minutesScale);
            paint.setColor(pal.accentText); paint.setStrokeWidth(Ui.px(getContext(), 1.3f));
            paint.setPathEffect(averageDash);
            cv.drawLine(axis, y, (float) getWidth(), y, paint); paint.setPathEffect(null);
        }
        // Text last: the average line passes behind the numbers, never through them.
        for (int i = 0; i < count; i++) {
            place(i, slot, gap);
            if (weeks.isEmpty()) dayText(cv, days.get(i)); else weekText(cv, weeks.get(i));
        }
    }

    private void place(int i, float slot, float gap) {
        bar.set(axis + i * slot + gap/2, top, axis + (i+1)*slot-gap/2, top+chartH);
    }

    private void missing(Canvas cv) {
        paint.setColor(pal.line); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Ui.px(getContext(),1));
        cv.drawRoundRect(bar, Ui.px(getContext(),5),Ui.px(getContext(),5),paint); paint.setStyle(Paint.Style.FILL);
    }

    private void dayBar(Canvas cv, Logic.DayStat d) {
        java.time.LocalDate date = java.util.Objects.requireNonNull(d.date);  // a drawn day always has its date
        float half = chartH * 30f / minutesScale;
        bar.top = bar.bottom - chartH * Logic.dayMinutes(date) / minutesScale;
        if (!Logic.statKnown(d)) { missing(cv); return; }
        clip.reset(); clip.addRoundRect(bar, Ui.px(getContext(),5),Ui.px(getContext(),5),Path.Direction.CW);
        cv.save(); cv.clipPath(clip);
        paint.setColor(pal.unknown); cv.drawRect(bar,paint);
        paint.setColor(pal.on); cv.drawRect(bar.left,bar.bottom-half*d.on,bar.right,bar.bottom,paint);
        paint.setColor(pal.off); cv.drawRect(bar.left,bar.top,bar.right,bar.top+half*d.off,paint);
        if(d.maybe>0) {
            brush.r2.set(bar.left,bar.top+half*d.off,bar.right,bar.top+half*(d.off+d.maybe));
            paint.setColor(pal.soft(Logic.MAYBE)); cv.drawRect(brush.r2,paint); BarView.stripes(brush.on(cv),brush.r2);
        }
        // a thin cut of the card between the colours: each segment reads as its own number
        paint.setColor(pal.card);
        float cut = Ui.px(getContext(), 1);
        for (float y : new float[] {bar.top + half * d.off, bar.top + half * (d.off + d.maybe), bar.bottom - half * d.on}) {
            if (y > bar.top + cut && y < bar.bottom - cut) cv.drawRect(bar.left, y - cut, bar.right, y + cut, paint);
        }
        cv.restore();
        if (date.equals(Logic.today(Sync.now()))) {  // today: a frame round its bar
            float out = Ui.px(getContext(), 3);
            brush.r2.set(bar.left - out, bar.top - out, bar.right + out, bar.bottom + out);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Ui.px(getContext(), 2)); paint.setColor(pal.accentText);
            cv.drawRoundRect(brush.r2, Ui.px(getContext(), 8), Ui.px(getContext(), 8), paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void dayText(Canvas cv, Logic.DayStat d) {
        java.time.LocalDate date = java.util.Objects.requireNonNull(d.date);  // a drawn day always has its date
        float half = chartH * 30f / minutesScale;
        bar.top = bar.bottom - chartH * Logic.dayMinutes(date) / minutesScale;
        float x = bar.centerX();
        if (Logic.statKnown(d)) {
            float pad = Ui.px(getContext(), 3);
            float tall = value.descent() - value.ascent();
            String off = Logic.statLabel(d, Logic.OFF);
            if (Logic.numberInside(half * d.off, -value.ascent(), pad)) {
                number(cv, off, x, bar.top - value.ascent() + pad);
            } else if (!off.isEmpty()) {  // too short for its number: it stands above the bar, in its colour
                value.setColor(pal.offText);
                cv.drawText(off, x, bar.top - Ui.px(getContext(), 4) - value.descent(), value);
            }
            if (Logic.numberInside(half * d.on, tall * .8f, pad)) {
                number(cv, Logic.statLabel(d, Logic.ON), x, bar.bottom - Ui.px(getContext(), 5));
            }
        }
        String day = WEEKDAYS[date.getDayOfWeek().getValue()-1];
        float y=bar.bottom-label.ascent()+Ui.px(getContext(),5);
        if (date.equals(Logic.today(Sync.now()))) {
            float w = label.measureText(day) / 2 + Ui.px(getContext(), 7);
            brush.r2.set(x - w, y + label.ascent() - Ui.px(getContext(), 3), x + w, y + label.descent() + Ui.px(getContext(), 3));
            paint.setColor(pal.accentText);
            cv.drawRoundRect(brush.r2, Ui.px(getContext(), 8), Ui.px(getContext(), 8), paint);
            label.setColor(pal.dark ? pal.accentInk : 0xFFFFFFFF);
        } else {
            label.setColor(pal.muted);
        }
        cv.drawText(day,x,y,label);
    }

    private void number(Canvas cv, String text, float x, float y) {
        if (text.isEmpty() || value.measureText(text) > bar.width() - Ui.px(getContext(), 2)) return;
        value.setColor(pal.ink);
        cv.drawText(text, x, y, value);
    }

    private void weekBar(Canvas cv,Logic.WeekStat w) {
        if(w.onMinutes<0) { missing(cv); return; }
        float y=bar.bottom-chartH*w.onMinutes/minutesScale;
        paint.setColor(pal.on); cv.drawRoundRect(bar.left,y,bar.right,bar.bottom,Ui.px(getContext(),5),Ui.px(getContext(),5),paint);
    }

    private void weekText(Canvas cv,Logic.WeekStat w) {
        float x=bar.centerX();
        if(w.onMinutes>=0) {
            float y=bar.bottom-chartH*w.onMinutes/minutesScale;
            float above=y-Ui.px(getContext(),5);
            onCard(cv,w.onPercent+"%",x,above);
            String hours=String.format(Locale.ROOT,"%.1f",w.onMinutes/60f).replace('.',',');
            if(y+value.getFontSpacing()+Ui.px(getContext(),5)<bar.bottom) {
                value.setColor(pal.ink); cv.drawText(hours,x,bar.bottom-Ui.px(getContext(),6),value);
            } else {  // a very short bar: the hours go above it rather than disappear
                onCard(cv,hours,x,above-value.getFontSpacing());
            }
        }
        label.setColor(pal.muted);
        float y=bar.bottom-label.ascent()+Ui.px(getContext(),5);
        cv.drawText(date(w.from)+"–",x,y,label);
        cv.drawText(date(w.to),x,y+label.getFontSpacing(),label);
    }

    /** Text over the card, with a halo of the card's colour where the average line passes behind. */
    private void onCard(Canvas cv,String text,float x,float y) {
        value.setStyle(Paint.Style.STROKE); value.setStrokeWidth(Ui.px(getContext(),4)); value.setColor(pal.card);
        cv.drawText(text,x,y,value);
        value.setStyle(Paint.Style.FILL); value.setColor(pal.onText);
        cv.drawText(text,x,y,value);
    }

    private static String date(java.time.LocalDate d) {return Logic.shortDate(d);}
}
