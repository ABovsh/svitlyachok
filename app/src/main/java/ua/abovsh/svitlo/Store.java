package ua.abovsh.svitlo;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Bounded requests. A check costs little while the schedule stands: the end of a file shows the source's
 * hashes of it and of the oblenergo's notice, and the file comes only when one of them changes. An answer already seen
 * is not sent again. The schedule is written with a new file only; everything a check updates lives apart, in a small
 * file. An obsolete primary source never hides a usable fallback.
 */
final class Store {
    static final int FAILED = 0;
    static final int SAME = 1;
    static final int NEW = 2;
    /** The source answered with less than the app already has: the next source gets its turn. */
    private static final int OLDER = 3;
    /** The first source has just failed: it is given time before another archive takes its place. */
    private static final int WAITS = 4;
    private static final String JSON = "json_";
    private static final String CHECKED = "checked_";
    private static final String EXPIRED = "expired_";  // the check after which another one is due at once
    private static final String ETAG = "etag_";
    private static final String URL_OF = "url_";
    private static final String WHOLE = "full_";
    private static final String SOURCE = "source_";
    private static final String DOWN = "down_";
    private static final String BLIND = "blind_";    // the first of two twins said in its file that it does not see the site
    private static final String NOTICE = "notice_";
    private static final String NOTICE_AT = "noticed_";  // when the file with that notice was collected
    private static final String TAIL = "tail_";      // the tag of the end of the file, seen at the last check
    private static final String PASSED = "passed_";  // a file of another source read and not taken: its address, tag and day
    private static final String[] SOURCES = {"first_", "second_"};  // what each source last said, see Answer
    private static final String CALM = "calm_";      // since when the days ahead are what they are, and their hash
    private static final String FAULT = "fault_";    // when no source answered though the internet worked
    private static final int MAX_BYTES = 2_000_000;
    private static final int TAIL_BYTES = 600;
    private static final String IF_NONE_MATCH = "If-None-Match";
    private static final Map<String, Logic.Data> parsed = new HashMap<>();
    private static final Map<String, String> parsedRaw = new HashMap<>();
    /** One check of a region at a time; different regions do not wait for each other. */
    private static final Map<String, ReentrantLock> FETCHING = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "request-deadline"); t.setDaemon(true); return t;
    });
    private Store() {}

    /** A job owns its cancellation; stopping one job cannot disconnect another caller. */
    static final class Request {
        volatile boolean stopped;
        long poll = Logic.POLL_S;  // how old an answer may be on this network
        boolean allQueues;  // The setup screen previews any queue in the region.
        boolean opening;  // The app was opened: a source asked two minutes ago is fresh enough, see Logic.dueOnOpen.

        boolean due(long checkedAt, long now) {
            return opening ? Logic.dueOnOpen(checkedAt, now) : Logic.dueForFetch(checkedAt, now, poll);
        }
        private final Set<Thread> workers = ConcurrentHashMap.newKeySet();
        private final Set<HttpURLConnection> connections = ConcurrentHashMap.newKeySet();
        void cancel() {
            stopped = true;
            for (Thread thread : workers) thread.interrupt();
            for (HttpURLConnection c : connections) DEADLINES.execute(c::disconnect);
            connections.clear();
        }
        void connect(HttpURLConnection c) throws IOException {
            connections.add(c);
            if (stopped) { connections.remove(c); c.disconnect(); throw new IOException("stopped"); }
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("feed", Context.MODE_PRIVATE); }
    private static SharedPreferences state(Context c) { return c.getSharedPreferences("feed_state", Context.MODE_PRIVATE); }
    static synchronized Logic.Data data(Context c, String region) {
        String raw = prefs(c).getString(JSON + region, null);
        if (raw == null) return null;
        Logic.Data d = parsed.get(region);
        if (!raw.equals(parsedRaw.get(region))) {
            try { d = Logic.parse(raw); } catch (Logic.BadFile e) { return null; }
            if (notices(region)) Logic.laterNotice(d, state(c).getString(NOTICE + region, ""), state(c).getLong(NOTICE_AT + region, 0));
            else d.notice = "";
            parsed.put(region, d);
            parsedRaw.put(region, raw);
        }
        Logic.touch(d, state(c).getLong(SOURCE + region, 0));
        d.calmSince = calmSince(c, region, d);
        if (state(c).getBoolean(DOWN + region, false)) d.sourceOk = false;
        long now = Sync.now();
        return Logic.withoutDraft(Logic.validAt(d, now), region, now);
    }
    private static long calmSince(Context c, String region, Logic.Data d) {
        if (!Logic.DRAFT_REGION.equals(region)) return 0;
        String[] calm = state(c).getString(CALM + region, "").split(" ");
        return calm.length == 2 && calm[1].equals(Logic.daysAhead(d, Logic.today(Sync.now()))) ? Long.parseLong(calm[0]) : 0;
    }

    /** Remembers when the source set the days ahead, for the region that posts drafts of them. */
    private static void calm(Context c, String region, Logic.Data d, Logic.Data shown) {
        LocalDate today = Logic.today(Sync.now());
        String ahead = Logic.DRAFT_REGION.equals(region) ? Logic.daysAhead(d, today) : "";
        if (ahead.isEmpty()) {  // taken back: when it returns, it is new again
            if (state(c).contains(CALM + region)) state(c).edit().remove(CALM + region).apply();
            return;
        }
        long known = calmSince(c, region, d);
        long since = known;
        if (since == 0) since = d.updated > 0 ? d.updated : Sync.now();
        // on the screen already: no change of it or of today makes it a draft
        if (Logic.sameDaysAhead(d, shown, today)) since = Math.min(since, Sync.now() - Logic.DRAFT_S);
        if (since != known) state(c).edit().putString(CALM + region, since + " " + ahead).apply();
    }

    private static boolean notices(String region) {
        Logic.Region r = Logic.region(region);
        return r != null && r.notices();
    }
    /** Versions before 1.7.1 kept these with the schedule: they are read there until the next check. */
    static long checkedAt(Context c, String region) {
        return state(c).getLong(CHECKED + region, prefs(c).getLong(CHECKED + region, 0));
    }

    /** The check from which the next one is counted; 0: it is due now. */
    static long countedFrom(Context c, String region) {
        long checked = checkedAt(c, region);
        return state(c).getLong(EXPIRED + region, -1) == checked ? 0 : checked;
    }
    private static String saved(Context c, String key) {
        return state(c).getString(key, prefs(c).getString(key, null));
    }
    /** Regions no place uses leave the phone. */
    static synchronized void keepOnly(Context c, Set<String> regions) {
        for (SharedPreferences p : new SharedPreferences[] {prefs(c), state(c)}) {
            SharedPreferences.Editor e = p.edit();
            for (String key : Logic.cacheKeysOutside(p.getAll().keySet(), regions)) e.remove(key);
            e.apply();
        }
        parsed.keySet().retainAll(regions);
        parsedRaw.keySet().retainAll(regions);
    }
    static boolean online(Context c) {
        return network(c, NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }
    /** Whether the network in use now is known to have this; no network has nothing. */
    static boolean network(Context c, int capability) {
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = m.getNetworkCapabilities(m.getActiveNetwork());
        return caps != null && caps.hasCapability(capability);
    }

    /** What the first (0) or the second (1) source of a region last said; Answer.NONE before its first answer. */
    static Sources.Answer answer(Context c, String region, int i) {
        return Sources.Answer.of(state(c).getString(SOURCES[i] + region, ""));
    }

    /** Whether the schedule stopped being renewed, and whose fault that is; null while it is fresh. */
    static Sources.Stale stale(Context c, String region, long now) {
        return Sources.stale(data(c, region), Logic.region(region), checkedAt(c, region), state(c).getLong(FAULT + region, 0),
                answer(c, region, 1), now);
    }

    /** The source of this address answered: with a file collected at `at`, or 0 when it said nothing new of that. */
    private static void heard(Context c, String region, String url, long at) {
        int i = Logic.region(region).urls[0].equals(url) ? 0 : 1;
        Sources.Answer last = answer(c, region, i);
        state(c).edit().putString(SOURCES[i] + region, new Sources.Answer(Math.max(at, last.at()), Sync.now(), true).text()).apply();
    }

    private static void unheard(Context c, String region, int i) {
        Sources.Answer last = answer(c, region, i);
        if (last.answers()) state(c).edit().putString(SOURCES[i] + region, new Sources.Answer(last.at(), last.heard(), false).text()).apply();
    }

    /** The last check of this region, with an answer or without. */
    static long tried(Context c, String region) {
        return Math.max(checkedAt(c, region), state(c).getLong(FAULT + region, 0));
    }

    private static String cameKey(String region) { return "came_" + region; }

    /** When tomorrow's schedule of this region appeared on each of the last days, see Sources.usualHours. */
    static String publications(Context c, String region) {
        return state(c).getString(cameKey(region), "");
    }

    /** A new file: remember the time when it was the first to bring tomorrow. */
    static void rememberPublication(Context c, String region, Logic.Data before, Logic.Data after, long checkedBefore, long now) {
        String known = publications(c, region);
        String next = Sources.withPublication(known, before, after, checkedBefore, now);
        if (!next.equals(known)) state(c).edit().putString(cameKey(region), next).apply();
    }

    /** What was known of a region before a check, and which archive it came from; `dated`: this version has asked before. */
    record Seen(Logic.Data data, long checked, String url, boolean dated) {}

    static Seen seen(Context c, String region) {
        return new Seen(data(c, region), checkedAt(c, region), saved(c, URL_OF + region), answer(c, region, 0).heard() > 0);
    }

    /** What a new file is compared with: another archive's view of the same publication is no news. */
    static Logic.Data compared(Context c, String region, Seen before) {
        Logic.Data after = data(c, region);
        String url = saved(c, URL_OF + region);
        if (before.data == null || after == null || before.url == null || before.url.equals(url) || Logic.region(region).twins()) return before.data;
        boolean later = before.dated && before.data.updated > 0 && after.updated > 0 && before.data.updated != after.updated;
        return later ? before.data : Logic.sameOutages(before.data, after);
    }

    static int fetch(Context c, String region, long deadlineMs, boolean always, Request request) {
        if (!online(c) || request.stopped) return FAILED;
        long remaining = deadlineMs == Long.MAX_VALUE ? 30_000 : Math.min(30_000, deadlineMs - System.currentTimeMillis());
        if (remaining <= 0) return FAILED;
        long end = SystemClock.elapsedRealtime() + remaining;
        request.workers.add(Thread.currentThread());
        ReentrantLock lock = FETCHING.computeIfAbsent(region, id -> new ReentrantLock());
        boolean locked = false;
        try {
            locked = lock.tryLock(remaining, TimeUnit.MILLISECONDS);
            if (!locked || request.stopped) return FAILED;
            return fetchLocked(c, region, end, always, request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); return FAILED;
        } finally { request.workers.remove(Thread.currentThread()); if (locked) lock.unlock(); }
    }
    private static int fetchLocked(Context c, String region, long end, boolean always, Request request) {
        if (!always && !request.due(countedFrom(c, region), Sync.now())) return SAME;
        Logic.Region source = Logic.region(region);
        if (source == null) return FAILED;
        int best = ask(c, source, end, request);
        if (best == WAITS) {  // the next check asks again: a job of its own or a message would be for nothing
            return always || !network(c, NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? FAILED : SAME;
        }
        if (best == OLDER) {
            state(c).edit().putLong(CHECKED + region, Sync.now()).apply();
            best = SAME;
        }
        if (best != FAILED) {
            if (state(c).contains(FAULT + region)) state(c).edit().remove(FAULT + region).apply();
        } else if (!expired(request, end) && network(c, NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            state(c).edit().putLong(FAULT + region, Sync.now()).apply();
        }
        return best;
    }

    /** The sources in their order, until one gives a current schedule and still works. */
    private static int ask(Context c, Logic.Region source, long end, Request request) {
        int best = FAILED;
        for (int i = 0; i < source.urls.length && !expired(request, end); i++) {
            if (i > 0 && best == FAILED && !request.allQueues && firstMayReturn(c, source)) return WAITS;
            int result = askSource(c, source, i, end, request);
            if (i == 0 && result == OLDER) stillBlind(c, source.id);
            best = better(best, result);
            if ((result == SAME || result == NEW) && Logic.settled(data(c, source.id), source, Sync.now())) return best;
        }
        return best;
    }

    private static int askSource(Context c, Logic.Region source, int index, long end, Request request) {
        // Keep time for a backup even when the primary accepts a connection and goes silent.
        long attemptEnd = index + 1 < source.urls.length
                ? RegionalFeed.officialEnd(SystemClock.elapsedRealtime(), end) : end;
        int result = fetchFrom(c, source.id, source.urls[index], attemptEnd, request);
        if (result == FAILED && !expired(request, end)) unheard(c, source.id, index);
        return result;
    }

    /**
     * A failed request to the first source is no reason to take another archive, which may differ in details and
     * would tell of changes nobody made: its own schedule stands while it is current and the failure is recent.
     */
    private static boolean firstMayReturn(Context c, Logic.Region source) {
        if (source.twins() || !source.urls[0].equals(saved(c, URL_OF + source.id))) return false;
        Logic.Data d = data(c, source.id);
        long now = Sync.now();
        long heard = answer(c, source.id, 0).heard();
        if (heard <= 0) heard = checkedAt(c, source.id);
        return now - heard < Logic.GRACE_S && Logic.settled(d, source, now) && (d.none || hasToday(d)) && covers(c, source.id, d);
    }

    /** Every place has today's schedule: the operator of one region answers queue by queue, a file has them all. */
    private static boolean covers(Context c, String region, Logic.Data d) {
        if (d == null) return false;
        if (d.none || !RegionalFeed.IF.equals(region)) return true;
        for (Logic.Place p : Prefs.places(c)) {
            if (p.region.equals(region) && Logic.day(d, p.group, Logic.today(Sync.now())) == null) return false;
        }
        return true;
    }

    /** Of the answers of two sources the one that says more: a new file, the same one, an older one, none. */
    private static int better(int one, int other) {
        for (int result : new int[] {NEW, SAME, OLDER}) if (one == result || other == result) return result;
        return FAILED;
    }
    private static boolean expired(Request request, long end) {
        return request.stopped || SystemClock.elapsedRealtime() >= end;
    }
    private static int fetchFrom(Context c, String region, String url, long end, Request request) {
        if (!url.startsWith("https://")) return FAILED;
        if (RegionalFeed.API.equals(url)) return official(c, end, request);
        return unchanged(c, region, url, end, request) ? SAME : download(c, region, url, end, request);
    }

    /** The last bytes of the file: true when they prove the stored schedule is still the source's. */
    private static boolean unchanged(Context c, String region, String url, long end, Request request) {
        Logic.Data cached = data(c, region);
        Logic.Region source = Logic.region(region);
        boolean stored = url.equals(saved(c, URL_OF + region));
        if (cached == null || !(stored || source.twins()) || passedTag(c, region, url) != null || state(c).contains(NOTICE + region)
                || Logic.needsWholeFile(cached.hash, state(c).getLong(WHOLE + region, 0), Sync.now())) return false;
        String seen = stored ? state(c).getString(TAIL + region, null) : null;
        try (Call call = new Call(url, end, request)) {
            call.conn.setRequestProperty("Accept-Encoding", "identity");
            call.conn.setRequestProperty("Range", "bytes=-" + TAIL_BYTES);
            if (seen != null) call.conn.setRequestProperty(IF_NONE_MATCH, seen);
            int code = call.conn.getResponseCode();
            if (seen != null && code == HttpURLConnection.HTTP_NOT_MODIFIED && !expired(request, end)) {
                call.finishEmpty();
                state(c).edit().putLong(CHECKED + region, Sync.now()).apply();
                heard(c, region, url, 0);
                return true;
            }
            if (code != HttpURLConnection.HTTP_PARTIAL) return false;
            Logic.Tail tail = Logic.tail(call.body(end));
            // a new notice of DTEK comes with the whole file, though the schedule stands
            if (tail == null || !tail.hash.equals(cached.hash) || expired(request, end)
                    || (source.notices() && !tail.noticeHash.equals(cached.noticeHash))) return false;
            confirm(c, source, url, tail, call.conn.getHeaderField("ETag"));
            return true;
        } catch (IOException | RuntimeException e) {
            return false;  // the whole file decides, or says what is wrong
        }
    }

    /** The end of a file with the stored schedule: when its source looked at the site, and whether it got through. */
    private static void confirm(Context c, Logic.Region source, String url, Logic.Tail tail, String tag) {
        String region = source.id;
        SharedPreferences.Editor e = state(c).edit().putLong(CHECKED + region, Sync.now());
        String stored = saved(c, URL_OF + region);
        if (!url.equals(stored) && url.equals(source.urls[0])) {  // it caught up with its twin: it is the first again
            e.putString(URL_OF + region, url).remove(ETAG + region);
            stored = url;
        }
        if (url.equals(stored)) e.putString(TAIL + region, tag);
        // a failed attempt keeps the time of the last one that got the schedule
        if (tail.ok) e.putLong(SOURCE + region, Math.max(tail.at, state(c).getLong(SOURCE + region, 0))).remove(DOWN + region);
        else e.putBoolean(DOWN + region, true);
        e.apply();
        heard(c, region, url, tail.ok ? tail.at : 0);
    }

    /** The tag of this address's file when it was read and not taken; the choice is made anew every day. */
    private static String passedTag(Context c, String region, String url) {
        String[] passed = state(c).getString(PASSED + region, "").split("\n", 3);
        return passed.length == 3 && passed[0].equals(url) && passed[2].equals(choice(c, region)) ? passed[1] : null;
    }

    private static void pass(Context c, String region, String url, String tag) {
        if (tag != null) state(c).edit().putString(PASSED + region, url + "\n" + tag + "\n" + choice(c, region)).apply();
    }

    /** What a choice between two files depends on besides the files themselves. */
    private static String choice(Context c, String region) {
        return Logic.today(Sync.now()) + (Logic.currentData(data(c, region), Sync.now()) ? "+" : "-");
    }

    private static int download(Context c, String region, String url, long end, Request request) {
        try (Call call = new Call(url, end, request)) {
            boolean validCache = data(c, region) != null;
            String passed = passedTag(c, region, url);
            String known = passed;
            if (known == null && validCache && url.equals(saved(c, URL_OF + region))) known = saved(c, ETAG + region);
            if (known != null) call.conn.setRequestProperty(IF_NONE_MATCH, known);
            int code = call.conn.getResponseCode();
            if (expired(request, end)) return FAILED;
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && known != null) {
                return seenAgain(c, region, url, call, passed != null);
            }
            if (code != 200) return FAILED;
            String raw = call.body(end);
            String tag = call.conn.getHeaderField("ETag");
            int result = save(c, region, url, raw, tag, end, request);
            if (result == OLDER) pass(c, region, url, tag);
            return result;
        } catch (IOException | Logic.BadFile | RuntimeException e) {
            return FAILED;
        }
    }

    /** The file is the one read before: the stored one, or one not taken then and not better now. */
    private static int seenAgain(Context c, String region, String url, Call call, boolean passed) {
        if (!passed && RegionalFeed.IF.equals(region) && !hasToday(data(c, region))) return FAILED;
        call.finishEmpty();
        heard(c, region, url, 0);
        if (passed) return OLDER;
        state(c).edit().putLong(CHECKED + region, Sync.now()).putLong(WHOLE + region, Sync.now()).apply();
        return SAME;
    }

    private static Set<String> officialQueues(Context c, boolean all) {
        Set<String> queues = new java.util.LinkedHashSet<>();
        for (Logic.Place place : Prefs.places(c)) {
            String queue = Logic.queue(place.group);
            if (RegionalFeed.IF.equals(place.region) && queue.matches("[1-6]\\.[12]")) queues.add(queue);
        }
        if (all || queues.isEmpty()) {
            for (int i = 0; i < 12; i++) queues.add(RegionalFeed.queue(i));
        }
        return queues;
    }

    private static int official(Context c, long end, Request request) {
        String region = RegionalFeed.IF;
        Set<String> queues = officialQueues(c, request.allQueues);
        org.json.JSONObject days = new org.json.JSONObject();
        try {
            for (String queue : queues) {
                if (expired(request, end)) return FAILED;
                try (Call call = new Call(RegionalFeed.API + queue, end, request)) {
                    if (call.conn.getResponseCode() != 200) return FAILED;
                    RegionalFeed.addQueue(days, queue, call.body(end));
                }
            }
            if (!RegionalFeed.covers(days, queues, Logic.today(Sync.now()))) return FAILED;
            String raw = new org.json.JSONObject().put("region", region).put("days", days)
                    .put("updated", Long.toString(Sync.now())).toString();
            int result = save(c, region, RegionalFeed.API, raw, null, end, request);
            // a queue chosen while these were on their way is still to be asked for
            if (!queues.containsAll(officialQueues(c, false))) expire(c, region);
            return result;
        } catch (IOException | org.json.JSONException | Logic.BadFile | RuntimeException e) {
            return FAILED;
        }
    }

    /** Whether today's schedule of this place's queue is stored: the operator of one region answers queue by queue. */
    static boolean knows(Context c, Logic.Place p) {
        return Logic.day(data(c, p.region), p.group, Logic.today(Sync.now())) != null;
    }

    /** The next check of this region is due now, whatever the last one brought. */
    static void expire(Context c, String region) {
        state(c).edit().putLong(EXPIRED + region, checkedAt(c, region)).apply();
    }

    private static boolean hasToday(Logic.Data data) {
        return data != null && data.days.containsKey(Logic.today(Sync.now()));
    }

    private static int save(Context c, String region, String url, String raw, String etag,
                            long end, Request request) throws Logic.BadFile {
        Logic.Data candidate = Logic.parse(raw);
        if (expired(request, end)) return FAILED;
        if (RegionalFeed.IF.equals(region) && !RegionalFeed.API.equals(url) && !hasToday(candidate)) return FAILED;
        heard(c, region, url, candidate.sourceTime);
        boolean first = firstTwin(region, url);
        looked(c, region, first, candidate);
        Logic.Data previous = data(c, region);
        if (RegionalFeed.API.equals(url) && url.equals(saved(c, URL_OF + region))
                && previous != null && candidate.days.equals(previous.days)) {
            state(c).edit().putLong(CHECKED + region, Sync.now()).putLong(SOURCE + region, Sync.now()).apply();
            return SAME;
        }
        if (!Logic.preferData(candidate, previous, Sync.now())) {
            keepNotice(c, region, candidate, previous);
            return OLDER;
        }
        String from = saved(c, URL_OF + region);
        if (from != null && !from.equals(url) && covers(c, region, previous)
                && !Logic.preferSource(candidate, previous, Logic.region(region), url, Sync.now())) {
            if (first && candidate.sourceOk) sees(c, region);
            return OLDER;
        }
        calm(c, region, candidate, previous);
        String kept = Logic.compactFile(raw);
        boolean same = kept.equals(prefs(c).getString(JSON + region, null));
        if (!same) prefs(c).edit().putString(JSON + region, kept).remove(CHECKED + region).remove(ETAG + region).remove(URL_OF + region).apply();
        if (state(c).contains(NOTICE + region)) forgetParsed(region);
        state(c).edit().remove(NOTICE + region).remove(NOTICE_AT + region).putString(ETAG + region, etag).putString(URL_OF + region, url)
                .putLong(CHECKED + region, Sync.now()).putLong(WHOLE + region, Sync.now()).remove(SOURCE + region).remove(DOWN + region)
                .remove(TAIL + region).remove(PASSED + region).apply();
        return same ? SAME : NEW;
    }

    private static boolean firstTwin(String region, String url) {
        Logic.Region source = Logic.region(region);
        return source != null && source.twins() && source.urls[0].equals(url);
    }

    /** What the first of two twins says about its own sight is kept, whatever becomes of its file. */
    private static void looked(Context c, String region, boolean first, Logic.Data candidate) {
        if (first && candidate.sourceOk == state(c).getBoolean(BLIND + region, false)) {
            state(c).edit().putBoolean(BLIND + region, !candidate.sourceOk).apply();
        }
    }

    /** The first of two twins, behind the other one, has looked at the site and seen it; the other one speaks after it. */
    private static void sees(Context c, String region) {
        if (!state(c).getBoolean(DOWN + region, false)) return;
        state(c).edit().remove(DOWN + region).apply();
        forgetParsed(region);  // the schedule in memory remembers the last word
    }

    /**
     * A blind first twin stays blind until its file says otherwise, also when the file stands still or has only days
     * gone by. One that rests and was not blind says nothing here: it has not looked.
     */
    private static void stillBlind(Context c, String region) {
        if (state(c).getBoolean(BLIND + region, false)) state(c).edit().putBoolean(DOWN + region, true).apply();
    }

    /** A file without a usable schedule may still carry a newer notice of the oblenergo: the schedule stays, the notice is told. */
    private static void keepNotice(Context c, String region, Logic.Data candidate, Logic.Data previous) {
        if (!notices(region) || candidate.notice.isEmpty() || candidate.sourceTime <= previous.sourceTime
                || candidate.notice.equals(previous.notice)) return;
        state(c).edit().putString(NOTICE + region, candidate.notice).putLong(NOTICE_AT + region, candidate.sourceTime).apply();
        forgetParsed(region);
    }

    private static synchronized void forgetParsed(String region) {
        parsed.remove(region);
        parsedRaw.remove(region);
    }

    /** One request within its deadline. A connection read to its end stays open for the next region. */
    private static final class Call implements Closeable {
        final HttpURLConnection conn;
        private final Request request;
        private final ScheduledFuture<?> watchdog;
        private boolean reusable;

        Call(String url, long end, Request request) throws IOException {
            this.request = request;
            int remaining = (int) Math.max(1, end - SystemClock.elapsedRealtime());
            conn = (HttpURLConnection) new URL(url).openConnection();
            request.connect(conn);
            watchdog = DEADLINES.schedule(conn::disconnect, remaining, TimeUnit.MILLISECONDS);
            conn.setConnectTimeout(Math.min(8000, remaining));
            conn.setReadTimeout(Math.min(10000, remaining));
            conn.setRequestProperty("User-Agent", "Svitlyachok/" + BuildConfig.VERSION_NAME + " (Android)");
        }

        String body(long end) throws IOException {
            String text = read(end);
            reusable = true;
            return text;
        }

        /** A 304 has no body: closing it hands the connection back. */
        void finishEmpty() {
            try { conn.getInputStream().close(); reusable = true; }
            catch (IOException | RuntimeException ignored) { reusable = false; }
        }

        private String read(long end) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) != -1;) {
                    if (request.stopped || SystemClock.elapsedRealtime() >= end) throw new IOException("deadline");
                    if (out.size() + n > MAX_BYTES) throw new IOException("too large");
                    out.write(buf, 0, n);
                }
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }

        @Override public void close() {
            watchdog.cancel(false);
            request.connections.remove(conn);
            if (!reusable) conn.disconnect();
        }
    }

}
