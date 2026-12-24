package ua.abovsh.svitlo;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The small words of the screens, widgets and notices, held against the schedule and the clock one by one. */
final class SimWords {
    private static final Pattern VERB = Pattern.compile("Можливо увімкнуть|Можливо вимкнуть|Вимкнуть|Увімкнуть|Буде світло");
    private static final Pattern UNTIL = Pattern.compile("(?:до|о) (\\d\\d:\\d\\d)");
    private static final Pattern SINCE = Pattern.compile("за графіком.*?, з (\\d\\d:\\d\\d(?: учора)?)");
    private static final Pattern TOMORROW = Pattern.compile("Завтра без світла ([\\d:–, ]+)");
    private static final Pattern AFTER = Pattern.compile("потім (світло|без світла)");
    private static final Pattern SHARE = Pattern.compile("світла сьогодні (≥?\\d+%)");
    private static final Pattern LIGHTER = Pattern.compile("· 1? ?\\d* ?(?:зміна|зміни|змін) · Світла (?:на (.+?) (більше|менше)|(стільки ж))");
    private static final Pattern CHECKED = Pattern.compile("перевірено (?:о )?(\\d\\d:\\d\\d)");
    private static final Pattern RECEIVED = Pattern.compile("отримано (?:о )?(\\d\\d:\\d\\d)");
    private static final Pattern ID = Pattern.compile("p\\d{13}");
    private static final Pattern LAST = Pattern.compile("[Оо]станній — (\\d+\\.\\d+)");
    private static final java.time.format.DateTimeFormatter SHORT = java.time.format.DateTimeFormatter.ofPattern("d.MM");
    private static final String UNPUBLISHED = "Графік на завтра ще не опубліковано";

    private static final long SLOWEST = 20;  // it is the time of the answer, and an answer may take so many seconds

    private final SimLife life;

    SimWords(SimLife life) { this.life = life; }

    private static long now() { return SimPhone.now(); }

    /** The banner «Сповіщення не прийдуть» stands while something asked for is switched off in the phone, and only then. */
    void blocked(android.view.View root, String id) {
        Logic.Alerts wanted = Prefs.alerts(life.phone.context, id);
        boolean reminders = wanted.on || wanted.off;
        boolean lost = reminders && !life.phone.lets(Sync.CH_REMIND) || wanted.schedule() && !life.phone.lets(Sync.CH_SCHEDULE)
                || (reminders || wanted.schedule()) && Prefs.quietNights(life.phone.context) && !life.phone.lets(Sync.CH_QUIET);
        boolean said = !ViewGeometry.visible(root, android.widget.TextView.class, view -> view.getText().toString().startsWith("Сповіщення не прийдуть")).isEmpty();
        if (said != lost) life.broke("BLOCKED", lost ? "notifications are off, and nothing says so" : "nothing is off, but it says that none will come");
    }

    /** Of a region or a place that is not on the phone any more nothing stays in its memory. */
    void leftovers() {
        List<Logic.Place> places = Prefs.places(life.phone.context);
        for (String file : List.of("feed", "feed_state", "history", "prefs")) {
            for (String key : life.phone.context.getSharedPreferences(file, android.content.Context.MODE_PRIVATE).getAll().keySet()) {
                boolean region = file.startsWith("feed") && Logic.regions().stream().anyMatch(any -> key.endsWith("_" + any.id));
                boolean used = places.stream().anyMatch(place -> key.endsWith("_" + place.region));
                Matcher id = ID.matcher(key);
                boolean place = id.find() && places.stream().noneMatch(any -> any.id.equals(id.group()));
                if (region && !used || place) life.broke("LEFTOVER", key + " in " + file + ", the places are " + places.stream().map(any -> any.id + " " + any.region).toList());
            }
        }
    }

    /** The places on the icon of the app. */
    void icon() {
        List<String> places = new java.util.ArrayList<>();
        for (Logic.Place place : Prefs.places(life.phone.context)) places.add("place-" + place.id);
        List<String> shown = life.phone.context.getSystemService(android.content.pm.ShortcutManager.class).getDynamicShortcuts().stream()
                .map(android.content.pm.ShortcutInfo::getId).filter(name -> name.startsWith("place-")).sorted().toList();
        if (!shown.equals(places.stream().sorted().toList())) life.broke("ICON", shown + " on the icon for " + places);
    }

