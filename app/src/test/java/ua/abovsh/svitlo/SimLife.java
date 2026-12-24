package ua.abovsh.svitlo;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Lives a plan through in the real code of the app, with a clock that jumps from one wake to the next. */
final class SimLife {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss");

    /** More wakes than this between two steps, a day at most, and the app would drain the battery. */
    private static final int AWAKE = 1500;

    final SimPlan plan;
    final SimWorld world = new SimWorld();
    final SimPhone phone;
    final SimRules rules;
    /** The class of the test draws real letters, so what does not fit can be seen. */
    boolean measured;
    final List<String> diary = new ArrayList<>();
    /** The first break of every rule, by its name. */
    final Map<String, String> broken = new LinkedHashMap<>();
    /** The ids the app gave to the places of the plan. */
    final Map<String, String> ids = new LinkedHashMap<>();

    SimLife(SimPlan plan) {
        this.plan = plan;
        phone = new SimPhone(plan.at(0, java.time.LocalTime.MIDNIGHT));
        world.pass = seconds -> phone.clock(SimPhone.now() + seconds);
        FakeNet.install(world::open);
        rules = new SimRules(this);
    }

    /** Whatever a person could read, each time it changed: two versions of the app are compared by it, see compare.py. */
    final List<String> seen = new ArrayList<>();
    private final Map<String, String> last = new java.util.HashMap<>();

    void see(String surface, String words) {
        String line = words.replace("\n", " · ");
        if (!line.equals(last.put(surface, line))) seen.add(Logic.z(SimPhone.now()).format(WHEN) + " [" + surface + "] " + line);
    }

    void note(String words) { diary.add(Logic.z(SimPhone.now()).format(WHEN) + " " + words); }

    void broke(String rule, String detail) {
        if (Boolean.getBoolean("sim.on")) return;  // two versions are compared to the end, whatever the old one does wrong
        if (broken.putIfAbsent(rule, Logic.z(SimPhone.now()).format(WHEN) + " " + detail) != null) return;
        note("!! " + rule + ": " + detail);
        world.asked.forEach((url, times) -> note("asked " + url.substring(url.lastIndexOf('/', url.lastIndexOf('/') - 1) + 1) + " at "
                + times.stream().skip(Math.max(0, times.size() - 6)).map(at -> Logic.z(at).format(WHEN).substring(6)).toList()));
    }

    /** Stops at the first broken rule: what follows is its consequence. */
    void live() {
        // to judge the lives themselves the first broken one is enough, see score.py
        org.junit.Assume.assumeFalse(Boolean.getBoolean("sim.enough"));
        java.util.TimeZone home = java.util.TimeZone.getDefault();
        try {
            steps();
        } finally {
            java.util.TimeZone.setDefault(home);
            phone.leave();
            if (!broken.isEmpty() && Boolean.getBoolean("sim.first")) System.setProperty("sim.enough", "true");
        }
    }

    private void steps() {
        for (SimPlan.Step step : plan.steps) {
            advance(Math.min(stop, plan.at(step)));
            if (!broken.isEmpty()) return;
            if (plan.at(step) > stop) break;
            note("> " + step.verb() + " " + String.join(" ", step.args()));
            act(step);
            rules.look("step " + step.verb());
        }
        advance(Math.min(stop, plan.end()));
    }

    private long stop = Long.MAX_VALUE;

    /** Since when the letters have had their size. */
    long letters;

    /** Lives on to this moment and leaves the phone as it is then. */
    void until(long moment) {
        stop = moment;
        steps();
    }

    /** From wake to wake; the seconds around every change of the light are looked at too. */
    private void advance(long until) {
        for (int guard = 0; broken.isEmpty(); guard++) {
            SimPhone.Wake wake = phone.dead ? null : phone.next();
            if (guard > AWAKE) broke("AWAKE", "woken " + guard + " times before the next step, last for " + (wake == null ? "nothing" : wake.what()));
            long moment = rules.nextMoment(SimPhone.now());
            long next = Math.min(until, Math.min(moment, wake == null ? Long.MAX_VALUE : wake.at()));
            phone.clock(next);
            phone.tick();
            if (wake != null && wake.at() <= next) {
                phone.wake(wake);
                phone.tick();
                rules.look("wake " + wake.what());
            } else if (moment <= next) {
                rules.look("moment");
            } else {
                rules.look("time");
                return;
            }
        }
    }

    // ---- the steps of a life ----------------------------------------------------------------

    /** An open app stays open only while the world around it changes. */
    private static final List<String> SEEN_OPEN = List.of("publish", "drop", "clear", "notice", "archive", "slow", "swipe", "net", "doze", "lag", "widget");

