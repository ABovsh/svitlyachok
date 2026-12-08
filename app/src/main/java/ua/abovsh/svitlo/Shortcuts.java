package ua.abovsh.svitlo;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import java.util.ArrayList;
import java.util.List;

/**
 * The places on the app icon: a long press opens the app on one of them. They carry no state, as the
 * launcher may show one for hours and background updates are limited; the widget shows the state.
 */
final class Shortcuts {
    static final String SHARE = "share";
    private static final String PLACE = "place-";

    private Shortcuts() {}

    /** After the places change, and when the app opens: both in the foreground, free of the rate limit. */
    static void update(Context c) {
        ShortcutManager sm = c.getSystemService(ShortcutManager.class);
        if (sm == null) return;
        List<Logic.Place> places = Prefs.places(c);
        List<ShortcutInfo> items = new ArrayList<>();
        int rank = 0;
        for (String[] item : Logic.shortcuts(places)) {
            Intent open = new Intent(c, MainActivity.class).setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            boolean share = SHARE.equals(item[0]);
            if (share) open.putExtra(MainActivity.EXTRA_SHARE, true);
            else open.putExtra(MainActivity.EXTRA_PLACE, item[0].substring(PLACE.length()));
            items.add(new ShortcutInfo.Builder(c, item[0]).setShortLabel(item[1]).setLongLabel(item[2])
                    .setIcon(Icon.createWithResource(c, share ? R.mipmap.ic_shortcut_share : R.mipmap.ic_launcher))
                    .setIntent(open).setRank(rank++).build());
        }
        try {
            sm.setDynamicShortcuts(items);  // also renames a shortcut pinned on the home screen
            List<String> pinned = new ArrayList<>();
            for (ShortcutInfo item : sm.getPinnedShortcuts()) pinned.add(item.getId());
            List<String> gone = Logic.goneShortcuts(pinned, places);
            if (!gone.isEmpty()) sm.disableShortcuts(gone, "Цього місця вже немає");
        } catch (IllegalStateException | IllegalArgumentException ignored) {
            // a launcher that refuses or limits shortcuts: the app works as before
        }
    }
}
