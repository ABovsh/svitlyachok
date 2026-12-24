package ua.abovsh.svitlo;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The oblenergos and the archives that copy their schedules. They keep a truth of their own and know nothing of
 * the app: each archive answers with what it had collected by then, in the format of the real one.
 */
final class SimWorld {
    static final String WORKS = "works";
    static final String DOWN = "down";      // it does not answer
    static final String STILL = "still";    // it answers with an old file
    static final String BLIND = "blind";    // it says that the site gave it nothing
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final Map<String, String> WORDS = Map.of("11", "yes", "00", "no", "01", "first", "10", "second",
            "33", "maybe", "31", "mfirst", "13", "msecond", "22", "unknown");
    private static final int TAIL = 600;
    /** The regions of DTEK: two archives of one making, which mark the version of a schedule. */
    static final List<String> TWINS = List.of("kyiv", "kyiv_region", "dnipro", "odesa");
    /** How long the first archive of a region may stand still before the reserve has to be asked, in hours. */
    private static final Map<String, Double> STANDS = Map.of("kyiv", 1., "kyiv_region", 1., "dnipro", 1., "odesa", 1.,
            "zaporizhzhia", 24., "chernivtsi", 1.5, "vinnytsia", 2., "sumy", 2., "lutsk", 2.);
    static final long GRACE = 3600;

    /** What the site of one oblenergo showed from `at` on. */
    record Page(long at, Map<LocalDate, Map<String, String>> days, String notice, boolean clear) {}

    private record Mode(long since, String name) {}

    private final Map<String, List<Page>> pages = new HashMap<>();
    private final Map<String, Mode> modes = new HashMap<>();
    /** Every request: its address and when. */
    final Map<String, List<Long>> asked = new HashMap<>();
    /** The clock of the phone, moved on by a slow answer. */
    java.util.function.LongConsumer pass = seconds -> { };
    long slow;
    /** What happens on the phone while the next answer is on its way. */
    Runnable meanwhile;

    // ---- the oblenergo ----------------------------------------------------------------

    Page page(String region, long now) {
        Page last = null;
        for (Page page : pages.getOrDefault(region, List.of())) if (page.at <= now) last = page;
        return last;
    }

    private void show(String region, long now, java.util.function.Consumer<Map<LocalDate, Map<String, String>>> change, String notice) {
        Page old = page(region, now);
        Map<LocalDate, Map<String, String>> days = new TreeMap<>();
        if (old != null) old.days.forEach((day, queues) -> days.put(day, new TreeMap<>(queues)));
        change.accept(days);
        String words = notice != null || old == null ? notice : old.notice;
        boolean clear = old != null && old.clear;
        pages.computeIfAbsent(region, r -> new ArrayList<>()).add(new Page(now, days, words == null ? "" : words, clear));
    }

    /** The oblenergo takes every schedule off its site: no outages at all; and puts them back. */
    void clear(String region, boolean clear, long now) {
        Page old = page(region, now);
        if (old != null) pages.get(region).add(new Page(now, old.days, old.notice, clear));
    }

    /** The most requests for one address within the last hour. */
    long hurry(long now) {
        return asked.values().stream().mapToLong(times -> times.stream().filter(at -> at > now - 3600).count()).max().orElse(0);
    }

    /** Since when the site says of this day what it says now. */
    long since(String region, LocalDate day, long now) {
        long since = 0;
        Map<String, String> last = null;
        for (Page page : pages.getOrDefault(region, List.of())) {
            Map<String, String> said = page.days.get(day);
            if (page.at > now || said == null || said.equals(last)) continue;  // gone for minutes and back is the same day
            last = said;
            since = page.at;
        }
        return since;
    }

    /** Whether any queue has an outage on this day from six in the morning on. */
    boolean daytime(String region, LocalDate day, long now) {
        Page page = page(region, now);
        return page != null && !page.clear && page.days.containsKey(day)
                && page.days.get(day).values().stream().anyMatch(slots -> slots.indexOf('0', 12) >= 0 || slots.indexOf('3', 12) >= 0);
    }

    /** Whether the site changed at this minute of any day. */
    boolean changedAt(String region, String clock) {
        return pages.getOrDefault(region, List.of()).stream().anyMatch(page -> SimTruth.time(page.at).equals(clock));
    }

    void publish(String region, String queue, LocalDate day, String slots, long now) {
        show(region, now, days -> days.computeIfAbsent(day, d -> new TreeMap<>()).put(queue, slots), null);
    }

    void drop(String region, LocalDate day, long now) { show(region, now, days -> days.remove(day), null); }