    private void act(SimPlan.Step step) {
        if (!SEEN_OPEN.contains(step.verb())) phone.leave();
        switch (step.verb()) {
            case "publish", "drop", "clear", "notice", "archive", "slow" -> outside(step);
            case "place", "queue", "remove", "alerts", "quiet", "widget", "open", "pull", "look", "stay", "leave", "form", "choose" -> person(step);
            default -> device(step);
        }
    }

    private void outside(SimPlan.Step step) {
        long now = SimPhone.now();
        LocalDate today = Logic.today(now);
        switch (step.verb()) {
            case "publish" -> world.publish(step.arg(0), step.arg(1), today.plusDays(step.number(2)), step.arg(3), now);
            case "drop" -> world.drop(step.arg(0), today.plusDays(step.number(1)), now);
            case "clear" -> world.clear(step.arg(0), "on".equals(step.arg(1)), now);
            case "notice" -> world.notice(step.arg(0), String.join(" ", step.args().subList(1, step.args().size())), now);
            case "archive" -> world.archive(step.arg(0), step.number(1), step.arg(2), now);
            default -> world.slow = step.number(0);
        }
        rules.outside(step);
    }

    private void person(SimPlan.Step step) {
        phone.taken();
        switch (step.verb()) {
            case "place", "queue" -> settle(step.arg(0), step.arg(1), step.arg(2));
            case "remove" -> remove(step.arg(0));
            case "alerts" -> alerts(ids.get(step.arg(0)), step);
            case "quiet" -> Prefs.setFlag(phone.context, "quiet", "on".equals(step.arg(0)));
            case "widget" -> {
                phone.addWidget(step.number(0), ids.get(step.arg(1)), "large".equals(step.arg(2)));
                rules.shown(ids.get(step.arg(1)));
            }
            case "pull" -> {
                Sync.fetchAndApply(phone.context);
                rules.look("check by hand");
            }
            case "stay" -> {
                phone.stay();
                rules.stay(phone.held(), step.args().isEmpty() ? "" : step.arg(0));
            }
            case "leave" -> { /* closed already */ }
            case "choose" -> phone.choose(ids.get(step.arg(0)));
            case "form" -> form(ids.get(step.arg(0)), step.arg(1));
            default -> phone.open(rules::screen);
        }
    }

    private void form(String id, String queue) {
        if (id == null) return;
        String before = String.valueOf(Prefs.place(phone.context, id).group);
        List<String> after = phone.form(id, "Дача", queue);
        if (!after.equals(List.of("Дача", queue))) broke("FORM", "typed Дача, " + queue + ", after a turn of the phone it has " + after);
        if (!before.equals(Prefs.place(phone.context, id).group)) broke("FORM", "never saved, but the queue is another one");
    }

    /** This place gets no name of its own: the app calls it by its queue. */
    private static final String NAMELESS = "parents";

    private void named(String name, String queue) {
        String called = Prefs.place(phone.context, ids.get(name)).name;
        String wanted = name.equals(NAMELESS) ? "Черга " + Logic.queue(queue) : name;
        if (!called.equals(wanted)) broke("NAME", "a place of the queue " + queue + " is called " + called);
    }

    /** Two lives in one may ask for what the app does not give: the same queue twice, or a fifth place. */
    private static boolean refused(List<Logic.Place> places, Logic.Place before, Logic.Place chosen) {
        boolean twin = places.stream().anyMatch(place -> (before == null || !place.id.equals(before.id)) && place.region.equals(chosen.region) && place.group.equals(chosen.group));
        return twin || before == null && places.size() == Prefs.MAX_PLACES;
    }

    private void settle(String name, String region, String queue) {
        Logic.Place chosen = new Logic.Place();
        chosen.region = region;
        chosen.group = queue;
        Logic.Place before = ids.get(name) == null ? null : Prefs.place(phone.context, ids.get(name));
        boolean same = before != null && before.region.equals(region) && before.group.equals(queue);
        boolean nameless = name.equals(NAMELESS);
        chosen.name = nameless ? "" : name;
        if (nameless && before != null) chosen.name = before.name;  // the form shows the name it has, and nobody types another one
        List<Logic.Place> places = Prefs.places(phone.context);
        phone.save(before == null ? null : ids.get(name), chosen);
        if (refused(places, before, chosen)) {
            if (Prefs.places(phone.context).size() != places.size()) broke("PLACES", name + " is one place too many");
            return;
        }
        for (Logic.Place place : Prefs.places(phone.context)) if (!ids.containsValue(place.id)) ids.put(name, place.id);
        if (!ids.get(name).equals(Prefs.current(phone.context))) broke("CURRENT", name + " is saved, and the main screen is of another place");
        named(name, queue);
        Logic.Alerts alerts = Prefs.alerts(phone.context, ids.get(name));
        if (before == null && !(alerts.off && alerts.on && alerts.schedule())) broke("DEFAULTS", name + " is new, but not every notification is on");
        if (same) rules.wanted(ids.get(name));  // saved as it was: what is known of it stays
        else rules.chosen(ids.get(name));
        // the main screen follows the form, and asks for a region it does not have
        phone.open(rules::screen);
        rules.first(Prefs.place(phone.context, ids.get(name)));
    }

