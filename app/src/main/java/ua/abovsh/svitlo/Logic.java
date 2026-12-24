package ua.abovsh.svitlo;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Everything Svitlyachok says, as pure functions (LogicTest). Schedule only: the app knows
 * what the oblenergo published, never whether a house really has power.
 *
 * A day is 48 half-hour slots by the Kyiv wall clock: '1' power, '0' outage, '3' possible
 * outage, '2' unknown. A timeline is today + tomorrow, 96 slots from today's midnight.
 */
public final class Logic {
    public static final ZoneId KYIV = kyivZone(ZoneId::of);
    static ZoneId kyivZone(java.util.function.Function<String, ZoneId> find) {
        try { return find.apply("Europe/Kyiv"); }
        catch (java.time.DateTimeException e) { return find.apply("Europe/Kiev"); }
    }
    public static final int OFF = 0;
    private static final String TOMORROW = "Завтра";
    static final long HALF_HOUR_S = 30 * 60L;
    private static final String TOMORROW_LABEL = "Завтра: ";
    private static final String OUTAGE_WORD = "вимкнення";
    private static final String POSSIBLE_OUTAGE = "Можливе вимкнення";
    private static final String POSSIBLE_SWITCH_ON = "Можливе увімкнення";
    private static final String NO_TOMORROW = "графіка на завтра ще немає";
    public static final int ON = 1;
    public static final int UNKNOWN = 2;
    public static final int MAYBE = 3;
    public static final long POLL_S = 15 * 60L;   // the widget fetches by itself this often over mobile data
    static final long POLL_FREE_S = 10 * 60L;     // and this often where data costs nothing: Wi-Fi
    /** How early a place lights up when its notifications do not say otherwise. */
    public static final long HIGHLIGHT_S = 15 * 60L;
    public static final long SOON_S = 30 * 60L;   // the screen says "soon" this close to a change
    public static final long LATE_S = 10 * 60L;   // a delayed notification still worth showing
    public static final long STALE_S = 3 * 3600L; // no successful check this long: say so
    public static final int QUIET_FROM_H = 23;
    public static final int QUIET_TO_H = 7;
    static final String NO_OUTAGES = "без вимкнень";
    private static final String NO_OUTAGES_WIDGET = "Без вимкнень";
    private static final String NO_CHANGE = "Без змін";
    private static final String TO_DAY_END = "до кінця дня";
    static final String NOT_PUBLISHED = "ще не опубліковано";
    static final String NO_SCHEDULE = "Графіка немає";
    static final String NO_DATA = "Даних немає";
    private static final String GAP = "Далі даних немає";
    private static final String GAP_NOW = "Графік на цей час неповний";
    private static final String TOMORROW_UNPUBLISHED = "Графік на завтра ще не опубліковано";
    private static final String THROUGH_TOMORROW = "До кінця завтра";
    private static final String BOTH_DAYS = "Сьогодні й завтра";
    static final String FIRST_CHECK_FAILED = "Не вдалося завантажити графік. Перевірте інтернет.";

    private static final String RANGE_SPACED = " – ";
    private static final String TO_SPACED = " до ";
    private static final String SWITCH_ON_WORD = "увімкнення";
    private static final String OFF_SHORT = "Немає";
    private static final String POSSIBLE_SHORT = "Можливо";

    private Logic() {}

    /** A region file this app does not accept: it never replaces good data. */
    public static final class BadFile extends Exception {
        BadFile(String why) {
            super(why);
        }
    }

    // ---- regions ---------------------------------------------------------------

    public static final class Region {
        public final String id;
        public final String name;
        public final String dso;
        /** The oblenergo's call centre as its own site shows it, or null where that was not confirmed. */
        public final String phone;
        final String[] urls;
        /** How long the first source may stand still before the reserve is asked too; 0: it cannot be told. */
        final long quietLimit;

        Region(String id, String name, String dso, String... urls) {
            this.id = id;
            this.name = name;
            this.dso = dso;
            this.phone = PHONES.get(id);
            this.urls = urls;
            this.quietLimit = limit(id, urls[0]);
        }

        private static long limit(String id, String first) {
            if (RegionalFeed.CV.equals(id)) return RegionalFeed.CV_DOWN_S;
            if (ZAPORIZHZHIA.equals(id)) return 24 * 3600L;  // rewritten only with a change: 20 hours apart is usual
            if (DTEK.contains(id)) return TWIN_S;
            return rewritten(id, first) ? STEADY_S : 0;
        }

        /** Its collector rewrites the file all the time, changed or not: silence there is a fault. */
        boolean steady() {
            return rewritten(id, urls[0]) || RegionalFeed.CV.equals(id);
        }

        /** The archive renews every file of it all the time, but not this one: it is written with a change only. */
        private static boolean rewritten(String id, String first) {
            return first.startsWith(EOS) && !KIROVOHRAD.equals(id);
        }

        /** Two archives of one collector's making: the same file, with the same hash of the schedule. */
        boolean twins() {
            return DTEK.contains(id);
        }

        /** The app tells the notice above the schedule only for DTEK, whose notices name emergencies. */
        boolean notices() {
            return DTEK.contains(id);
        }
    }

    private static final String ZAPORIZHZHIA = "zaporizhzhia";
    private static final String KIROVOHRAD = "kropyvnytskyi";
    private static final String ODESA = "odesa";
    private static final String KYIV_REGION = "kyiv_region";
    /** Twice the longest pause seen in three weeks of such files. */
    private static final long STEADY_S = 2 * 3600L;
    /** The first DTEK archive is written only with a change (since 2026-12-21): once an hour its twin, renewed every 5 minutes, confirms it. */
    static final long TWIN_S = 3600L;
    /** How long the first source may fail before another archive, which may differ in details, takes its place. */
    static final long GRACE_S = 3600L;
    private static final java.util.Set<String> DTEK = java.util.Set.of("kyiv", KYIV_REGION, "dnipro", ODESA);

    /** The second operator of Dnipropetrovsk region, with queues of its own. */
    static final String CEK = "dnipro_cek";

    /**
     * Call centres, each read on the oblenergo's own site on 2026-12-08 (Volyn, CEK and Mykolaiv on 2026-12-16). A region missing here
     * had none to confirm (a blocked or script-only site): its help offers the site instead.
     */
    private static final java.util.Map<String, String> PHONES = java.util.Map.ofEntries(
            java.util.Map.entry("vinnytsia", "0 800 30 95 95"),
            java.util.Map.entry("lutsk", "0 800 21 01 31"),
            java.util.Map.entry(CEK, "0 800 300 015"),
            java.util.Map.entry("mykolaiv", "0 800 306 001"),
            java.util.Map.entry("zhytomyr", "0 800 309 282"),
            java.util.Map.entry("uzhhorod", "0 800 50 16 20"),
            java.util.Map.entry(ZAPORIZHZHIA, "0 800 304 502"),
            java.util.Map.entry(RegionalFeed.IF, "0 800 50 40 20"),
            java.util.Map.entry(ODESA, "0 800 409 090"),
            java.util.Map.entry("poltava", "0 800 205 035"),
            java.util.Map.entry("rivne", "0362 69 45 55"),
            java.util.Map.entry("khmelnytskyi", "0 800 50 50 62"),
            java.util.Map.entry("cherkasy", "0 800 501 328"),
            java.util.Map.entry("kharkiv", "0 800 508 413"),
            java.util.Map.entry(RegionalFeed.CV, "099 230 99 00"),
            java.util.Map.entry("chernihiv", "0 800 210 310"));

    /** "tel:0800309595": the dialler opens with the number, nothing is called without the person. */
    public static String dialUri(String phone) {
        return "tel:" + phone.replace(" ", "");
    }

    /**
     * The facts of the help on a power cut, before any advice: {kind, title, detail}. The schedule now,
     * how fresh it is, and the emergencies only where the source tells them (NOTICE_UNTOLD: it does not).
     * `stale`: the fact of a schedule that is not renewed, or null (see Sources.helpFact).
     */
    static List<String[]> helpFacts(Now n, Place p, int noticeLevel, long checked, long updated, String[] stale, long now) {
        List<String[]> out = new ArrayList<>();
        String q = QUEUE_WORD.toLowerCase(Locale.ROOT) + queue(p.group);
        String until = n.big.startsWith("понад") ? " " + n.big : untilWords(n);
        String sub = n.since.isEmpty() ? q : q + " · " + n.since;
        switch (n.state) {
            case ON: out.add(new String[] {"on", "За графіком світло є" + until, sub}); break;
            case OFF: out.add(new String[] {"off", "За графіком світла немає" + until, sub}); break;
            case MAYBE: out.add(new String[] {"maybe", "За графіком " + possible(n.afterOff) + until, sub}); break;
            default: out.add(new String[] {"none", "Графіка для цієї черги немає", q}); break;
        }
        if (stale != null) out.add(stale);
        else if (checked > 0) out.add(new String[] {"fresh", "Графік свіжий", checkedLine(checked, updated, now)});
        // an old schedule's word that no emergency was announced is as old as the schedule
        if (noticeLevel == NOTICE_EMERGENCY || (noticeLevel != NOTICE_UNTOLD && stale == null)) out.add(helpNotice(noticeLevel));
        return out;
    }

    /** The question of the help: during a scheduled outage it is why there is power, otherwise why there is none. */
    public static String helpTitle(int state) {
        if (state != ON && state != OFF) return "Немає світла";  // no "but the schedule says": it does not
        return state == OFF ? "Світло є, хоча за графіком немає" : "Світла немає, хоча за графіком є";
    }

    /** Why the schedule and the lamp may differ. */
    public static String helpWhy(int state) {
        if (state == MAYBE) return "У ці години світло можуть вимкнути, а можуть і не вимикати.";
        return "Графік не вимірює стан мережі: " + (state == OFF
                ? "вимкнення могли скасувати, відкласти або ще не застосувати у вашому будинку."
                : "можливі аварія, ремонт або несправність вводу чи автомата.");
    }

    /** The last line of the help: what to expect or whom to ask. */
    public static String helpNote(Now n) {
        if (n.state != OFF) return "Якщо світла немає лише у вас — зверніться до електрика.";
        String text = "Світло можуть вимкнути будь-коли";
        return text + untilWords(n) + ".";
    }

    /** " до 08:00 завтра", or nothing while the end is not known. */
    private static String untilWords(Now n) {
        if (!n.big.startsWith("до ")) return "";
        return " " + n.big + (n.tomorrow ? " завтра" : "");
    }

    private static String[] helpNotice(int level) {
        if (level == NOTICE_EMERGENCY) {
            return new String[] {"emergency", "Діють екстрені відключення", "за повідомленням обленерго"};
        }
        return new String[] {"calm", "Екстрені відключення не оголошено",
                level == NOTICE_NONE ? "на сайті обленерго" : "за повідомленням обленерго"};
    }

    private static final String B42 = "https://raw.githubusercontent.com/uapowerguardkit/outage-data-ua/main/data/";
    private static final String Y29 = "https://raw.githubusercontent.com/yaroslav2901/OE_OUTAGE_DATA/main/data/";
    private static final String EOS = "https://raw.githubusercontent.com/oldevnet/eos_ua/main/data/";
    private static final String CLEAN = "https://raw.githubusercontent.com/osinniy/outage-data-ua-clean/main/data/";

    /** Open community archives of the oblenergo schedules on GitHub, one JSON format for all. */
    private static final Region[] REGIONS = {
        new Region("kyiv", "Місто Київ", "https://bezsvitla.com.ua/kyiv#street-search-widget", B42 + "kyiv.json", CLEAN + "kyiv.json"),
        new Region(KYIV_REGION, "Київська область", "https://www.dtek-krem.com.ua/ua/shutdowns", B42 + "kyiv-region.json",
                CLEAN + "kyiv-region.json"),
        new Region("vinnytsia", "Вінницька область", "https://www.voe.com.ua/", EOS + "Vinnytsiaoblenerho.json"),
        new Region("lutsk", "Волинська область", "https://energy.volyn.ua/spozhyvacham/perervy-u-elektropostachanni/hrafik-vidkliuchen/",
                EOS + "Volynoblenerho.json"),
        new Region("dnipro", "Дніпропетровська область", "https://www.dtek-dnem.com.ua/ua/shutdowns", B42 + "dnipro.json",
                CLEAN + "dnipro.json"),
        new Region(CEK, "Дніпропетровська область (ЦЕК)",
                "https://cek.dp.ua/index.php/cpojivaham/pobutovi-spozhyvachi/viznachennya-chergy.html",
                "https://raw.githubusercontent.com/szheliab/DNIPRO_CEK_PARSER/main/out/cek.json"),
        new Region("zhytomyr", "Житомирська область", "https://www.ztoe.com.ua/", Y29 + "Zhytomyroblenergo.json"),
        new Region("uzhhorod", "Закарпатська область", "https://zakarpat.energy/", Y29 + "Zakarpattiaoblenerho.json"),
        new Region(ZAPORIZHZHIA, "Запорізька область", "https://www.zoe.com.ua/",
                "https://raw.githubusercontent.com/milkmann/gpv-zoe-zaporizhzhia/main/data/Zaporizhzhiaoblenergo.json",
                Y29 + "Zaporizhzhiaoblenergo.json"),
        new Region(RegionalFeed.IF, "Івано-Франківська область", "https://www.oe.if.ua/", RegionalFeed.API, Y29 + "Prykarpattiaoblenerho.json"),
        new Region(KIROVOHRAD, "Кіровоградська область", "https://kiroe.com.ua/", EOS + "Kirovohradoblenerho.json"),
        new Region("lviv", "Львівська область", "https://loe.lviv.ua/", Y29 + "Lvivoblenerho.json"),
        new Region("mykolaiv", "Миколаївська область", "https://off.energy.mk.ua/", B42 + "mykolaiv.json",
                EOS + "Mykolaivoblenerho.json"),
        new Region(ODESA, "Одеська область", "https://www.dtek-oem.com.ua/ua/shutdowns", B42 + "odesa.json",
                CLEAN + "odesa.json"),
        new Region("poltava", "Полтавська область", "https://www.poe.pl.ua/", B42 + "poltava.json",
                Y29 + "Poltavaoblenergo.json"),
        new Region("rivne", "Рівненська область", "https://www.roe.vsei.ua/", Y29 + "Rivneoblenergo.json"),
        new Region("sumy", "Сумська область", "https://www.soe.com.ua/", EOS + "Sumyoblenerho.json"),
        new Region("ternopil", "Тернопільська область", "https://www.toe.com.ua/", B42 + "ternopil.json",
                Y29 + "Ternopiloblenerho.json"),
        new Region("kharkiv", "Харківська область", "https://oblenergo.kharkiv.ua/uk", Y29 + "Kharkivoblenerho.json"),
        new Region("khmelnytskyi", "Хмельницька область", "https://hoe.com.ua/", Y29 + "Khmelnytskoblenerho.json"),
        new Region("cherkasy", "Черкаська область", "https://www.cherkasyoblenergo.com/", Y29 + "Cherkasyoblenergo.json"),
        new Region(RegionalFeed.CV, "Чернівецька область", "https://oblenergo.cv.ua/shutdowns/",
                "https://raw.githubusercontent.com/ABovsh/svitlyachok-data/main/data/chernivtsi.json", EOS + "Chernivtsioblenerho.json"),
        new Region("chernihiv", "Чернігівська область", "https://chernihivoblenergo.com.ua/", Y29 + "Chernihivoblenergo.json"),
    };

    private static final List<String> QUEUES = java.util.Arrays.asList("GPV1.1", "GPV1.2", "GPV2.1", "GPV2.2",
            "GPV3.1", "GPV3.2", "GPV4.1", "GPV4.2", "GPV5.1", "GPV5.2", "GPV6.1", "GPV6.2");

    private static final List<String> CV_GROUPS = java.util.Arrays.asList("1", "2", "3", "4", "5", "6",
            "7", "8", "9", "10", "11", "12");

    /** The queues offered while the region's own file is still coming. */
    public static List<String> defaultGroups(String region) {
        return RegionalFeed.CV.equals(region) ? CV_GROUPS : QUEUES;
    }

    public static List<Region> regions() {
        return java.util.Collections.unmodifiableList(java.util.Arrays.asList(REGIONS));
    }

    public static Region region(String id) {
        for (Region r : REGIONS) if (r.id.equals(id)) return r;
        return null;
    }

    // ---- parsing ---------------------------------------------------------------

    /** One region's published schedule. */
    public static final class Data {
        public Map<LocalDate, Map<String, String>> days = new HashMap<>();
        public boolean none;          // "data": [] — no outages published at all
        public long sourceTime;
        public boolean sourceOk = true;
        private Data expiredView;
        long calmSince;  // when the source set its calm tomorrow, see Store.calm; 0: only the last change is known
        private Data draftView;
        List<LocalDate> held = Collections.emptyList();  // published days left out as drafts, see withoutDraft
        private String draftKey = "";
        public long updated;          // when the oblenergo last changed it, 0 unknown
        public String hash = "";      // the source's own hash of its schedule, empty when it has none
        public String notice = "";    // the oblenergo's own notice above its schedule, as plain text
        long noticeTime;              // its own time when it came without a schedule, else 0: see Logic.noticeTime
        public String noticeHash = "";  // the source's hash of that notice, empty when it has none
        public List<String> groups = new ArrayList<>();
    }

    private static final DateTimeFormatter[] UPDATE_FORMATS = {
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"), DateTimeFormatter.ofPattern("HH:mm dd.MM.yyyy"),
    };

    // The files come from third-party repositories: anything outside these bounds is not a schedule.
    static final int MAX_DAYS = 14;
    static final String GROUP_NAME = "[A-Za-z0-9._-]{1,16}";

    static final int MAX_NESTING = 16;  // a schedule needs 5

