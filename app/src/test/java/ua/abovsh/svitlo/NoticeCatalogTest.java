package ua.abovsh.svitlo;

import static ua.abovsh.svitlo.LogicTest.OCT30;
import static ua.abovsh.svitlo.LogicTest.at;

import java.io.File;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Every kind of notification side by side, written to build/notice-catalog.txt for review. */
public class NoticeCatalogTest {
    private static final String Q = "GPV1.1";
    private static final LocalDate D31 = OCT30.plusDays(1);
    private final StringBuilder out = new StringBuilder();

    private static String r(char c, int n) { return String.valueOf(c).repeat(n); }

    private static Logic.Data data(String today, String tomorrow) {
        Logic.Data d = new Logic.Data();
        if (today != null) d.days.put(OCT30, Map.of(Q, today));
        if (tomorrow != null) d.days.put(D31, Map.of(Q, tomorrow));
        return d;
    }

    /** One scheme for every schedule notice: "place · date · what", then what it does to the light. */
    private Logic.Notice schedule(String name, String place, String t0, String t1, String a0, String a1, long now, String brief) {
        Logic.Place p = new Logic.Place();
        p.id = "p1";
        p.name = place;
        p.region = "kyiv_region";
        p.group = Q;
        List<Logic.Note> notes = Logic.notes(p, data(t0, t1), data(a0, a1), now);
        Logic.Notice n = Logic.scheduleNotice(p, notes);
        add(name, n);
        if (brief != null) checks.add(new String[] {name, brief, n == null ? "" : n.brief});
        return n;
    }

    private final List<String[]> checks = new ArrayList<>();

    private void add(String name, Logic.Notice n) {
        out.append("### ").append(name).append('\n');
        if (n == null) { out.append("(немає)\n\n"); return; }
        out.append("title: ").append(n.title).append('\n');
        if (!n.expandedTitle.isEmpty()) out.append("expanded title: ").append(n.expandedTitle).append('\n');
        out.append("collapsed:\n").append(n.brief).append('\n');
        if (!n.groupText.isEmpty()) out.append("group: ").append(n.groupText).append('\n');
        out.append("expanded:\n").append(n.text).append("\n\n");
    }

    private void event(String name, int kind, String tl, long change, long now) {
        Logic.Event e = new Logic.Event();
        e.kind = kind; e.change = change; e.at = now;
        add(name, Logic.eventText(e, tl, OCT30, now));
    }

    @Test
    public void catalog() throws Exception {
        String base = r('1', 16) + r('0', 8) + r('1', 24);           // 08:00–12:00 off
        String full = r('1', 48);
        schedule("Зміна сьогодні · одна", "Дім", base, null, r('1', 16) + r('0', 8) + r('1', 12) + r('0', 2) + r('1', 10), null, at(10, 0), "Дім · 30.10 · 1 зміна\nСвітла на 1 год менше");
        schedule("Зміна завтра · одна (скасовано пів години)", "Дім", base, base, base, r('1', 16) + r('0', 7) + r('1', 25), at(22, 0), "Дім · 31.10 · 1 зміна\nСвітла на 30 хв більше");
        schedule("Зміна завтра · одна · довга назва", "МайстерняВеликогоБудинку", base, base, base, r('1', 16) + r('0', 7) + r('1', 25), at(22, 0), "МайстерняВеликогоБудинку\n31.10 · 1 зміна · Світла на 30 хв більше");
        schedule("Зміна завтра · дві", "Дім", base, base, base, r('0', 3) + r('1', 13) + r('0', 7) + r('1', 25), at(22, 0), "Дім · 31.10 · 2 зміни\nСвітла на 1 год менше");
        schedule("Зміна завтра · багато (переписано)", "Дім", base, base, base, "000111000111000111000111000111000111000111000111", at(22, 0), "Дім · 31.10 · 8 змін\nСвітла на 8 год менше");
        schedule("Зміна завтра · стало можливим", "Дім", base, base, base, r('1', 16) + r('3', 8) + r('1', 24), at(22, 0), "Дім · 31.10 · 1 зміна\nЄ можливі вимкнення");
        schedule("Зміна обох днів", "Дім", base, base, r('0', 2) + r('1', 14) + r('0', 8) + r('1', 24), r('1', 18) + r('0', 8) + r('1', 22), at(0, 10), "Дім · 30.10 · 1 зміна · −1 год\n31.10 · 1 зміна · стільки ж");
        schedule("Сьогодні змінено, завтра опубліковано", "Дім", base, null, r('0', 2) + r('1', 14) + r('0', 8) + r('1', 24), base, at(0, 10), "Дім · 30.10 · 1 зміна · −1 год\n31.10 · опубліковано · 1 вимкнення");
        schedule("Вимкнення через північ", "Дім", full, full, r('1', 44) + r('0', 4), r('0', 4) + r('1', 44), at(18, 0), "Дім · 30.10–31.10 · 1 зміна\nСвітла на 4 год менше");
        schedule("Опубліковано завтра", "Дім", base, null, base, base, at(20, 0), "Дім · 31.10 · 1 вимкнення\n20 год світла · 83%");
        schedule("Опубліковано сьогодні", "Дім", null, null, base, null, at(7, 0), "Дім · 30.10 · 1 вимкнення\n20 год світла · 83%");
        schedule("Опубліковано обидва дні", "Дім", null, null, base, base, at(7, 0), "Дім · 30.10 · 1 вимкнення · 20 год світла\n31.10 · 1 вимкнення · 20 год світла");
        schedule("Опубліковано завтра без вимкнень", "Дім", base, null, base, full, at(20, 0), "Дім · 31.10 · без вимкнень\n24 год світла · 100%");
        String tl = base + base;
        event("Нагадування · вимкнуть", Logic.Event.SOON_OFF, tl, at(8, 0), at(7, 30));
        event("Нагадування · увімкнуть", Logic.Event.SOON_ON, tl, at(12, 0), at(11, 30));
        event("Зараз · вимкнули", Logic.Event.AT_OFF, tl, at(8, 0), at(8, 0));
        event("Зараз · увімкнули", Logic.Event.AT_ON, tl, at(12, 0), at(12, 0));
        String toMidnight = r('1', 44) + r('0', 4);
        event("Нагадування · вимкнуть до 24:00, завтра не опубліковано", Logic.Event.SOON_OFF, toMidnight, at(22, 0), at(21, 30));
        add("Пробне · вимкнення", Logic.probeNotice("Дім", false, 0));
        add("Пробне · увімкнення", Logic.probeNotice("Дім", true, 0));
        File f = new File("build/notice-catalog.txt");
        StringBuilder wrong = new StringBuilder();
        for (String[] c : checks) if (!c[1].equals(c[2])) wrong.append(c[0]).append(":\n  want ").append(c[1].replace("\n", " ⏎ ")).append("\n  got  ").append(c[2].replace("\n", " ⏎ ")).append('\n');
        Files.write(f.toPath(), out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("", wrong.toString());
    }
}
