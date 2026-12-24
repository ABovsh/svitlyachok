package ua.abovsh.svitlo;

import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

/**
 * Presses everything that can be pressed, from every screen and in the panels behind it, each time from the same
 * beginning. It knows no button by name: whatever is pressed must do something, say its name to a person who
 * cannot see it, survive a turn of the phone and leave behind a screen that says what a fresh one would.
 */
final class SimButtons {
    private static final List<String> FILES = List.of("prefs", "history", "feed", "feed_state", "updates");
    private static final int DEPTH = 3;
    private static final int PATIENCE = 400;
    /** Of the small quiet words too; what cannot be read at all is far below. */
    private static final double LEAST = 2.5;
    /** What a person must not miss, however it is put. */
    private static final List<String> STATES = List.of("вимкн", "увімкн", "світло", "можлив", "немає");
    /** Of any letters, in sp. */
    private static final float SMALLEST = 10;

    final List<String> broken = new ArrayList<>();
    int pressed;
    private final Context context;
    private final Intent start;
    private final Class<? extends Activity> screen;
    private final Map<String, Map<String, ?>> files = new HashMap<>();
    private final Set<String> met = new HashSet<>();
    private final Deque<List<Integer>> paths = new ArrayDeque<>();
    private ActivityController<? extends Activity> host;
    private String way = "";

    SimButtons(Context context, Class<? extends Activity> screen, Intent start) {
        this.context = context;
        this.screen = screen;
        this.start = start;
        for (String file : FILES) files.put(file, new HashMap<>(prefs(file).getAll()));
    }

    void pressAll() {
        if (screen == MainActivity.class) doors();
        paths.add(List.of());
        while (!paths.isEmpty() && (broken.isEmpty() || !Boolean.getBoolean("sim.first"))) walk(paths.poll());
        restore();
    }

    // ---- the ways into the app from outside -------------------------------------------------------

    /** A shortcut under the app's icon and a notice in the shade open what they name. */
    private void doors() {
        for (ShortcutInfo item : context.getSystemService(ShortcutManager.class).getDynamicShortcuts()) {
            String id = item.getIntent().getStringExtra(MainActivity.EXTRA_PLACE);
            enter("shortcut " + item.getShortLabel(), item.getIntent(), id);
        }
        for (StatusBarNotification notice : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
            String id = notice.getNotification().extras.getString("notice_place");
            if (id != null) enter("notice", shadowOf(notice.getNotification().contentIntent).getSavedIntent(), id);
        }
    }

    /** `place`: whose schedule it opens; null: it shares a picture. */
    private void enter(String name, Intent door, String place) {
        restore();
        way = name;
        while (nextStarted() != null) idle();
        host = Robolectric.buildActivity(screen, door).setup();
        settled();
        String where = place == null ? "" : Base.where(Prefs.place(context, place));
        if (place == null && address().isEmpty()) broken.add("DOOR " + way + ": nothing is shared");
        if (ViewGeometry.visible(host.get().findViewById(android.R.id.content), HeroCard.class, card -> words(card).contains(where)).isEmpty()) broken.add("DOOR " + way + ": no card of " + where);
        for (Dialog dialog : showing()) dialog.dismiss();
        host.close();
        idle();
        pressed++;
    }

    // ---- one way through the buttons ------------------------------------------------------------

    private void walk(List<Integer> path) {
        restore();
        way = screen.getSimpleName();
        host = Robolectric.buildActivity(screen, start).setup();
        try {
            settled();
            if (path.isEmpty()) readable();
            if (path.isEmpty() && host.get() instanceof MainActivity main) rested(main);
            for (int i = 0; i < path.size(); i++) press(path.get(i), i == path.size() - 1);
            if (path.size() < DEPTH && !host.get().isFinishing()) further(path);
        } catch (RuntimeException | AssertionError e) {
            broken.add("CRASH " + way + ": " + e);
        } finally {
            for (Dialog dialog : showing()) dialog.dismiss();
            idle();
            host.close();
            idle();
        }
    }