    /** The deepest nesting of objects and arrays, brackets inside strings not counted. */
    static int nesting(String raw) {
        int depth = 0;
        int max = 0;
        boolean text = false;
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (text) {
                if (c == '\\') i++;  // the escaped character is part of the text
                else if (c == '"') text = false;
            } else if (c == '"') {
                text = true;
            } else if (c == '{' || c == '[') {
                max = Math.max(max, ++depth);
            } else if (c == '}' || c == ']') {
                depth--;
            }
            i++;
        }
        return max;
    }

    /** Queues in the order people count them: 1.1, 1.2, 2.1, 10.1. */
    static int compareGroups(String a, String b) {
        String[] x = queue(a).split("\\.");
        String[] y = queue(b).split("\\.");
        for (int i = 0; i < Math.min(x.length, y.length); i++) {
            int order = x[i].matches("\\d{1,6}") && y[i].matches("\\d{1,6}")
                    ? Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i])) : x[i].compareTo(y[i]);
            if (order != 0) return order;
        }
        return x.length == y.length ? a.compareTo(b) : Integer.compare(x.length, y.length);
    }

    /** Parse a region file; throws on any shape it does not know, so garbage never replaces good data. */
    public static Data parse(String raw) throws BadFile {
        if (nesting(raw) > MAX_NESTING) throw new BadFile("nested too deep");
        try {
            JSONObject file = new JSONObject(raw);
            if (file.has("days")) return RegionalFeed.parse(file);
            JSONObject fact = file.getJSONObject("fact");
            Data d = new Data();
            TreeSet<String> groups = new TreeSet<>(Logic::compareGroups);
            Object data = fact.get("data");
            if (data instanceof JSONArray list) {
                if (list.length() > 0) throw new BadFile("unknown data list");
                d.none = true;
            } else if (data instanceof JSONObject days) {
                readDays(days, d, groups);
            } else {
                throw new BadFile("unknown data");
            }
            if (groups.isEmpty()) presetGroups(file, groups);
            d.groups = new ArrayList<>(groups);
            d.updated = updatedAt(fact.optString("update", ""));
            d.sourceTime = sourceTime(file.optString(LAST_UPDATED, ""));
            // a schedule cannot be published after its file was written (Khmelnytskyi gave 23:32 at 00:02)
            if (d.sourceTime > 0 && d.updated > d.sourceTime) d.updated = d.sourceTime;
            JSONObject status = file.optJSONObject(STATUS);
            d.sourceOk = status == null || status.optBoolean("ok", true);
            JSONObject meta = file.optJSONObject("meta");
            String hash = meta == null ? "" : meta.optString(CONTENT_HASH, "");
            d.hash = hash.matches(HASH) ? hash : "";
            readNotice(file, meta, d);
            return d;
        } catch (JSONException e) {
            throw new BadFile("not a schedule: " + e.getMessage());
        }
    }

    /** The oblenergo's notice and its hash; empty when the file has none. */
    private static void readNotice(JSONObject file, JSONObject meta, Data d) {
        JSONObject attention = file.optJSONObject(ATTENTION);
        d.notice = attention == null ? "" : cleanNotice(attention.optString("text", ""));
        String noticeHash = meta == null ? "" : meta.optString(ATTENTION_HASH, "");
        d.noticeHash = noticeHash.matches(HASH) ? noticeHash : "";
    }

    private static final String CONTENT_HASH = "contentHash";
    private static final String ATTENTION = "attention";
    private static final String ATTENTION_HASH = "attentionHash";
    private static final String HASH = "[0-9a-f]{16,128}";
    private static final String LAST_UPDATED = "lastUpdated";
    private static final String STATUS = "lastUpdateStatus";
    private static final String SCH_NAMES = "sch_names";
    private static final String PRESET = "preset";
    private static final String QUEUE_WORD = "Черга ";

    /** Most of a source file is a template the app never reads: only what parse() uses is stored. */
    public static String compactFile(String raw) throws BadFile {
        try {
            JSONObject file = new JSONObject(raw);
            if (file.has("days")) return file.toString();
            JSONObject out = new JSONObject().put("fact", file.getJSONObject("fact"));
            if (file.has(LAST_UPDATED)) out.put(LAST_UPDATED, file.get(LAST_UPDATED));
            if (file.has(STATUS)) out.put(STATUS, file.get(STATUS));
            JSONObject preset = file.optJSONObject(PRESET);
            if (preset != null && preset.has(SCH_NAMES)) out.put(PRESET, new JSONObject().put(SCH_NAMES, preset.get(SCH_NAMES)));
            JSONObject attention = file.optJSONObject(ATTENTION);
            if (attention != null && attention.has("text")) out.put(ATTENTION, new JSONObject().put("text", attention.get("text")));
            JSONObject meta = file.optJSONObject("meta");
            if (meta != null) {
                JSONObject kept = new JSONObject();
                if (meta.has(CONTENT_HASH)) kept.put(CONTENT_HASH, meta.get(CONTENT_HASH));
                if (meta.has(ATTENTION_HASH)) kept.put(ATTENTION_HASH, meta.get(ATTENTION_HASH));
                if (kept.length() > 0) out.put("meta", kept);
            }
            return out.toString();
        } catch (JSONException e) {
            throw new BadFile("not a schedule: " + e.getMessage());
        }
    }

    /** What the last bytes of a source file prove: its schedule's hash, and that the source answered when. */
    public static final class Tail {
        public String hash = "";
        /** The hash of the oblenergo's notice; empty when the file has none. */
        public String noticeHash = "";
        public long at;
        /** False: the collector's last attempt got no schedule from the site; the stored one stays. */
        public boolean ok = true;
    }

    private static final java.util.regex.Pattern TAIL_HASH = java.util.regex.Pattern.compile("\"" + CONTENT_HASH + "\"\\s*:\\s*\"(" + HASH + ")\"");
    private static final java.util.regex.Pattern TAIL_NOTICE = java.util.regex.Pattern.compile("\"" + ATTENTION_HASH + "\"\\s*:\\s*(?:\"(" + HASH + ")\"|null)");
    private static final java.util.regex.Pattern TAIL_OK = java.util.regex.Pattern.compile("\"ok\"\\s*:\\s*(true|false)");
    private static final java.util.regex.Pattern TAIL_AT = java.util.regex.Pattern.compile("\"at\"\\s*:\\s*\"?([0-9TZ:.\\-]+)\"?");

    private static String lastMatch(java.util.regex.Pattern p, String text) {
        java.util.regex.Matcher m = p.matcher(text);
        String found = null;
        while (m.find()) found = m.group(1);
        return found;
    }

    /** Null unless the end of the file shows the hash and the collector's last attempt: then the whole file decides. */
    public static Tail tail(String end) {
        String hash = lastMatch(TAIL_HASH, end);
        String at = lastMatch(TAIL_AT, end);
        String ok = lastMatch(TAIL_OK, end);
        if (hash == null || at == null || ok == null) return null;
        Tail t = new Tail();
        t.hash = hash;
        t.at = sourceTime(at);
        t.ok = "true".equals(ok);
        String notice = lastMatch(TAIL_NOTICE, end);
        t.noticeHash = notice == null ? "" : notice;
        return t.at > 0 ? t : null;
    }

    /** The source answered at this time, with the schedule already stored. */
    static synchronized void touch(Data d, long at) {
        if (d == null || at <= d.sourceTime) return;
        d.sourceTime = at;
        d.sourceOk = true;
    }

    /** The end of the file is enough while a hash exists; now and then the whole file, should the hash ever mislead. */
    static boolean needsWholeFile(String hash, long wholeAt, long now) {
        return hash.isEmpty() || now < wholeAt || now - wholeAt >= WHOLE_FILE_S;
    }

    private static final long WHOLE_FILE_S = 6 * 3600L;
    private static final java.util.Set<String> CACHE_KEYS = new java.util.HashSet<>(java.util.Arrays.asList("json", "checked", "etag", "url", "full", "source", "down", "notice", "noticed",
            "tail", "passed", "calm", "first", "second", "fault", "came", "expired"));

    /** The stored keys of regions no place uses ("json_kyiv"); a region id may itself contain "_". */
    static List<String> cacheKeysOutside(java.util.Set<String> keys, java.util.Set<String> regions) {
        List<String> out = new ArrayList<>();
        for (String key : keys) {
            int at = key.indexOf('_');
            if (at > 0 && CACHE_KEYS.contains(key.substring(0, at)) && !regions.contains(key.substring(at + 1))) out.add(key);
        }
        return out;
    }

    static long sourceTime(String value) {
        try { return Instant.parse(value).getEpochSecond(); }
        catch (java.time.format.DateTimeParseException e) {
            try { long t = Long.parseLong(value); return t > 10_000_000_000L ? t / 1000 : t; }
            catch (NumberFormatException ignored) { return 0; }
        }
    }

    static boolean noneFresh(Data d, long now) {
        return d != null && d.none && d.sourceTime > 0 && now >= d.sourceTime - 300
                && now - d.sourceTime <= 48 * 3600L;
    }

    static synchronized Data validAt(Data d, long now) {
        if (d == null || !d.none || noneFresh(d, now)) return d;
        if (d.expiredView == null) {
            Data out = new Data(); out.updated = d.updated; out.sourceTime = d.sourceTime;
            out.sourceOk = d.sourceOk; out.groups = d.groups; out.hash = d.hash;
            out.notice = d.notice; out.noticeTime = d.noticeTime; out.noticeHash = d.noticeHash; d.expiredView = out;
        }
        return d.expiredView;
    }

    /** A draft stands no longer than this after the source's last change; then it is taken as published. */
    static final long DRAFT_S = 3 * 3600L;
    /** Only DTEK of Kyiv region posts a draft; elsewhere a tomorrow without daytime outages is real. */
    static final String DRAFT_REGION = KYIV_REGION;
    /** Slot 12 = 06:00: a draft of tomorrow knows only the night. */
    private static final int DRAFT_FROM = 12;

    /**
     * DTEK of Kyiv region first posts tomorrow as a draft: only the night outage, light for the rest of
     * the day; the schedule follows 20–80 minutes later. A day is a draft when no queue has an outage
     * from 06:00 on while today has daytime outages. It is left out (not published yet) for at most
     * DRAFT_S after the source's last change of that day.
     */
    static synchronized Data withoutDraft(Data d, String region, long now) {
        if (d == null || d.none || d.days.isEmpty() || !DRAFT_REGION.equals(region)) return d;
        LocalDate today = today(now);
        Map<String, String> current = d.days.get(today);
        if (current == null || !daytimeOutages(current) || stands(d, now)) return d;
        List<LocalDate> drafts = new ArrayList<>();
        for (Map.Entry<LocalDate, Map<String, String>> e : d.days.entrySet()) {
            if (e.getKey().isAfter(today) && !e.getValue().isEmpty() && !daytimeOutages(e.getValue())) drafts.add(e.getKey());
        }
        if (drafts.isEmpty()) return d;
        String key = drafts + "|" + d.sourceTime;
        if (d.draftView == null || !key.equals(d.draftKey)) {
            Data out = new Data();
            out.days = new HashMap<>(d.days);
            for (LocalDate day : drafts) out.days.remove(day);
            out.held = drafts;
            out.updated = d.updated; out.sourceTime = d.sourceTime; out.sourceOk = d.sourceOk;
            out.groups = d.groups; out.hash = d.hash; out.notice = d.notice; out.noticeTime = d.noticeTime; out.noticeHash = d.noticeHash;
            d.draftView = out; d.draftKey = key;
        }
        return d.draftView;
    }

    /** A change of today is no change of tomorrow: a day already taken as published stays so. */
    private static boolean stands(Data d, long now) {
        long since = d.calmSince > 0 ? Math.min(d.calmSince, d.updated) : d.updated;
        return since > 0 && now - since >= DRAFT_S;
    }

    /** What the source says of the days after today, to tell a change of them from a change of today; empty: nothing. */
    static String daysAhead(Data d, LocalDate today) {
        Map<LocalDate, Map<String, String>> ahead = new java.util.TreeMap<>();
        d.days.forEach((day, queues) -> {
            if (day.isAfter(today) && !queues.isEmpty()) ahead.put(day, new java.util.TreeMap<>(queues));
        });
        return ahead.isEmpty() ? "" : Integer.toHexString(ahead.toString().hashCode());
    }

    /** Whether every day ahead of this file is on the screen already, as it is or as it was. */
    static boolean sameDaysAhead(Data d, Data shown, LocalDate today) {
        return shown != null && d.days.keySet().stream().filter(day -> day.isAfter(today)).allMatch(shown.days::containsKey);
    }

    /** The same schedule before this day was known. */
    static Data withoutDay(Data d, LocalDate day) {
        Data out = new Data();
        out.days = new HashMap<>(d.days);
        out.days.remove(day);
        return out;
    }

    private static boolean daytimeOutages(Map<String, String> groups) {
        for (String slots : groups.values()) {
            String day = slots.substring(Math.min(DRAFT_FROM, slots.length()));
            if (day.indexOf('0') >= 0 || day.indexOf('3') >= 0) return true;
        }
        return false;
    }

    static LocalDate latestDay(Data d) {
        if (d == null || d.days.isEmpty()) return null;
        return java.util.Collections.max(d.days.keySet());
    }

    static boolean currentData(Data d, long now) {
        if (d == null) return false;
        if (d.none) return noneFresh(d, now);
        LocalDate today = today(now);
        return tells(d, today) || tells(d, today.plusDays(1));
    }

    /** The file says something about this day, for at least one queue. */
    static boolean tells(Data d, LocalDate day) {
        Map<String, String> groups = d.days.get(day);
        if (groups != null) for (String slots : groups.values()) if (count(slots, '2') < 48) return true;
        return false;
    }

    /** The stored file of this region has not been renewed for longer than its source ever pauses. */
    static boolean quietSource(Data d, Region r, long now) {
        return d != null && r != null && r.quietLimit > 0 && d.sourceTime > 0 && now - d.sourceTime >= r.quietLimit;
    }

    /** Nothing more to ask: a current schedule from a source that is still working. */
    static boolean settled(Data d, Region r, long now) {
        return currentData(d, now) && !quietSource(d, r, now);
    }

    /**
     * Two sources of one region, both with a current schedule. In the evening an oblenergo may show tomorrow
     * alone: such a file never takes today away. Then the first one wins while it is known to work; otherwise
     * the later change of the oblenergo does, and of equal schedules the file renewed later. Files of the
     * same source are never compared: an earlier time there is a genuine correction.
     */
    static boolean preferSource(Data candidate, Data cached, Region r, String url, long now) {
        if (r == null || !currentData(cached, now)) return true;
        boolean today = candidate.none || tells(candidate, today(now));
        if (today != (cached.none || tells(cached, today(now)))) return today;
        if (r.twins()) return preferTwin(candidate, cached);
        boolean first = url.equals(r.urls[0]) && !quietSource(candidate, r, now);
        if (first && r.quietLimit > 0) return true;
        if (!dated(candidate, cached) || candidate.days.equals(cached.days)) return first || candidate.sourceTime > cached.sourceTime;
        if (candidate.updated != cached.updated) return candidate.updated > cached.updated;
        // one publication read by two archives: where they differ, the first one knows more
        return r.quietLimit <= 0 ? first : candidate.sourceTime > cached.sourceTime;
    }

    /** Both files say when the oblenergo changed its schedule. */
    private static boolean dated(Data one, Data other) {
        return one.updated > 0 && other.updated > 0;
    }

    /**
     * Twins read one site at their own times: the later change of the oblenergo is the truth, and of one change the
     * later look at it, whichever archive it is. The order is the same from both sides, so they never take turns.
     */
    private static boolean preferTwin(Data candidate, Data cached) {
        if (!candidate.hash.isEmpty() && candidate.hash.equals(cached.hash) && candidate.noticeHash.equals(cached.noticeHash)) return true;
        if (dated(candidate, cached) && candidate.updated != cached.updated) return candidate.updated > cached.updated;
        return candidate.sourceTime > cached.sourceTime;
    }

    /**
     * `before` as the archive of `after` would have shown it: two archives of one publication differ in details,
     * and that is no change of the oblenergo. Days `before` did not tell of stay new.
     */
    static Data sameOutages(Data before, Data after) {
        Data out = new Data();
        out.none = before.none && after.none;
        out.sourceTime = before.sourceTime;
        out.updated = before.updated;
        out.days = new HashMap<>(before.days);
        for (Map.Entry<LocalDate, Map<String, String>> day : after.days.entrySet()) {
            if (before.none || tells(before, day.getKey())) out.days.put(day.getKey(), day.getValue());
        }
        return out;
    }

    /** When the notice stood on the site: a later file than the schedule's may have brought it. */
    static long noticeTime(Data d) {
        return d.noticeTime > 0 ? d.noticeTime : d.sourceTime;
    }

    /** The notice of a later file that had no schedule of its own, collected at `time`. */
    static void laterNotice(Data d, String notice, long time) {
        if (notice.isEmpty()) return;
        d.notice = notice;
        d.noticeTime = time;
    }

    static boolean preferData(Data candidate, Data cached, long now) {
        if (cached == null) return true;
        if (currentData(candidate, now)) return true;
        if (currentData(cached, now)) return false;
        LocalDate a = latestDay(candidate);
        LocalDate b = latestDay(cached);
        return a != null && (b == null || !a.isBefore(b));
    }

    /**
     * "17.10": the last day before `today` the source has a schedule for, empty when it has none. A
     * schedule of today or tomorrow is not "the last one": it is on the screen as its own day.
     */
    public static String lastScheduleDay(Data d, LocalDate today) {
        LocalDate last = latestDay(d);
        return last == null || !last.isBefore(today) ? ""
                : shortDate(last);
    }

    /** What to say about a day without a schedule: a queue the region does not have is not "no schedule yet". */
    static String missingSchedule(Data d, String group, LocalDate today) {
        if (d == null) return FIRST_CHECK_FAILED;
        boolean absent = !d.none && !d.groups.isEmpty() && !d.groups.contains(group);
        if (absent) return "Черги " + queue(group) + " немає в останньому графіку області. Перевірте чергу в налаштуваннях.";
        LocalDate latest = latestDay(d);
        if (latest != null && latest.isAfter(today)) return "Графіка на сьогодні немає.";  // a later day is published
        String last = lastScheduleDay(d, today);
        return last.isEmpty() ? "Нового графіка немає." : "Нового графіка немає · останній був " + last + ".";
    }

    /** Whether a chosen queue stays chosen once the region's list is known; `saved`: the place's own. */
    static boolean queueOffered(String group, List<String> groups, String saved) {
        return group.isEmpty() || groups.contains(group) || group.equals(saved);
    }

    private static void readDays(JSONObject days, Data d, Set<String> groups) throws BadFile, JSONException {
        if (days.length() > MAX_DAYS) throw new BadFile("too many days");
        for (Iterator<String> it = days.keys(); it.hasNext(); ) {
            String key = it.next();
            if (!key.matches("\\d{6,12}")) throw new BadFile("bad day " + key);
            LocalDate date = Instant.ofEpochSecond(Long.parseLong(key)).atZone(KYIV).toLocalDate();
            JSONObject gs = days.getJSONObject(key);
            Map<String, String> m = new HashMap<>();
            for (Iterator<String> g = gs.keys(); g.hasNext(); ) {
                String group = g.next();
                if (!group.matches(GROUP_NAME)) throw new BadFile("bad group " + group);
                m.put(group, hours(gs.getJSONObject(group)));
                groups.add(group);
            }
            d.days.put(date, m);
        }
    }

    /** No outages published: the queues still come from the preset, for the setup screen. */
    private static void presetGroups(JSONObject file, Set<String> groups) {
        JSONObject preset = file.optJSONObject(PRESET);
        JSONObject names = preset == null ? null : preset.optJSONObject(SCH_NAMES);
        if (names == null) return;
        for (Iterator<String> g = names.keys(); g.hasNext(); ) {
            String group = g.next();
            if (group.matches(GROUP_NAME)) groups.add(group);
        }
    }

    /** When the oblenergo last changed the schedule, 0 when unknown. */
    private static long updatedAt(String up) {
        for (DateTimeFormatter f : UPDATE_FORMATS) {
            try {
                return LocalDateTime.parse(up, f).atZone(KYIV).toEpochSecond();
            } catch (java.time.format.DateTimeParseException ignored) {
                // try the other format
            }
        }
        return 0;
    }

    /** Hours "1".."24" (or "0".."23") of yes/no/first/second/maybe/mfirst/msecond as 48 slots. */
    static String hours(JSONObject h) {
        boolean zero = h.has("0");
        StringBuilder b = new StringBuilder(48);
        for (int hour = 0; hour < 24; hour++) {
            String v = h.optString(String.valueOf(zero ? hour : hour + 1), "unknown");
            switch (v) {
                case "yes": b.append("11"); break;
                case "no": b.append("00"); break;
                case "first": b.append("01"); break;
                case "second": b.append("10"); break;
                case "maybe": b.append("33"); break;
                case "mfirst": b.append("31"); break;
                case "msecond": b.append("13"); break;
                default: b.append("22");
            }
        }
        return b.toString();
    }

    /** "GPV1.1" -> "1.1" */
    public static String queue(String group) {
        return group.replaceFirst("^GPV", "");
    }

    // ---- places and timelines --------------------------------------------------

    /** A place the user follows: their own name for it, a region and a queue. */
    public static final class Place {
        public String id = "";
        public String name = "";
        public String region = "";
        public String group = "";
    }

    /** The same queue of the same region: its saved schedules still describe this place. */
    public static boolean sameQueue(Place a, Place b) {
        return a.region.equals(b.region) && a.group.equals(b.group);
    }

    /**
     * The place that already follows this queue of this region, or null. `before` is the place being
     * edited: it never clashes with itself, and one saved twice by an older version can still be renamed.
     */
    public static Place duplicateOf(List<Place> places, Place candidate, Place before) {
        if (before != null && sameQueue(before, candidate)) return null;
        for (Place p : places) if (sameQueue(p, candidate) && (before == null || !p.id.equals(before.id))) return p;
        return null;
    }

    /** "Черга 3.1, Київська область, уже додана як «Дім»." */
    public static String duplicateMessage(Place existing) {
        Region r = region(existing.region);
        return QUEUE_WORD + queue(existing.group) + (r == null ? "" : ", " + r.name) + ", уже додана як «" + existing.name + "».";
    }

    /** A place the person left without a name is called by its queue. */
    public static boolean autoNamed(Place p) {
        return p.name.equals(queueName(p.group));
    }

    private static String queueName(String group) {
        return QUEUE_WORD + queue(group);
    }

    /** The name to save: what was typed; a name taken from the old queue follows the new one. */
    public static String placeName(String typed, Place before, String group) {
        String name = typed.trim();
        if (name.isEmpty()) return queueName(group);
        return before != null && autoNamed(before) && name.equals(before.name) ? queueName(group) : name;
    }

    /** "Дім · черга 3.2"; a place called by its queue says it once. */
    public static String withQueue(Place p, String shownName) {
        String suffix = QUEUE_WORD.toLowerCase(Locale.ROOT) + queue(p.group);
        return autoNamed(p) || shownName.endsWith(BREAK + suffix) ? shownName : named(shownName, suffix);
    }

    static String placeLabel(Place place, List<Place> places) {
        boolean duplicate = false;
        for (Place other : places) {
            if (place.id.equals(other.id) || !place.name.equals(other.name)) continue;
            duplicate = true;
            if (place.region.equals(other.region)) return withQueue(place, named(place.name, shortRegion(place.region)));
        }
        return duplicate ? named(place.name, shortRegion(place.region)) : place.name;
    }

    private static String shortRegion(String id) {
        Region r = region(id);
        return r == null ? "" : r.name.replaceFirst("^Місто ", "").replace(" область", " обл.");
    }

    /** The reminders already shown, without those of one place. */
    static java.util.Set<String> firedWithout(java.util.Set<String> fired, String place) {
        java.util.Set<String> out = new java.util.HashSet<>(fired);
        out.removeIf(key -> key.startsWith(place + "|"));
        return out;
    }

    /** The 48 slots of a day, or null while it is not published. */
    public static String day(Data d, String group, LocalDate date) {
        if (d == null) return null;
        if (d.none) {
            LocalDate published = d.sourceTime > 0 ? today(d.sourceTime) : null;
            return published != null && !date.isBefore(published) && date.atStartOfDay(KYIV).toEpochSecond() <= d.sourceTime + 48 * 3600L ? repeat('1', 48) : null;
        }
        Map<String, String> m = d.days.get(date);
        String slots = m == null ? null : m.get(group);
        // a day of nothing but unknown statuses says nothing: it is not published, not "0 % of power"
        return slots == null || count(slots, '2') == slots.length() ? null : withoutSkipped(slots, date);
    }

    /** The hour the spring clock skips has no light and no outage of its own: it goes on as the half hour before. */
    private static String withoutSkipped(String slots, LocalDate date) {
        if (dayMinutes(date) >= 24 * 60) return slots;
        char[] real = slots.toCharArray();
        for (int i = 1; i < real.length; i++) if (slotMinutes(date, i) == 0) real[i] = real[i - 1];
        return new String(real);
    }

    public static String timeline(Data d, String group, LocalDate today) {
        String a = day(d, group, today);
        String b = day(d, group, today.plusDays(1));
        return (a != null ? a : repeat('2', 48)) + (b != null ? b : repeat('2', 48));
    }

    static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) b.append(c);
        return b.toString();
    }

    static ZonedDateTime z(long t) {
        return Instant.ofEpochSecond(t).atZone(KYIV);
    }

    public static LocalDate today(long now) {
        return z(now).toLocalDate();
    }

    /** Slot of t in the timeline that starts at base, or -1 before it. */
    public static int index(LocalDate base, long t) {
        ZonedDateTime z = z(t);
        long days = ChronoUnit.DAYS.between(base, z.toLocalDate());
        if (days < 0) return -1;
        return (int) Math.min(Integer.MAX_VALUE, days * 48 + z.getHour() * 2 + (z.getMinute() >= 30 ? 1 : 0));
    }

    /** Wall-clock start of a slot (DST days keep their slots on the clock). */
    public static long slotStart(LocalDate base, int idx) {
        LocalDateTime local = base.plusDays(idx / 48).atTime((idx % 48) / 2, (idx % 2) * 30);
        java.util.List<java.time.ZoneOffset> offsets = KYIV.getRules().getValidOffsets(local);
        // There is no event at a wall-clock time skipped by the spring transition.
        return offsets.isEmpty() ? -1 : local.atOffset(offsets.get(0)).toEpochSecond();
    }

    private static final class ClockChange {
        final long time;
        final char state;

        ClockChange(long time, char state) {
            this.time = time;
            this.state = state;
        }
    }

    private static char slotAt(String slots, LocalDate base, long at) {
        int slot = index(base, at);
        return slot >= 0 && slot < slots.length() ? slots.charAt(slot) : '2';
    }

    private static long nextHalfHour(long now) {
        ZonedDateTime local = z(now);
        return now + HALF_HOUR_S - (local.getMinute() % 30) * 60L - local.getSecond();
    }

    /** Walk real half-hours, skipping the spring gap and reading the autumn hour twice. */
    private static List<ClockChange> clockChanges(String tl, LocalDate base, long now) {
        List<ClockChange> out = new ArrayList<>();
        char previous = slotAt(tl, base, now);
        if (previous == '2') return out;
        for (long at = nextHalfHour(now); ; at += HALF_HOUR_S) {
            char next = slotAt(tl, base, at);
            if (next == '2') return out;
            if (next != previous) out.add(new ClockChange(at, next));
            previous = next;
        }
    }

    // ---- the oblenergo's notice -----------------------------------------------------

    static final int NOTICE_UNTOLD = -1;  // the source carries no notices of the oblenergo
    public static final int NOTICE_NONE = 0;
    /** Any other notice: stabilisation outages are announced almost every day. */
    public static final int NOTICE_CALM = 1;
    /** The notice says emergency outages are on somewhere in the region: the schedule may not hold. */
    public static final int NOTICE_EMERGENCY = 2;
    static final int NOTICE_MAX = 1200;

    /** The text as the oblenergo wrote it, without control characters, empty lines or runs of spaces. */
    static String cleanNotice(String raw) {
        List<String> lines = new ArrayList<>();
        for (String line : raw.replace('\r', '\n').split("\n")) {
            String words = line.replaceAll("[\\p{Cntrl}&&[^\n]]", " ").replaceAll("\\s+", " ").trim();
            if (!words.isEmpty()) lines.add(words);
        }
        String out = String.join("\n", lines);
        if (out.length() <= NOTICE_MAX) return out;
        int cut = out.lastIndexOf(" ", NOTICE_MAX);
        return out.substring(0, cut > 0 ? cut : NOTICE_MAX) + "…";
    }

    // Plain word checks, no regular expressions: Android's Pattern refuses CANON_EQ, which these would need.
    private static final List<String> EMERGENCY = Arrays.asList("екстрен", "аварійн");
    private static final List<String> OUTAGE = Arrays.asList("відключен", "вимкнен", "знеструмлен");
    /** Words that make a sentence about emergency outages say they are not on now. */
    private static final List<String> NOT_ON = Arrays.asList("уникн", "запобіг", "не допуст", "скасов", "скасувал", "відмін", "припин",
            "завершен", "завершил", "можуть", "може бути", "можлив", "ймовірн", "загроз", "у разі", "в разі",
            "нема", "відсутн", "не буде", "не очікуєт");
    /** "не діють", "не застосовуються": after "не" these say the outages are not applied. */
    private static final List<String> APPLIED = Arrays.asList("діють", "діє", "застосов", "запровадж", "введ", "вводит");

    private static boolean startsWithAny(String word, List<String> stems) {
        for (String stem : stems) if (word.startsWith(stem)) return true;
        return false;
    }

    /** One sentence, lower case: "екстрені відключення" stands in it, and nothing says they are off. */
    static boolean emergencyOn(String sentence) {
        String[] words = sentence.split("[^\\p{L}'-]+");
        boolean named = false;
        for (int i = 0; i + 1 < words.length; i++) {
            if (startsWithAny(words[i], EMERGENCY) && startsWithAny(words[i + 1], OUTAGE)) named = true;
            if (words[i].equals("не") && startsWithAny(words[i + 1], APPLIED)) return false;
        }
        if (!named) return false;
        for (String word : NOT_ON) if (sentence.contains(word)) return false;
        return true;
    }

    /** Emergency only when a sentence says emergency outages are on, never for "to avoid emergency outages". */
    public static int noticeLevel(String text) {
        if (text == null || text.isEmpty()) return NOTICE_NONE;
        for (String sentence : text.toLowerCase(Locale.ROOT).replace('ʼ', '\'').split("[.!?;\n]+")) {
            if (emergencyOn(sentence)) return NOTICE_EMERGENCY;
        }
        return NOTICE_CALM;
    }

    static boolean dtek(String region) {
        return DTEK.contains(region);
    }

    static String noticeSource(String region) {
        return dtek(region) ? "ДТЕК" : "обленерго";
    }

    /** "Екстрені відключення в області": the line under the places, for the region of the chosen one. */
    public static String noticeTitle(String text, String region) {
        if (noticeLevel(text) == NOTICE_EMERGENCY) return emergencyTitle(region);
        if (text.toLowerCase(Locale.ROOT).contains("стабілізаційн")) return "Стабілізаційні відключення";
        return "Повідомлення " + noticeSource(region);
    }

    /** What emergency outages mean for the schedule under the line; nothing for the other notices. */
    public static String noticeMeaning(String text) {
        return noticeLevel(text) == NOTICE_EMERGENCY ? "Графік може не діяти" : "";
    }

    static String emergencyTitle(String region) {
        return "kyiv".equals(region) ? "Екстрені відключення в місті" : "Екстрені відключення в області";
    }

    /** The level in one word, for the chip of the panel. */
    public static String noticeChip(String text) {
        if (noticeLevel(text) == NOTICE_EMERGENCY) return "Екстрені";
        return text.toLowerCase(Locale.ROOT).contains("стабілізаційн") ? "Стабілізаційні" : "Повідомлення";
    }

    /** "Київська область · станом на 19:26": the text was on the site then. */
    public static String noticeWhere(String region, long asOf, long now) {
        Region r = region(region);
        String name = r == null ? "" : r.name;
        if (asOf <= 0) return name;
        String when = dayDiff(asOf, now) == 0 ? hm(asOf) : shortDate(today(asOf)) + ", " + hm(asOf);
        return name + " · станом на " + when;
    }

    /** The page of the oblenergo where the notice stands; the city of Kyiv is served by DTEK too. */
    public static String noticeSite(String region) {
        if ("kyiv".equals(region)) return "https://www.dtek-kem.com.ua/ua/shutdowns";
        Region r = region(region);
        return r == null ? "" : r.dso;
    }

    // ---- time words ------------------------------------------------------------

    public static String hm(long t) {
        ZonedDateTime z = z(t);
        return twoDigits(z.getHour(), z.getMinute());
    }

    static long dayDiff(long from, long to) {
        return ChronoUnit.DAYS.between(z(from).toLocalDate(), z(to).toLocalDate());
    }

    /** "1 год 05 хв", "42 хв", "1 день 3 год": a span of at least a minute, see comingIn and goingOn. */
    public static String waitText(long s) {
        long d = s / 86400;
        long h = (s % 86400) / 3600;
        if (d > 0) return days(d) + (h > 0 ? " " + h + " год" : "");
        return hoursAndMinutes(s);
    }

    private static String hoursAndMinutes(long s) {
        long h = s / 3600;
        long m = (s % 3600) / 60;
        return h > 0 ? String.format(Locale.ROOT, "%d год %02d хв", h, m) : m + " хв";
    }

    private static String days(long d) {
        long tens = d % 100;
        long ones = d % 10;
        if (tens >= 11 && tens <= 14) return d + " днів";
        if (ones == 1) return d + " день";
        return d + (ones >= 2 && ones <= 4 ? " дні" : " днів");
    }

    /** How soon: "через 15 хв", and under a minute "менш ніж за хвилину". */
    static String comingIn(long s) {
        if (s < 60) return "менш ніж за хвилину";
        return "через " + (s < 48 * 3600L ? hoursAndMinutes(s) : waitText(s));
    }

    /** How long so far: "уже 15 хв", and under a minute "щойно". */
    static String goingOn(long s) {
        return s < 60 ? "щойно" : "уже " + waitText(s);
    }

    /** The end of a day as a clock. */
    static final String MIDNIGHT = "24:00";
    private static final String DAY_START = "00:00";
    static final String NO_POWER = "без світла ";

    /** The end of an interval; a smaller clock after its start already means the next day. */
    public static String until(long t, long now) {
        long d = dayDiff(now, t);
        if (d == 1 && hm(t).equals(DAY_START)) return MIDNIGHT;
        return hm(t);
    }

    public static boolean quiet(long t) {
        int h = z(t).getHour();
        return h >= QUIET_FROM_H || h < QUIET_TO_H;
    }

    /** "графік опубліковано сьогодні о 07:10", "… вчора о 20:25", "… 27.10 о 07:10" */
    public static String updated(long updated, long now) {
        if (updated <= 0) return "";
        return "графік опубліковано " + dayWord(updated, now) + " о " + hm(updated);
    }

    private static final String TODAY_WORD = "сьогодні";
    private static final String TOMORROW_WORD = "завтра";
    private static final String TOMORROW_SUFFIX = " " + TOMORROW_WORD;

    static String dayWord(long t, long now) {
        long d = dayDiff(t, now);
        if (d == 0) return TODAY_WORD;
        if (d == 1) return "вчора";
        return shortDate(today(t));
    }

    // ---- now -------------------------------------------------------------------

    public static final class Now {
        public int state = UNKNOWN;
        public String title = "";
        public String big = "";
        public String hint = "";
        public String hintIn = "";
        public String then = "";
        public String since = "";
        public String already = "";
        public boolean soon;
        public long change;
        public long knownUntil;
        long resumes;
        public int next = UNKNOWN;
        public boolean tomorrow;
        public String changeClock = "";
        public String endDetail = "";
        boolean outageToMidnight;  // data ends at midnight, restoration is unconfirmed
        boolean endUnpublished;  // what follows the event lasts to a midnight after which nothing is published
        long confirmedEnd;  // next definite interval, bounded by the opposite state on both sides
        /** When the state now on began, as far as the saved schedules know (seconds); 0 if unknown. */
        public long started;
        /** A possible window that follows an outage: it can only bring power back. */
        public boolean afterOff;
        /** Today is known to its end and tomorrow is not published. */
        public boolean dayEnd;
        boolean currentGap;
        boolean clearAllDay;
    }

    static int state(char slot) {
        switch (slot) {
            case '1': return ON;
            case '0': return OFF;
            case '3': return MAYBE;
            default: return UNKNOWN;
        }
    }

    static String title(int state) {
        switch (state) {
            case ON: return "Світло є";
            case OFF: return "Світла немає";
            case MAYBE: return possibleTitle(false);
            default: return NO_SCHEDULE;
        }
    }

    /** "без світла", "світло", "можливе вимкнення": what comes after a change. */
    private static String coming(char previous, char next) {
        if (next == '3') return possible(possibleRestoration(previous));
        return next == '1' ? "світло" : "без світла";
    }

    public static Now now(String tl, LocalDate base, long now, boolean none) {
        return now(tl, base, now, none, null);
    }

    public static Now now(String tl, LocalDate base, long now, boolean none, String yesterday) {
        Map<LocalDate, String> history = new HashMap<>();
        if (yesterday != null) history.put(base.minusDays(1), yesterday);
        return nowWithHistory(tl, base, now, none, history);
    }

    public static Now nowWithHistory(String tl, LocalDate base, long now, boolean none,
                                     Map<LocalDate, String> history) {
        Now n = new Now();
        int cur = index(base, now);
        char c = cur >= 0 && cur < tl.length() ? tl.charAt(cur) : '2';
        n.state = state(c);
        char previous = n.state == UNKNOWN ? '2' : began(n, tl, base, now, c, history);
        n.afterOff = c == '3' && possibleRestoration(previous);
        n.title = n.state == MAYBE ? possibleTitle(n.afterOff) : title(n.state);
        if (n.state == UNKNOWN) {
            unknownNow(n, tl, base, cur, now);
        } else if (none) {
            n.big = NO_OUTAGES;
            n.hint = "Вимкнень за графіком не заплановано";
            n.clearAllDay = clearDay(tl, cur);
            n.dayEnd = endsAtUnpublishedMidnight(tl, base, cur, slotStart(base, (cur / 48 + 1) * 48));
        } else {
            List<ClockChange> ch = clockChanges(tl, base, now);
            if (ch.isEmpty()) steady(n, tl, cur, c, base, now);
            else changing(n, tl, ch, c, base, now);
        }
        if (n.state != UNKNOWN) since(n, base, now);
        return n;
    }

    private static void unknownNow(Now n, String tl, LocalDate base, int cur, long now) {
        int first = cur / 48 * 48;
        int last = Math.min(first + 48, tl.length());
        if (cur < 0 || cur >= tl.length() || widgetTomorrowMissing(tl.substring(first, last))) {
            n.big = NOT_PUBLISHED;
            n.hint = "Щойно обленерго його оприлюднить, він з'явиться тут";
            return;
        }
        n.currentGap = true;
        n.title = NO_DATA;
        n.hint = GAP_NOW;
        n.resumes = knownAfter(tl, base, nextHalfHour(now));
        if (n.resumes > 0) n.big = "до " + until(n.resumes, now);
        n.tomorrow = n.resumes > 0 && dayDiff(now, n.resumes) > 0 && !hm(n.resumes).equals(DAY_START);
    }

    static String intervalTitle(String day, int from, LocalDate date, Map<LocalDate, String> history) {
        char slot = day.charAt(from);
        if (slot == '3') return possibleTitle(possibleRestoration(before(day, from, slot, history, date)));
        return title(state(slot));
    }

    /** The slot before this state began, as far as the saved schedules know; '2' if unknown. */
    private static char before(String tl, int cur, char c, Map<LocalDate, String> history, LocalDate base) {
        int i = cur;
        while (i > 0 && tl.charAt(i - 1) == c) i--;
        if (i > 0) return tl.charAt(i - 1);
        if (history.isEmpty()) return '2';
        for (int back = 1; back <= HISTORY_DAYS; back++) {
            String slots = history.get(base.minusDays(back));
            if (slots == null || slots.length() != 48) return '2';
            int j = 48;
            while (j > 0 && slots.charAt(j - 1) == c) j--;
            if (j > 0) return slots.charAt(j - 1);
        }
        return '2';
    }

    /**
     * Back through the contiguous saved schedules to where this state began, as far as they are known: the
     * moment goes to n.started, the state before it is returned; '2': not known.
     */
    private static char began(Now n, String tl, LocalDate base, long now, char c, Map<LocalDate, String> history) {
        long at = nextHalfHour(now) - HALF_HOUR_S;
        LocalDate day = today(now);
        String slots = savedDay(tl, base, day, history);
        char previous = c;
        for (int back = 0; previous == c && slots != null && back <= HISTORY_DAYS; back++) {
            at = runStart(slots, day, at, c);
            if (at > slotStart(day, 0)) {
                previous = slots.charAt(index(day, at - HALF_HOUR_S));
            } else {
                day = day.minusDays(1);
                slots = savedDay(tl, base, day, history);
            }
        }
        n.started = at;
        return previous == c ? '2' : previous;
    }

    /** The earliest moment of the day from which it stays in this state until `at`. A day of a clock change
     *  is walked in real half hours: its wall clock skips an hour or shows it twice. */
    private static long runStart(String slots, LocalDate day, long at, char c) {
        long midnight = slotStart(day, 0);
        if (slotStart(day, 48) - midnight == 24 * 3600L) {
            int i = index(day, at);
            while (i > 0 && slots.charAt(i - 1) == c) i--;
            return slotStart(day, i);
        }
        long start = at;
        while (start > midnight && slots.charAt(index(day, start - HALF_HOUR_S)) == c) start -= HALF_HOUR_S;
        return start;
    }

    /** The 48 slots of a day of the timeline or of the history; null when it is not known. */
    private static String savedDay(String tl, LocalDate base, LocalDate day, Map<LocalDate, String> history) {
        if (day.isBefore(base)) {
            String slots = history.get(day);
            return slots == null || slots.length() != 48 ? null : slots;
        }
        int first = (int) ChronoUnit.DAYS.between(base, day) * 48;
        String slots = tl.substring(Math.min(first, tl.length()), Math.min(first + 48, tl.length()));
        return slots + repeat('2', 48 - slots.length());
    }

    private static void since(Now n, LocalDate base, long now) {
        LocalDate date = z(n.started).toLocalDate();
        String suffix = "";
        if (date.equals(base.minusDays(1))) suffix = " учора";
        else if (date.isBefore(base)) suffix = " " + shortDate(date)
                + (date.getYear() == base.getYear() ? "" : "." + date.getYear());
        n.since = "з " + hm(n.started) + suffix;
        n.already = goingOn(now - n.started);
    }

    /** No change while the data lasts: either tomorrow is not published yet, or nothing changes. */
    private static void steady(Now n, String tl, int cur, char c, LocalDate base, long now) {
        long end = publishedUntil(tl, base, now);
        if (endsAtUnpublishedMidnight(tl, base, cur, end)) {
            n.big = TO_DAY_END;
            n.hint = TOMORROW_UNPUBLISHED;
            n.dayEnd = true;
        } else if (index(base, end) < tl.length()) {
            n.knownUntil = end;
            n.tomorrow = dayDiff(now, end) > 0 && !hm(end).equals(DAY_START);
            n.big = "до " + until(end, now);
            n.hint = GAP;
        } else if (c == '1') {
            n.big = NO_OUTAGES;
            n.clearAllDay = clearDay(tl, cur);
            n.hint = (n.clearAllDay ? BOTH_DAYS : THROUGH_TOMORROW) + " вимкнень немає";
        } else {
            n.big = "понад добу";
            n.hint = "За графіком і завтра";
        }
    }

    private static boolean clearDay(String timeline, int slot) {
        int first = slot / 48 * 48;
        String day = timeline.substring(first, Math.min(timeline.length(), first + 48));
        return day.indexOf('0') < 0 && day.indexOf('3') < 0 && day.indexOf('2') < 0;
    }

    private static void changing(Now n, String tl, List<ClockChange> ch, char c, LocalDate base, long now) {
        long change = ch.get(0).time;
        char next = ch.get(0).state;
        n.change = change;
        n.tomorrow = dayDiff(now, change) > 0 && !hm(change).equals(DAY_START);
        n.changeClock = until(change, now).equals(MIDNIGHT) ? MIDNIGHT : hm(change);
        n.next = state(next);
        n.big = "до " + until(change, now);
        n.soon = change - now <= SOON_S;
        if (ch.size() > 1) {
            long end = ch.get(1).time;
            n.endDetail = "до " + endAfter(end);
            if ((c == '1' || c == '0') && next != '3' && ch.get(1).state == c) n.confirmedEnd = end;
        } else {
            toDataMidnight(n, tl, base);
        }
        if (ch.size() > 1 || next != '1') {  // "потім світло" with no end tells nothing new
            n.then = "потім " + coming(c, next) + (n.endDetail.isEmpty() ? "" : " " + n.endDetail);
        }
        // the clock first, how long in brackets: "Вимкнуть о 22:30", "(через 1 год 44 хв)"
        String at = until(change, now);
        String when = n.tomorrow ? " завтра о " + hm(change) : " о " + at;
        n.hint = event(n) + when;
        n.hintIn = "(" + comingIn(change - now) + ")";
    }

    /** The end of what follows an event: its clock, a midnight as 24:00; the day is never named (2026-12-13). */
    static String endAfter(long end) {
        return hm(end).equals(DAY_START) ? MIDNIGHT : hm(end);
    }

    /** No change after the event while the data lasts: what follows lasts to the data's midnight, today's or tomorrow's. */
    private static void toDataMidnight(Now n, String tl, LocalDate base) {
        int start = index(base, n.change);
        long end = publishedUntil(tl, base, n.change);
        if (end <= n.change || !hm(end).equals(DAY_START)) return;
        n.endDetail = "до " + endAfter(end);
        n.endUnpublished = endsAtUnpublishedMidnight(tl, base, start, end);
        n.outageToMidnight = n.endUnpublished && n.state == ON && n.next == OFF;
    }

    private static boolean endsAtUnpublishedMidnight(String tl, LocalDate base, int start, long end) {
        int midnight = (start / 48 + 1) * 48;
        if (end != slotStart(base, midnight)) return false;
        return midnight == 48 && tl.length() == 48
                || midnight < tl.length() && widgetTomorrowMissing(tl.substring(midnight, Math.min(midnight + 48, tl.length())));
    }

    // ---- day lists -------------------------------------------------------------

    public static final class Outage {
        public static final int PAST = 0;
        public static final int NOW = 1;
        public static final int LATER = 2;
        public String label = "";
        public String length = "";
        public int when;
        public boolean maybe;
        public int from;
        public int to;  // slots, end excluded
    }

    /** "07:30". */
    private static String twoDigits(int hour, int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    }

    static String clock(int slot) {
        return slot >= 48 ? MIDNIGHT : twoDigits(slot / 2, (slot % 2) * 30);
    }

    static String length(int halves) {
        if (halves % 2 == 0) return halves / 2 + " год";
        return halves / 2 > 0 ? halves / 2 + " год 30 хв" : "30 хв";
    }

    /** Outages (and possible outages) of one day; cur = the slot of now in it, -1 for another day. */
    public static List<Outage> outages(String day, int cur) {
        return outages(day, cur, null);
    }

    static List<Outage> outages(String day, int cur, LocalDate date) {
        List<Outage> out = new ArrayList<>();
        if (day == null) return out;
        int i = 0;
        while (i < day.length()) {
            char c = day.charAt(i);
            int j = i;
            while (j < day.length() && day.charAt(j) == c) j++;
            if (c == '0' || c == '3') out.add(outage(i, j, c == '3', cur, date));
            i = j;
        }
        return out;
    }

    private static Outage outage(int from, int to, boolean maybe, int cur, LocalDate date) {
        Outage o = new Outage();
        o.from = from;
        o.to = to;
        o.maybe = maybe;
        o.label = clock(from) + RANGE_SPACED + clock(to);
        o.length = hoursMinutes(intervalMinutes(date, from, to));
        if (cur >= to) o.when = Outage.PAST;
        else if (cur >= from) o.when = Outage.NOW;
        else o.when = Outage.LATER;  // also another day (cur = -1)
        return o;
    }

    public static String dayTotal(String day) {
        if (day == null) return NOT_PUBLISHED;
        int off = 0;
        for (int i = 0; i < day.length(); i++) if (day.charAt(i) == '0') off++;
        if (off == 0) return NO_OUTAGES;
        return NO_POWER + length(off);
    }

    static final int HISTORY_DAYS = 31;
    private static final String OF_LIGHT = " світла";
    private static final String LIGHT_SHARE = OF_LIGHT + " · ";
    /** The last line of a shared picture: where the app comes from. */
    public static final String SHARE_SIGNATURE = "Світлячок · abovsh.github.io/svitlyachok";

    /**
     * "очікується 18 год світла · 75%": the positive side of a day, as a share of all 24 hours;
     * "очікується", so nobody reads the schedule as a record of what happened.
     */
    public static String dayLight(String day) {
        if (day == null) return NOT_PUBLISHED;
        int on = count(day, '1');
        if (on == day.length()) return NO_OUTAGES;
        return "очікується " + length(on) + LIGHT_SHARE + Math.round(on * 100f / day.length()) + "%";
    }

    private static int count(String day, char c) {
        int n = 0;
        for (int i = 0; i < day.length(); i++) if (day.charAt(i) == c) n++;
        return n;
    }

    /** One day of the statistics, in half hours; `known` is false when no schedule was seen. */
    public static final class DayStat {
        public LocalDate date;
        public boolean known;
        public int on;
        public int off;
        public int maybe;
    }

    /**
     * The schedules the phone has seen, by day: the latest one of each day is kept, from a month
     * ago to tomorrow. The sources publish only today and tomorrow, so this is the only history.
     */
    public static Map<LocalDate, String> remember(Map<LocalDate, String> hist, LocalDate date, String slots, LocalDate today) {
        Map<LocalDate, String> out = new HashMap<>();
        LocalDate oldest = today.minusDays(HISTORY_DAYS - 1L);
        LocalDate newest = today.plusDays(1);
        for (Map.Entry<LocalDate, String> e : hist.entrySet()) {
            if (!e.getKey().isBefore(oldest) && !e.getKey().isAfter(newest)) out.put(e.getKey(), e.getValue());
        }
        if (slots != null && slots.length() == 48 && !date.isBefore(oldest) && !date.isAfter(newest)) out.put(date, slots);
        return out;
    }

    /** The last `days` days up to today (a month at most), oldest first. */
    public static List<DayStat> window(Map<LocalDate, String> hist, LocalDate today, int days) {
        int n = Math.min(days, HISTORY_DAYS);
        List<DayStat> out = new ArrayList<>();
        for (int i = n - 1; i >= 0; i--) {
            DayStat d = new DayStat();
            d.date = today.minusDays(i);
            String slots = hist.get(d.date);
            if (slots != null) {
                d.known = true;
                d.on = minutesOf(slots, '1', d.date) / 30;
                d.off = minutesOf(slots, '0', d.date) / 30;
                d.maybe = minutesOf(slots, '3', d.date) / 30;
            }
            out.add(d);
        }
        return out;
    }

    /** Four completed seven-day periods; unknown days never mean zero hours of power. */
    public static final class WeekStat {
        public LocalDate from;
        public LocalDate to;
        public int known;
        public int onMinutes = -1;
        public int onPercent = -1;
        public int possible;
        public List<DayStat> days = new ArrayList<>();
    }

    public static List<WeekStat> fourWeeks(Map<LocalDate, String> history, LocalDate today) {
        List<WeekStat> out = new ArrayList<>();
        List<DayStat> days = window(history, today.minusDays(1), 28);
        for (int i = 0; i < 4; i++) {
            WeekStat w = new WeekStat();
            w.from = days.get(i * 7).date;
            w.to = days.get(i * 7 + 6).date;
            for (DayStat d : days.subList(i * 7, i * 7 + 7)) {
                if (statFull(d)) {
                    w.days.add(d); w.possible += d.maybe;
                }
            }
            w.known = w.days.size();
            w.onMinutes = statAverageMinutes(w.days, ON);
            w.onPercent = statShare(w.days, ON);
            out.add(w);
        }
        return out;
    }

    /** Minutes of power gained per day vs the previous week; no claim on incomplete data. */
    public static int weekChange(List<WeekStat> weeks) {
        if (weeks.size() < 2) return Integer.MIN_VALUE;
        WeekStat a = weeks.get(weeks.size() - 2);
        WeekStat b = weeks.get(weeks.size() - 1);
        if (a.known != 7 || b.known != 7 || a.possible > 0 || b.possible > 0) return Integer.MIN_VALUE;
        return b.onMinutes - a.onMinutes;
    }

    /** The gap between day bars: narrower than designed only when a number would otherwise vanish. */
    public static float statGap(float slot, float preferred, float needed, float least) {
        return Math.max(least, Math.min(Math.min(slot * .25f, preferred), slot - needed));
    }

    /** A week with no full day draws an empty frame, which the legend has to name. */
    public static boolean weeksMissData(List<WeekStat> weeks) {
        for (WeekStat w : weeks) if (w.onMinutes < 0) return true;
        return false;
    }

    /** Keep the normal type size: shorten only the long outage state when it needs the room. */
    public static String fittedState(String text, float measured, float available) {
        return text.equals("Світла немає") && measured > available ? OFF_SHORT : text;
    }

    /** A possible state in one word, where its two words would not fit whole. */
    public static String shortState(String text) {
        return text.startsWith("Можлив") ? POSSIBLE_SHORT : text;
    }

    /**
     * The shortcuts on the app icon: {id, short label, long label} for each place in its order, then
     * "share" while there is room among four. No state in them: the launcher may keep one for hours.
     */
    public static final String PLACE_SHORTCUT = "place-";

    public static List<String[]> shortcuts(List<Place> places) {
        List<String[]> out = new ArrayList<>();
        for (Place p : places) {
            String label = placeLabel(p, places);
            out.add(new String[] {PLACE_SHORTCUT + p.id, label, withQueue(p, label)});
        }
        if (!places.isEmpty() && places.size() < 4) out.add(new String[] {"share", "Поділитися", "Поділитися графіком"});
        return out;
    }

    /** Pinned shortcuts of places that no longer exist: they are switched off, not left to open nothing. */
    public static List<String> goneShortcuts(List<String> pinned, List<Place> places) {
        List<String> gone = new ArrayList<>();
        for (String id : pinned) {
            if (!id.startsWith(PLACE_SHORTCUT)) continue;
            boolean found = false;
            for (Place p : places) found |= id.equals(PLACE_SHORTCUT + p.id);
            if (!found) gone.add(id);
        }
        return gone;
    }

    /**
     * The last interval of a day that goes on past midnight: "світло є до 08:00 завтра". Null when the
     * state changes at midnight, the next day is not known, or the state is not a plain on or off.
     */
    public static String carryOver(String day, String next) {
        if (day == null || next == null || day.length() != 48 || next.length() != 48) return null;
        char c = day.charAt(47);
        if ((c != '0' && c != '1') || next.charAt(0) != c) return null;
        int end = barRun(next, 0)[1];
        String what = c == '1' ? "світло є" : "світла немає";
        return end >= 48 ? what + " і весь завтрашній день" : what + TO_SPACED + clock(end) + TOMORROW_SUFFIX;
    }

    /** Why notifications the user asked for will not come, and the settings page that brings them back. */
    public static final class Blocked {
        public final String reason;
        /** The one channel to open, or null: the app's page. */
        public final String channel;

        Blocked(String reason, String channel) {
            this.reason = reason;
            this.channel = channel;
        }
    }

    /**
     * Null when everything asked for can come. appOff: the whole app is off in the phone; the rest:
     * that channel is off. quietWanted: quiet nights are chosen, so the night channel matters.
     */
    public static Blocked blocked(Alerts wanted, boolean appOff, boolean remindOff, boolean quietOff,
            boolean quietWanted, boolean scheduleOff) {
        if (!wanted.any()) return null;
        if (appOff) return new Blocked(BLOCKED_HERE, null);
        List<String[]> off = new ArrayList<>();
        if (remindOff && (wanted.off || wanted.on)) off.add(new String[] {reminderSwitch(wanted), "remind"});
        if (quietOff && quietWanted) off.add(new String[] {"Уночі без звуку", "quiet"});
        if (scheduleOff && wanted.schedule()) off.add(new String[] {"Графік і його зміни", "schedule"});
        if (off.isEmpty()) return null;
        if (off.size() > 1) return new Blocked(BLOCKED_HERE, null);
        return new Blocked("Вимкнено «" + off.get(0)[0] + "» у налаштуваннях телефона", off.get(0)[1]);
    }

    /** The reminder channel by what it brings to this place. */
    private static String reminderSwitch(Alerts wanted) {
        if (wanted.off && wanted.on) return "Перед вимкненням і увімкненням";
        return wanted.off ? "Перед вимкненням" : "Перед увімкненням";
    }

    private static final String BLOCKED_HERE = "Вимкнено в налаштуваннях телефона";

    /** The day's share on a place tile: "50%", the sign with its number. */
    public static String tilePercent(String day) {
        return dayPercent(day);
    }

    /** Only a complete known day has a precise daily percentage; possible outages are not counted as power. */
    public static String dayPercent(String day) {
        return dayPercent(day, null);
    }

    public static String dayPercent(String day, LocalDate date) {
        if (day == null || day.length() != 48 || minutesOf(day, '2', date) > 0) return "—";
        int light = minutesOf(day, '1', date) * 100;
        int total = dayMinutes(date);
        if (minutesOf(day, '3', date) > 0) return "≥" + (light / total) + "%";
        return Math.round((float) light / total) + "%";
    }

    static int dayMinutes(LocalDate date) {
        return date == null ? 24 * 60 : (int) ((slotStart(date, 48) - slotStart(date, 0)) / 60);
    }

    static int minutesOf(String slots, char state, LocalDate date) {
        if (dayMinutes(date) == 24 * 60) return count(slots, state) * 30;
        int minutes = 0;
        for (int i = 0; i < slots.length(); i++) {
            if (slots.charAt(i) == state) minutes += slotMinutes(date, i);
        }
        return minutes;
    }

    static int intervalMinutes(LocalDate date, int from, int to) {
        if (dayMinutes(date) == 24 * 60) return (to - from) * 30;
        int minutes = 0;
        for (int slot = from; slot < to; slot++) minutes += slotMinutes(date, slot);
        return minutes;
    }

    private static int slotMinutes(LocalDate date, int slot) {
        LocalDateTime local = date.atTime(slot / 2, slot % 2 * 30);
        return KYIV.getRules().getValidOffsets(local).size() * 30;
    }

    /** A tap on the two rows of twelve hours, including which half of its hour it hits. */
    public static int hourGridSlot(float x, float y, float width, float height) {
        float gap = height * 1.6f / 55;  // the narrow gap across a row, as BarView.columnGap
        float cell = Math.max(1, (width - gap * 11) / 12);
        int column = Math.max(0, Math.min(11, (int) (x / (cell + gap))));
        int hour = (y >= height / 2 ? 12 : 0) + column;
        return hour * 2 + (x - column * (cell + gap) >= cell / 2 ? 1 : 0);
    }

    /** At noon the visible 24 hours can cross midnight; undersized legacy cells keep the full day. */
    public static boolean widgetSplitTomorrow(int height, String tomorrow, int nowSlot) {
        return height >= 140 && nowSlot >= 24 && nowSlot < 48 && !widgetTomorrowMissing(tomorrow);
    }

    /** A range label belongs only to a partial day, never to the ordinary full-day view. */
    public static String widgetDayTitle(boolean tomorrow, boolean split) {
        String day = tomorrow ? TOMORROW : "Сьогодні";
        if (!split) return day;
        return day + (tomorrow ? " · 00–11" : " · 12–23");
    }

    /** A one-row day names its half: the morning or the afternoon of today, tomorrow's morning. */
    public static String widgetHalfTitle(boolean tomorrow, int firstHour) {
        return (tomorrow ? TOMORROW : "Сьогодні") + (firstHour == 0 ? " · 00–11" : " · 12–23");
    }

    /** Name, two state panes, and either one full day or two half-day rows. */
    public static float[] widgetGridLayout(int height, boolean split) {
        return widgetGridLayout(height, split, false);
    }

    /** oneRow: one twelve-hour row, a label and the row, as a half-day section takes. */
    public static float[] widgetGridLayout(int height, boolean split, boolean oneRow) {
        float top = 27;
        float sections = split ? 2f : 1f;
        float section = Math.min(split || oneRow ? 34f : 59f, ((float) height - 8 - top - 40) / sections);
        if (oneRow) section = Math.min(section, 29f);
        float panes = (float) height - 8 - top - sections * section;
        return new float[] {top, panes, split ? 1 : 0, section};
    }

    /** Exact positive summaries, from full wording to the narrowest single-line form. */
    public static List<String> daySummaries(String slots) {
        return daySummaries(slots, null);
    }

    public static List<String> daySummaries(String slots, LocalDate date) {
        int on = minutesOf(slots, '1', date);
        if (minutesOf(slots, '2', date) > 0) return Collections.nCopies(3, INCOMPLETE);
        String pct = dayPercent(slots, date);
        String hours = (on % 60 == 0 ? String.valueOf(on / 60) : on / 60 + ",5") + " год";
        List<String> out = new ArrayList<>();
        out.add(hoursMinutes(on) + LIGHT_SHARE + pct);
        out.add(hours + LIGHT_SHARE + pct);
        out.add(hours + " · " + pct);
        return out;
    }

    /** "18 год 20 хв", "18 год", "45 хв" */
    static String hoursMinutes(int minutes) {
        int h = minutes / 60;
        int m = minutes % 60;
        if (h == 0) return m == 0 ? "0 год" : m + " хв";
        return m == 0 ? h + " год" : h + " год " + m + " хв";
    }

    /** A day for a screen reader: "Сьогодні: без світла 06:00 – 08:00; можливе вимкнення 20:00 – 22:00". */
    public static String describe(String title, String day) {
        return describe(title, day, null, Map.of());
    }

    /** `history`: the days before this one, so that a day starting "possible" is told the right way. */
    static String describe(String title, String day, LocalDate date, Map<LocalDate, String> history) {
        if (day == null) return title + ": графік ще не опубліковано";
        String off = list(day, false);
        List<String> ways = new ArrayList<>();  // "possible outage", "possible restoration", in the order of the day
        Map<String, String> ranges = new HashMap<>();
        for (Outage o : outages(day, -1)) {
            if (!o.maybe) continue;
            String way = intervalTitle(day, o.from, date, history).toLowerCase(Locale.ROOT);
            if (ranges.merge(way, o.label, (one, next) -> one + ", " + next).equals(o.label)) ways.add(way);
        }
        StringBuilder maybe = new StringBuilder();
        for (String way : ways) maybe.append("; ").append(way).append(' ').append(ranges.get(way));
        boolean incomplete = day.indexOf('2') >= 0;
        String summary;
        if (!off.isEmpty()) summary = NO_POWER + off + (incomplete ? ". Графік неповний" : "");
        else summary = incomplete ? "графік неповний" : NO_OUTAGES;
        return title + ": " + summary + maybe;
    }

    /** The outages of a day as "06:00 – 08:00, 14:30 – 18:30": certain ones, or possible ones. */
    static String list(String day, boolean maybe) {
        List<String> labels = new ArrayList<>();
        for (Outage o : outages(day, -1)) if (o.maybe == maybe) labels.add(o.label);
        return String.join(", ", labels);
    }

    // ---- notifications ---------------------------------------------------------

    /**
     * What the user wants to hear. Out of the box only two: before the power goes off and before
     * it comes back. A lead of 0 minutes means at the moment of the change.
     */
    public static final class Alerts {
        public boolean off = true;
        public boolean on = true;
        public int leadOff = 15;
        public int leadOn = 15;
        public boolean tomorrow;
        public boolean changes;

        /** Anything at all: otherwise the bell of the place is crossed out. */
        public boolean any() {
            return off || on || schedule();
        }

        /**
         * "Графік і його зміни": a new day and every change. Stored as the two keys of 1.8.0, so a place
         * where only one of them was on gets everything.
         */
        public boolean schedule() {
            return tomorrow || changes;
        }

        public void schedule(boolean v) {
            tomorrow = v;
            changes = v;
        }
    }

    /** A place just added notifies of everything; a place saved before keeps its own choice. */
    static Alerts newPlaceAlerts() {
        Alerts a = new Alerts();
        a.tomorrow = true;
        a.changes = true;
        return a;
    }

    /** Minutes ahead offered for both reminders. */
    static final int[] LEADS = {0, 10, 15, 30, 60};

    /** A lead no longer offered (5 min of the old "Перед увімкненням" row) becomes the next one up. */
    static int lead(int minutes) {
        for (int m : LEADS) if (m >= minutes) return m;
        return LEADS[LEADS.length - 1];
    }

    /**
     * The notifications of one place: its own record, or, for a place from before 1.3, the old
     * common settings (switched off where the old bell was off); defaults for a new place.
     */
    static Alerts alertsFrom(String json, Alerts legacy, boolean muted) {
        Alerts a = new Alerts();
        if (json != null) {
            try {
                JSONObject o = new JSONObject(json);
                a.off = o.optBoolean("off", a.off);
                a.on = o.optBoolean("on", a.on);
                a.leadOff = lead(o.optInt("leadOff", a.leadOff));
                a.leadOn = lead(o.optInt("leadOn", a.leadOn));
                a.tomorrow = o.optBoolean("tomorrow", a.tomorrow);
                a.changes = o.optBoolean("changes", a.changes);
            } catch (JSONException e) {
                return new Alerts();
            }
            return a;
        }
        if (legacy != null) {
            a.off = legacy.off;
            a.on = legacy.on;
            a.leadOff = lead(legacy.leadOff);
            a.leadOn = lead(legacy.leadOn);
            a.tomorrow = legacy.tomorrow;
            a.changes = legacy.changes;
        }
        if (muted) {
            a.off = false;
            a.on = false;
            a.tomorrow = false;
            a.changes = false;
        }
        return a;
    }

    static String alertsJson(Alerts a) {
        try {
            return new JSONObject().put("off", a.off).put("on", a.on).put("leadOff", a.leadOff)
                    .put("leadOn", a.leadOn).put("tomorrow", a.tomorrow).put("changes", a.changes).toString();
        } catch (JSONException e) {
            return "{}";  // only for a non-finite number, which none of these is
        }
    }

    /** "За 15 хв до вимкнення й увімкнення", "У момент вимкнення · графік і його зміни", "Вимкнено". */
    static String alertsSummary(Alerts a) {
        List<String> main = new ArrayList<>();
        if (a.off && a.on && a.leadOff == a.leadOn) {
            main.add(ahead(a.leadOff, "вимкнення й увімкнення"));
        } else {
            if (a.off) main.add(ahead(a.leadOff, OUTAGE_WORD));
            if (a.on) main.add(ahead(a.leadOn, SWITCH_ON_WORD));
        }
        List<String> parts = new ArrayList<>();
        if (!main.isEmpty()) parts.add(String.join(", ", main));
        if (a.schedule()) parts.add("графік і його зміни");
        if (parts.isEmpty()) return "Вимкнено";
        String s = String.join(" · ", parts);
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    private static String ahead(int lead, String what) {
        return lead == 0 ? "у момент " + what : "за " + lead + " хв до " + what;
    }

    /** The notification id of a place: the same for as long as the place exists. */
    static int slot(String placeId) {
        return 1000 + (placeId.hashCode() & 0x3FFF);
    }

    /** The old id stays with reminders; schedule notices use a disjoint range. */
    static int noticeSlot(String placeId, boolean reminder) {
        return slot(placeId) + (reminder ? 0 : 0x4000);
    }

    /** Opening the app goes to the network unless the source answered in the last 2 minutes. */
    static boolean dueOnOpen(long checkedAt, long now) {
        return checkedAt <= 0 || now < checkedAt || now - checkedAt >= 120;
    }

    /** An outage on the shared picture: its time; "зараз" is told by the filled chip. */
    static String shareChip(Outage o) {
        return (o.maybe ? "можливо " : "") + o.label.replace(RANGE_SPACED, "–");
    }

    /**
     * The place as notifications name it: with one place a name tells nothing, so it is left out;
     * from the second place on every notification says which place it is about.
     */
    static Place inNotices(Place p, int places) {
        return places > 1 ? p : namedPlace(p, "");
    }

    static Place inNotices(Place p, List<Place> places) {
        return namedPlace(p, places.size() > 1 ? placeLabel(p, places) : "");
    }

    private static Place namedPlace(Place p, String label) {
        Place q = new Place();
        q.name = label;
        q.id = p.id;
        q.region = p.region;
        q.group = p.group;
        return q;
    }

    /** A title: the mark and what happens, "🔴 Скоро вимкнуть світло". */
    private static String headed(String mark, String what) {
        return mark + Character.toUpperCase(what.charAt(0)) + what.substring(1);
    }

    /** The second line, with the place first when there are several: "Дім · о 18:30, через 15 хв". */
    static String named(String name, String text) {
        if (name.isEmpty()) return text;
        return text.isEmpty() ? name : name + " · " + text;
    }

    /** Everything else is opt-in. */
    public static final boolean DEFAULT_TOMORROW = false;
    public static final boolean DEFAULT_CHANGES = false;
    public static final boolean DEFAULT_QUIET = false;

    public static final class Event {
        public static final int SOON_OFF = 0;
        public static final int SOON_ON = 1;
        public static final int AT_OFF = 2;
        public static final int AT_ON = 3;
        public int kind;
        public long at;
        public long change;
        public boolean possible;
        public String place = "";
        public String name = "";

        /** Same event across fetches: a place, a kind, a change. */
        public String key() {
            return place + "|" + kind + "|" + change;
        }
    }

    /** Upcoming reminders of one place, earliest first; a reminder up to LATE_S late is kept. */
    public static List<Event> events(Place p, String tl, LocalDate base, long now, Alerts a) {
        List<Event> out = new ArrayList<>();
        long end = slotStart(base, tl.length());
        long free = 0;  // when the place's one reminder is free for the next
        char previous = '2';
        for (long change = slotStart(base, 0); change < end; change += HALF_HOUR_S) {
            char next = tl.charAt(index(base, change));
            Event e = next == previous || next == '2' || previous == '2' ? null : event(p, previous, next, change, a);
            previous = next;
            if (e == null) continue;
            if (e.at < e.change) {
                e.at = Math.max(e.at, free);
                free = e.change;
            } else {
                free = e.change + READ_S;
            }
            if (stillDue(e, now)) out.add(e);
        }
        out.sort(java.util.Comparator.comparingLong(e -> e.at));
        return out;
    }

    /** An outage just begun is read before the countdown to its end takes its place. */
    static final long READ_S = 5 * 60L;

    private static boolean stillDue(Event event, long now) {
        return event.at < event.change ? event.change > now : event.at >= now - LATE_S;
    }

    /** The reminder for one change, or null when it is not a power change or not wanted. */
    private static Event event(Place p, char prev, char next, long change, Alerts a) {
        boolean on = next == '1' || next == '3' && possibleRestoration(prev);
        boolean off = !on;
        if (on ? !a.on : !a.off) return null;
        int lead = off ? a.leadOff : a.leadOn;
        Event e = new Event();
        if (lead > 0) e.kind = off ? Event.SOON_OFF : Event.SOON_ON;
        else e.kind = off ? Event.AT_OFF : Event.AT_ON;
        e.at = change - lead * 60L;
        e.change = change;
        e.place = p.id;
        e.name = p.name;
        e.possible = next == '3';
        return e;
    }

    /** End of the outage that starts at `change`, or 0 when the data ends first. */
    static long outageEnd(String tl, LocalDate base, long change) {
        for (ClockChange c : clockChanges(tl, base, change)) if (c.state == '1') return c.time;
        return 0;
    }

    /** A notification: its one line, when, red or green, and when it is no longer true. */
    public static final class Notice {
        public String title = "";
        String expandedTitle = "";
        public String text = "";
        public boolean on;
        public int state = UNKNOWN;
        public long change;
        public long planned;
        public int kind;
        public long until;
        /** Collapsed, the first line only; empty: the text. */
        public String brief = "";
        /** A schedule change: the day the notification opens the change of. */
        public String changeDay = "";
        String groupText = "";
        String publicationDay = "";
        /** The change this notice tells first, as Logic.changedRecord wrote it: its tap opens it. */
        public String changeRecord = "";
    }

    /**
     * A coloured circle first: most phones drop text colours in notifications, the circle stays.
     * Red — no power, green — power, amber — a possible outage.
     */
    static String mark(int state) {
        if (state == ON) return "\uD83D\uDFE2 ";
        return state == MAYBE ? "\uD83D\uDFE0 " : "\uD83D\uDD34 ";
    }

    /**
     * A reminder: a coloured mark and what happens; under it the place (when there are several)
     * and when. It is no
     * longer true once the outage ends (or 4 hours on, end unknown), and an hour after power or when it goes again.
     */
    public static Notice eventText(Event e, String tl, LocalDate base) {
        return eventText(e, tl, base, e.at);
    }

    public static Notice eventText(Event e, String tl, LocalDate base, long now) {
        Notice n = new Notice();
        n.on = e.kind == Event.SOON_ON || e.kind == Event.AT_ON;
        int i = index(base, e.change);
        boolean maybe = i >= 0 && i < tl.length() && tl.charAt(i) == '3';
        long end = eventEnd(tl, base, e.change, n.on, maybe);
        int state = n.on ? ON : OFF;
        if (maybe) state = MAYBE;
        n.state = state; n.change = e.change; n.planned = e.at; n.kind = e.kind;
        n.title = headed(mark(state), eventTitle(n.on, maybe, e.at == e.change));
        eventWhen(n, e, tl, base, end, now);
        if (e.at < e.change) n.until = e.change;
        else if (n.on && !maybe) n.until = end > 0 ? Math.min(end, e.change + 3600) : e.change + 3600;
        else n.until = end > 0 ? end : e.change + 4 * 3600;
        return n;
    }

    private static String eventTitle(boolean on, boolean maybe, boolean immediate) {
        if (maybe) return possibleTitle(on);
        if (immediate) return on ? "Увімкнення світла" : "Вимкнення світла";
        return on ? "Увімкнуть світло" : "Вимкнуть світло";
    }

    private static long eventEnd(String tl, LocalDate base, long change, boolean on, boolean maybe) {
        if (maybe) {
            List<ClockChange> changes = clockChanges(tl, base, change);
            return changes.isEmpty() ? 0 : changes.get(0).time;
        }
        return on ? lightEnd(tl, base, change) : outageEnd(tl, base, change);
    }

    /** Guaranteed light ends at the first definite or possible outage, never beyond a gap. */
    private static long lightEnd(String tl, LocalDate base, long change) {
        for (ClockChange c : clockChanges(tl, base, change)) {
            if (c.state == '0' || c.state == '3') return c.time;
        }
        return 0;
    }

    private static String noticeClock(long at, long now) {
        long days = dayDiff(now, at);
        if (days == 0) return hm(at);
        return (days == 1 ? TOMORROW_WORD : dayWord(at, now)) + " " + hm(at);
    }

    /** Stop at the first real gap, including the end of a timeline without padding. */
    private static long publishedUntil(String tl, LocalDate base, long now) {
        if (slotAt(tl, base, now) == '2') return now;
        long at = nextHalfHour(now);
        while (slotAt(tl, base, at) != '2') at += HALF_HOUR_S;
        return at;
    }

    private static long knownAfter(String tl, LocalDate base, long first) {
        for (long at = first; index(base, at) < tl.length(); at += HALF_HOUR_S) {
            if (slotAt(tl, base, at) != '2') return at;
        }
        return 0;
    }

    private static String gapAfter(String tl, LocalDate base, int start, long end) {
        if (endsAtUnpublishedMidnight(tl, base, start, end)) return TOMORROW_UNPUBLISHED;
        long resumes = knownAfter(tl, base, end);
        return resumes > 0 ? GAP + TO_SPACED + hm(resumes) : GAP;
    }

    private static boolean hasPossibleBetween(String tl, LocalDate base, long start, long end) {
        for (long at = start; at < end; at += HALF_HOUR_S) {
            if (slotAt(tl, base, at) == '3') return true;
        }
        return false;
    }

    /** A data boundary limits the displayed interval, never the reminder's expiry. */
    private static void eventWhen(Notice n, Event e, String tl, LocalDate base, long end, long now) {
        int start = index(base, e.change);
        String explanation = "";
        if (end == 0) {
            end = publishedUntil(tl, base, e.change);
            explanation = "\n" + gapAfter(tl, base, start, end);
        }
        String stop = dayDiff(e.change, end) > 1 ? noticeClock(end, e.change) : until(end, e.change);
        String span = noticeClock(e.change, now) + "–" + stop;
        String duration = hoursMinutes((int) ((end - e.change) / 60));
        if (n.state == MAYBE || n.state == OFF && hasPossibleBetween(tl, base, e.change, end))
            duration = "До " + duration;
        String brief = span + BREAK + duration;
        String kind = n.on ? OF_LIGHT : " без світла";
        n.brief = compactPlace(e.name, brief);
        n.text = located(e.name, CLOCK + airy(span) + BREAK + duration + kind + explanation);
        n.groupText = named(e.name, mark(n.state) + brief + kind);
    }

    static Notice probeNotice(String name, boolean on, long until) {
        Notice n = new Notice();
        n.state = on ? ON : OFF;
        n.title = headed(mark(n.state), "Пробне сповіщення");
        String span = on ? "20:00–23:00" : "18:00–20:00";
        n.brief = compactPlace(name, span + (on ? "\nПриклад увімкнення" : "\nПриклад вимкнення"));
        n.text = located(name, CLOCK + airy(span) + (on ? " · 3 год світла" : " · 2 год без світла"));
        n.on = on;
        n.until = until;
        return n;
    }

    /** A calendar first: a schedule, not a change of power. */
    static final String SCHEDULE_MARK = "\uD83D\uDCC5 ";

    public static final class Note {
        public static final int PUBLISHED = 0;
        public static final int CHANGED = 1;
        public int kind;
        public String title = "";
        public String day = "";
        public String key = "";  // schedule content, independent of its short visible summary
        public String text = "";
        public String summary = "";
        public boolean today;
        /** A change: the day as it was told before, and the lines under the first change. */
        public String old;
        public String lines = "";
        DayChange display;
        Map<LocalDate, String> history = Collections.emptyMap();
        public int from;
        long at;  // the moment the change was seen
    }

    static String list(String day) {
        return list(day, false);
    }

    static int offCount(String day) {
        int n = 0;
        for (Outage o : outages(day, -1)) if (!o.maybe) n++;
        return n;
    }

    /** "1 вимкнення", "3 вимкнення", "5 вимкнень" */
    static String outagesWord(int n) {
        int t = n % 100;
        int u = n % 10;
        return n + (u >= 1 && u <= 4 && (t < 11 || t > 14) ? " вимкнення" : " вимкнень");
    }

    /** What a new fetch changed for one place: a new day published, or a change still ahead. */
    public static List<Note> notes(Place p, Data before, Data after, long now) {
        return notes(p, before, after, now, Collections.emptyMap());
    }

    static List<Note> notes(Place p, Data before, Data after, long now, Map<LocalDate, String> history) {
        List<Note> out = new ArrayList<>();
        if (before == null || after == null) return out;
        LocalDate today = today(now);
        Map<LocalDate, String> known = new HashMap<>(history);
        String yesterday = day(after, p.group, today.minusDays(1));
        if (yesterday != null) known.put(today.minusDays(1), yesterday);
        String todaySlots = day(after, p.group, today);
        if (todaySlots != null) known.put(today, todaySlots);
        for (int d = 0; d < 2; d++) {
            LocalDate date = today.plusDays(d);
            Note n = note(p, date, day(before, p.group, date), day(after, p.group, date),
                    d == 0 ? firstAhead(today, now) : 0, now, known);
            if (n != null) out.add(n);
        }
        return out;
    }

    /** The first slot of today still ahead or going on; before the autumn clock goes back, the whole hour it repeats. */
    private static int firstAhead(LocalDate today, long now) {
        ZonedDateTime local = z(now);
        if (local.withLaterOffsetAtOverlap().equals(local)) return index(today, now);
        LocalDateTime again = KYIV.getRules().getTransition(local.toLocalDateTime()).getDateTimeAfter();
        return again.getHour() * 2 + again.getMinute() / 30;
    }

    /** One day's note; `from` = the first slot still ahead. Null when nothing worth saying changed. */
    private static Note note(Place p, LocalDate date, String b, String a, int from, long now,
                             Map<LocalDate, String> history) {
        if (a == null) return null;  // not published, or a glitch of the source
        Note n = new Note();
        n.day = date.toString();
        if (b != null && !outagesChanged(b, a, from)) return null;
        n.kind = b == null ? Note.PUBLISHED : Note.CHANGED;
        n.key = a;
        boolean today = date.equals(today(now));
        n.today = today;
        n.from = from;
        n.at = now;
        n.history = history;
        if (n.kind == Note.CHANGED) return told(n, p, b) ? n : null;
        n.title = today ? SCHEDULE_TODAY : SCHEDULE_TOMORROW;
        n.display = new DayChange(n.day, null, a, 0, 0, n.history);
        n.summary = n.display.brief();
        n.text = compactPlace(p.name, named(n.display.shortDate, n.summary));
        return n;
    }

    /**
     * A note as a change from `shown`, the day as the person was last told it: false when the
     * outages ahead are the same as then, so there is nothing to tell.
     */
    static boolean told(Note n, Place p, String shown) {
        if (!outagesChanged(shown, n.key, n.from)) return false;
        n.kind = Note.CHANGED;
        n.old = shown;
        n.display = new DayChange(n.day, shown, n.key, n.from, n.at, n.history);
        n.title = CHANGED_TITLE;
        n.summary = n.display.brief();
        n.lines = n.display.body();
        n.text = compactPlace(p.name, named(n.display.shortDate, n.summary));
        return true;
    }

    /** The last change of one day of a place: the line over its grid and the change screen show it. */
    public static final class Changed {
        public String day;
        public String old;
        public String neu;
        public Changed next;
        DayChange display;
        public long at;
        public int from;
    }

    /** "2026-12-08|old|new|1796723400|26": one line in the place's preferences. */
    static String changedRecord(Note n, long at) {
        return n.day + "|" + n.old + "|" + n.key + "|" + at + "|" + n.from;
    }

    /**
     * The change of `date` while it is news: until the next change replaces it, a new day is
     * published (that clears it) or the day it came on ends. Null otherwise.
     */
    public static Changed changed(String raw, LocalDate date, long now) {
        Changed c = changeRecord(raw);
        if (c == null || !c.day.equals(date.toString())) return null;
        return c.at <= now && dayDiff(c.at, now) == 0 ? c : null;
    }

    /** A record of Logic.changedRecord read back, or null when it is not one. */
    private static Changed changeRecord(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] pair = raw.split("\n", 2);
        String[] f = pair[0].split("\\|");
        if (f.length != 5 || f[1].length() != 48 || f[2].length() != 48) return null;
        try {
            LocalDate.parse(f[0]);
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
        Changed c = new Changed();
        c.day = f[0];
        c.old = f[1];
        c.neu = f[2];
        try {
            c.at = Long.parseLong(f[3]);
            c.from = Integer.parseInt(f[4]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (c.from < 0 || c.from > 48 || !f[1].matches("[0123]{48}") || !f[2].matches("[0123]{48}")) return null;
        c.display = new DayChange(c.day, c.old, c.neu, c.from, c.at, Collections.emptyMap());
        if (pair.length == 2 && !pair[1].contains("\n")) {
            Changed next = changeRecord(pair[1]);
            if (next != null && c.at == next.at && LocalDate.parse(c.day).plusDays(1).toString().equals(next.day))
                c.next = next;
        }
        return c;
    }

    /** The change a notification carries, as Logic.changedRecord wrote it; null when it opens nothing. */
    public static Changed notifiedChange(String raw, long now) {
        Changed c = changeRecord(raw);
        if (c == null || c.at > now) return null;
        LocalDate today = today(now);
        if (c.next != null && LocalDate.parse(c.day).isBefore(today)) c = c.next;
        LocalDate date = LocalDate.parse(c.day);
        return date.isBefore(today) || date.isAfter(today.plusDays(1)) ? null : c;
    }

    static void changeHistory(Changed change, Map<LocalDate, String> history) {
        change.display = new DayChange(change.day, change.old, change.neu, change.from, change.at, history);
        if (change.next != null) {
            Map<LocalDate, String> nextHistory = new HashMap<>(history);
            nextHistory.put(LocalDate.parse(change.day), change.neu);
            Changed next = change.next;
            next.display = new DayChange(next.day, next.old, next.neu, next.from, next.at, nextHistory);
        }
    }

    /** In the heading, instead of the received time: "змінено 12:40 ›", a tap away from what moved. */
    public static String changedLine(Changed c) {
        return "змінено " + hm(c.at) + " ›";
    }

    /**
     * The change of a place still news for the heading, or null: told today, of today or tomorrow, and
     * still the schedule shown. A later schedule without a new change gives «отримано» back.
     */
    public static Changed changeShown(String raw, java.util.function.Function<LocalDate, String> slots, long now) {
        if (raw == null || raw.length() < 10) return null;
        LocalDate day;
        try {
            day = LocalDate.parse(raw.substring(0, 10));
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
        Changed c = changed(raw, day, now);
        if (c == null) return null;
        if (c.next != null && !c.next.neu.equals(slots.apply(day.plusDays(1)))) c.next = null;
        return c.neu.equals(slots.apply(day)) ? c : c.next;
    }

    /** The day last told about `date`, from the memory of what was said, or null. */
    static String toldDay(String memory, String date) {
        for (String line : memory.split("\n")) {
            if (line.startsWith(date + "=")) {
                String day = line.substring(date.length() + 1);
                return day.length() == 48 ? day : null;
            }
        }
        return null;
    }

    // ---- what changed in a schedule (agreed 2026-12-08) --------------------------------

    /** Changes beyond this many are not listed one by one: the day was rewritten. */
    static final int CHANGE_LINES = 3;

    /**
     * Outages {from, to, kind} that end after `from`, at their full bounds: one going on started
     * before now and keeps its start. kind '0' or '3'.
     */
    private static List<int[]> changeRuns(String day, char kind, int from) {
        List<int[]> out = new ArrayList<>();
        int i = 0;
        while (i < day.length()) {
            if (day.charAt(i) != kind) { i++; continue; }
            int j = i;
            while (j < day.length() && day.charAt(j) == kind) j++;
            if (j > from) out.add(new int[] {i, j, kind});
            i = j;
        }
        return out;
    }

    private static List<int[]> outagesAhead(String day, int from) {
        List<int[]> out = changeRuns(day, '0', from);
        out.addAll(changeRuns(day, '3', from));
        out.sort(java.util.Comparator.<int[]>comparingInt(x -> x[0]).thenComparingInt(x -> x[1]).thenComparingInt(x -> x[2]));
        return out;
    }

    /** Outages before and after that overlap one another: one change. */
    static final class Change {
        final List<int[]> was = new ArrayList<>();
        final List<int[]> now = new ArrayList<>();

        int start() {
            int s = Integer.MAX_VALUE;
            for (int[] r : was) s = Math.min(s, r[0]);
            for (int[] r : now) s = Math.min(s, r[0]);
            return s;
        }
    }

    private static boolean sameAhead(List<int[]> a, List<int[]> b, int from) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (Math.max(a.get(i)[0], from) != Math.max(b.get(i)[0], from) || a.get(i)[1] != b.get(i)[1] || a.get(i)[2] != b.get(i)[2]) return false;
        }
        return true;
    }

    /**
     * What moved among the outages still ahead, in order of time. Overlapping runs make one change.
     */
    static List<Change> changes(String old, String neu, int from) {
        List<Change> out = new ArrayList<>();
        for (Change c : overlapping(outagesAhead(comparableSlots(old, neu), from),
                outagesAhead(comparableSlots(neu, old), from))) if (!sameAhead(c.was, c.now, from)) out.add(c);
        out.sort((x, y) -> Integer.compare(x.start(), y.start()));
        return out;
    }

    /** A half hour can only change when both schedules describe it. */
    private static String comparableSlots(String day, String other) {
        StringBuilder slots = new StringBuilder(day);
        for (int i = 0; i < slots.length(); i++) if (other.charAt(i) == '2') slots.setCharAt(i, '2');
        return slots.toString();
    }

    /** Outages before and after joined where they overlap, directly or through another. */
    private static java.util.Collection<Change> overlapping(List<int[]> before, List<int[]> after) {
        int n = before.size() + after.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        for (int i = 0; i < before.size(); i++) {
            for (int j = 0; j < after.size(); j++) {
                int[] o = before.get(i);
                int[] w = after.get(j);
                if (o[0] < w[1] && w[0] < o[1]) parent[root(parent, i)] = root(parent, before.size() + j);
            }
        }
        java.util.LinkedHashMap<Integer, Change> groups = new java.util.LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            Change c = groups.computeIfAbsent(root(parent, i), k -> new Change());
            if (i < before.size()) c.was.add(before.get(i)); else c.now.add(after.get(i - before.size()));
        }
        return groups.values();
    }

    private static int root(int[] parent, int x) {
        while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x]; }
        return x;
    }

    private static String slotClock(int slot) {
        return twoDigits(slot / 2, (slot % 2) * 30);
    }

    private static String range(int a, int b) {
        return slotClock(a) + "–" + slotClock(b);
    }

    private static final String CHANGED_TITLE = "Графік змінено";
    private static final String PUBLISHED_TITLE = "Графік опубліковано";
    static final String SCHEDULE_TODAY = "Графік на сьогодні";
    static final String SCHEDULE_TOMORROW = "Графік на завтра";
    private static final String NO_OUTAGES_NOTE = "Без вимкнень";
    private static final String CHANGES_WORD = " зміни";
    private static final String INCOMPLETE = "Графік неповний";
    private static final String MORE = " більше";
    private static final String LESS = " менше";
    private static final String SAME = "Світла стільки ж";
    private static final String ADDED = "Додано вимкнення";
    private static final String CANCELLED = "Додано світло";  // the pair of "Додано вимкнення"
    private static final String BREAK = " · ";
    private static final String LIGHT_TOTAL = "⚡ Світло ";
    private static final String LOCATION = "📍 ";
    private static final String CLOCK = "🕒 ";
    private static final String WAS = "було ";

    /** "05:00 – 09:00" of an opened notice, never torn between lines; the closed one has no room for the spaces. */
    private static String airy(String span) {
        return span.replace("–", "\u00a0–\u00a0");
    }
    private static final DateTimeFormatter DAY_LABEL =
            DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("uk"));
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("d.MM", Locale.ROOT);

    static String datedPublication(LocalDate date) {
        return named(SCHEDULE_TODAY, date.format(DAY_LABEL));
    }

    static String shortDate(LocalDate date) {
        return date.format(SHORT_DAY);
    }

    /** One changed interval. Keep the colour separate from the displayed words. */
    static final class Shift {
        final int start;
        final int end;
        final int state;
        final String action;
        final String detail;
        private String moved = "";  // the hours an outage was moved from

        private Shift(int start, int end, int state, String action, String detail) {
            this.start = start;
            this.end = end;
            this.state = state;
            this.action = action;
            this.detail = detail;
        }

        String label() {
            return start < 0 ? "" : range(start, end);
        }

        private String row() {
            String interval = start < 0 ? "" : airy(label()) + BREAK;
            if (state == UNKNOWN) return mark(OFF) + interval + WAS + airy(moved);
            return mark(state) + interval + action + (detail.isEmpty() ? "" : "\n" + detail);
        }
    }

    /** Whole-day total and the change since the first comparable half hour are different quantities. */
    static final class DayChange {
        final List<Shift> rows;
        final boolean rewrite;
        final boolean comparable;
        final int difference;
        final String total;
        final String balance;
        final String overview;
        final String date;
        final String shortDate;
        final LocalDate dayDate;
        final boolean published;
        final int groups;
        final String after;

        private final Map<LocalDate, String> history;

        /** Light still ahead from this slot on; of an hour the autumn clock shows twice, only what is left after `at`. */
        private static int minutesAhead(String slots, LocalDate date, int first, long at) {
            if (dayMinutes(date) <= 24 * 60) return minutesOf(repeat('2', first) + slots.substring(first), '1', date);
            int minutes = 0;
            for (long t = slotStart(date, 0); t < slotStart(date, 48); t += HALF_HOUR_S) {
                int slot = index(date, t);
                if (slot >= first && slots.charAt(slot) == '1' && t + HALF_HOUR_S > at) minutes += 30;
            }
            return minutes;
        }

        private DayChange(String day, String before, String after, int from, long at, Map<LocalDate, String> history) {
            this.history = history;
            this.after = after;
            dayDate = day.isEmpty() ? null : LocalDate.parse(day);
            date = dayDate == null ? "" : dayDate.format(DAY_LABEL);
            shortDate = dayDate == null ? "" : Logic.shortDate(dayDate);
            published = before == null;
            List<Change> all = published ? Collections.emptyList() : changes(before, after, from);
            groups = all.size();
            rewrite = published || groups > CHANGE_LINES;
            rows = rewrite ? timetable(after, from) : changeRows(before, after, from, all);
            overview = published ? scheduleCount(after, rows) : changeCount(groups);
            comparable = !published && !uncertain(before.substring(from)) && !uncertain(after.substring(from));
            difference = comparable ? (minutesAhead(after, dayDate, from, at) - minutesAhead(before, dayDate, from, at)) / 30 : 0;
            total = fullDay(after);
            balance = comparable ? comparison(difference) : missingComparison(before, after);
        }

        private String footer() {
            if (published && total.isEmpty()) return leastLight().isEmpty() ? "" : LIGHT_TOTAL + leastLight();
            if (total.isEmpty()) return "";
            if (total.equals(INCOMPLETE)) return mark(MAYBE) + total;
            String result = LIGHT_TOTAL + total;
            if (published || !comparable) return result;
            return result + (difference == 0 ? ", як і було" : BREAK + signed(difference));
        }

        /** "від 12 год": the light that stays even if every possible outage comes; empty when that is none. */
        private String leastLight() {
            int on = minutesOf(after, '1', dayDate);
            return on == 0 ? "" : "від " + hoursMinutes(on);
        }

        /** A published day in one line: "3 вимкнення · ⚡ 52%". */
        private String publishedBrief() {
            if (after.indexOf('2') >= 0) return overview;
            if (after.indexOf('3') < 0) return overview + BREAK + "⚡ " + dayPercent(after, dayDate);
            return leastLight().isEmpty() ? overview : overview + BREAK + "⚡ " + dayPercent(after, dayDate).replace("≥", "від ");
        }

        /** Collapsed, one scheme for every day: what happened, then what it does to the light. */
        private String brief() {
            String effect = published ? light() : balance;
            if (effect.isEmpty() && !published && after.indexOf('3') >= 0) effect = "Є можливі вимкнення";
            return overview + (effect.isEmpty() ? "" : "\n" + effect);
        }

        private static String signed(int diff) {
            if (diff == 0) return "стільки ж";
            return (diff > 0 ? "+" : "−") + length(Math.abs(diff));
        }

        private String light() {
            if (minutesOf(after, '2', dayDate) > 0) return "";
            int on = minutesOf(after, '1', dayDate);
            if (minutesOf(after, '3', dayDate) > 0) return on == 0 ? "" : "Від " + hoursMinutes(on) + OF_LIGHT;
            return hoursMinutes(on) + LIGHT_SHARE + dayPercent(after, dayDate);
        }

        /** One line of a two-day notice: "30.10 · 1 зміна · −1 год", "31.10 · 1 вимкнення · 20 год світла". */
        private String line(boolean mixed) {
            if (published && mixed) return named(shortDate, named("опубліковано", overview));
            return named(named(shortDate, overview), published ? publishedLight() : changedLight());
        }

        private String publishedLight() {
            return uncertain(after) ? "" : hoursMinutes(minutesOf(after, '1', dayDate)) + OF_LIGHT;
        }

        private String changedLight() {
            if (!comparable) return "";
            return difference == 0 ? "стільки ж" : signed(difference);
        }

        String heading() {
            return named(date, published ? "опубліковано" : overview);
        }

        private String body() {
            String summary = footer();
            List<String> out = new ArrayList<>();
            for (Shift r : rows) {
                if (published && r.state == OFF)
                    out.add(mark(OFF) + airy(r.label()) + BREAK + hoursMinutes(intervalMinutes(dayDate, r.start, r.end)));
                else out.add(r.row());
            }
            if (!summary.isEmpty()) out.add(summary);
            return String.join("\n", out);
        }

        /** Display the same slots as changedSlots(), coalescing adjacent equal transitions. */
        private List<Shift> transitions(String old, String neu, int from) {
            List<Shift> out = new ArrayList<>();
            int i = from;
            while (i < 48) {
                char a = old.charAt(i);
                char b = neu.charAt(i);
                int start = i++;
                if (!slotChanged(a, b)) continue;
                while (i < 48 && old.charAt(i) == a && neu.charAt(i) == b) i++;
                String possible = b == '3' ? intervalTitle(neu, start, dayDate, history) : "";
                out.add(transition(start, i, a, b, possible));
            }
            return out;
        }

        private static Shift transition(int start, int end, char before, char after, String possible) {
            if (after == '3') return new Shift(start, end, MAYBE, possible,
                    before == '0' ? "Раніше було запланованим" : "");
            if (before == '3') {
                if (after == '0') return new Shift(start, end, OFF, "Заплановано вимкнення", "Раніше було можливим");
                return new Shift(start, end, ON, CANCELLED, "");
            }
            return new Shift(start, end, after == '1' ? ON : OFF, after == '1' ? CANCELLED : ADDED, "");
        }

        private static void combineMove(Change group, int from, List<Shift> rows) {
            if (group.was.size() != 1 || group.now.size() != 1) return;
            int[] a = group.was.get(0);
            int[] b = group.now.get(0);
            if (a[2] != '0' || b[2] != '0' || Math.min(a[0], b[0]) < from) return;
            if ((b[0] - a[0]) * (b[1] - a[1]) <= 0) return;
            int first = Math.min(a[0], b[0]);
            int last = Math.max(a[1], b[1]);
            rows.removeIf(r -> r.start >= first && r.end <= last);
            Shift move = new Shift(b[0], b[1], UNKNOWN, "Вимкнення перенесено", "Було " + range(a[0], a[1]));
            move.moved = range(a[0], a[1]);
            rows.add(move);
        }

        private List<Shift> timetable(String day, int from) {
            List<Shift> out = new ArrayList<>();
            for (int[] r : outagesAhead(day, from)) {
                boolean possible = r[2] == '3';
                out.add(new Shift(r[0], r[1], possible ? MAYBE : OFF,
                        possible ? intervalTitle(day, r[0], dayDate, history) : "Без світла", ""));
            }
            if (out.isEmpty() && day.indexOf('2') < 0) out.add(new Shift(-1, -1, ON, NO_OUTAGES_NOTE, ""));
            return out;
        }

        private static boolean uncertain(String day) {
            return day.indexOf('2') >= 0 || day.indexOf('3') >= 0;
        }

        private static String comparison(int diff) {
            if (diff == 0) return SAME;
            return "Світла на " + length(Math.abs(diff)) + (diff > 0 ? MORE : LESS);
        }

        private String fullDay(String day) {
            if (minutesOf(day, '2', dayDate) > 0) return INCOMPLETE;
            if (minutesOf(day, '3', dayDate) > 0) return "";
            return hoursMinutes(minutesOf(day, '1', dayDate)) + BREAK + dayPercent(day, dayDate);
        }

        private static String missingComparison(String before, String after) {
            if (before != null && (before.indexOf('2') >= 0 || after.indexOf('2') >= 0))
                return "Бракує даних для порівняння";
            return "";
        }

        private static String changeCount(int size) {
            int t = size % 100;
            int u = size % 10;
            if (u == 1 && t != 11) return size + " зміна";
            return size + (u >= 2 && u <= 4 && (t < 12 || t > 14) ? CHANGES_WORD : " змін");
        }

        private static String scheduleCount(String after, List<Shift> rows) {
            if (after.indexOf('2') >= 0) return INCOMPLETE + (after.indexOf('3') >= 0 ? " · можливі вимкнення" : "");
            long certain = rows.stream().filter(row -> row.state == OFF).count();
            if (after.indexOf('3') >= 0) return certain == 0 ? "Є можливі вимкнення" : outagesWord((int) certain) + " і можливі";
            return certain == 0 ? NO_OUTAGES : outagesWord((int) certain);
        }

        private List<Shift> changeRows(String old, String neu, int from, List<Change> all) {
            List<Shift> shifts = transitions(old, neu, from);
            for (Change c : all) combineMove(c, from, shifts);
            if (shifts.size() == 1) {
                Shift only = shifts.get(0);
                if (only.end == 48 && only.start > 0 && old.charAt(only.start - 1) == '0' && ADDED.equals(only.action))
                    shifts.set(0, new Shift(only.start, 48, OFF, "Ще " + hoursMinutes(intervalMinutes(dayDate, only.start, 48)) + " без світла", ""));
            }
            shifts.sort(java.util.Comparator.comparingInt(r -> r.start));
            return shifts;
        }
    }

    private static String located(String place, String text) {
        return place.isEmpty() ? text : LOCATION + place + "\n" + text;
    }

    /** An empty line keeps the days of one notice apart. */
    private static final String NEXT_DAY = "\n\n";

    private static String dated(Note n) {
        DayChange d = n.display;
        return d.heading() + "\n" + d.body();
    }

    private static String summaryPair(DayChange a, DayChange b) {
        boolean mixed = a.published != b.published;
        return a.line(mixed) + "\n" + b.line(mixed);
    }

    static String overnight(DayChange a, DayChange b) {
        if (a.rewrite || b.rewrite || a.rows.size() != 1 || b.rows.size() != 1) return "";
        Shift x = a.rows.get(0);
        Shift y = b.rows.get(0);
        if (x.end != 48 || y.start != 0 || x.state != y.state) return "";
        if (!ADDED.equals(y.action) && !CANCELLED.equals(y.action)) return "";
        if (!x.detail.isEmpty() || x.state == MAYBE || x.state == UNKNOWN) return "";
        return a.shortDate + " " + slotClock(x.start) + " — " + b.shortDate + " " + slotClock(y.end);
    }

    private static void paired(Notice n, Note first, Note second) {
        DayChange a = first.display;
        DayChange b = second.display;
        String span = overnight(a, b);
        if (!span.isEmpty()) {
            Shift r = b.rows.get(0);
            n.brief = named(a.shortDate + "–" + b.shortDate, "1 зміна")
                    + (a.comparable && b.comparable ? "\n" + DayChange.comparison(a.difference + b.difference) : "");
            n.text = mark(r.state) + span + "\n" + r.action + NEXT_DAY + a.date + "\n" + a.footer()
                    + NEXT_DAY + b.date + "\n" + b.footer();
            return;
        }
        n.brief = summaryPair(a, b);
        if (a.published != b.published) n.title = "Оновлення графіка";
        n.text = dated(first) + NEXT_DAY + dated(second);
    }

    /** Merge only days that passed the place's preferences and duplicate checks. */
    static Notice scheduleNotice(Place p, List<Note> notes) {
        return scheduleNotice(p, notes, p.name);
    }

    static Notice scheduleNotice(Place p, List<Note> notes, String place) {
        if (notes.isEmpty()) return null;
        Notice n = new Notice();
        Note first = notes.get(0);
        for (Note item : notes) if (item.kind == Note.CHANGED && n.changeDay.isEmpty()) n.changeDay = item.day;
        String label = place;
        n.title = first.title;
        if (notes.size() == 2) {
            if (first.display.published) n.title = PUBLISHED_TITLE;
            paired(n, first, notes.get(1));
        } else if (first.display.published) {
            n.publicationDay = first.day;
            n.expandedTitle = named(n.title, first.display.date);
            n.brief = first.display.publishedBrief();  // the title says which day
            n.text = first.display.body();
            if (!place.isEmpty()) place = withQueue(p, place);
        } else {
            n.brief = named(first.display.shortDate, first.summary);
            n.text = dated(first);
        }
        if (n.publicationDay.isEmpty()) n.until = endOf(notes);
        String line = n.brief.replace("\n", BREAK);
        if (!n.publicationDay.isEmpty()) line = named(first.display.shortDate, line);  // the group has no such title
        n.groupText = named(label, line);
        n.brief = compactPlace(label, n.brief);
        n.text = located(place, n.text);
        return n;
    }

    /** The midnight after the last day these notes tell of: from then on they are of the past. */
    private static long endOf(List<Note> notes) {
        LocalDate last = LocalDate.MIN;
        for (Note note : notes) {
            LocalDate day = LocalDate.parse(note.day);
            if (day.isAfter(last)) last = day;
        }
        return last.plusDays(1).atStartOfDay(KYIV).toEpochSecond();
    }

    private static String compactPlace(String name, String brief) {
        if (name.length() <= 12) return named(name, brief);
        return name + "\n" + brief.replace("\n", BREAK);
    }

    /** The half hours ahead whose state changed: the change screen shows only these in full colour. */
    public static boolean[] changedSlots(String old, String neu, int from) {
        boolean[] out = new boolean[48];
        for (int i = Math.max(0, from); i < 48 && i < old.length() && i < neu.length(); i++) out[i] = slotChanged(old.charAt(i), neu.charAt(i));
        return out;
    }

    /** Whether the outages still ahead moved: a slot that only became known or unknown moves none. */
    static boolean outagesChanged(String before, String after, int from) {
        for (int i = from; i < before.length(); i++) if (slotChanged(before.charAt(i), after.charAt(i))) return true;
        return false;
    }

    private static boolean slotChanged(char before, char after) {
        return before != after && before != '2' && after != '2';
    }

    private static final int NOTE_DAYS = 2;

    /** What was said last about each of the latest days, "date=text" on a line each. */
    static String rememberNote(String memory, String date, String text) {
        java.util.TreeMap<String, String> days = new java.util.TreeMap<>();
        for (String line : memory.split("\n")) {
            int at = line.indexOf('=');
            if (at > 0) days.put(line.substring(0, at), line.substring(at + 1));
        }
        days.put(date, text.replace('\n', ' '));
        while (days.size() > NOTE_DAYS) days.pollFirstEntry();
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> e : days.entrySet()) out.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        return out.toString();
    }

    static boolean noteSeen(String memory, String date, String text) {
        return java.util.Arrays.asList(memory.split("\n")).contains(date + "=" + text.replace('\n', ' '));
    }

    /**
     * Whether a background check should go to the network: not when the source answered less than
     * a poll ago (minus 2 minutes of slack), so the alarm and the periodic job never both wake the
     * radio. A region that failed keeps its old time and is tried again.
     */
    static boolean dueForFetch(long checkedAt, long now, long poll) {
        return checkedAt <= 0 || now < checkedAt || now - checkedAt >= poll - 120;
    }

    static long nextRedraw(String timeline, LocalDate date, long now, Alerts alerts) {
        Now state = now(timeline, date, now, false);
        if (state.change > now) {
            long next = state.change;
            long soon = state.change - SOON_S;
            long highlighted = state.change - soonS(alerts, highlightDirection(state));
            if (soon > now) next = Math.min(next, soon);
            if (highlighted > now) next = Math.min(next, highlighted);
            return next;
        }
        if (state.knownUntil > now) return state.knownUntil;
        return state.resumes > now ? state.resumes : Long.MAX_VALUE;
    }

    /** When some text on screen next changes by itself: a "soon" threshold, a change, midnight, a poll. */
    public static long nextRefresh(List<String> tls, LocalDate base, long now, long fetchedAt) {
        long best = fetchedAt > 0 && fetchedAt + POLL_S > now ? fetchedAt + POLL_S : now + POLL_S;
        long midnight = base.plusDays(1).atStartOfDay(KYIV).toEpochSecond();
        if (midnight > now && midnight < best) best = midnight;
        for (String tl : tls) {
            for (ClockChange c : clockChanges(tl, base, now)) {
                long t = c.time;
                for (long x : new long[] {t - SOON_S, t - HIGHLIGHT_S, t}) if (x > now && x < best) best = x;
            }
        }
        return best;
    }

    /**
     * A poll may wait for the system to batch it with other wake-ups; a moment when the text
     * itself changes (a "soon" threshold, a change, midnight) needs an exact alarm, and so does
     * a poll that such a moment follows within POLL_S: a late poll would redraw it late.
     */
    public static boolean exactRefresh(List<String> tls, LocalDate base, long now, long at) {
        long midnight = base.plusDays(1).atStartOfDay(KYIV).toEpochSecond();
        if (midnight >= at && midnight - at < POLL_S) return true;
        for (String tl : tls) {
            for (ClockChange c : clockChanges(tl, base, now)) {
                long t = c.time;
                for (long x : new long[] {t - SOON_S, t - HIGHLIGHT_S, t}) if (x >= at && x - at < POLL_S) return true;
            }
        }
        return false;
    }

    // ---- updates ---------------------------------------------------------------

    public static final class Release {
        public String version = "";
        public String page = "";
    }

    /** Where the app is published: the only place an update may come from. */
    static final String REPO = "https://github.com/ABovsh/svitlyachok/";
    /** The app's site: "Оновити" opens it, the new version is downloaded there in the browser. */
    static final String SITE = "https://abovsh.github.io/svitlyachok/";

    /** The app opens only pages of its own repository and site in the browser. */
    static boolean opens(String url) {
        return url != null && (url.startsWith(REPO) || url.startsWith(SITE));
    }
    /** What each version brought: opened from the version line at the bottom of the main screen. */
    static final String CHANGELOG = REPO + "blob/main/CHANGELOG.md";
    /** Answers with a redirect to the newest published release (never a draft or pre-release). */
    public static final String LATEST_RELEASE = REPO + "releases/latest";
    static final long UPDATE_CHECK_S = 12 * 3600L;

    /** "1.2.0-rc.1" -> {1, 2, 0, rc?}; empty for anything that is not a version. */
    private static int[] version(String v) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("v?(\\d{1,4})(?:\\.(\\d{1,4}))?(?:\\.(\\d{1,4}))?(-.+)?").matcher(v.trim());
        if (!m.matches()) return new int[0];
        int[] out = new int[4];
        for (int i = 0; i < 3; i++) out[i] = m.group(i + 1) == null ? 0 : Integer.parseInt(m.group(i + 1));
        out[3] = m.group(4) == null ? 1 : 0;  // a release outranks its own candidates
        return out;
    }

    /** Whether `latest` is a newer version than the one installed. */
    public static boolean newer(String latest, String current) {
        int[] a = version(latest);
        int[] b = version(current);
        if (a.length == 0 || b.length == 0) return false;
        for (int i = 0; i < 4; i++) {
            if (a[i] != b[i]) return a[i] > b[i];
        }
        return false;
    }

    /**
     * The release GitHub points to from "latest". Only an exact release address of this repository
     * with a version tag is accepted.
     */
    public static Release releaseAt(String location) throws BadFile {
        String prefix = REPO + "releases/tag/v";
        String v = location.startsWith(prefix) ? location.substring(prefix.length()) : "";
        if (!v.matches("\\d{1,4}(\\.\\d{1,4}){0,2}")) throw new BadFile("not a release of this app: " + location);
        Release r = new Release();
        r.version = v;
        r.page = location;
        return r;
    }

    public static boolean dueForUpdateCheck(long checkedAt, long now) {
        return checkedAt <= 0 || now < checkedAt || now - checkedAt >= UPDATE_CHECK_S;
    }

    // ---- problem reports ---------------------------------------------------------

    /** "Київська область, черга 1.1; …": what a report says about the places, never their names. */
    public static String placesSummary(List<Place> places) {
        List<String> out = new ArrayList<>();
        for (Place p : places) {
            Region r = region(p.region);
            out.add((r == null ? p.region : r.name) + ", черга " + queue(p.group));
        }
        return String.join("; ", out);
    }

    /** What a problem report says about the app and the phone. */
    public static final class ReportInfo {
        public String version = "";
        public String android = "";
        public int api;
        public String phone = "";
        public List<Place> places = new ArrayList<>();
        public boolean notifications;
        public List<Alerts> alerts = new ArrayList<>();
        public boolean batteryUnlimited;
        public long checked;
        public long now;
        public int widgets;
    }

    /** The technical lines of a problem report: versions, phone, regions and queues, notifications. */
    public static String reportText(ReportInfo r) {
        return "Світлячок " + r.version + "\n"
                + "Android " + r.android + " (API " + r.api + "), " + r.phone + "\n"
                + "Місця: " + placesSummary(r.places) + "\n"
                + "Сповіщення: " + (r.notifications ? "дозволені" : "вимкнені в телефоні") + "\n"
                + placeAlerts(r)
                + "Обмеження батареї: " + (r.batteryUnlimited ? "немає" : "є") + "\n"
                + "Графік перевірено: " + (r.checked > 0 ? dayWord(r.checked, r.now) + " о " + hm(r.checked) : "ще ні") + "\n"
                + "Віджетів: " + r.widgets;
    }

    /** "Черга 1.1: за 15 хв до вимкнення й увімкнення", a line per place, without its name. */
    private static String placeAlerts(ReportInfo r) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < r.places.size() && i < r.alerts.size(); i++) {
            String s = alertsSummary(r.alerts.get(i));
            b.append(QUEUE_WORD).append(queue(r.places.get(i).group)).append(": ")
                    .append(s.substring(0, 1).toLowerCase(Locale.ROOT)).append(s.substring(1)).append('\n');
        }
        return b.toString();
    }

    /** A new issue in this repository with the technical details already in the form. */
    public static String issueLink(String details) {
        try {
            return REPO + "issues/new?template=problem.yml&details="
                    + java.net.URLEncoder.encode(details, java.nio.charset.StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException e) {
            return REPO + "issues/new?template=problem.yml";  // UTF-8 always exists
        }
    }

    // ---- widget ----------------------------------------------------------------

    /** One row (2 x 1 and wider), or with today's schedule when there is room. */
    public static final int W_ROW = 0;
    public static final int W_FULL = 1;

    /**
     * The place a widget shows: the one chosen for it, the first place when none was chosen, or
     * null when its place was removed (the widget says so instead of showing another one).
     */
    public static Place widgetPlace(List<Place> all, String chosen) {
        if (chosen.isEmpty()) return all.isEmpty() ? null : all.get(0);
        for (Place p : all) if (p.id.equals(chosen)) return p;
        return null;
    }

    /** Whether a place still has no widget of its own (`widgetPlaces`: the place of each widget). */
    public static boolean needsWidget(String place, List<String> widgetPlaces) {
        return !widgetPlaces.contains(place);
    }

    public static int widgetForm(int wDp, int hDp) {
        if (wDp >= 200 && hDp >= 110) return W_FULL;
        return W_ROW;
    }

    /** The cell until the launcher reports the real one; a large widget must not start as a row. */
    public static int[] widgetDefaultSize(boolean large) {
        return large ? new int[] {250, 150} : new int[] {180, 70};
    }

    /** Layout in dp: every full widget keeps both current and future information visible. */
    public static final class WidgetLayout {
        public boolean twoParts;
        public float pad;
        public float columnWidth;
        public float rowTop;
        public float rowHeight;
        public float barTop;
        public float barHeight;
        public float labelHeight;
        public float headerSize;
        public float labelSize;
        public float tomorrowHeight;
        public float tomorrowTop;
        public float tomorrowBarTop;
        public float tomorrowBarHeight;
        /** Tall enough for both days as on the card: a title, a bar and the times of its changes each. */
        public boolean sections;
        public float tomorrowTitleTop;
    }

    private static final float CAP = .74f;  // the height of a capital against the font size

    /** Sizes of a small widget {name, event, clock, gap}: the words keep their size, the clock takes what the width gives. */
    public static float[] widgetRowSizes(float rowHeight, float clockFit) {
        return widgetRowSizes(rowHeight, clockFit, 1f);
    }

    static float[] widgetRowSizes(float rowHeight, float clockFit, float scale) {
        float word = Math.max(9f, rowHeight * .21f) * scale;
        float clock = Math.min(clockFit, rowHeight * .5f);
        float grownClock = Math.min(clockFit, clock * scale);
        float clockRoom = rowHeight / CAP - word * 1.97f - (scale - 1f) * rowHeight * .2f;
        float[] sized = {word, word * .97f, Math.max(clock, Math.min(grownClock, clockRoom)), 0f};
        float caps = widgetRowBlock(sized);
        if (caps > rowHeight) {
            for (int i = 0; i < 3; i++) sized[i] *= rowHeight / caps;
            caps = rowHeight;
        }
        sized[3] = Math.min((rowHeight - caps) / 2, sized[2] * .5f);
        return sized;
    }

    /** The height of those lines from the top of the first capital to the last baseline. */
    public static float widgetRowBlock(float[] sizes) {
        return CAP * (sizes[0] + sizes[1] + sizes[2]) + 2 * sizes[3];
    }

    /** The width of the segment with the bulb, in dp. */
    public static float widgetBulbSegment(int width) {
        return Math.min(64, Math.max(36, width * .31f));
    }

    public static boolean widgetTomorrowMissing(String day) {
        return day == null || count(day, '2') == day.length();
    }

    public static final int WIDGET_FREE = 0;
    public static final int WIDGET_THIS = 1;
    public static final int WIDGET_HAS_OTHER = 2;

    /** How a place is marked when a widget is set up; `saved` is null for a widget just added. */
    public static int widgetMark(Place p, String saved, List<Place> all, List<String> others) {
        Place shown = saved == null ? null : widgetPlace(all, saved);
        if (shown != null && shown.id.equals(p.id)) return WIDGET_THIS;
        return others.contains(p.id) ? WIDGET_HAS_OTHER : WIDGET_FREE;
    }

    static String describeWidgetTomorrow(String day, LocalDate date, String today) {
        if (widgetTomorrowMissing(day)) return TOMORROW_UNPUBLISHED;
        List<String> possible = new ArrayList<>();
        List<String> certain = new ArrayList<>();
        Map<LocalDate, String> history = today == null || date == null ? Map.of() : Map.of(date.minusDays(1), today);
        for (Outage outage : outages(day, -1)) {
            String range = outage.label.replace(RANGE_SPACED, "–");
            if (outage.maybe) possible.add(intervalTitle(day, outage.from, date, history) + " " + range);
            else certain.add(range);
        }
        List<String> sentences = new ArrayList<>();
        if (!certain.isEmpty()) sentences.add("Завтра без світла " + String.join(", ", certain));
        else if (!possible.isEmpty()) {
            String first = possible.get(0);
            possible.set(0, "Завтра " + first.substring(0, 1).toLowerCase(Locale.ROOT) + first.substring(1));
        }
        sentences.addAll(possible);
        if (day.indexOf('2') >= 0) sentences.add("Завтра графік неповний");
        return sentences.isEmpty() ? "Завтра без вимкнень" : String.join(". ", sentences);
    }

    /** Tomorrow in one line, the fullest form first and the shorter one when it does not fit. */
    public static String[] widgetTomorrow(String day) {
        String none = "Завтра: графіка ще немає";
        if (widgetTomorrowMissing(day)) return new String[] {none, none};
        List<String> labels = new ArrayList<>();
        for (Outage o : outages(day, -1)) labels.add(o.label.replace(RANGE_SPACED, "–"));
        if (labels.isEmpty()) {
            String clear = count(day, '2') > 0 ? "Завтра: графік неповний" : "Завтра без вимкнень";
            return new String[] {clear, clear};
        }
        int certain = offCount(day);
        if (certain == 0) {
            return new String[] {"Завтра можливо: " + String.join(", ", labels), "Завтра можливо: " + length(count(day, '3'))};
        }
        return new String[] {TOMORROW_LABEL + String.join(", ", labels), TOMORROW_LABEL + outagesWord(certain) + " · " + length(count(day, '0'))};
    }

    /** "без світла 10 год" for a day with an outage, otherwise nothing: the bar says the rest. */
    public static String widgetToday(String day) {
        return day == null ? "" : daySummaries(day).get(1);
    }

    /** The event of a reminder already on screen, for as long as the schedule keeps it. */
    public static Event shownEvent(Place p, String tl, LocalDate base, Alerts a, long change, int kind, long planned) {
        for (Event e : events(p, tl, base, planned, a)) if (e.change == change && e.kind == kind) return e;
        return null;
    }

    private static float widgetBarHeight(int height) {
        if (height < 130) return 10;
        if (height < 160) return 14;
        return height < 200 ? 18f : 22f;
    }

    /** Every dp of a large widget has a job: name, two panes, tomorrow when it fits, today's bar. */
    public static WidgetLayout widgetLayout(int width, int height, boolean titled) {
        WidgetLayout w = new WidgetLayout();
        w.twoParts = widgetForm(width, height) == W_FULL;
        w.pad = Math.max(8f, Math.min(10f, 8 + (height - 110) * .05f));
        w.headerSize = Math.max(11, Math.min(13, height * .08f));
        w.labelSize = Math.max(10, Math.min(13, height * .07f));
        w.columnWidth = (width - 2 * w.pad - 8) / 2;
        w.labelHeight = w.labelSize + 4;
        w.barHeight = widgetBarHeight(height);
        w.tomorrowHeight = height >= 135 && width >= 250 ? Math.min(20, height * .11f) : 0;
        w.tomorrowTop = height - w.pad - w.tomorrowHeight;
        w.barTop = w.tomorrowTop - w.labelHeight - w.barHeight;
        w.tomorrowBarTop = w.barTop + w.barHeight + 2;
        w.tomorrowBarHeight = w.tomorrowHeight - 2;
        w.rowTop = w.pad + (titled ? w.headerSize * 1.45f : 0);
        w.rowHeight = w.barTop - 2 - w.rowTop;
        if (height >= SECTIONS_FROM && w.twoParts) sections(w, height);
        return w;
    }

    private static final int SECTIONS_FROM = 185;  // lower, the halves would have to give up their size

    private static void sections(WidgetLayout w, int height) {
        w.sections = true;
        w.barHeight = height < 200 ? 14f : 22f;
        w.tomorrowBarHeight = w.barHeight;
        w.labelHeight = w.labelSize + 4;
        w.tomorrowHeight = w.headerSize + 3;
        w.tomorrowTop = height - w.pad - w.tomorrowHeight;
        w.tomorrowBarTop = height - w.pad - w.labelHeight - w.barHeight;
        w.tomorrowTitleTop = w.tomorrowBarTop - w.tomorrowHeight;
        w.barTop = w.tomorrowTitleTop - w.labelHeight - w.barHeight;
        w.rowHeight = w.barTop - 2 - w.rowTop;
    }

    // ---- the place card and the bar of a day ---------------------------------------

    /** Where to find the queue: the site of Kyiv's operator does not show it, another site does. */
    public static String queueHelp(Region r) {
        if (r.id.equals("kyiv")) return "Не знаєте свою чергу? Знайдіть її за адресою на сайті «Без світла» ›";
        return "Не знаєте свою чергу? Перевірте за адресою на сайті " + (r.id.equals(CEK) ? "ЦЕК" : "обленерго") + " ›";
    }

    /** How much of the state now on has gone, 0..1, toward its next change; -1 without a known start and end. */
    public static float progress(Now n, long now) {
        if (n.state == UNKNOWN || n.change <= 0 || n.started <= 0 || n.change <= n.started) return -1f;
        return Math.max(0f, Math.min(1f, (float) (now - n.started) / (n.change - n.started)));
    }

    /**
     * The runs of an hour grid, [from, to) in half-hour slots of the day: neighbours of one state and
     * one side of now join, and a run never leaves its row of twelve hours. `nowRel` is now in slots
     * (an hour counts as past once it is over), or negative for a day with no now.
     */
    public static List<int[]> gridRuns(String slots, float nowRel, int firstHour, int hours) {
        List<int[]> out = new ArrayList<>();
        int first = firstHour * 2;
        int from = first;
        int end = (firstHour + hours) * 2;
        for (int i = from + 1; i <= end; i++) {
            boolean rowEnds = (i - first) % 24 == 0;
            if (i == end || rowEnds || gridKey(slots, nowRel, i) != gridKey(slots, nowRel, i - 1)) {
                out.add(new int[] {from, i});
                from = i;
            }
        }
        return out;
    }

    private static int gridKey(String slots, float nowRel, int slot) {
        char c = slot < slots.length() ? slots.charAt(slot) : '2';
        boolean past = nowRel >= 0 && nowRel >= (slot / 2 + 1) * 2;
        return c * 2 + (past ? 1 : 0);
    }

    /** Whether a number stands inside its segment of a bar, with room around it; otherwise it goes above. */
    public static boolean numberInside(float segment, float textHeight, float pad) {
        return segment >= textHeight + 2 * pad;
    }

    /** The legend of possible outages, with their average a day when there are any. */
    public static String possibleLegend(int minutesADay) {
        return minutesADay > 0 ? POSSIBLE_OUTAGE + " · " + hoursMinutes(minutesADay) + " на день" : POSSIBLE_OUTAGE;
    }

    /** A low large widget shows the half of today with now as one row: two rows there would not read. */
    public static boolean widgetOneRow(int height, boolean split) {
        if (split) return false;
        float[] l = widgetGridLayout(height, false);
        return (l[3] - 18) / 2 < 11;
    }

    /** Whether a small widget row has room for the name and the event; else the bulb and the clock alone. */
    public static boolean widgetSmallWords(float rowHeight) {
        return rowHeight >= 34;
    }

    /** Whether now stands in this run: its number reads as the window that is going on. */
    public static boolean barHoursActive(int from, int to, float now) {
        return now >= from && now < to;
    }

    /** Milliseconds to the next whole minute: every change and every "через N хв" falls on one. */
    public static long toNextMinute(long nowMs) {
        return 60_000L - nowMs % 60_000L;
    }

    /** The button of a place, which says so when nothing will be sent for it. */
    public static String alertsLabel(Alerts a) {
        return a.any() ? "Сповіщення" : "Без сповіщень";
    }

    /** The widget's fill at t across it: each state glows from its edge, the card between them. */
    public static int widgetGlow(int left, int right, int middle, float centre, float t) {
        if (left == right) return left;
        if (t < centre) return mixColour(left, middle, smooth(t / centre) * .9f);
        return mixColour(middle, right, .1f + .9f * smooth((t - centre) / (1 - centre)));
    }

    private static float smooth(float t) {
        float v = Math.max(0f, Math.min(1f, t));
        return v * v * (3 - 2 * v);
    }

    private static int mixColour(int a, int b, float t) {
        int out = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int from = (a >> shift) & 0xFF;
            int to = (b >> shift) & 0xFF;
            out |= Math.round(from + (to - from) * t) << shift;
        }
        return out;
    }

    /** The state the right of a widget is coloured by: what comes next; when nothing changes, the state itself. */
    public static int widgetRightState(Now n, String value) {
        if (n.next != UNKNOWN) return n.next;
        if (n.dayEnd) return n.state;
        return value.equals(NO_OUTAGES_WIDGET) || value.equals(NO_CHANGE) ? n.state : UNKNOWN;
    }

    /** Where the capitals of the event start when words stand in place of a clock: the lines at equal distances. */
    public static float widgetEventTop(float block, float name, float event, float value) {
        return CAP * name + (block - CAP * (name + event + value)) / 2;
    }

    /** Where the hours of a window stand, in slots: the middle of all of it, so they read as its whole length. */
    public static float barHoursCentre(int from, int to) {
        return (from + to) / 2f;
    }

    public static final int INK_WHITE = 0;
    public static final int INK_QUIET = 1;
    public static final int INK_DARK = 2;

    /**
     * The colour of the hours in a run of the bar. White, and on the dark theme a window that is over
     * steps back; a possible outage is pale amber, where white would not read.
     */
    public static int barHoursInk(char slot, boolean past, boolean active, boolean dark) {
        if (past && !active && dark) return INK_QUIET;
        return slot == '3' ? INK_DARK : INK_WHITE;
    }

    /** "69% · 16,5 год": the share and the hours on equal terms, to the half hour the schedule is made of. */
    public static String statLine(int share, int minutes) {
        if (share < 0 || minutes < 0) return "—";
        return share + "% · " + barHours(Math.round(minutes / 30f)) + " год";
    }

    /** Hours inside a run of the bar, digits only: "3,5", "4". */
    public static String barHours(int halves) {
        return halves % 2 == 0 ? String.valueOf(halves / 2) : halves / 2 + ",5";
    }

    /**
     * How close to a change the card lights its last line: as early as the place's reminder for
     * it; without a reminder, or one at the very moment, half an hour.
     */
    public static long soonS(Alerts a, int next) {
        int lead = -1;
        if (next == ON) {
            if (a.on) lead = a.leadOn;
        } else if (a.off) {
            lead = a.leadOff;
        }
        return lead > 0 ? lead * 60L : HIGHLIGHT_S;
    }

    public static boolean highlight(Now n, Alerts alerts, long now) {
        return n.next != UNKNOWN && n.change > now && n.change - now <= soonS(alerts, highlightDirection(n));
    }

    private static int highlightDirection(Now n) {
        return n.next == MAYBE && n.state == OFF ? ON : n.next;
    }

    /** A clock time under the bar: its slot (0..48), what begins there, its centre. */
    public static final class Label {
        public int slot;
        public int kind;  // OFF, ON, MAYBE
        public float x;
        public int row;   // 0, or 1 when the day has more changes than one line holds
    }

    /**
     * The clock times under the bar of a day, `width` wide, each label `labelW` wide with `gap`
     * between: the next change and the next outage with its end always (moved aside if they are close),
     * then the later changes and the past ones where there is room. Midnight is no change.
     * `cur` is the slot of now, -1 for a day that is not today.
     */
    public static List<Label> barLabels(String day, int cur, float width, float labelW, float gap) {
        List<int[]> ch = changesInside(day);
        List<int[]> order = new ArrayList<>();
        int must = mustShow(ch, cur, order);
        for (int[] c : ch) if (c[0] > cur && !order.contains(c)) order.add(c);
        for (int k = ch.size() - 1; k >= 0; k--) if (ch.get(k)[0] <= cur) order.add(ch.get(k));
        List<Label> out = new ArrayList<>();
        float half = labelW / 2;
        float sw = width / 48f;
        for (int k = 0; k < order.size(); k++) {
            int[] c = order.get(k);
            float x = clampX(c[0] * sw, half, width);
            if (k < must) x = aside(out, x, labelW + gap, half, width);
            if (!has(out, c[0]) && free(out, x, labelW + gap)) {
                Label l = new Label();
                l.slot = c[0];
                l.kind = c[1];
                l.x = x;
                out.add(l);
            }
        }
        return out;
    }

    private static List<int[]> changesInside(String day) {
        List<int[]> ch = changes(day);
        ch.removeIf(c -> c[0] == 0);
        return ch;
    }

    /** All the changes when they fit one line; otherwise outages on one line and returns of power on another. */
    public static List<Label> barLabelRows(String day, int cur, float width, float labelW, float gap) {
        List<Label> one = barLabels(day, cur, width, labelW, gap);
        List<int[]> ch = changesInside(day);
        if (one.size() >= ch.size()) return one;
        List<Label> off = new ArrayList<>();
        List<Label> on = new ArrayList<>();
        for (int[] c : ch) {
            List<Label> line = c[1] == ON ? on : off;
            float x = clampX(c[0] * width / 48f, labelW / 2, width);
            if (!free(line, x, labelW + gap)) continue;
            Label l = new Label();
            l.slot = c[0];
            l.kind = c[1];
            l.x = x;
            l.row = c[1] == ON ? 1 : 0;
            line.add(l);
        }
        off.addAll(on);
        return off;
    }

    /** How many lines of times stand under a bar. */
    public static int barLabelLines(List<Label> labels) {
        int lines = 0;
        for (Label l : labels) lines = Math.max(lines, l.row + 1);
        return lines;
    }

    /** The whole run a touch falls in: its first slot and the slot after its last. */
    public static int[] barRun(String day, int slot) {
        int at = Math.max(0, Math.min(day.length() - 1, slot));
        char c = day.charAt(at);
        int from = at;
        int to = at + 1;
        while (from > 0 && day.charAt(from - 1) == c) from--;
        while (to < day.length() && day.charAt(to) == c) to++;
        return new int[] {from, to};
    }

    /**
     * The chosen run of the hour grid as one frame per row of twelve, in half hours: {first, past the
     * last}. A run from 11:00 to 13:00 is two frames, the end of the first row and the start of the
     * second; one from 15:30 starts in the middle of hour 15.
     */
    static int[][] barFrames(int from, int to) {
        List<int[]> out = new ArrayList<>();
        if (from < 0 || to <= from) return new int[0][];
        for (int row = 0; row < 2; row++) {
            int a = Math.max(from, row * 24);
            int b = Math.min(to, row * 24 + 24);
            if (a < b) out.add(new int[] {a, b});
        }
        return out.toArray(new int[0][]);
    }

    /** Where the hint above the grid points: the middle of the run's part in its upper row. */
    static float barTipSlot(int from, int to) {
        return from < 24 && to > 24 ? (from + 24) / 2f : (from + to) / 2f;
    }

    /**
     * Rows of text one gap apart, measured from a baseline to the cap top of the next row, and the
     * same gap above the first row and under the last. caps: cap height of each row; extra: how far
     * the last line of a row lies under its first; before: more room before a row. Returns the
     * baseline of each row and, last, the height of the whole.
     */
    static int[] rhythm(int gap, int[] caps, int[] extra, int[] before) {
        int[] gaps = new int[caps.length + 1];
        java.util.Arrays.fill(gaps, gap);
        return rhythm(gaps, caps, extra, before);
    }

    /** The same rows with a gap of their own: gaps[i] before row i, the last one under the last row. */
    static int[] rhythm(int[] gaps, int[] caps, int[] extra, int[] before) {
        int[] out = new int[caps.length + 1];
        int y = 0;
        for (int i = 0; i < caps.length; i++) {
            y += gaps[i] + before[i] + caps[i];
            out[i] = y;
            y += extra[i];
        }
        out[caps.length] = y + gaps[caps.length];
        return out;
    }

    /**
     * The words of a state in the card and the widget: the app's own while they fit; only then the
     * short form, so «Світла немає» becomes «Немає» and «Світло є» stays whole (it is short already).
     */
    public static String stateWords(String title, int state, boolean fits) {
        if (fits) return title;
        switch (state) {
            case OFF: return OFF_SHORT;
            case MAYBE: return POSSIBLE_SHORT;
            case UNKNOWN: return "Невідомо";
            default: return title;
        }
    }

    /** "18 год світла · 75% · вимкнень: 2": the head of the list of a day. */
    public static String intervalsSummary(String day) {
        return intervalsSummary(day, null);
    }

    public static String intervalsSummary(String day, LocalDate date) {
        String total = daySummaries(day, date).get(1);
        int outages = offCount(day);
        if (outages > 0) return total + " · вимкнень: " + outages;
        if (total.equals(INCOMPLETE)) return total;
        return total + BREAK + (day.indexOf('3') >= 0 ? "лише можливі вимкнення" : NO_OUTAGES);
    }

    /**
     * When an open list of `date` has to move its mark of now: at the end of the interval going on,
     * at the day's own midnight while it is still to come; -1 for a day gone by.
     */
    public static long nextIntervalChange(String day, LocalDate date, long now) {
        long start = slotStart(date, 0);
        if (now < start) return start;
        int at = index(date, now);
        if (at >= 48) return -1;
        return runningIntervalEnd(day, null, date, barRun(day, at)[1], now);
    }

    /**
     * The instant an interval going on at `now` ends at the wall-clock slot `idx`: a time the spring
     * change skips ends it at the jump; a time the autumn change repeats ends it at its next coming.
     */
    public static long intervalEnd(LocalDate base, int idx, long now) {
        LocalDateTime local = base.plusDays(idx / 48).atTime((idx % 48) / 2, (idx % 2) * 30);
        List<java.time.ZoneOffset> offsets = KYIV.getRules().getValidOffsets(local);
        if (offsets.isEmpty()) return KYIV.getRules().getTransition(local).getInstant().getEpochSecond();
        long last = 0;
        for (java.time.ZoneOffset o : offsets) {
            last = local.atOffset(o).toEpochSecond();
            if (last > now) return last;
        }
        return last;
    }

    static long runningIntervalEnd(String day, String tomorrow, LocalDate date, int end, long now) {
        char state = slotAt(day, date, now);
        String known = day;
        if (end == 48 && tomorrow != null && state != '2' && tomorrow.charAt(0) == state) {
            end += barRun(tomorrow, 0)[1];
            known += tomorrow;
        }
        long limit = intervalEnd(date, end, now);
        for (long at = nextHalfHour(now); at < limit; at += HALF_HOUR_S) {
            if (slotAt(known, date, at) != state) return at;
        }
        return limit;
    }

    /** Today has no schedule: tomorrow's below it, or the last one before it; empty otherwise. */
    static String[] unknownFuture(Now n, String lastDay, boolean ahead) {
        if (n.state != UNKNOWN || n.currentGap) return new String[0];
        if (ahead) return new String[] {TOMORROW, "Графік є", ""};
        return lastDay.isEmpty() ? new String[0] : new String[] {"Останній графік", lastDay, ""};
    }

    /** The schedule is loaded, but not today's of this queue: no state card, the widget waits for it. */
    static boolean waitingForToday(Data d, String group, LocalDate today) {
        return d != null && day(d, group, today) == null;
    }

    /** Under "Графіка ще немає" on a small widget: what there is instead. */
    static String waitingLine(String lastDay, boolean ahead) {
        if (ahead) return "на завтра графік є";
        return lastDay.isEmpty() ? "" : "останній — " + lastDay;
    }

    /** The same on a large widget, with the time of the last check. */
    static String waitingDetail(String lastDay, boolean ahead, long checked) {
        String first = "";
        if (ahead) first = "На завтра графік є";
        else if (!lastDay.isEmpty()) first = "Останній — " + lastDay;
        if (checked <= 0) return first;
        return first.isEmpty() ? "Перевірено " + hm(checked) : first + " · перевірено " + hm(checked);
    }

    /** Whether tomorrow of this queue is published. */
    static boolean scheduleAhead(Data d, String group, LocalDate today) {
        return day(d, group, today.plusDays(1)) != null;
    }

    /** Where an open list of `date` stands at `now`: its slot today, 48 for a day gone by, -1 for one to come. */
    public static int listNow(LocalDate date, long now) {
        LocalDate today = today(now);
        if (date.isBefore(today)) return 48;
        return date.equals(today) ? index(date, now) : -1;
    }

    /** "ще 31 хв": what is left of the interval going on, whole minutes rounded up. */
    public static String intervalLeft(long end, long now) {
        return "ще " + hoursMinutes((int) Math.max(1, (end - now + 59) / 60));
    }

    /** How many outages stand in a row of the shared picture: as many as `most` while the widest still fits. */
    public static int trayColumns(float widest, float room, float gap, int most) {
        for (int n = most; n > 1; n--) if (n * widest + (n - 1) * gap <= room) return n;
        return 1;
    }

    /** Whether a circle at cx with radius r and `air` around it stays clear of text ending at `leftEnd` and starting at `rightStart`. */
    public static boolean arrowFits(float cx, float r, float air, float leftEnd, float rightStart) {
        return leftEnd <= cx - r - air && rightStart >= cx + r + air;
    }

    /**
     * The arrow between the halves of the widget: {room each clock gives up on the inner side, radius};
     * the divider stands 3.5 s after the left column, the right column starts 8 s after it. A widget too
     * low for a readable arrow gets none and gives up nothing.
     */
    public static float[] paneArrow(float s, float room) {
        float r = Math.min(10 * s, room * .16f);
        if (r < 6 * s) return new float[] {0, 0};
        return new float[] {r - 2 * s + s, r};  // a little air (s) beyond the circle
    }

    /** "15:30–19:30 · без світла · 4 год": what a touched run is. */
    public static String barTip(String day, int from, int to) {
        return barTip(day, from, to, null, Collections.emptyMap());
    }

    static String barTip(String day, int from, int to, LocalDate date, Map<LocalDate, String> history) {
        String word = switch (state(day.charAt(from))) {
            case ON -> "зі світлом";
            case OFF -> "без світла";
            case MAYBE -> intervalTitle(day, from, date, history).toLowerCase(Locale.ROOT);
            default -> NO_SCHEDULE.toLowerCase(Locale.ROOT);
        };
        return clock(from) + "–" + clock(to) + BREAK + word + BREAK + hoursMinutes(intervalMinutes(date, from, to));
    }

    /** Hours of a run with the word, where it fits: "4 год". */
    public static String barHoursWord(int halves) {
        return barHours(halves) + " год";
    }

    /** "через 2 год 29 хв": how long until the event of the card, in words a person would say. */
    public static String heroCountdown(Now n) {
        String text = n.hintIn;
        return text.startsWith("(") && text.endsWith(")") ? text.substring(1, text.length() - 1) : text;
    }

    /** What the right half says: the widget's words, and a day with no schedule names the last one known. */
    public static String[] heroFuture(Now n, String lastDay) {
        return heroFuture(n, lastDay, false);
    }

    /** `ahead`: tomorrow of this queue is published while today is not. */
    public static String[] heroFuture(Now n, String lastDay, boolean ahead) {
        String[] unknown = unknownFuture(n, lastDay, ahead);
        if (unknown.length > 0) return unknown;
        // Every known end, as on the widget: what to expect after the event, before it comes.
        String[] next = widgetFuture(n);
        if (next[2].isEmpty() && n.dayEnd) next[2] = NO_TOMORROW;
        return next;
    }

    /** The next notification still to come, from a sorted list; one already late is on its way. */
    public static Event nextAlert(List<Event> events, long now) {
        for (Event e : events) if (e.at >= now) return e;
        return null;
    }

    private static String dayOfAlert(Event e, long now) {
        long d = dayDiff(now, e.at);
        if (d == 0) return TODAY_WORD;
        if (d == 1) return TOMORROW_WORD;
        return shortDate(today(e.at));
    }

    /** Under the button: "наступне о 15:15", or for another day "завтра о 07:45". */
    public static String alertButtonLine(Event e, long now) {
        return (dayDiff(now, e.at) == 0 ? "наступне" : dayOfAlert(e, now)) + " о " + hm(e.at);
    }

    public static String alertSheetTitle(Event e, long now) {
        return "Наступне сповіщення: " + dayOfAlert(e, now) + " о " + hm(e.at);
    }

    /** "За 15 хв до вимкнення о 15:30", "У момент увімкнення о 19:30". */
    public static String alertSheetDetail(Event e) {
        boolean on = e.kind == Event.SOON_ON || e.kind == Event.AT_ON;
        long lead = (e.change - e.at) / 60;
        String what = (e.possible ? "можливого " : "") + (on ? SWITCH_ON_WORD : OUTAGE_WORD);
        return (lead > 0 ? "За " + lead + " хв до " : "У момент ") + what + " о " + hm(e.change);
    }

    private static String leadWords(int lead) {
        return lead == 0 ? "одразу" : "за " + lead + " хв";
    }

    /** The notifications of a place on its row: "за 15 хв", "за 15 і 30 хв", "вимкнено". */
    public static String alertsShort(Alerts a) {
        if (a.off && a.on) {
            if (a.leadOff == a.leadOn) return leadWords(a.leadOff);
            if (a.leadOff > 0 && a.leadOn > 0) return "за " + a.leadOff + " і " + a.leadOn + " хв";
            return leadWords(a.leadOff) + ", " + leadWords(a.leadOn);
        }
        if (a.off) return OUTAGE_WORD + BREAK + leadWords(a.leadOff);
        if (a.on) return SWITCH_ON_WORD + BREAK + leadWords(a.leadOn);
        return a.any() ? "графік" : "вимкнено";
    }

    /** Beside «ГРАФІК»: when the schedule was checked, then when the one shown was received. */
    public static String checkedLine(long checked, long updated, long now) {
        return checkedLine(checked, updated, null, now);
    }

    /** The same, with a change still news in place of the received time (2026-12-08). */
    public static String checkedLine(long checked, long updated, Changed change, long now) {
        // it stands beside «ГРАФІК»: the line starts with the time itself
        String second = "";
        if (change != null) second = changedLine(change);
        else if (updated > 0) second = "отримано " + (dayDiff(updated, now) == 0 ? "" : dayWord(updated, now) + " ") + hm(updated);
        if (checked <= 0) return change != null ? second : "";
        return second.isEmpty() ? "перевірено " + hm(checked) : "перевірено " + hm(checked) + " · " + second;
    }

    /** The button of the help on a power cut the schedule does not show. */
    public static String helpSite(Region r) {
        return r.id.equals("kyiv") ? "Сайт «Без світла» ›" : "Сайт для " + r.name.replace("а область", "ої області") + " ›";
    }

    /** The difference of two weeks in the places table; no claim without data. */
    public static String changeWords(int minutes) {
        if (minutes == Integer.MIN_VALUE) return "—";
        if (minutes == 0) return "без змін";
        return (minutes > 0 ? "↑ " : "↓ ") + hoursMinutes(Math.abs(minutes));
    }

    /** Compact tiles keep a literal state; an unpublished day is never treated as power. */
    public static String tileLine(Now n) {
        if (!n.big.startsWith("до ") || (n.state != ON && n.state != OFF)) return n.title;
        return tileState(n) + " " + tileUntil(n);
    }

    private static String tileState(Now n) {
        return n.state == ON ? "Є" : OFF_SHORT;
    }

    private static String tileUntil(Now n) {
        if (n.big.equals(TO_DAY_END)) return "до " + MIDNIGHT;
        return n.big + (n.tomorrow ? TOMORROW_SUFFIX : "");
    }

    /** Secondary formats may omit a repeated state word; the bulb and spoken text retain it. */
    public static List<String> tileFormats(Now n) {
        if (n.state == MAYBE && n.big.startsWith("до ")) {
            String clock = tileUntil(n);
            String full = "Можливо\n" + clock;
            return n.tomorrow ? List.of(full, clock, POSSIBLE_SHORT) : List.of(full);
        }
        String full = tileLine(n);
        if ((n.state == ON || n.state == OFF) && n.big.startsWith("до ")) {
            if (n.tomorrow) return Arrays.asList(full, tileUntil(n), tileState(n));
            return Arrays.asList(full, tileUntil(n));
        }
        return Collections.singletonList(full);
    }

    /** The state card for a screen reader, without pauses for the parts it does not have. */
    public static String describeNow(Now n, String detail) {
        StringBuilder b = new StringBuilder("Зараз за графіком: ").append(n.title);
        if (!n.since.isEmpty()) b.append(' ').append(n.since);
        if (!n.already.isEmpty()) b.append(", ").append(n.already);
        if (n.currentGap && !n.big.isEmpty()) b.append(' ').append(tileUntil(n));
        if (n.knownUntil > 0) b.append(" ").append(tileUntil(n));
        if (!n.hint.isEmpty() && !(n.dayEnd && n.hint.equals(TOMORROW_UNPUBLISHED))) b.append(". ").append(n.hint);
        if (!detail.isEmpty()) b.append(". ").append(detail);
        if (b.charAt(b.length() - 1) != '.') b.append('.');
        return b.toString();
    }

    /** Optional visual details remain available to a screen reader at every font size. */
    public static String heroDescription(Now n) {
        String detail = nextDetail(n);
        if (n.outageToMidnight) detail += ", " + NO_TOMORROW;
        if (n.dayEnd) detail = lastsToMidnight(n) + TO_SPACED + MIDNIGHT + ", " + NO_TOMORROW;
        if (n.next == ON && !n.endDetail.isEmpty())
            detail += (detail.isEmpty() ? "" : ". ") + "Світло " + n.endDetail + (n.endUnpublished ? ", " + NO_TOMORROW : "");
        return describeNow(n, detail);
    }

    /** A coming change with its clock; anything else is a statement about the schedule. */
    public static boolean hintIsEvent(Now n) {
        return n.next != UNKNOWN && n.change != 0;
    }

    /** Secondary line without brackets, with the known end of the next outage when available. */
    public static String nextDetail(Now n) {
        String text = n.hintIn;
        if (text.startsWith("(") && text.endsWith(")")) text = text.substring(1, text.length() - 1);
        int end = n.then.lastIndexOf(TO_SPACED);
        if (end >= 0 && (n.next == OFF || n.next == MAYBE)) {
            String what = n.next == MAYBE ? possible(n.state == OFF) : "світла не буде";
            text += (text.isEmpty() ? "" : " · ") + what + " " + n.then.substring(end + 1);
        }
        return text;
    }

    /** Label, exact clock (including tomorrow), and known end; no countdown on a widget. */
    public static String[] widgetNext(Now n) {
        if (n.next == UNKNOWN || n.change <= 0) return new String[] {"", "", ""};
        return new String[] {event(n) + (n.tomorrow ? TOMORROW_SUFFIX : ""), n.changeClock.isEmpty() ? hm(n.change) : n.changeClock, n.endDetail};
    }

    /** The event in a word or two, when the widget has no room for its full name. */
    static String compactEvent(Now now) {
        return now.next == MAYBE ? POSSIBLE_SHORT : event(now);
    }

    /** The coming change by name. After an outage, possible or not, power can only come back. */
    private static String event(Now n) {
        if (n.next == OFF) return "Вимкнуть";
        boolean dark = n.state == OFF || n.afterOff;
        if (n.next == MAYBE) return n.state == OFF ? "Можливо увімкнуть" : "Можливо вимкнуть";
        return dark ? "Увімкнуть" : "Буде світло";
    }

    /** A possible window: after an outage it can only bring power back. */
    private static boolean possibleRestoration(char previous) {
        return previous == '0';
    }

    private static String possibleTitle(boolean afterOff) {
        return afterOff ? POSSIBLE_SWITCH_ON : POSSIBLE_OUTAGE;
    }

    private static String possible(boolean afterOff) {
        return possibleTitle(afterOff).toLowerCase(Locale.ROOT);
    }

    /** The state the title on the right is coloured by: what comes, or the state that lasts to midnight. */
    public static int futureTitleState(Now n) {
        if (n.next != UNKNOWN) return n.next;
        return n.dayEnd ? n.state : UNKNOWN;
    }

    /** Tomorrow is not published: only what is known, the state lasts to midnight. */
    private static String lastsToMidnight(Now n) {
        if (n.state == ON) return NO_OUTAGES_WIDGET;
        return n.state == OFF ? "Без увімкнень" : NO_CHANGE;
    }

    /** Start clock plus its day, without squeezing the clock on a widget. */
    public static String[] widgetStart(Now n) {
        if (n.currentGap) return new String[] {"", ""};
        String value = n.since.isEmpty() ? n.big : n.since;
        int colon = value.indexOf(':');
        if (colon < 0) return new String[] {value, ""};
        int end = colon + 3;
        return new String[] {value.substring(0, end), value.substring(end).trim()};
    }

    public static String[] widgetFuture(Now n) {
        String[] next = widgetNext(n);
        if (!next[0].isEmpty()) return next;
        if (n.knownUntil > 0) return new String[] {GAP, n.big, n.tomorrow ? TOMORROW_SUFFIX.trim() : ""};
        if (n.currentGap) return new String[] {NO_DATA, n.big, GAP_NOW};
        if (n.state == UNKNOWN) return new String[] {"Далі", NO_SCHEDULE, ""};
        if (n.dayEnd) return new String[] {lastsToMidnight(n), "до " + MIDNIGHT, ""};
        if (n.state == ON && n.big.equals(NO_OUTAGES)) return new String[] {n.clearAllDay ? BOTH_DAYS : THROUGH_TOMORROW, NO_OUTAGES_WIDGET, ""};
        return new String[] {"Далі", NO_CHANGE, "до кінця графіка"};
    }

    static String spokenPercent(int share) {
        if (share < 0) return "немає даних";
        if (share % 100 >= 11 && share % 100 <= 14) return share + " відсотків";
        int last = share % 10;
        if (last == 1) return share + " відсоток";
        return share + (last >= 2 && last <= 4 ? " відсотки" : " відсотків");
    }

    static int statValue(DayStat d, int state) {
        if (state == ON) return d.on;
        if (state == OFF) return d.off;
        return state == MAYBE ? d.maybe : 0;
    }

    /** A number on a bar: a zero has no segment and no number. */
    public static String statLabel(DayStat d, int state) {
        return statKnown(d) && statValue(d, state) == 0 ? "" : statNumber(d, state);
    }

    /** The last line of the main screen; `latest` is null until the release was checked. */
    public static String versionLine(String current, String latest) {
        String line = "Версія " + current;
        return latest != null && newer(latest, current) ? line + " · є нова " + latest + ", завантажити ›" : line + " · що нового ›";
    }

    static boolean statKnown(DayStat d) {
        return d.known && d.on + d.off + d.maybe > 0;
    }

    /** Only a full published day supports an average or a share of its actual length. */
    static boolean statFull(DayStat d) {
        return d.known && (d.on + d.off + d.maybe) * 30 == dayMinutes(d.date);
    }

    public static int statKnownDays(List<DayStat> days) {
        int count = 0;
        for (DayStat d : days) if (statFull(d)) count++;
        return count;
    }

    public static int statAverageMinutes(List<DayStat> days, int state) {
        int count = 0;
        int halves = 0;
        for (DayStat d : days) if (statFull(d)) { count++; halves += statValue(d, state); }
        return count == 0 ? -1 : Math.round(halves * 30f / count);
    }

    public static int statShare(List<DayStat> days, int state) {
        int value = 0;
        int total = 0;
        for (DayStat d : days) if (statFull(d)) {
            value += statValue(d, state);
            total += d.on + d.off + d.maybe;
        }
        return total == 0 ? -1 : Math.round(value * 100f / total);
    }

    public static String statNumber(DayStat d, int state) {
        if (!statKnown(d)) return "—";
        int halves = statValue(d, state);
        return halves % 2 == 0 ? String.valueOf(halves / 2) : halves / 2 + ",5";
    }

    public static String describeStats(List<DayStat> days) {
        StringBuilder text = new StringBuilder("За графіком. ");
        for (DayStat d : days) {
            text.append(shortDate(d.date)).append(": ");
            if (!statKnown(d)) text.append("графіка немає");
            else {
                text.append("зі світлом ").append(hoursMinutes(d.on * 30)).append(", без світла ").append(hoursMinutes(d.off * 30));
                if (d.maybe > 0) text.append(", можливе вимкнення ").append(hoursMinutes(d.maybe * 30));
            }
            text.append(". ");
        }
        return text.toString().trim();
    }

    /** Where a run of an outage begins (OFF or MAYBE) and where the power comes back after it (ON). */
    private static List<int[]> changes(String day) {
        List<int[]> ch = new ArrayList<>();  // slot, kind
        int i = 0;
        while (i < day.length()) {
            char c = day.charAt(i);
            int j = i;
            while (j < day.length() && day.charAt(j) == c) j++;
            if (c == '0' || c == '3') {
                ch.add(new int[] {i, state(c)});
                if (j >= day.length() || day.charAt(j) == '1') ch.add(new int[] {j, ON});
            }
            i = j;
        }
        return ch;
    }

    /** The next change, the next outage and its end, into `order`; how many they are. */
    private static int mustShow(List<int[]> ch, int cur, List<int[]> order) {
        int[] next = null;
        int[] nextOff = null;
        for (int[] c : ch) {
            if (c[0] > cur && next == null) next = c;
            if (c[0] > cur && nextOff == null && c[1] != ON) nextOff = c;
        }
        if (next != null) order.add(next);
        if (nextOff != null && nextOff != next) order.add(nextOff);
        int off = ch.indexOf(nextOff);
        if (off >= 0 && off + 1 < ch.size() && ch.get(off + 1)[1] == ON) order.add(ch.get(off + 1));
        return order.size();
    }

    private static float clampX(float x, float half, float width) {
        return Math.max(half, Math.min(width - half, x));
    }

    private static boolean has(List<Label> l, int slot) {
        for (Label x : l) if (x.slot == slot) return true;
        return false;
    }

    private static boolean free(List<Label> l, float x, float span) {
        for (Label o : l) if (Math.abs(o.x - x) < span - 0.01f) return false;
        return true;
    }

    /** A label that must be shown, moved away from the one it touches, by at most its own width. */
    private static float aside(List<Label> l, float x, float span, float half, float width) {
        for (Label o : l) {
            if (Math.abs(o.x - x) >= span) continue;
            float moved = clampX(x >= o.x ? o.x + span : o.x - span, half, width);
            if (Math.abs(moved - x) <= span && free(l, moved, span)) return moved;
        }
        return x;
    }
}
