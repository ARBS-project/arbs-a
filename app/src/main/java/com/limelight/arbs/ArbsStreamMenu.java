package com.limelight.arbs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ARBS-A 0.1.6 (A016, docs/analysis/A016.md §4-1 (c)): the stream screen keeps no button on screen all the time.
 *
 * <p>One small "APEX" icon at the top right shows for {@link #HIDE_AFTER_MS} when the APEX is first usable after the stream
 * started and on every touch of the stream screen (the touch itself still goes to the host). Tapping the icon unfolds the
 * items in a fixed order: [Stop/Resume APEX] first, then [Reconnect APEX], then [Re-detect controller]. Each item shows under
 * the same condition as the 0.1.5 button it replaces and calls the same code through {@link Actions} - exactly one call per
 * tap. The menu hides again {@link #HIDE_AFTER_MS} after the last use, and right after an item was picked.
 *
 * <p>Plain Java (no Android classes) so it runs in JVM unit tests. No singleton and no non-constant static fields (RG-02):
 * Game owns one instance per stream screen.
 */
public final class ArbsStreamMenu {
    /** Icon and unfolded list hide this long after the last touch / tap (Game polls once a second, so 4-5 s). */
    public static final long HIDE_AFTER_MS = 4000;

    /** Menu items, in the order they are shown. */
    public enum Item { APEX_STOP, APEX_RETRY, REGRAB }

    public enum Mode { HIDDEN, ICON, EXPANDED }

    /** What Game does for an item (the 0.1.5 button code, unchanged). */
    public interface Actions {
        /** ApexHaptics userStop() / userResume() */
        void toggleStop();
        /** ApexHaptics manualRetry() */
        void retry();
        /** ControllerHandler arbsRegrab() */
        void regrab();
    }

    private final Actions actions;
    private Mode mode = Mode.HIDDEN;
    private long lastUseMs;
    /** Set at stream start: show the icon once as soon as there is an item (the APEX may become ready a bit later). */
    private boolean startPending;

    public ArbsStreamMenu(Actions actions) {
        this.actions = actions;
    }

    /**
     * Items in display order, same conditions as the 0.1.5 buttons: [APEX stop] when READY, [APEX retry] once a dongle was
     * seen (state not NONE, also when READY), [Re-detect controller] once this stream screen saw an APEX.
     */
    public static List<Item> items(ApexHaptics.State state, boolean apexSeen) {
        List<Item> l = new ArrayList<>(3);
        if (state == ApexHaptics.State.READY) {
            l.add(Item.APEX_STOP);
        }
        if (state != null && state != ApexHaptics.State.NONE) {
            l.add(Item.APEX_RETRY);
        }
        if (apexSeen) {
            l.add(Item.REGRAB);
        }
        return l;
    }

    public Mode mode() {
        return mode;
    }

    /** Items unfolded right now: none unless the menu is expanded. */
    public List<Item> shownItems(ApexHaptics.State state, boolean apexSeen) {
        if (mode != Mode.EXPANDED) {
            return Collections.emptyList();
        }
        return items(state, apexSeen);
    }

    /** Stream started: the icon shows for a few seconds once the APEX is usable (see {@link #tick}). */
    public void onStreamStart(long nowMs, boolean available) {
        mode = Mode.HIDDEN;
        startPending = true;
        tick(nowMs, available);
    }

    /** Touch down on the stream screen (only observed, the touch still goes to the host). */
    public void onTouch(long nowMs, boolean available) {
        if (!available) {
            return;
        }
        if (mode == Mode.HIDDEN) {
            mode = Mode.ICON;
        }
        lastUseMs = nowMs;
    }

    /** Tap on the icon: unfold, or fold back to the icon. */
    public void onIconTap(long nowMs) {
        if (mode == Mode.ICON) {
            mode = Mode.EXPANDED;
        }
        else if (mode == Mode.EXPANDED) {
            mode = Mode.ICON;
        }
        lastUseMs = nowMs;
    }

    /** Tap on an item: exactly one action, then the menu hides. */
    public void select(Item item) {
        mode = Mode.HIDDEN;
        switch (item) {
            case APEX_STOP:
                actions.toggleStop();
                break;
            case APEX_RETRY:
                actions.retry();
                break;
            case REGRAB:
                actions.regrab();
                break;
        }
    }

    /** Called about once a second: the start icon, and hiding after {@link #HIDE_AFTER_MS} or when no item is left. */
    public void tick(long nowMs, boolean available) {
        if (startPending && available) {
            startPending = false;
            mode = Mode.ICON;
            lastUseMs = nowMs;
            return;
        }
        if (mode != Mode.HIDDEN && (!available || nowMs - lastUseMs >= HIDE_AFTER_MS)) {
            mode = Mode.HIDDEN;
        }
    }
}
