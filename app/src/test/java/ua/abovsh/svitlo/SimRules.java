package ua.abovsh.svitlo;

import static org.robolectric.Shadows.shadowOf;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.robolectric.util.ReflectionHelpers;

/** What must hold after every moment of a life, whatever happened: what a person sees agrees with the schedule. */
final class SimRules {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d.MM");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd.MM HH:mm");
    private static final Pattern CLOCK = Pattern.compile("\\d{2}:\\d{2}");
    private static final Pattern SPAN = Pattern.compile("(\\d{2}:\\d{2})–(?:\\d{1,2}\\.\\d{2} |завтра )?(\\d{2}:\\d{2})");
    private static final int SLOTS = 48;
    /** The longest the app may take to notice what the oblenergo changed: an archive's round, a check, a late alarm. */
    private static final long NOTICED = 25 * 60L;
    /** A reminder known for less than this before its change may come too late. */
    private static final long KNOWN = 20 * 60L;
    private static final long MOMENT = 61;
    /** An alarm that keeps the phone awake longer than this is cut short by Android, with all it had to do. */
    private static final long ALARM = 12;

    /** One place as the rules remember it. */
    private static final class Watch {
        SimTruth truth;
        Map<Long, Long> known = new HashMap<>();
        long freed;
        Map<Long, Boolean> brings = new HashMap<>();
        final Map<Long, Boolean> told = new HashMap<>();
        Map<LocalDate, String> said = new HashMap<>();
        final Map<LocalDate, String> printed = new HashMap<>();
        /** The day ahead that is on this place's screen. */
        LocalDate ahead;
        /** Days shown and never told: those of the first look, and one that came with midnight, of an announcement made before. */
        final Set<LocalDate> silent = new HashSet<>();
        /** Every day as it was last known while it went on. */
        final Map<LocalDate, String> past = new TreeMap<>();
        /** Since when a draft has stood long enough while the app slept; 0: none. */
        long ripe;
        long wantedSince;
        /** Since when it follows this queue. */
        long born;
        long widgetSince;
        boolean started;
        long reminderAt;
        /** When it came first: new words of it do not count. */
        long rungAt;
        long reminderOf;
        long scheduleAt;
        boolean swiped;
        int version = -1;
    }

    private final SimLife life;
    private final SimPhone phone;
    private final SimScreens screens;
    private final SimWords small;
    private final Map<String, Watch> watches = new TreeMap<>();
    /** Whether any place already showed the Kyiv region's next day before this update. */
    private LocalDate regionalAhead;
    private long regionalAheadAt;
    /** A check every five minutes and a few by hand: with a good network nobody has to ask more often. */
    private static final long HURRY = 16;
    private static final long HOUR = 3600;
    /** Since when nothing outside keeps the app from its work, and from telling of it. */
    private long healthySince;
    private long loudSince;
    /** Since when the phone has no network; 0: it has one. */
    private long offline;

    SimRules(SimLife life) {
        this.life = life;
        this.phone = life.phone;
        this.screens = new SimScreens(life, this);
        this.small = new SimWords(life);
    }

    private static long now() { return SimPhone.now(); }

    private static String when(long time) { return Logic.z(time).format(STAMP); }

    // ---- what the plan tells the rules ----------------------------------------------------

    void outside(SimPlan.Step step) {
        if (List.of("archive", "slow").contains(step.verb())) healthySince = now();
    }

    void device(SimPlan.Step step) {
        if (List.of("net", "off", "boot", "doze", "lag").contains(step.verb())) healthySince = now();
        if (List.of("off", "boot").contains(step.verb())) loudSince = now();
        if (phone.online()) offline = 0;
        else if (offline == 0) offline = now();
        if ("off".equals(step.verb())) watches.values().forEach(watch -> watch.swiped = true);
        if ("channel".equals(step.verb())) watches.values().forEach(watch -> watch.swiped = true);
    }

    /** The phone lets notifications through again, or no more: from this moment on they are judged anew. */
    void loud() { loudSince = now(); }

    /** A place that is new or follows another queue starts with nothing told. */
    void chosen(String id) {
        Watch watch = new Watch();
        watch.wantedSince = now();
        watch.born = now();
        watches.put(id, watch);
    }

    void wanted(String id) { watches.get(id).wantedSince = now(); }

    /** A widget of this place was put on the screen: the next check is planned from here. */
    void shown(String id) { if (watches.containsKey(id)) watches.get(id).widgetSince = now(); }

    void swiped(String id, boolean reminder) { if (reminder) watches.get(id).swiped = true; }

    // ---- the rounds -----------------------------------------------------------------------

    /** The next second worth looking at by itself: just before a change of the light, and just after. */
    long nextMoment(long now) {
        long next = Long.MAX_VALUE;
        for (Watch watch : watches.values()) {
            if (watch.truth == null) continue;
            for (long change : watch.truth.changes()) {
                if (change - 1 > now) next = Math.min(next, change - 1);
                if (change + MOMENT > now) next = Math.min(next, change + MOMENT);
            }
        }
        return next;
    }

    void look(String why) {
        boolean acted = !why.equals("time") && !why.equals("moment");
        watches.keySet().retainAll(places().keySet());
        for (Map.Entry<String, Logic.Place> place : places().entrySet()) {
            watches.computeIfAbsent(place.getKey(), id -> new Watch());
            place(place.getValue(), acted, why);
        }
        if (acted) {
            if (!why.startsWith("step")) shade();
            small.leftovers();
            if (!phone.dead && watches.values().stream().noneMatch(watch -> watch.ripe > 0)) alarms();
        }
        widgets(why);
        shown();
        if (phone.held() != null && !why.equals("screen") && now() % 60 > 0) surfaces(phone.held());  // its minute turns a moment after the hour
        if (phone.asking > ALARM) life.broke("BUDGET", "an alarm asked the sources for " + phone.asking + " s");
    }

    private Map<String, Logic.Place> places() {
        Map<String, Logic.Place> out = new TreeMap<>();
        for (Logic.Place place : Prefs.places(phone.context)) out.put(place.id, place);
        return out;
    }

    private void place(Logic.Place place, boolean acted, String why) {
        Watch watch = watches.get(place.id);
        Map<LocalDate, String> days = life.days(place.id);
        LocalDate today = Logic.today(now());
        watch.truth = new SimTruth(days::get, today.minusDays(1), today.plusDays(1));
        if (days.get(today) != null) watch.past.put(today, days.get(today));
        learn(watch);
        former(place, watch);
        reminder(place, watch);
        if (!phone.dead) judge(place, watch);
        if (acted) {
            if (ripened(place, watch, days, why)) return;
            schedule(place, watch, days, why);
            if (!Prefs.alerts(phone.context, place.id).any() && !phone.widgets().containsKey(place.id)) return;
            fresh(place, watch, days);
        }
    }

    /** A draft becomes the schedule with time alone, and the app says so at its next wake, not at a step of the life. */
    private boolean ripened(Logic.Place place, Watch watch, Map<LocalDate, String> days, String why) {
        LocalDate today = Logic.today(now());
        LocalDate tomorrow = today.plusDays(1);
        // A draft can also become today's schedule at midnight while the phone sleeps.
        boolean rolled = today.toString().equals(Prefs.held(phone.context, place.id))
                && days.containsKey(today) && !watch.said.containsKey(today);
        boolean ripe = why.startsWith("step") && Logic.DRAFT_REGION.equals(place.region)
                && (rolled || days.containsKey(tomorrow) && !watch.said.containsKey(tomorrow))
                && (watch.ripe == 0 || now() - watch.ripe < 3600);
        if (!ripe) watch.ripe = 0;
        else if (watch.ripe == 0) watch.ripe = now();
        return ripe;
    }

    /** Nothing in the shade is of the queue this place had before. */
    private void former(Logic.Place place, Watch watch) {
        for (boolean reminder : new boolean[] {true, false}) {
            StatusBarNotification notice = phone.notice(Logic.noticeSlot(place.id, reminder));
            if (notice != null && notice.getPostTime() / 1000 < watch.born) life.broke("OLD-NOTICE", oneLine(SimPhone.words(notice.getNotification())) + " is of another queue");
        }
    }

    private static void learn(Watch watch) {
        Map<Long, Long> known = new HashMap<>();
        Map<Long, Boolean> brings = new HashMap<>();
        for (long change : watch.truth.changes()) {
            brings.put(change, watch.truth.brings(change));
            boolean same = brings.get(change).equals(watch.brings.get(change));  // an outage in place of light is another change
            known.put(change, same ? watch.known.get(change) : now());
        }
        // the reminder of a change that stood before the others made them wait, until that change was taken back
        if (watch.known.keySet().stream().anyMatch(change -> change >= now() && !known.containsKey(change))) watch.freed = now();
        watch.known = known;
        watch.brings = brings;
    }

    /** For the comparison of two versions: the shade and the widgets as they stand now. */
    private void shown() {
        life.ids.forEach((name, id) -> {
            for (boolean reminder : new boolean[] {true, false}) {
                StatusBarNotification notice = phone.notice(Logic.noticeSlot(id, reminder));
                life.see((reminder ? "reminder " : "schedule ") + name, notice == null ? "-" : text(notice));
            }
            life.see("widget " + name, String.join(" | ", phone.widgets().getOrDefault(id, List.of())));
        });
    }

    // ---- reminders --------------------------------------------------------------------------

    private void reminder(Logic.Place place, Watch watch) {
        StatusBarNotification shown = phone.notice(Logic.noticeSlot(place.id, true));
        if (shown == null) {
            // taken back by the app while its change stands: it has to come again
            if (watch.reminderOf > now() && !watch.swiped) watch.told.put(watch.reminderOf, false);
            watch.reminderOf = 0;
            watch.swiped = false;
            return;
        }
        Bundle extras = shown.getNotification().extras;
        long change = extras.getLong("reminder_change");
        String words = SimPhone.words(shown.getNotification());
        if (shown.getPostTime() != watch.reminderAt) {
            long before = watch.reminderAt / 1000;
            watch.reminderAt = shown.getPostTime();
            life.note("reminder: " + oneLine(words));
            if (watch.reminderOf != change) {  // new words of the same one never ring
                channel(shown.getNotification());
                late(place, watch, change, before + Logic.READ_S);
                read(watch, change);
                watch.rungAt = now();
            }
        }
        watch.reminderOf = change;
        watch.told.put(change, true);
        SimTruth truth = watch.truth;
        if (!truth.changesAt(change)) life.broke("FALSE-REMINDER", oneLine(words) + ", but nothing changes at " + when(change));
        else if (change <= now() && truth.at(now()).from() != change && truth.state(now()) != SimTruth.UNKNOWN) ended(words, truth, change);
        else {
            clocks("REMINDER-WORDS", words + " " + extras.getCharSequence(Notification.EXTRA_BIG_TEXT, ""), truth);
            whole(words, truth, change);
        }
    }

    /** «12:00–14:30 · 2 год 30 хв»: from this very change to the end of what it brings, and how long that is. */
    private void whole(String words, SimTruth truth, long change) {
        long end = truth.lasts(change);
        Matcher span = SPAN.matcher(words);
        if (!span.find()) life.broke("REMINDER-LASTS", "no span of time: " + oneLine(words));
        else if (!span.group(1).equals(SimTruth.time(change)) || !span.group(2).replace("24:00", "00:00").equals(SimTruth.time(end)) || !words.endsWith(lasting((end - change) / 60))) {
            life.broke("REMINDER-LASTS", when(change) + " till " + when(end) + ", it says: " + oneLine(words));
        }
    }

    private void ended(String words, SimTruth truth, long change) {
        // the app sets the notice to go by itself; a minute later it must be gone
        if (truth.lasts(change) + MOMENT <= now()) life.broke("ENDED-REMINDER", oneLine(words) + " still shown at " + when(now()));
    }

    private void channel(Notification notice) {
        int hour = Logic.z(now()).getHour();
        boolean night = Prefs.quietNights(phone.context) && (hour >= 23 || hour < 7);
        String wanted = night ? Sync.CH_QUIET : Sync.CH_REMIND;
        if (!phone.lets(Sync.CH_REMIND)) life.broke("CHANNEL-OFF", "a reminder came through " + notice.getChannelId());
        else if (!wanted.equals(notice.getChannelId()) && now() * 1000 == notice.when) life.broke("QUIET-NIGHT", "came through " + notice.getChannelId());
    }

    /** A reminder comes as many minutes ahead as was asked, or at once when it could not come then. */
    private void late(Logic.Place place, Watch watch, long change, long read) {
        if (Boolean.TRUE.equals(watch.told.get(change)) || !watch.known.containsKey(change) || phone.doze) return;
        Logic.Alerts wanted = Prefs.alerts(phone.context, place.id);
        long due = Math.max(read, change - 60L * (watch.truth.brings(change) ? wanted.leadOn : wanted.leadOff));  // the one before it is left on the screen to be read
        for (long before : watch.truth.changes()) {  // a place has one reminder: the next one waits for the change before it
            if (before < change && (watch.truth.brings(before) ? wanted.on : wanted.off)) due = Math.max(due, before + Logic.READ_S);
        }
        long ready = Math.max(Math.max(Math.max(due, watch.freed), watch.known.get(change)), Math.max(Math.max(watch.wantedSince, loudSince), healthySince));
        if (now() - ready > 3 * MOMENT + phone.lag) life.broke("LATE-REMINDER", "of " + when(change) + " came at " + when(now()) + ", it could come at " + when(ready));
    }

    /** What has just begun is told long enough to be read: another reminder does not take its place at once. */
    private void read(Watch watch, long next) {
        long begun = watch.reminderOf;
        if (begun == 0 || watch.rungAt < begun || now() - watch.rungAt >= Logic.READ_S - MOMENT) return;
        if (watch.wantedSince > watch.rungAt || !watch.truth.changesAt(begun) || watch.truth.lasts(begun) <= now()) return;
        life.broke("NOT-READ", "of " + when(begun) + " came at " + when(watch.rungAt) + ", and the one of " + when(next) + " took its place");
    }

    /** Around a change: whoever asked for a reminder and could get it has got it. */
    private void judge(Logic.Place place, Watch watch) {
        Logic.Alerts wanted = Prefs.alerts(phone.context, place.id);
        for (long change : watch.truth.changes()) {
            boolean brings = watch.truth.brings(change);
            if (!(brings ? wanted.on : wanted.off)) continue;
            int lead = brings ? wanted.leadOn : wanted.leadOff;
            boolean due = lead > 0 ? now() == change - 1 : now() == change + MOMENT && !phone.doze;
            long ready = Math.max(Math.max(watch.known.get(change), watch.wantedSince), Math.max(loudSince, slept()));
            long notice = lead > 0 ? KNOWN : MOMENT;
            if (!due || ready > change - notice || !phone.lets(Sync.CH_REMIND) || !lets()) continue;
            if (!Boolean.TRUE.equals(watch.told.get(change))) {
                life.broke("NOT-TOLD", (brings ? "light" : "outage") + " of " + place.name + " at " + when(change) + ", known since "
                        + when(watch.known.get(change)) + ", asked " + lead + " min ahead");
            }
        }
    }

    /** Quiet nights lead through a channel of their own, which may be off too. */
    private boolean lets() { return !Prefs.quietNights(phone.context) || phone.lets(Sync.CH_QUIET); }

    private long slept() { return phone.doze ? healthySince : 0; }

    // ---- the schedule and its changes ---------------------------------------------------------

    private void schedule(Logic.Place place, Watch watch, Map<LocalDate, String> days, String why) {
        LocalDate today = Logic.today(now());
        Map<LocalDate, String> news = news(place, watch, days, today);
        StatusBarNotification shown = phone.notice(Logic.noticeSlot(place.id, false));
        boolean posted = shown != null && shown.getNotification().when != watch.scheduleAt;
        if (posted) {
            watch.scheduleAt = shown.getNotification().when;
            life.note("schedule: " + oneLine(text(shown)));
        }
        boolean wanted = Prefs.alerts(phone.context, place.id).schedule() && phone.lets(Sync.CH_SCHEDULE) && lets();
        if (watch.started && wanted && !news.isEmpty() && !posted) life.broke("CHANGE-NOT-TOLD", place.name + " " + news + ", last told " + watch.said + " (" + why + ")");
        if (posted && news.size() == 1 && watch.said.containsKey(news.keySet().iterator().next())) {
            LocalDate day = news.keySet().iterator().next();
            int from = day.equals(today) ? firstAhead() : 0;  // the hours gone by are no news
            String before = news.get(day).substring(0, from) + watch.said.get(day).substring(from);
            small.lighter(oneLine(text(shown)), before, news.get(day), day);
        }
        boolean calm = cameWithMidnight(place, watch, today.plusDays(1)) && now() - life.world.page(place.region, now()).at() < 2 * KNOWN;  // announced before midnight and heard of after it
        if (watch.started && posted && news.isEmpty() && !calm) life.broke("TOLD-AGAIN", oneLine(text(shown)));
        if (watch.started && posted) opened(watch, shown, news, days);
        printed(watch, shown, posted, days);
        if (posted) watch.silent.removeIf(days::containsKey);
        for (int day = 0; day < 2; day++) {
            LocalDate date = today.plusDays(day);
            if (cameWithMidnight(place, watch, date) || !watch.started && !posted && days.get(date) != null) watch.silent.add(date);
            if (days.get(date) != null) watch.said.put(date, days.get(date));
            else if (watch.silent.contains(date)) watch.said.remove(date);  // taken back before anybody was told of it
        }
        watch.started |= !days.isEmpty();
    }

    /** The days whose hours ahead differ from what a person was told last. */
    private Map<LocalDate, String> news(Logic.Place place, Watch watch, Map<LocalDate, String> days, LocalDate today) {
        Map<LocalDate, String> news = new TreeMap<>();
        for (int day = 0; day < 2; day++) {
            LocalDate date = today.plusDays(day);
            String slots = days.get(date);
            int from = day == 0 ? firstAhead() : 0;
            if (slots != null && !cameWithMidnight(place, watch, date) && differs(watch.said.get(date), slots, from)) news.put(date, slots);
        }
        return news;
    }

    /** A tap on the notice opens the change it tells of: every day of it, as the day is now. */
    private void opened(Watch watch, StatusBarNotification shown, Map<LocalDate, String> news, Map<LocalDate, String> days) {
        Map<LocalDate, String> carried = new TreeMap<>();
        Logic.Changed change = Logic.notifiedChange(shadowOf(shown.getNotification().contentIntent).getSavedIntent().getStringExtra(MainActivity.EXTRA_CHANGE), now() + 1);
        // Robolectric keeps the words of the notice before in the intent of this one; a phone replaces them
        for (; change != null && change.at >= shown.getNotification().when / 1000 - MOMENT; change = change.next) carried.put(LocalDate.parse(change.day), change.neu);
        for (LocalDate day : news.keySet()) {
            if (watch.said.containsKey(day) && !watch.silent.contains(day) && !carried.containsKey(day)) life.broke("OPENED", oneLine(text(shown)) + ", but a tap says nothing of " + day);
        }
        for (Map.Entry<LocalDate, String> day : carried.entrySet()) {
            if (!day.getValue().equals(days.get(day.getKey()))) life.broke("OPENED", day + " opens after a tap, but that day is " + days.get(day.getKey()));
        }
    }

    /** One more day of an announcement "no outages" made before midnight is no news: nobody published anything. */
    private boolean cameWithMidnight(Logic.Place place, Watch watch, LocalDate date) {
        SimWorld.Page page = life.world.page(place.region, offline > 0 ? offline : now());
        long midnight = Logic.today(now()).atStartOfDay(Logic.KYIV).toEpochSecond();
        if (!date.isAfter(Logic.today(now())) || watch.said.containsKey(date)) return false;
        // The site may already have withdrawn the announcement while the phone still shows it.
        Logic.Data cached = Store.data(phone.context, place.region);
        return page != null && page.clear() && page.at() < midnight
                || cached != null && cached.none && cached.sourceTime < midnight;
    }

    /** What the notice in the shade says of a day must be what the app shows of it. */
    private void printed(Watch watch, StatusBarNotification shown, boolean posted, Map<LocalDate, String> days) {
        if (shown == null || posted) watch.printed.clear();
        if (shown == null) return;
        String text = text(shown);
        LocalDate today = Logic.today(now());
        for (int day = 0; day < 2; day++) {
            LocalDate date = today.plusDays(day);
            boolean named = text.matches("(?s).*\\b" + date.format(DATE).replace(".", "\\.") + "\\b.*") || text.contains(day == 0 ? "на сьогодні" : "на завтра");
            if (posted && named && days.get(date) != null) watch.printed.put(date, days.get(date));
        }
        if (!phone.dead && !phone.doze && phone.lag == 0) turned(watch, text, today);
        for (Map.Entry<LocalDate, String> old : watch.printed.entrySet()) {
            String slots = days.get(old.getKey());
            int from = old.getKey().equals(today) ? firstAhead() : 0;
            if (slots != null && !old.getKey().isBefore(today) && differs(old.getValue(), slots, from)) {
                life.broke("OLD-NOTICE", oneLine(text) + ", but " + old.getKey() + " is now " + slots);
            }
        }
    }

    /** Midnight makes "tomorrow" today, and a notice of days gone by has nothing more to say. */
    private void turned(Watch watch, String text, LocalDate today) {
        if (watch.printed.isEmpty() || now() < today.atStartOfDay(Logic.KYIV).toEpochSecond() + NOTICED) return;
        LocalDate last = watch.printed.keySet().stream().max(LocalDate::compareTo).orElse(today);
        if (last.isBefore(today)) life.broke("GONE-NOTICE", oneLine(text) + " is of " + last);
        else if (last.equals(today) && text.contains("на завтра")) life.broke("GONE-NOTICE", oneLine(text) + " is of today");
    }

    private static int firstAhead() {
        var local = Logic.z(now());
        return Math.min(SLOTS - 1, local.getHour() * 2 + local.getMinute() / 30);
    }

    private static boolean differs(String said, String slots, int from) {
        if (said == null) return true;
        for (int i = from; i < SLOTS; i++) {
            // an hour one of the two does not know is no change
            if (said.charAt(i) != slots.charAt(i) && said.charAt(i) != SimTruth.UNKNOWN && slots.charAt(i) != SimTruth.UNKNOWN) return true;
        }
        return false;
    }

    private static String text(StatusBarNotification shown) {
        return SimPhone.words(shown.getNotification()) + " / " + shown.getNotification().extras.getCharSequence(Notification.EXTRA_BIG_TEXT, "");
    }

    // ---- the sources ------------------------------------------------------------------------------

    /** What was shown of a day the site has gone on saying may not leave the screens again. */
    private void vanished(Logic.Place place, Watch watch, Map<LocalDate, String> days) {
        LocalDate tomorrow = Logic.today(now()).plusDays(1);
        boolean gone = life.world.day(place.region, place.group, tomorrow, now()) == null;
        Logic.Data data = Store.data(phone.context, place.region);
        boolean announced = data != null && data.none;  // «no outages» until further notice is no schedule of tomorrow, and it ends with the notice
        SimWorld.Page page = life.world.page(place.region, now());
        if (!tomorrow.equals(regionalAhead) || announced || page == null
                || page.clear() || !page.days().containsKey(tomorrow)) regionalAhead = null;
        if (regionalAhead == null && !gone && !announced && days.containsKey(tomorrow)) {
            regionalAhead = tomorrow;
            regionalAheadAt = now();
        }
        if (gone || announced || !tomorrow.equals(watch.ahead)) watch.ahead = null;
        if (days.get(tomorrow) == null) {
            if (watch.ahead != null && phone.online() && !life.world.down()) life.broke("VANISHED", place.region + " " + tomorrow + " was shown, the site has it, and it is gone from the app");
        } else if (watch.ahead == null && !gone && !announced) {
            watch.ahead = tomorrow;
        }
    }

    private void fresh(Logic.Place place, Watch watch, Map<LocalDate, String> days) {
        if (Logic.DRAFT_REGION.equals(place.region)) vanished(place, watch, days);
        SimWorld.Page page = life.world.page(place.region, now());
        if (page == null || !phone.online() || life.world.slow > 0) return;
        noticed(place.region, watch, page);
        long calm = life.world.calmStill(place.region);
        if (calm > 0 && now() - calm > 50 * HOUR && days.containsKey(Logic.today(now()))) life.broke("OLD-CALM", "no archive of " + place.region + " has moved since " + when(calm) + ", and it still says «no outages»");
        LocalDate today = Logic.today(now());
        long since = Math.max(Math.max(page.at(), Math.max(healthySince, watch.widgetSince)), Math.max(watch.wantedSince, today.atStartOfDay(Logic.KYIV).toEpochSecond()));
        long time = patience(place.region);
        if (time < 0 || now() - since < time + 2 * phone.lag) return;
        // of this region the app takes no file without today: no real one was ever without it
        int ahead = RegionalFeed.IF.equals(place.region) && life.world.day(place.region, place.group, today, now()) == null ? 0 : 2;
        for (int day = 0; day < ahead; day++) {
            LocalDate date = today.plusDays(day);
            String real = life.world.day(place.region, place.group, date, now());
            if (day == 1 && days.get(date) != null) early(place.region, date);
            boolean draft = day == 1 && Logic.DRAFT_REGION.equals(place.region) && days.get(date) == null;
            if (real == null || draft && now() - page.at() < 4 * 3600L) continue;
            if (!same(date, real, days.get(date))) {
                life.broke("NOT-FRESH", place.region + " " + date + " is " + real + " since " + when(page.at()) + ", the app shows " + days.get(date));
            }
        }
    }

    /** Kyiv region posts tomorrow with its night alone first; for three hours it is a draft and nobody is shown it. */
    private void early(String region, LocalDate day) {
        long since = life.world.since(region, day, now());
        if (regionalAheadAt < since && day.equals(regionalAhead)) return;  // shown already: a change of it is no draft
        LocalDate today = Logic.today(now());
        if (!Logic.DRAFT_REGION.equals(region) || now() - since > 3 * HOUR - 600 || life.world.daytime(region, day, now())) return;
        if (life.world.daytime(region, today, now()) && life.world.daytime(region, today, since)) life.broke("PREMATURE", "a draft of " + day + ", posted at " + when(since) + ", is shown as the schedule");
    }

    /** Whoever has just chosen a place sees its schedule at once, not at the next check. */
    void first(Logic.Place place) {
        LocalDate today = Logic.today(now());
        if (!phone.online() || life.world.slow > 0 || !SimWorld.WORKS.equals(life.world.mode(place.region, 0))) return;
        boolean known = life.world.day(place.region, place.group, today, now() - 600) != null;  // an archive looks at the site every five minutes
        if (known && life.days(place.id).get(today) == null) life.broke("FIRST-LOOK", place.region + " " + place.group + " is chosen, and the main screen has no schedule of it");
    }

    /** The words of the oblenergo above its schedule reach the app with the schedule or without it. */
    private void noticed(String region, Watch watch, SimWorld.Page page) {
        Logic.Data data = Store.data(phone.context, region);
        long since = Math.max(Math.max(page.at(), healthySince), Math.max(watch.widgetSince, watch.wantedSince));
        if (data == null || !SimWorld.TWINS.contains(region) || now() - since < patience(region) + 2 * phone.lag) return;
        if (patience(region) > 0 && !page.notice().equals(data.notice)) life.broke("NOTICE", "the site says «" + page.notice() + "», the app «" + data.notice + "»");
    }

    /** The same light and outages, whatever a file says of an hour the clock skips that day. */
    private static boolean same(LocalDate day, String one, String other) {
        return new SimTruth(d -> one, day, day).runs.equals(new SimTruth(d -> other, day, day).runs);
    }

    /** How long the app may show an older schedule with these archives; -1: it has no way to know. */
    private long patience(String region) {
        String first = life.world.mode(region, 0);
        if (SimWorld.WORKS.equals(first)) return NOTICED;
        if (!SimWorld.WORKS.equals(life.world.mode(region, 1))) return -1;
        if (SimWorld.DOWN.equals(first)) return NOTICED + SimWorld.GRACE;
        if (!life.world.stillCurrent(region, now())) return NOTICED;
        long limit = SimWorld.stands(region);
        return limit <= 0 || Logic.region(region).urls[0].startsWith(RegionalFeed.API) ? -1 : limit + NOTICED;
    }

    // ---- alarms --------------------------------------------------------------------------------------

    private long planned;

    /** With no reminder asked for and no widget nobody waits for a check: the phone sleeps for hours. */
    private void needless(Map<String, SimPhone.Wake> armed) {
        boolean wanted = Prefs.places(phone.context).stream().anyMatch(place -> Prefs.alerts(phone.context, place.id).any() || phone.widgets().containsKey(place.id));
        SimPhone.Wake check = armed.get(Sync.ACTION_REFRESH);
        long midnight = Logic.today(now()).plusDays(1).atStartOfDay(Logic.KYIV).toEpochSecond();
        boolean fresh = check != null && Math.abs(check.at() - planned) > 600;  // how far ahead it was set, not how near it has come or how late the phone wakes
        planned = check == null ? 0 : check.at();
        if (wanted || Prefs.places(phone.context).isEmpty()) return;
        if (fresh && check.at() < Math.min(now() + 3 * HOUR, midnight)) life.broke("NEEDLESS", "nobody waits for it, but the next check is at " + when(check.at()));
        if (phone.job() != null && phone.job().getIntervalMillis() < HOUR * 1000) life.broke("NEEDLESS", "nobody waits for it, but a job runs every " + phone.job().getIntervalMillis() / 60_000 + " min");
    }

    private void alarms() {
        Map<String, SimPhone.Wake> armed = phone.armed();
        boolean any = !Prefs.places(phone.context).isEmpty();
        if (any && armed.isEmpty()) life.broke("ASLEEP", "nothing is going to wake the app");
        needless(armed);
        long asked = life.world.hurry(now());
        // an answer without today is a failed check, and a failed one is tried again whenever the phone is awake
        boolean refused = Prefs.places(phone.context).stream().map(place -> life.world.page(place.region, now())).anyMatch(page -> page == null || !page.days().containsKey(Logic.today(now())));
        if (asked > (refused ? HURRY * 3 / 2 : HURRY) && !life.world.down() && life.world.slow == 0 && now() - healthySince > HOUR) life.broke("HURRY", "one source was asked " + asked + " times within an hour");
        List<Object[]> coming = phone.lets(Sync.CH_REMIND) && lets() ? Sync.upcoming(phone.context, now()) : List.of();
        if (coming.isEmpty()) return;
        long due = ((Logic.Event) coming.get(0)[0]).at;
        SimPhone.Wake wake = armed.get(Sync.ACTION_NOTIFY);
        if (due > now() + MOMENT && (wake == null || wake.at() > due + 1)) {
            life.broke("NO-ALARM", "the next reminder is due at " + when(due) + ", its alarm " + (wake == null ? "is not set" : "is at " + when(wake.at())));
        }
    }

    // ---- the shade as a whole ---------------------------------------------------------------------------

    private void shade() {
        List<StatusBarNotification> notices = phone.notices();
        Map<String, Logic.Place> places = places();
        for (StatusBarNotification notice : notices) {
            String of = notice.getNotification().extras.getString("notice_place", "");
            if (!places.containsKey(of)) life.broke("NOTICE-OF-NOBODY", oneLine(SimPhone.words(notice.getNotification())));
        }
        StatusBarNotification summary = phone.notice(SimPhone.SUMMARY);
        boolean wanted = places.size() > 1 && !notices.isEmpty();
        if (wanted != (summary != null)) life.broke("GROUP", notices.size() + " notices, " + (summary == null ? "no summary" : "a summary"));
        if (summary == null) return;
        CharSequence[] lines = summary.getNotification().extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines == null || lines.length != notices.size()) life.broke("GROUP", notices.size() + " notices, " + (lines == null ? 0 : lines.length) + " lines");
    }

    // ---- the surfaces -----------------------------------------------------------------------------------

    private void widgets(String why) {
        // a phone asleep redraws nothing until it lets the app wake, and what it held back comes right after
        if (why.equals("step doze") || why.equals("step lag")) return;
        boolean acted = why.startsWith("wake") || why.equals("screen") || !(phone.doze || phone.lag > 0) && why.startsWith("step");
        if (phone.dead || !acted && (phone.doze || phone.lag > 0)) return;
        Map<String, Logic.Place> places = places();
        for (Map.Entry<String, List<String>> widget : phone.widgets().entrySet()) {
            for (String words : widget.getValue()) {
                Watch watch = watches.get(widget.getKey());
                if (!places.containsKey(widget.getKey()) || watch == null) {
                    if (!words.contains("видалено")) life.broke("WIDGET", "its place is gone, but it says: " + words);
                } else if (watch.ripe == 0 && (acted || watch.truth.changesAt(now() - MOMENT)) && !calmEnds(places.get(widget.getKey()).region)) {
                    widget(words, places.get(widget.getKey()), watch);
                }
            }
            if (why.equals("wake " + Sync.ACTION_REFRESH) && places.containsKey(widget.getKey())) picture(widget.getKey());
        }
    }

    /** «No outages» of an archive that stands still is believed for two days; the widget learns of the end at its next check. */
    private boolean calmEnds(String region) {
        long calm = life.world.calmStill(region);
        return calm > 0 && Math.abs(now() - calm - 48 * HOUR) < KNOWN;
    }

    /** A check draws a widget anew when its line has moved on or the letters have another size. */
    private void picture(String id) {
        long since = phone.pictured(id);
        if (since < life.letters) life.broke("OLD-PICTURE", "the letters have had another size since " + when(life.letters) + ", the widget is of " + when(since));
        boolean moves = Logic.progress(WidgetArt.model(phone.context, now(), id).now, now()) >= 0;
        if (moves && now() - since > 2 * Logic.POLL_S) life.broke("OLD-PICTURE", "the line of the widget stands where it was at " + when(since));
    }

    private void widget(String said, Logic.Place place, Watch watch) {
        agrees("WIDGET", said, watch.truth);
        urgent("WIDGET", said, place.region);
        small.next("WIDGET", said, watch.truth);
        small.tomorrow(said, life.days(place.id));
        small.last("WIDGET", said);
    }

    /** Emergency outages, and only they, are told beside the state. */
    private void urgent(String rule, String words, String region) {
        Logic.Data data = Store.data(phone.context, region);
        boolean urgent = data != null && data.notice.contains("Застосовано екстрені");
        if (words.contains("Екстрені") != urgent) life.broke(rule, (urgent ? "no word of emergency outages: " : "no emergency outages now: ") + oneLine(words));
    }

    /** The main screen, as it stands after the app was opened. */
    void screen(MainActivity screen) {
        if (phone.questions > 1) life.broke("ASKED-TWICE", "the app has asked for its permission " + phone.questions + " times");
        look("screen");
        surfaces(screen);
    }

    /** The app is left open, on its main screen or with this panel over it. */
    void stay(MainActivity screen, String panel) {
        screens.closed();
        look("screen");
        surfaces(screen);
        if (life.broken.isEmpty()) screens.keep(screen, panel);
    }

    void blocked(android.view.View panel) { small.blocked(panel, Prefs.current(phone.context)); }

    private void surfaces(MainActivity screen) {
        android.view.View root = screen.findViewById(android.R.id.content);
        String chosen = Prefs.current(phone.context);
        Watch current = watches.get(chosen);
        if (current != null) {
            for (HeroCard card : ViewGeometry.visible(root, HeroCard.class, view -> true)) {
                agrees("MAIN-CARD", String.valueOf(card.getContentDescription()), current.truth);
                small.next("MAIN-CARD", String.valueOf(card.getContentDescription()), current.truth);
                String where = Base.where(Prefs.place(phone.context, chosen));
                if (ViewGeometry.visible(card, android.widget.TextView.class, view -> view.getText().toString().endsWith(where)).isEmpty()) life.broke("MAIN-CARD", "nothing says that it is of " + where);
                for (android.widget.TextView line : ViewGeometry.visible(card, android.widget.TextView.class, view -> true)) small.lasted(line.getText().toString(), current.truth);
            }
            days(root, life.days(chosen));
            buttons(root, chosen, current);
            small.blocked(root, chosen);
            small.icon();
            for (android.widget.TextView line : ViewGeometry.visible(root, android.widget.TextView.class, view -> true)) small.last("MAIN-CARD", line.getText().toString());
            for (android.widget.TextView line : ViewGeometry.visible(root, android.widget.TextView.class, view -> view.getText().toString().startsWith("перевірено "))) {
                small.times(line.getText().toString(), Prefs.place(phone.context, chosen).region);
            }
            for (android.widget.TextView line : ViewGeometry.visible(root, android.widget.TextView.class, ViewGeometry::deadLink)) life.broke("DEAD-LINK", "nothing opens «" + line.getText() + "»");
            Ui.Pal pal = Ui.pal(screen);
            for (android.widget.TextView line : ViewGeometry.visible(root, android.widget.TextView.class, view -> view.getText().toString().contains("неповний") && view.getCurrentTextColor() == pal.onText)) {
                life.broke("GREEN", "«" + line.getText() + "» is of the colour of light");
            }
            stale(root, Prefs.place(phone.context, chosen).region);
        }
        tiles(root);
        if (current != null && life.broken.isEmpty()) screens.look(screen, life.days(chosen), current.truth, current.past);
    }

    /** «не оновлюється з 10:00»: said when nothing has come for hours, and never while everything works. */
    private void stale(android.view.View root, String region) {
        boolean said = !ViewGeometry.visible(root, android.widget.TextView.class, view -> view.getText().toString().startsWith("не оновлюється з")).isEmpty();
        long silent = Math.max(offline, life.world.silent(region));
        boolean works = offline == 0 && life.world.slow == 0 && life.world.confirmed(region) && now() - healthySince > HOUR;
        SimWorld.Page page = life.world.page(region, now());
        boolean refused = page != null && !page.clear() && !page.days().containsKey(Logic.today(now()));  // no file without today takes away the one shown, and that one is of an older hour
        // Doze can defer the next check for hours even while the network is up.
        boolean deferred = phone.doze && now() - Store.tried(phone.context, region) > Logic.STALE_S;
        if (said && works && !refused && !deferred) life.broke("STALE", "everything works since " + when(healthySince) + ", it says that nothing is renewed");
        if (!said && silent > 0 && now() - silent > Logic.STALE_S + 2 * Logic.POLL_S && Store.data(phone.context, region) != null) life.broke("STALE", "nothing has come since " + when(silent) + ", and it does not say so");
        if (said && offline == 0 && healthySince > 0 && now() - healthySince > HOUR) screens.cause(region);
    }

    private void tiles(android.view.View root) {
        List<PlaceTile> tiles = ViewGeometry.visible(root, PlaceTile.class, view -> true);
        List<Logic.Place> places = new ArrayList<>(Prefs.places(phone.context));
        if (places.size() > 1 && tiles.size() != places.size()) life.broke("TILE", tiles.size() + " tiles for " + places.size() + " places");
        for (int i = 0; i < tiles.size() && i < places.size(); i++) {
            agrees("TILE", String.valueOf(tiles.get(i).getContentDescription()), watches.get(places.get(i).id).truth);
            small.share(String.valueOf(tiles.get(i).getContentDescription()), life.days(places.get(i).id).get(Logic.today(now())), Logic.today(now()));
            urgent("TILE", String.valueOf(tiles.get(i).getContentDescription()), places.get(i).region);
        }
    }

    /** The bars of today and tomorrow, and how much light the headings promise. */
    private void days(android.view.View root, Map<LocalDate, String> days) {
        LocalDate today = Logic.today(now());
        List<String> bars = new ArrayList<>();
        for (BarView bar : ViewGeometry.visible(root, BarView.class, view -> true)) bars.add(ReflectionHelpers.getField(bar, "slots"));
        List<String> published = new ArrayList<>();
        StringBuilder light = new StringBuilder();
        for (int day = 0; day < 2; day++) {
            String slots = days.get(today.plusDays(day));
            if (slots == null) continue;
            published.add(slots);
            if (slots.indexOf(SimTruth.UNKNOWN) < 0) light.append(light(today.plusDays(day), slots)).append('/');
        }
        if (!bars.equals(published)) life.broke("BARS", bars + " for " + published);
        StringBuilder said = new StringBuilder();
        for (DayHeader head : ViewGeometry.visible(root, DayHeader.class, view -> true)) {
            List<String> formats = ReflectionHelpers.getField(head, "formats");
            if (formats.get(0).contains("%")) said.append(formats.get(0)).append('/');
        }
        if (!said.toString().contentEquals(light)) life.broke("DAY-LIGHT", said + " for " + light);
    }

    /** "18 год 30 хв світла · 77%", counted in real half hours; what is possible makes the share a floor. */
    private static String light(LocalDate day, String slots) {
        SimTruth truth = new SimTruth(d -> slots, day, day);
        long on = truth.minutes('1');
        long all = on + truth.minutes('0') + truth.minutes('3');
        boolean floor = truth.minutes('3') > 0;
        long share = floor ? on * 100 / all : Math.round(on * 100.0 / all);
        return lasting(on) + " світла · " + (floor ? "≥" : "") + share + "%";
    }

    /** "18 год 30 хв" */
    static String lasting(long minutes) {
        String hours = minutes / 60 > 0 || minutes == 0 ? minutes / 60 + " год" : "";
        String rest = minutes % 60 > 0 ? minutes % 60 + " хв" : "";
        return (hours + " " + rest).trim();
    }

    static String date(LocalDate day) { return day.format(DATE); }

    /** When the next notification comes, and how much light the last seven days had. */
    private void buttons(android.view.View root, String id, Watch watch) {
        for (ActionButton button : ViewGeometry.visible(root, ActionButton.class, view -> true)) {
            String[] words = button.getText().toString().split("\n");
            if (words[0].startsWith("Статистика")) week(words.length > 1 ? words[1] : "", watch);
            else if (words.length > 1 && words[1].startsWith("наступне")) next(words[1], id, watch);
        }
    }

    /** With no reminder on screen and none told a moment ago the next one is of the first change asked for. */
    void next(String words) { next(words, Prefs.current(phone.context), watches.get(Prefs.current(phone.context))); }

    private void next(String words, String id, Watch watch) {
        if (phone.notice(Logic.noticeSlot(id, true)) != null || now() - watch.reminderAt / 1000 < 6 * 60) return;
        Logic.Alerts wanted = Prefs.alerts(phone.context, id);
        long first = 0;
        long free = 0;  // a place has one reminder: the next one waits until the change before it has come
        for (long change : watch.truth.changes()) {
            boolean brings = watch.truth.brings(change);
            if (first > 0 || change < now() || !(brings ? wanted.on : wanted.off)) continue;
            if (!Boolean.TRUE.equals(watch.told.get(change))) first = Math.max(free, change - 60L * (brings ? wanted.leadOn : wanted.leadOff));
            free = change;
        }
        if (first > now() && !words.endsWith(SimTruth.time(first))) life.broke("NEXT-ALERT", words + ", but the first one is due at " + when(first));
    }

    /** The last seven days that were known whole. */
    static List<SimTruth> week(Map<LocalDate, String> past) {
        List<SimTruth> days = new ArrayList<>();
        for (int back = 0; back < 7; back++) {
            LocalDate day = Logic.today(now()).minusDays(back);
            String slots = past.get(day);
            if (slots != null && slots.indexOf(SimTruth.UNKNOWN) < 0) days.add(new SimTruth(d -> slots, day, day));
        }
        return days;
    }

    /** "77%" of these days are with light; empty: there are none. */
    static String share(List<SimTruth> days) {
        long on = days.stream().mapToLong(day -> day.minutes('1')).sum();
        long all = on + days.stream().mapToLong(day -> day.minutes('0') + day.minutes('3')).sum();
        return all == 0 ? "" : Math.round(on * 100.0 / all) + "%";
    }

    private void week(String words, Watch watch) {
        String share = share(week(watch.past));
        String wanted = share.isEmpty() ? "" : share + " за тиждень";
        if (!words.equals(wanted)) life.broke("WEEK", words + " instead of " + wanted + " for " + watch.past);
    }

    /** The state it names is the state of the schedule, and every clock in it is a real edge of that schedule. */
    void agrees(String rule, String words, SimTruth truth) {
        char real = truth.state(now());
        char said = state(words);
        if (said != real) life.broke(rule, "the schedule has " + real + " at " + when(now()) + ", it says: " + words);
        else clocks(rule, words, truth);
        small.until(rule, words, truth);
        small.began(rule, words, truth);
        dated(rule, words, truth);
    }

    /** An end that comes tomorrow is told as one, in every line that names it. */
    void dated(String rule, String words, SimTruth truth) {
        long end = truth.at(now()).to();
        boolean tomorrow = Logic.today(end - 1).isAfter(Logic.today(now()));
        String until = "до " + SimTruth.clock(end);
        for (String line : words.split("\n")) {
            int at = line.indexOf(until);
            if (at >= 0 && line.startsWith(" завтра", at + until.length()) != tomorrow) life.broke(rule, (tomorrow ? "no" : "a needless") + " «завтра» in " + line);
        }
    }

    private static char state(String words) {
        int at = words.indexOf("за графіком");
        String state = at < 0 ? "" : words.substring(at + 11).replaceFirst("^[: ]+", "");
        if (state.startsWith("Світло є")) return '1';
        if (state.startsWith("Світла немає")) return '0';
        return state.startsWith("Можлив") ? '3' : SimTruth.UNKNOWN;
    }

    private void clocks(String rule, String words, SimTruth truth) {
        List<String> edges = new ArrayList<>(List.of("24:00", "00:00"));
        for (SimTruth.Run run : truth.runs) edges.add(SimTruth.clock(run.from()));
        Matcher clock = CLOCK.matcher(words);
        while (clock.find()) {
            // "since 14:00 19.11": older than what the rules remember
            boolean older = words.substring(clock.end()).matches("(?s) \\d{1,2}\\.\\d{2}.*");
            if (!older && !edges.contains(clock.group())) life.broke(rule, clock.group() + " is no edge of the schedule: " + oneLine(words));
        }
    }

    private static String oneLine(String words) { return words.replace("\n", " · "); }
}