    private void remove(String name) {
        String id = ids.remove(name);
        if (id == null || Prefs.places(phone.context).size() < 2) return;
        Prefs.removePlace(phone.context, id);
        Sync.forget(phone.context, id);
        Store.keepOnly(phone.context, Prefs.regions(phone.context));  // the form it is removed from does it as it closes
        Sync.apply(phone.context);
    }

    /** "alerts home off:15 on:60 schedule": a switch that is not named is off. */
    private void alerts(String id, SimPlan.Step step) {
        if (id == null) return;
        Logic.Alerts wanted = new Logic.Alerts();
        wanted.off = false;
        wanted.on = false;
        wanted.schedule(step.args().contains("schedule"));
        for (String word : step.args()) {
            if (word.startsWith("off:")) {
                wanted.off = true;
                wanted.leadOff = Integer.parseInt(word.substring(4));
            } else if (word.startsWith("on:")) {
                wanted.on = true;
                wanted.leadOn = Integer.parseInt(word.substring(3));
            }
        }
        Prefs.setAlerts(phone.context, id, wanted);
        rules.wanted(id);
        Sync.apply(phone.context);
    }

    private void device(SimPlan.Step step) {
        switch (step.verb()) {
            case "net" -> phone.connect(step.arg(0));
            case "allow" -> {
                rules.loud();
                allow("on".equals(step.arg(0)));
            }
            case "channel" -> {
                rules.loud();
                channel(step.arg(0), "on".equals(step.arg(1)));
            }
            case "swipe" -> swipe(step.arg(0), "reminder".equals(step.arg(1)));
            case "kill" -> phone.forgetProcess();
            case "off" -> {
                phone.off();
                phone.dead = true;
            }
            case "boot" -> {
                phone.dead = false;
                phone.boot();
            }
            case "doze" -> phone.doze = "on".equals(step.arg(0));
            case "jobs" -> phone.periodic = "on".equals(step.arg(0));
            case "lag" -> phone.lag = step.number(0);
            case "letters" -> {
                float scale = Float.parseFloat(step.arg(0));
                if (phone.context.getResources().getConfiguration().fontScale != scale) letters = SimPhone.now();
                org.robolectric.RuntimeEnvironment.setFontScale(scale);
            }
            case "zone" -> java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(step.arg(0)));
            case "during" -> world.meanwhile = () -> {
                SimPlan.Step inner = new SimPlan.Step(step.day(), step.time(), step.arg(0), step.args().subList(1, step.args().size()));
                note("> while a file is on its way: " + inner.verb() + " " + String.join(" ", inner.args()));
                act(inner);
            };
            default -> throw new IllegalArgumentException("unknown step: " + step.text());
        }
        rules.device(step);
    }

    private void allow(boolean on) {
        phone.allow(on);
        if (on) phone.open(rules::screen);  // the system's question is answered over the app
    }

    private void channel(String channel, boolean on) {
        Sync.ensureChannels(phone.context);
        phone.channel(channel, on);
        if (on) phone.open(rules::screen);
    }

    private void swipe(String name, boolean reminder) {
        String id = ids.get(name);
        rules.look("time");  // it was read, then swiped
        if (id != null && phone.swipe(Logic.noticeSlot(id, reminder))) rules.swiped(id, reminder);
    }

    Map<LocalDate, String> days(String id) {
        Logic.Place place = Prefs.place(phone.context, id);
        Map<LocalDate, String> out = new TreeMap<>(Prefs.knownHistory(phone.context, place, Store.data(phone.context, place.region)));
        LocalDate today = Logic.today(SimPhone.now());
        for (int day = 0; day < 2; day++) {
            String slots = Logic.day(Store.data(phone.context, place.region), place.group, today.plusDays(day));
            if (slots == null) out.remove(today.plusDays(day));
            else out.put(today.plusDays(day), slots);
        }
        return out;
    }
}