    void notice(String region, String words, long now) { show(region, now, days -> { }, words); }

    String day(String region, String queue, LocalDate day, long now) {
        Page page = page(region, now);
        if (page != null && page.clear) return "1".repeat(48);
        return page == null || !page.days.containsKey(day) ? null : full(region, page.days.get(day)).get(queue);
    }

    /** A site always shows every queue: one the life never named goes as the first named one. */
    private static Map<String, String> full(String region, Map<String, String> named) {
        Map<String, String> out = new TreeMap<>(named);
        String any = named.values().iterator().next();
        for (String queue : Logic.defaultGroups(region)) out.putIfAbsent(queue, any);
        return out;
    }

    // ---- the archives -----------------------------------------------------------------

    void archive(String region, int which, String mode, long now) {
        String[] urls = Logic.region(region).urls;
        if (which < urls.length) modes.put(urls[which], new Mode(now, mode));
    }

    /** In seconds; 0: nobody can tell that it stands still. */
    static long stands(String region) { return Math.round(STANDS.getOrDefault(region, 0.) * 3600); }

    String mode(String region, int which) {
        String[] urls = Logic.region(region).urls;
        return which < urls.length ? modes.getOrDefault(urls[which], new Mode(0, WORKS)).name : DOWN;
    }

    /** Since when every archive of the region has stood still at a file without any outages; 0: it is not so. */
    long calmStill(String region) {
        long since = 0;
        for (String url : Logic.region(region).urls) {
            Mode mode = modes.get(url);
            if (mode == null || !STILL.equals(mode.name)) return 0;
            since = Math.max(since, mode.since);
        }
        Page page = page(region, since);
        return page != null && page.clear ? since : 0;
    }

    /** Whether the file at which the first archive stands still says anything of today or of later. */
    boolean stillCurrent(String region, long now) {
        Mode mode = modes.get(Logic.region(region).urls[0]);
        Page page = mode == null ? null : page(region, look(mode.since));
        return page == null || page.clear || page.days.keySet().stream().anyMatch(day -> !day.isBefore(Logic.today(now)));
    }

    /** Whether any archive gives no answer now: then one check asks twice, and the other archive as well. */
    boolean down() { return modes.values().stream().anyMatch(mode -> DOWN.equals(mode.name)); }

    private static final long NEVER = 24 * 3600L;

    private static final int HANGS = 0;
    private static final int SPOILED = 1;

    /** A source that is down takes the call and never says a word, or gives a file that is none, or refuses at once: its first minute tells. */
    static int kind(Mode mode) { return (int) (mode.since / 60 % 3); }

    boolean hangs(String url) {
        Mode mode = modes.get(source(url));
        return mode != null && DOWN.equals(mode.name) && kind(mode) == HANGS;
    }

    /** Whether somebody can say that nothing has changed: a file written with a change only does not. */
    boolean confirmed(String region) { return WORKS.equals(mode(region, 0)) && (!restful(region, 0) || WORKS.equals(mode(region, 1))); }

    /** Since when no source of the region answers or sees the site, and says so; 0: one does. */
    long silent(String region) {
        long since = 0;
        for (String url : Logic.region(region).urls) {
            Mode mode = modes.get(url);
            if (mode == null || !DOWN.equals(mode.name) && !(BLIND.equals(mode.name) && TWINS.contains(region))) return 0;
            since = Math.max(since, mode.since);
        }
        return since;
    }

    /** The one trouble that every source of the region has for at least this long; empty: they differ, or one works. */
    String trouble(String region, long now, long lasting) {
        Set<String> names = new HashSet<>();
        for (String url : Logic.region(region).urls) {
            Mode mode = modes.get(url);
            names.add(mode == null || now - mode.since < lasting ? "" : mode.name);
        }
        return names.size() == 1 ? names.iterator().next() : "";
    }

    /** These are written with a change only; the others all the time. */
    private static boolean restful(String region, int which) {
        return which == 0 && List.of("kyiv", "kyiv_region", "dnipro", "odesa", "zaporizhzhia", "kropyvnytskyi").contains(region);
    }

    private static long look(long now) { return now - now % 300; }