    /** The change it names is the change that comes. */
    void next(String rule, String words, SimTruth truth) {
        whole(rule, words, truth);
        char state = truth.state(now());
        char next = truth.state(truth.at(now()).to());
        Matcher verb = VERB.matcher(words);
        if (state == SimTruth.UNKNOWN) return;
        if (verb.find() && !verb.group().equals(verb(state, next)) && !(next == '1' && verb.group().equals("Буде світло"))) {
            life.broke(rule, "«" + verb.group() + "», but after " + state + " comes " + next + ": " + words);
        }
        Matcher after = AFTER.matcher(words);
        if (after.find() && next != (after.group(1).equals("світло") ? '1' : '0')) {
            life.broke(rule, "«" + after.group() + "», but after " + state + " comes " + next + ": " + words);
        }
    }

    /** «Сьогодні й завтра вимкнень немає» is said of whole days: what has been this morning counts too. */
    private void whole(String rule, String words, SimTruth truth) {
        if (!words.contains("Сьогодні й завтра вимкнень немає")) return;
        long day = Logic.today(now()).atStartOfDay(Logic.KYIV).toEpochSecond();
        for (long at = day; at < day + 24 * 3600L; at += 1800) {
            if (truth.state(at) != '1') life.broke(rule, "there is an outage today at " + SimTruth.clock(at) + ", but it says: " + words);
        }
    }

    /** «уже 3 год 05 хв», «через 40 хв»: since the state began and until it ends, in real hours. */
    void lasted(String words, SimTruth truth) {
        SimTruth.Run run = truth.at(now());
        boolean since = words.startsWith("уже ") || words.startsWith("щойно");
        boolean until = words.startsWith("через ") || words.startsWith("менш ніж за хвилину");
        long edge = since ? run.from() : run.to();
        boolean known = truth.state(since ? edge - 1 : edge) != SimTruth.UNKNOWN && run.state() != SimTruth.UNKNOWN;
        if (!since && !until || !known || Math.abs(edge - now()) >= 24 * 3600L - 60) return;
        String said = words.split("\n")[0];
        List<String> real = List.of(span(since, edge, now()), span(since, edge, now() - 60));  // an open screen is drawn once a minute
        if (!real.contains(said)) life.broke("LASTED", (since ? "it began at " : "it ends at ") + SimTruth.clock(edge) + ": " + real.get(0) + ", but it says: " + said);
    }

    private static String span(boolean since, long edge, long at) {
        long minutes = Math.abs(at - edge) / 60;
        if (minutes == 0) return since ? "щойно" : "менш ніж за хвилину";
        String words = minutes < 60 ? minutes + " хв" : minutes / 60 + " год " + (minutes % 60 < 10 ? "0" : "") + minutes % 60 + " хв";
        return (since ? "уже " : "через ") + words;
    }

    /** «до 08:00», «о 08:00»: the first hour named after the state is the end of that state. */
    void until(String rule, String words, SimTruth truth) {
        int at = words.indexOf("за графіком");
        Matcher said = UNTIL.matcher(words);
        if (at < 0 || !said.find(at)) return;
        String end = SimTruth.clock(truth.at(now()).to());
        if (!said.group(1).equals(end)) life.broke(rule, "it lasts until " + end + ", but it says: " + words);
    }

    private static String verb(char state, char next) {
        return switch (next) {
            case '0' -> "Вимкнуть";
            case '1' -> "Увімкнуть";
            case '3' -> state == '0' ? "Можливо увімкнуть" : "Можливо вимкнуть";
            default -> "";
        };
    }

    /** The share of light on a tile. */
    void share(String words, String slots, LocalDate day) {
        Matcher said = SHARE.matcher(words);
        boolean named = said.find();
        if (slots == null || slots.indexOf(SimTruth.UNKNOWN) >= 0) {
            if (named) life.broke("TILE", said.group() + " of a day not known: " + words);
            return;
        }
        SimTruth truth = new SimTruth(d -> slots, day, day);
        long all = truth.minutes('0') + truth.minutes('1') + truth.minutes('3');
        String real = truth.minutes('3') > 0 ? "≥" + truth.minutes('1') * 100 / all + "%" : Math.round((float) truth.minutes('1') * 100 / all) + "%";
        if (!named || !said.group(1).equals(real)) life.broke("TILE", real + " of light today, but it says: " + words);
    }