    /** Every button not met yet at this depth of panels; its hours and numbers make it no other one. */
    private void further(List<Integer> path) {
        List<View> buttons = buttons();
        for (int i = 0; i < buttons.size(); i++) {
            if (!met.add(showing().size() + buttons.get(i).getClass().getSimpleName() + words(buttons.get(i)).replaceAll("\\d+", "#"))) continue;
            List<Integer> next = new ArrayList<>(path);
            next.add(i);
            paths.add(next);
        }
    }

    private void press(int number, boolean last) {
        List<View> buttons = buttons();
        if (number >= buttons.size()) return;
        View button = buttons.get(number);
        String name = words(button).replace("\n", " ");
        way += " > " + (name.length() > 40 ? name.substring(0, 40) + "…" : name);
        boolean silent = button.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO;  // for a finger only
        if (name.isBlank() && !silent) broken.add("NAMELESS " + way + button.getClass().getSimpleName());
        String before = state();
        while (nextStarted() != null) idle();
        boolean unasked = showing().isEmpty();
        int places = Prefs.places(context).size();
        int toasts = ShadowToast.shownToastCount();
        button.performClick();
        boolean changed = answered(before, toasts);
        settled();
        if (last) lent(button);
        if (unasked && Prefs.places(context).size() < places) broken.add("UNASKED " + way + ": gone with no question");
        if (!last) return;
        pressed++;
        if (!host.get().isFinishing()) readable();
        if (!changed && !silent && !chosen(button)) broken.add("DEAD " + way);
        if (changed && !silent && !host.get().isFinishing()) afterwards();
    }

    /** What is chosen already may be pressed again in vain. */
    private static boolean chosen(View button) {
        return button.isSelected() || button.isActivated() || button instanceof EditText || words(button).contains("вибран");
    }

    /** With the panels closed the screen says what a fresh one says, and after a turn of the phone still the same. */
    private void afterwards() {
        if (!showing().isEmpty()) return;
        String here = content();
        host.recreate();
        settled();
        String turned = content();
        if (!here.equals(turned)) broken.add("TURN " + way + ": " + apart(here, turned));
    }

    /** A minute that brings nothing leaves every view where it is: under a finger, under a reader, with its letters measured. */
    private void rested(MainActivity main) {
        main.onTick();
        idle();
        List<View> before = ViewGeometry.visible(top(), View.class, view -> true);
        main.onTick();
        idle();
        if (!before.equals(ViewGeometry.visible(top(), View.class, view -> true))) broken.add("REBUILT " + way + ": a minute passed, nothing changed, and all is drawn anew");
    }

    /** Whoever got a picture may open it later: the next one shared must not take its place. */
    private void lent(View button) {
        String first = address();
        if (first.isEmpty()) return;
        button.performClick();
        settled();
        if (first.equals(address())) broken.add("SAME-PICTURE " + way + ": two pictures shared at one address");
    }

    /** Of the picture just given to another app; empty: none was. */
    private String address() {
        Intent last = null;
        for (Intent next = nextStarted(); next != null; next = nextStarted()) last = next;
        Intent sent = last == null ? null : last.getParcelableExtra(Intent.EXTRA_INTENT);
        return sent == null || !sent.hasExtra(Intent.EXTRA_STREAM) ? "" : String.valueOf((Object) sent.getParcelableExtra(Intent.EXTRA_STREAM));
    }

    private Intent nextStarted() { return shadowOf((android.app.Application) context).getNextStartedActivity(); }

    /** Anything at all comes of a press, at once or after an answer from the network. */
    private boolean answered(String before, int toasts) {
        boolean changed = asks();
        for (int i = 0; i < PATIENCE && !changed; i++) {
            idle();
            changed = host.get().isFinishing() || ShadowToast.shownToastCount() > toasts || !before.equals(state())
                    || shadowOf((android.app.Application) context).peekNextStartedActivity() != null;
            if (!changed) java.util.concurrent.locks.LockSupport.parkNanos(2_000_000);
        }
        return changed;
    }