    String file(String url, long now) throws JSONException {
        Mode mode = modes.getOrDefault(source(url), new Mode(0, WORKS));
        boolean down = DOWN.equals(mode.name);
        if (down && kind(mode) != SPOILED) return null;
        long until = down || WORKS.equals(mode.name) ? now : Math.min(now, mode.since);
        for (Logic.Region region : Logic.regions()) {
            for (int i = 0; i < region.urls.length; i++) {
                if (!region.urls[i].equals(source(url))) continue;
                boolean itself = url.startsWith(RegionalFeed.API);
                String file = itself ? official(region.id, url.substring(RegionalFeed.API.length()), until, now) : archived(region, i, until, now, mode.name);
                return down && file != null ? spoiled(file, now, mode.since / 180 % 2 == 0) : file;
            }
        }
        return null;
    }

    /** The operator that is asked itself has an address for every queue. */
    private static String source(String url) { return url.startsWith(RegionalFeed.API) ? RegionalFeed.API : url; }

    /** A file that is no schedule: cut short, without half of its queues, with a word nobody knows, or without today. */
    private static String spoiled(String file, long now, boolean strange) throws JSONException {
        if (file.startsWith("[")) {
            JSONArray days = new JSONArray(file);
            if (strange) {  // whatever this word means, it is not the schedule
                for (int i = 0; i < days.length(); i++) {
                    JSONObject queues = days.getJSONObject(i).getJSONObject("queues");
                    queues.put(queues.keys().next(), new JSONArray().put(new JSONObject().put("from", "00:00").put("to", "00:00").put("status", 7)));
                }
                return days.toString();
            }
            JSONArray left = new JSONArray();
            for (int i = 0; i < days.length(); i++) {
                if (!days.getJSONObject(i).getString("eventDate").equals(Logic.today(now).format(DATE))) left.put(days.get(i));
            }
            return left.toString();
        }
        JSONObject whole = new JSONObject(file);
        if (!whole.has("days")) return file.substring(0, file.length() * 2 / 3);
        for (java.util.Iterator<String> day = whole.getJSONObject("days").keys(); day.hasNext();) {
            JSONObject queues = whole.getJSONObject("days").getJSONObject(day.next());
            for (int queue = 1; queue <= 6; queue++) queues.remove(Integer.toString(queue));
        }
        return whole.toString();
    }

    private String archived(Logic.Region region, int which, long until, long now, String mode) throws JSONException {
        long seen = look(until);
        Page page = page(region.id, seen);
        if (page == null) return null;
        long written = restful(region.id, which) ? Math.min(seen, look(page.at + 299)) : seen;
        if (RegionalFeed.CV.equals(region.id) && which == 0) return own(region.id, page, written);
        return common(region, page, written, BLIND.equals(mode) ? look(now) : 0);
    }

    /** The file of the community archives; `blind`: when the last look at the site gave nothing. */
    private static String common(Logic.Region region, Page page, long written, long blind) throws JSONException {
        JSONObject data = new JSONObject();
        for (Map.Entry<LocalDate, Map<String, String>> day : kept(page, written).entrySet()) {
            JSONObject queues = new JSONObject();
            for (Map.Entry<String, String> queue : full(region.id, day.getValue()).entrySet()) queues.put(queue.getKey(), hours(queue.getValue()));
            data.put(Long.toString(day.getKey().atStartOfDay(Logic.KYIV).toEpochSecond()), queues);
        }
        JSONObject fact = new JSONObject().put("data", page.clear ? new JSONArray() : data).put("update", Logic.z(page.at).format(CLOCK));
        JSONObject file = new JSONObject().put("lastUpdated", Instant.ofEpochSecond(written).toString()).put("fact", fact);
        if (!TWINS.contains(region.id)) return file.toString();
        if (!page.notice.isEmpty()) file.put("attention", new JSONObject().put("text", page.notice));
        JSONObject meta = new JSONObject().put("contentHash", hash(fact.get("data").toString()));
        meta.put("attentionHash", page.notice.isEmpty() ? JSONObject.NULL : hash(page.notice));
        JSONObject status = new JSONObject().put("ok", blind == 0).put("at", Instant.ofEpochSecond(blind == 0 ? written : blind).toString());
        return file.put("meta", meta).put("lastUpdateStatus", status).toString();
    }

    /** An archive drops the days gone at its first look after midnight; with nothing newer it keeps the last one. */
    private static Map<LocalDate, Map<String, String>> kept(Page page, long written) {
        TreeMap<LocalDate, Map<String, String>> days = new TreeMap<>(page.days);
        Map<LocalDate, Map<String, String>> ahead = days.tailMap(Logic.today(written));
        return ahead.isEmpty() && !days.isEmpty() ? days.tailMap(days.lastKey()) : ahead;
    }