    /** What a widget says of tomorrow. */
    void tomorrow(String words, Map<LocalDate, String> days) {
        LocalDate today = Logic.today(now());
        if (days.get(today) == null) return;
        boolean known = days.get(today.plusDays(1)) != null;
        if (words.contains(UNPUBLISHED) == known) life.broke("WIDGET", (known ? "tomorrow is known" : "nothing is known of tomorrow") + ", it says: " + words);
        if (!known) return;
        Matcher said = TOMORROW.matcher(words);
        String dark = String.join(", ", stretches(days.get(today.plusDays(1)), '0'));
        if (!dark.equals(said.find() ? said.group(1) : "")) life.broke("WIDGET", "without light tomorrow: " + dark + ", it says: " + words);
    }

    /** «01:00–05:30» for every stretch of this state in the 48 half hours of a day. */
    static List<String> stretches(String slots, char state) {
        List<String> out = new java.util.ArrayList<>();
        int from = slots.indexOf(state);
        while (from >= 0) {
            int to = from;
            while (to < slots.length() && slots.charAt(to) == state) to++;
            out.add(SimScreens.clock(from) + "–" + SimScreens.clock(to));
            from = slots.indexOf(state, to);
        }
        return out;
    }

    /** «з 06:30 учора»: the very moment this state began, and the day of it. */
    void began(String rule, String words, SimTruth truth) {
        long from = truth.at(now()).from();
        Matcher said = SINCE.matcher(words);
        if (truth.state(from - 1) == SimTruth.UNKNOWN || truth.state(now()) == SimTruth.UNKNOWN || !said.find()) return;
        String real = SimTruth.time(from) + (Logic.today(from).equals(Logic.today(now())) ? "" : " учора");
        if (!said.group(1).equals(real)) life.broke(rule, "since " + real + ", but it says: " + words);
    }

    /** «перевірено 03:09 · отримано 03:03»: somebody was asked then, and the site changed then. */
    void times(String words, String region) {
        Matcher checked = CHECKED.matcher(words);
        if (checked.find() && life.world.asked.entrySet().stream().filter(ask -> of(region, ask.getKey()))
                .noneMatch(ask -> ask.getValue().stream().anyMatch(at -> SimTruth.time(at).equals(checked.group(1)) || SimTruth.time(at + SLOWEST).equals(checked.group(1))))) {
            life.broke("TIMES", "nobody was asked at " + checked.group(1) + ": " + words);
        }
        Matcher received = RECEIVED.matcher(words);
        if (!RegionalFeed.IF.equals(region) && received.find() && !life.world.changedAt(region, received.group(1))) {
            life.broke("TIMES", "the site changed nothing at " + received.group(1) + ": " + words);
        }
    }

    private static boolean of(String region, String url) {
        for (String own : Logic.region(region).urls) if (url.startsWith(own)) return true;
        return false;
    }

    /** «останній — 19.11»: a schedule of today or of later is on the screen as its own day. */
    void last(String rule, String words) {
        Matcher said = LAST.matcher(words);
        LocalDate today = Logic.today(now());
        for (int day = 0; said.find() && day < 2; day++) {
            if (said.group(1).equals(today.plusDays(day).format(SHORT))) life.broke(rule, "«" + said.group() + "» is no day gone by: " + words);
        }
    }

    /** "Світла на 1 год менше": of one day that changed and has no possible outages. */
    void lighter(String notice, String before, String after, LocalDate day) {
        Matcher said = LIGHTER.matcher(notice);
        if (!said.find() || (before + after).indexOf('2') >= 0 || (before + after).indexOf('3') >= 0) return;
        long more = new SimTruth(d -> after, day, day).minutes('1') - new SimTruth(d -> before, day, day).minutes('1');
        String real = more == 0 ? "стільки ж" : SimRules.lasting(Math.abs(more)) + (more > 0 ? " більше" : " менше");
        String told = said.group(3) != null ? said.group(3) : said.group(1) + " " + said.group(2);
        if (!told.equals(real)) life.broke("CHANGE-WORDS", "light " + real + ", but it says: " + notice);
    }
}
