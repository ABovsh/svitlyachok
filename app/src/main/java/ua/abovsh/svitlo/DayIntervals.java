package ua.abovsh.svitlo;

import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.LocalDate;

/**
 * Read the same half-hour schedule as continuous intervals in a scrollable panel. Each row says its
 * state three ways (a coloured mark, the bulb, the coloured word); outages lie on their tint, what is
 * over is paler but stays readable, the interval going on has the yellow frame of the hour of now. The
 * date, the place and the close button stay on top while the rows scroll. An open panel follows a new
 * schedule of its day, moves its mark at the end of an interval and at midnight, and counts down the
 * minutes left.
 */
final class DayIntervals {
    private static final String TODAY = "Сьогодні";
    private static final String TOMORROW = "Завтра";
    private static final int ASIDE_GAP = 6;  // dp between the words of a row and its length

    private DayIntervals() {}

    /**
     * Opens the list of `date`; `slots` reads the day from the stored schedule each time it is asked.
     * Returns what to run when the schedule may have changed.
     */
    static Runnable show(Base page, Logic.Place place, LocalDate date, java.util.function.Function<LocalDate, String> slots, Runnable closed) {
        LinearLayout top = Ui.column(page);
        BottomSheet.grip(page, top);

        LinearLayout header = Ui.row(page);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(page, 18, Ui.heavy(page), page.pal.text);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title, Base.weight());
        LinearLayout days = Ui.row(page);
        days.setBaselineAligned(false);
        header.addView(days, Base.weight());
        ImageView close = page.iconButton(R.drawable.ic_close, "Закрити", null);
        header.addView(close);
        top.addView(header, Base.fill());

        TextView where = page.note(Base.placeWhere(place));
        where.setPadding(where.getPaddingLeft(), Ui.dp(page, 4), where.getPaddingRight(), 0);
        top.addView(where, Base.fill());
        TextView summary = Ui.text(page, 13.5f, Ui.heavy(page), page.pal.onText);
        summary.setPadding(Ui.dp(page, 6), Ui.dp(page, 2), Ui.dp(page, 6), 0);
        top.addView(summary, page.gap(10));
        LinearLayout content = Ui.column(page);
        LinearLayout intervals = Ui.column(page);
        content.addView(intervals, Base.fill());