    private static JSONObject hours(String slots) throws JSONException {
        JSONObject hours = new JSONObject();
        for (int i = 0; i < 24; i++) hours.put(Integer.toString(i + 1), WORDS.get(slots.substring(2 * i, 2 * i + 2)));
        return hours;
    }

    private static String hash(String text) {
        return java.util.UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
    }

    /** The file of our own collector: all twelve groups of every day. */
    private static String own(String region, Page page, long written) throws JSONException {
        JSONObject days = new JSONObject();
        for (Map.Entry<LocalDate, Map<String, String>> day : kept(page, written).entrySet()) {
            days.put(day.getKey().toString(), new JSONObject(full(region, day.getValue())));
        }
        return new JSONObject().put("region", region).put("updated", Logic.z(page.at).toOffsetDateTime().toString())
                .put("checked", Logic.z(written).toOffsetDateTime().toString()).put("days", days).toString();
    }

    /** The answer of the oblenergo that is asked itself, one queue at a time. */
    private String official(String region, String queue, long until, long now) throws JSONException {
        JSONArray days = new JSONArray();
        Page page = page(region, until);
        if (page == null) return days.toString();
        for (Map.Entry<LocalDate, Map<String, String>> day : kept(page, now).entrySet()) {
            String slots = full(region, day.getValue()).get("GPV" + queue);
            days.put(new JSONObject().put("eventDate", day.getKey().format(DATE)).put("queues", new JSONObject().put(queue, cuts(slots))));
        }
        return days.toString();
    }

    private static JSONArray cuts(String slots) throws JSONException {
        JSONArray cuts = new JSONArray();
        int from = slots.indexOf('0');
        while (from >= 0) {
            int to = slots.indexOf('1', from);
            if (to < 0) to = 48;
            cuts.put(new JSONObject().put("from", clock(from)).put("to", to == 48 ? "00:00" : clock(to)).put("status", 1));
            from = slots.indexOf('0', to);
        }
        return cuts;
    }

    private static String clock(int slot) { return String.format(java.util.Locale.ROOT, "%02d:%02d", slot / 2, slot % 2 * 30); }

    // ---- the wire ---------------------------------------------------------------------

    HttpURLConnection open(URL url) {
        if (schedule(url)) asked.computeIfAbsent(url.toString(), u -> new ArrayList<>()).add(Sync.now());
        return new Answer(url);
    }

    private static boolean schedule(URL url) {
        return "raw.githubusercontent.com".equals(url.getHost()) || url.toString().startsWith(RegionalFeed.API);
    }

    /** Answers like GitHub: a tag for the file, another for its end, and nothing at all when the asker has it. */
    private final class Answer extends HttpURLConnection {
        private String body;
        private int code;
        private final long began = Sync.now();

        Answer(URL url) { super(url); }

        @Override public void connect() { /* the answer comes with its code */ }
        @Override public void disconnect() { /* nothing is open */ }
        @Override public boolean usingProxy() { return false; }

        private boolean end() { return getRequestProperty("Range") != null; }

        @Override public String getHeaderField(String name) {
            if (!"ETag".equals(name) || body == null || url.toString().startsWith(RegionalFeed.API)) return null;
            return (end() ? "\"end-" : "\"file-") + hash(body) + "\"";
        }

        @Override public int getResponseCode() throws IOException {
            if (code != 0) return code;
            if (!schedule(url)) return HTTP_UNAVAILABLE;
            long answers = hangs(url.toString()) ? NEVER : slow;
            if (answers > 0) {
                long wait = Math.min(answers, getReadTimeout() / 1000L);
                pass.accept(Math.max(0, began + wait - Sync.now()));  // two requests of one moment wait side by side
                if (wait < answers) throw new SocketTimeoutException("slow");
            }
            Runnable during = meanwhile;
            meanwhile = null;
            if (during != null) during.run();
            try {
                body = file(url.toString(), Sync.now());
            } catch (JSONException e) {
                throw new IOException(e);
            }
            code = body == null ? HTTP_UNAVAILABLE : found();
            return code;
        }

        private int found() {
            String has = getRequestProperty("If-None-Match");
            if (has != null && has.equals(getHeaderField("ETag"))) return HTTP_NOT_MODIFIED;
            return end() ? HTTP_PARTIAL : HTTP_OK;
        }

        @Override public InputStream getInputStream() throws IOException {
            if (getResponseCode() == HTTP_UNAVAILABLE) throw new IOException("unavailable");
            String text = code == HTTP_NOT_MODIFIED ? "" : body;
            if (code == HTTP_PARTIAL) text = text.substring(Math.max(0, text.length() - TAIL));
            return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