    // ---- what a person has before their eyes ----------------------------------------------------

    private void settled() {
        idle();
        if (host.get() instanceof MainActivity || host.get() instanceof SetupActivity) SimPhone.settle(host.get());
        for (int i = 0; i < 5 * PATIENCE && content().contains("Перевіряю…"); i++) {
            java.util.concurrent.locks.LockSupport.parkNanos(2_000_000);
            idle();
        }
    }

    /** A question to the sources has begun, however soon it ends. */
    private boolean asks() {
        return (host.get() instanceof MainActivity || host.get() instanceof SetupActivity) && (boolean) org.robolectric.util.ReflectionHelpers.getField(host.get(), "loading");
    }

    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }

    private static List<Dialog> showing() {
        List<Dialog> out = new ArrayList<>();
        for (Dialog dialog : ShadowDialog.getShownDialogs()) if (dialog.isShowing()) out.add(dialog);
        return out;
    }

    private View top() {
        List<Dialog> open = showing();
        View root = open.isEmpty() ? null : open.get(open.size() - 1).findViewById(android.R.id.content);
        return root != null ? root : host.get().findViewById(android.R.id.content);
    }

    private List<View> buttons() { return ViewGeometry.visible(top(), View.class, view -> view.hasOnClickListeners() && view.isEnabled()); }

    private String content() { return words(host.get().findViewById(android.R.id.content)); }

    private String state() {
        StringBuilder out = new StringBuilder().append(showing().size()).append(words(top()));
        for (View view : ViewGeometry.visible(top(), View.class, v -> true)) out.append(view.isSelected() ? '1' : '0').append(view.isActivated() ? '1' : '0');
        for (var notice : context.getSystemService(android.app.NotificationManager.class).getActiveNotifications()) out.append(notice.getPostTime()).append(notice.getId());
        for (String file : FILES) out.append(new TreeMap<>(prefs(file).getAll()));
        return out.toString();
    }

    static String words(View root) {
        List<String> out = new ArrayList<>();
        for (View view : ViewGeometry.visible(root, View.class, v -> true)) {
            if (view.getContentDescription() != null) out.add(view.getContentDescription().toString());
            else if (view instanceof TextView text) out.add(text.getText().toString());
        }
        return String.join(" | ", out);
    }

    private static String apart(String one, String other) {
        int at = 0;
        while (at < Math.min(one.length(), other.length()) && one.charAt(at) == other.charAt(at)) at++;
        int from = Math.max(0, at - 30);
        return "«" + one.substring(from, Math.min(one.length(), at + 80)) + "» became «" + other.substring(from, Math.min(other.length(), at + 80)) + "»";
    }

    // ---- letters that can be read -------------------------------------------------------------------

    /** Every word stands out from what is behind it; the colours come from the screen as it is, not from the palette. */
    private void readable() {
        for (TextView text : ViewGeometry.visible(top(), TextView.class, view -> view.getText().length() > 0 && view.getAlpha() > .5f)) {
            Integer behind = behind(text);
            if (text.getTextSize() < SMALLEST * text.getResources().getDisplayMetrics().scaledDensity) broken.add("SMALL " + way + ": «" + text.getText() + "»");
            if (ViewGeometry.deadLink(text)) broken.add("DEAD-LINK " + way + ": «" + text.getText() + "»");
            if (behind == null || android.graphics.Color.alpha(text.getCurrentTextColor()) == 0) continue;
            double apart = contrast(seen(text.getCurrentTextColor(), behind), behind);
            if (apart < LEAST) broken.add("UNREADABLE " + way + ": «" + text.getText() + "» " + Math.round(apart * 10) / 10.0);
        }
        Map<Object, List<View>> rows = new HashMap<>();
        for (View button : buttons()) if (button instanceof TextView) rows.computeIfAbsent(button.getParent(), row -> new ArrayList<>()).add(button);
        rows.values().forEach(this::named);
        for (View card : ViewGeometry.visible(top(), View.class, view -> view instanceof android.view.ViewGroup && view.getContentDescription() != null)) spoken(card);
    }

    /** A card is told as a whole, so what its words say to the eye has to be in what is told. */
    private void spoken(View card) {
        String told = card.getContentDescription().toString().toLowerCase(java.util.Locale.ROOT);
        for (TextView text : ViewGeometry.visible(card, TextView.class, view -> view.getContentDescription() == null)) {
            String shown = text.getText().toString().toLowerCase(java.util.Locale.ROOT);
            if (STATES.stream().anyMatch(state -> shown.contains(state) && !told.contains(state))) broken.add("UNSPOKEN " + way + ": «" + text.getText() + "» in «" + told + "»");
        }
    }

    /** Of three buttons or more in a row the one of another colour is the chosen one, and it has to be told as such. */
    private void named(List<View> row) {
        Map<Integer, List<View>> colours = new HashMap<>();
        for (View button : row) colours.computeIfAbsent(java.util.Objects.requireNonNullElse(behind(button), 0), colour -> new ArrayList<>()).add(button);
        if (row.size() < 3 || colours.size() != 2) return;
        for (List<View> same : colours.values()) {
            if (same.size() == 1 && !chosen(same.get(0))) broken.add("UNSAID " + way + ": only its colour tells that «" + words(same.get(0)) + "» is chosen");
        }
    }

    /** What the eye gets of a colour that lets a part of the ground through. */
    private static int seen(int colour, int ground) {
        int alpha = android.graphics.Color.alpha(colour);
        int out = 255;
        for (int shift = 16; shift >= 0; shift -= 8) {
            out = out << 8 | ((colour >> shift & 255) * alpha + (ground >> shift & 255) * (255 - alpha)) / 255;
        }
        return out;
    }

    private static double contrast(int one, int other) {
        double a = android.graphics.Color.luminance(one) + .05;
        double b = android.graphics.Color.luminance(other) + .05;
        return Math.max(a, b) / Math.min(a, b);
    }

    /** The nearest solid colour under a view, or null when a picture or a glass is there. */
    private static Integer behind(View view) {
        for (Object at = view; at instanceof View here; at = here.getParent()) {
            android.graphics.drawable.Drawable back = here.getBackground();
            if (back == null) continue;
            Integer colour = null;
            if (back instanceof android.graphics.drawable.ColorDrawable plain) colour = plain.getColor();
            else if (back instanceof android.graphics.drawable.GradientDrawable shape && shape.getColor() != null) colour = shape.getColor().getDefaultColor();
            if (colour == null) return null;
            if (android.graphics.Color.alpha(colour) == 255) return colour;
            if (android.graphics.Color.alpha(colour) > 0) return null;
        }
        return null;
    }

    // ---- the same beginning ---------------------------------------------------------------------

    private SharedPreferences prefs(String file) { return context.getSharedPreferences(file, Context.MODE_PRIVATE); }

    @SuppressWarnings("unchecked")
    private void restore() {
        files.forEach((file, values) -> {
            SharedPreferences.Editor edit = prefs(file).edit().clear();
            values.forEach((key, value) -> {
                if (value instanceof Boolean flag) edit.putBoolean(key, flag);
                else if (value instanceof Integer number) edit.putInt(key, number);
                else if (value instanceof Long number) edit.putLong(key, number);
                else if (value instanceof Float number) edit.putFloat(key, number);
                else if (value instanceof Set<?> set) edit.putStringSet(key, (Set<String>) set);
                else edit.putString(key, (String) value);
            });
            edit.commit();
        });
    }
}
