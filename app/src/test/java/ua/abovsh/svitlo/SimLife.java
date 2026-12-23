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

    void note(String words) { diary.add(Logic.z(SimPhone.now()).format(WHEN) + " " + words); }

    void broke(String rule, String detail) {
        if (broken.putIfAbsent(rule, Logic.z(SimPhone.now()).format(WHEN) + " " + detail) == null) note("!! " + rule + ": " + detail);
    }

    /** Stops at the first broken rule: what follows is its consequence. */
    void live() {
        java.util.TimeZone home = java.util.TimeZone.getDefault();
        try {
            steps();
        } finally {
            java.util.TimeZone.setDefault(home);
        }
    }

    private void steps() {
        for (SimPlan.Step step : plan.steps) {
            advance(plan.at(step));
            if (!broken.isEmpty()) return;
            note("> " + step.verb() + " " + String.join(" ", step.args()));
            act(step);
            rules.look("step " + step.verb());
        }
        advance(plan.end());
    }

    /** From wake to wake; the seconds around every change of the light are looked at too. */
    private void advance(long until) {
        for (int guard = 0; broken.isEmpty(); guard++) {
            SimPhone.Wake wake = phone.dead ? null : phone.next();
            if (guard > AWAKE) broke("AWAKE", "woken " + guard + " times before the next step, last for " + (wake == null ? "nothing" : wake.what()));
            long moment = rules.nextMoment(SimPhone.now());
            long next = Math.min(until, Math.min(moment, wake == null ? Long.MAX_VALUE : wake.at()));
            phone.clock(next);
            if (wake != null && wake.at() <= next) {
                phone.wake(wake);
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

    private void act(SimPlan.Step step) {
        switch (step.verb()) {
            case "publish", "drop", "clear", "notice", "archive", "slow" -> outside(step);
            case "place", "queue", "remove", "alerts", "quiet", "widget", "open", "pull", "look" -> person(step);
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
        switch (step.verb()) {
            case "place", "queue" -> settle(step.arg(0), step.arg(1), step.arg(2));
            case "remove" -> remove(step.arg(0));
            case "alerts" -> alerts(ids.get(step.arg(0)), step);
            case "quiet" -> Prefs.setFlag(phone.context, "quiet", "on".equals(step.arg(0)));
            case "widget" -> phone.addWidget(step.number(0), ids.get(step.arg(1)), "large".equals(step.arg(2)));
            case "pull" -> {
                Sync.fetchAndApply(phone.context);
                rules.look("check by hand");
            }
            default -> phone.open(rules::screen);
        }
    }

    private void settle(String name, String region, String queue) {
        Logic.Place chosen = new Logic.Place();
        chosen.name = name;
        chosen.region = region;
        chosen.group = queue;
        phone.save(ids.get(name), chosen);
        for (Logic.Place place : Prefs.places(phone.context)) if (place.name.equals(name)) ids.put(name, place.id);
        rules.chosen(ids.get(name));
        // the main screen follows the form, and asks for a region it does not have
        phone.open(rules::screen);
    }

    private void remove(String name) {
        String id = ids.remove(name);
        if (id == null || Prefs.places(phone.context).size() < 2) return;
        Prefs.removePlace(phone.context, id);
        Sync.forget(phone.context, id);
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
            case "allow" -> allow("on".equals(step.arg(0)));
            case "channel" -> channel(step.arg(0), "on".equals(step.arg(1)));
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