        Panel panel = new Panel(page, place, date, slots, title, summary, intervals);
        panel.days = days;
        panel.where = where;
        panel.render();
        android.app.Dialog dialog = BottomSheet.show(page, top, content, () -> { panel.stop(); closed.run(); });
        panel.dialog = dialog;
        dialog.setCanceledOnTouchOutside(true);
        close.setOnClickListener(v -> dialog.dismiss());
        panel.tick();
        panel.reveal();
        return panel::follow;
    }

    /** The rows of one open panel and the clock that keeps its mark of now true. */
    private static final class Panel {
        private final Base page;
        private final Logic.Place place;
        private LocalDate date;
        private final java.util.function.Function<LocalDate, String> source;
        private LinearLayout days;
        private TextView where;
        private String tomorrow;
        private String first;
        private final TextView title;
        private final TextView summary;
        private final LinearLayout intervals;
        private final Handler clock = new Handler(Looper.getMainLooper());
        private final Runnable next = this::tick;
        private android.app.Dialog dialog;
        private String day;
        private long change = -1;
        private int end = -1;
        private TextView left;
        private View runningRow;
        private boolean stopped;

        Panel(Base page, Logic.Place place, LocalDate date, java.util.function.Function<LocalDate, String> source, TextView title,
                TextView summary, LinearLayout intervals) {
            this.page = page; this.place = place; this.date = date; this.source = source;
            this.day = source.apply(date);
            this.tomorrow = source.apply(date.plusDays(1));
            this.first = firstTitle();
            this.title = title; this.summary = summary; this.intervals = intervals;
        }

        /** The first row of a day that starts "possible" depends on the evening before it. */
        private String firstTitle() {
            return day == null || day.charAt(0) != '3' ? ""
                    : Logic.intervalTitle(day, 0, date, Prefs.knownHistory(page, place, Store.data(page, place.region)));
        }

        /** A new schedule of the day redraws the rows; a day no longer published closes the list. */
        void follow() {
            if (stopped) return;
            String fresh = source.apply(date);
            if (fresh == null) {
                stop();
                if (dialog != null) dialog.dismiss();
                return;
            }
            String after = source.apply(date.plusDays(1));
            boolean same = fresh.equals(day) && java.util.Objects.equals(after, tomorrow);
            day = fresh;
            tomorrow = after;
            String start = firstTitle();
            if (same && start.equals(first)) return;
            first = start;
            render();
        }

        void render() {
            long now = Sync.now();
            LocalDate today = Logic.today(now);
            int current = Logic.listNow(date, now);  // 48 for a day gone by: every row is over
            String name = dayName(today);
            String fullDate = date.getDayOfMonth() + " " + Ui.MONTHS[date.getMonthValue() - 1];
            title.setText(name.isEmpty() ? fullDate : name + ", " + fullDate);
            boolean both = daySwitch(today);
            String placeLine = Base.placeWhere(place);
            where.setText(both ? fullDate + " · " + placeLine : placeLine);
            summary.setText(Logic.intervalsSummary(day, date));
            summary.setTextColor(page.pal.dayTotal(day));
            rows(current, now, date.equals(today) ? Logic.carryOver(day, tomorrow) : null);
            change = Logic.nextIntervalChange(day, date, now);
        }

        private String dayName(LocalDate today) {
            if (date.equals(today)) return TODAY;
            if (date.equals(today.plusDays(1))) return TOMORROW;
            return date.equals(today.minusDays(1)) ? "Вчора" : "";
        }

        /** Today and a published tomorrow: one list, a switch between the two days instead of the title. */
        private boolean daySwitch(LocalDate today) {
            boolean both = (date.equals(today) && source.apply(today.plusDays(1)) != null)
                    || (date.equals(today.plusDays(1)) && source.apply(today) != null);
            title.setVisibility(both ? View.GONE : View.VISIBLE);
            days.setVisibility(both ? View.VISIBLE : View.GONE);
            days.removeAllViews();
            if (both) for (LocalDate d : new LocalDate[] {today, today.plusDays(1)}) days.addView(dayChoice(d, today), dayParams(d, today));
            return both;
        }

        /** One row per run of the day; the last says where it ends when the next day goes on. */
        private void rows(int current, long now, String carry) {
            var history = Prefs.knownHistory(page, place, Store.data(page, place.region));
            intervals.removeAllViews();
            left = null; end = -1; runningRow = null;
            int from = 0;
            while (from < day.length()) {
                int to = Logic.barRun(day, from)[1];
                if (current >= from && current < to) end = to;
                LinearLayout.LayoutParams lp = Base.fill();
                if (from > 0) lp.topMargin = Ui.dp(page, 5);
                int state = Logic.state(day.charAt(from));
                String status = state == Logic.UNKNOWN ? "Даних немає" : Logic.intervalTitle(day, from, date, history);
                intervals.addView(row(state, status, from, to, current, now, to == day.length() ? carry : null), lp);
                from = to;
            }
        }

        /** Every minute: the minutes left; at a change or midnight: the rows anew. */
        void tick() {
            if (stopped) return;
            follow();
            if (stopped) return;
            long now = Sync.now();
            if (change > 0 && now >= change) render();
            if (left != null && end > 0) {
                String words = Logic.intervalLeft(Logic.runningIntervalEnd(day, tomorrow, date, end, now), now);
                left.setText("Зараз · " + words);
                runningRow.setContentDescription(describe(runningRow) + words);
            }
            clock.postDelayed(next, Logic.toNextMinute(System.currentTimeMillis()) + 200);
        }

        /** A long day opens where it is now: the interval going on in sight, with the one before it. */
        void reveal() {
            if (runningRow == null || !(intervals.getParent() instanceof View column)
                    || !(column.getParent() instanceof android.widget.ScrollView scroll)) return;
            int at = intervals.indexOfChild(runningRow);
            View from = at > 0 ? intervals.getChildAt(at - 1) : runningRow;
            scroll.post(() -> scroll.scrollTo(0, Math.max(0, intervals.getTop() + from.getTop())));
        }

        void stop() {
            stopped = true;
            clock.removeCallbacks(next);
        }

        private static String describe(View row) {
            Object tag = row.getTag();
            return tag instanceof String spoken ? spoken : "";
        }

        /** What is over is paler, but its words keep their full colour: no fading of the whole row. */
        private GradientDrawable background(int state, boolean running, boolean past) {
            Ui.Pal pal = page.pal;
            boolean light = state == Logic.ON;
            int fill = light ? pal.card : pal.soft(state);
            if (past) fill = light ? pal.bg : Ui.blend(pal.bg, Ui.fade(pal.soft(state), .5f));
            GradientDrawable bg = Ui.round(fill, Ui.px(page, 12));
            if (running) bg.setStroke(Ui.dp(page, 2) + Ui.dp(page, 1) / 2, Ui.Pal.MARKER);
            else if (light) bg.setStroke(Ui.dp(page, 1), pal.line);
            return bg;
        }

        /** One day of the switch: today or tomorrow, the chosen one filled. */
        private View dayChoice(LocalDate d, LocalDate today) {
            Ui.Pal pal = page.pal;
            boolean chosen = d.equals(date);
            FitText b = new FitText(page, 14, 12, 1, chosen ? Ui.heavy(page) : Ui.bold(page), chosen ? pal.accentInk : pal.text).compact(1.1f);
            if (d.equals(today)) b.setText(TODAY);
            else b.formats(TOMORROW + ", " + Logic.shortDate(d), TOMORROW);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.round(chosen ? pal.accent : pal.raised, Ui.px(page, 13)));
            b.setMinHeight(Ui.dp(page, 40));
            b.setPadding(Ui.dp(page, 12), Ui.dp(page, 4), Ui.dp(page, 12), Ui.dp(page, 4));
            b.setContentDescription((d.equals(today) ? TODAY : TOMORROW) + (chosen ? ", вибрано" : ", показати"));
            if (android.os.Build.VERSION.SDK_INT >= 28) b.setAccessibilityHeading(chosen);
            b.setOnClickListener(v -> {
                if (d.equals(date)) return;
                String other = source.apply(d);
                if (other == null) return;
                date = d;
                day = other;
                tomorrow = source.apply(d.plusDays(1));
                render();
                change = Logic.nextIntervalChange(day, date, Sync.now());
                reveal();
            });
            return b;
        }

        /** The length of a row: beside its hours, with large letters under them, never in their place. */
        private void put(TextView aside, TextView range, LinearLayout line, FlowRow words) {
            if (!roomBeside(range, aside)) {
                words.addView(aside);
                return;
            }
            LinearLayout.LayoutParams ap = Base.wrap();
            ap.leftMargin = Ui.dp(page, ASIDE_GAP);
            line.addView(aside, ap);
        }

        /** Whether the hours of a row stay whole with its length beside them. */
        private boolean roomBeside(TextView range, TextView aside) {
            int fixed = 2 * 16 + 6 + 10 + (4 + 8) + (22 + 8) + ASIDE_GAP;  // the sides of the panel and of the row, the rail, the bulb
            int room = Ui.dp(page, page.getResources().getConfiguration().screenWidthDp - fixed);
            range.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            aside.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            return range.getMeasuredWidth() + aside.getMeasuredWidth() <= room;
        }

        private LinearLayout.LayoutParams dayParams(LocalDate d, LocalDate today) {
            LinearLayout.LayoutParams lp = Base.wrap();
            if (!d.equals(today)) lp.leftMargin = Ui.dp(page, 5);
            return lp;
        }

        private View row(int state, String status, int from, int to, int current, long now, String carry) {
            boolean running = current >= from && current < to;
            boolean past = current >= to;
            Ui.Pal pal = page.pal;
            LinearLayout line = Ui.row(page);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(Ui.dp(page, 46));
            line.setPadding(Ui.dp(page, 6), Ui.dp(page, 7), Ui.dp(page, 10), Ui.dp(page, 7));
            line.setBackground(background(state, running, past));

            View rail = new View(page);
            rail.setBackground(Ui.round(pal.fill(state), Ui.px(page, 2)));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(Ui.dp(page, 4), Ui.dp(page, 28));
            rp.rightMargin = Ui.dp(page, 8);
            if (past) rail.setAlpha(.45f);
            line.addView(rail, rp);
            BulbView bulb = new BulbView(page, pal);
            bulb.bare(); bulb.still(); bulb.set(state);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(page, 22), Ui.dp(page, 22));
            bp.rightMargin = Ui.dp(page, 8);
            if (past) bulb.setAlpha(.45f);
            line.addView(bulb, bp);

            String time = Logic.clock(from) + "–" + Logic.clock(to);
            FlowRow words = new FlowRow(page, Ui.dp(page, 8), Ui.dp(page, 2));
            TextView range = Ui.text(page, 15.5f, Ui.heavy(page), past ? pal.muted : pal.text);
            range.setText(time);
            range.setSingleLine(true);  // a time never breaks at its dash
            words.addView(range);
            TextView label = Ui.text(page, 14, Ui.heavy(page), pal.status(state));
            label.setText(status);
            words.addView(label);
            if (carry != null) {
                LinearLayout stack = Ui.column(page);
                stack.addView(words, Base.fill());
                TextView beyond = Ui.text(page, 13, Ui.bold(page), pal.muted);
                beyond.setText(carry);
                stack.addView(beyond, Base.fill());
                line.addView(stack, Base.weight());
            } else {
                line.addView(words, Base.weight());
            }

            String spoken = time + ". " + status + ". " + (carry == null ? "" : carry + ". ");
            if (running) {  // among the words: with large text it goes to a line of its own, the time stays whole
                TextView mark = Ui.text(page, 12, Ui.heavy(page), pal.accentInk);
                mark.setText("Зараз · " + Logic.intervalLeft(Logic.runningIntervalEnd(day, tomorrow, date, to, now), now));
                mark.setBackground(Ui.round(Ui.Pal.MARKER, Ui.px(page, 7)));
                mark.setPadding(Ui.dp(page, 7), Ui.dp(page, 2), Ui.dp(page, 7), Ui.dp(page, 2));
                words.addView(mark);
                spoken += "Зараз, ";
                left = mark;
                runningRow = line;
            } else {
                TextView aside = Ui.text(page, 13, Ui.bold(page), pal.muted);
                aside.setText(Logic.hoursMinutes(Logic.intervalMinutes(date, from, to)));
                spoken += Logic.hoursMinutes(Logic.intervalMinutes(date, from, to)) + (past ? ". Минуло" : "");
                put(aside, range, line, words);
            }

            line.setTag(running ? spoken : null);
            line.setContentDescription(running ? spoken + Logic.intervalLeft(Logic.runningIntervalEnd(day, tomorrow, date, to, now), now) : spoken);
            line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            if (android.os.Build.VERSION.SDK_INT >= 28) line.setScreenReaderFocusable(true);
            for (int child = 0; child < line.getChildCount(); child++) {
                line.getChildAt(child).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
            return line;
        }
    }
}
