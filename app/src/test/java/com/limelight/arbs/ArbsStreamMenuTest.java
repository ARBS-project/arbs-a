package com.limelight.arbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.limelight.arbs.ArbsStreamMenu.Item;
import com.limelight.arbs.ArbsStreamMenu.Mode;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/**
 * ARBS-A 0.1.6 (A016, docs/analysis/A016.md §5-1): stream screen APEX menu - no button on screen all the time, the
 * emergency stop is the first item, every item calls the same 0.1.5 code exactly once, RG-02, strings en + ko.
 */
public class ArbsStreamMenuTest {
    private static final ApexHaptics.State NONE = ApexHaptics.State.NONE;
    private static final ApexHaptics.State PROBING = ApexHaptics.State.PROBING;
    private static final ApexHaptics.State READY = ApexHaptics.State.READY;
    private static final ApexHaptics.State UNSUPPORTED = ApexHaptics.State.UNSUPPORTED;

    /** Counts the calls per action. */
    private static final class Fake implements ArbsStreamMenu.Actions {
        int stop, retry, regrab;

        @Override
        public void toggleStop() {
            stop++;
        }

        @Override
        public void retry() {
            retry++;
        }

        @Override
        public void regrab() {
            regrab++;
        }
    }

    // ---- item order and conditions (same as the 0.1.5 buttons) ----

    @Test
    public void stopIsTheFirstItem() {
        assertEquals(Arrays.asList(Item.APEX_STOP, Item.APEX_RETRY, Item.REGRAB), ArbsStreamMenu.items(READY, true));
        assertEquals(Item.APEX_STOP, ArbsStreamMenu.items(READY, false).get(0));
        assertEquals(Arrays.asList(Item.APEX_STOP, Item.APEX_RETRY, Item.REGRAB), Arrays.asList(Item.values()));
    }

    @Test
    public void itemConditionsMatch015Buttons() {
        // [APEX 정지] only when READY, [APEX 다시 연결] whenever state != NONE, [컨트롤러 다시 잡기] once an APEX was seen
        assertEquals(Collections.emptyList(), ArbsStreamMenu.items(NONE, false));
        assertEquals(Collections.singletonList(Item.REGRAB), ArbsStreamMenu.items(NONE, true));
        assertEquals(Collections.singletonList(Item.APEX_RETRY), ArbsStreamMenu.items(PROBING, false));
        assertEquals(Collections.singletonList(Item.APEX_RETRY), ArbsStreamMenu.items(UNSUPPORTED, false));
        assertEquals(Arrays.asList(Item.APEX_RETRY, Item.REGRAB), ArbsStreamMenu.items(UNSUPPORTED, true));
        assertEquals(Arrays.asList(Item.APEX_STOP, Item.APEX_RETRY), ArbsStreamMenu.items(READY, false));
    }

    // ---- each item = the same action exactly once ----

    @Test
    public void eachItemCallsItsActionExactlyOnce() {
        for (Item it : Item.values()) {
            Fake f = new Fake();
            ArbsStreamMenu m = new ArbsStreamMenu(f);
            m.onTouch(0, true);
            m.onIconTap(10);
            assertEquals(Mode.EXPANDED, m.mode());
            m.select(it);
            assertEquals(it.name(), it == Item.APEX_STOP ? 1 : 0, f.stop);
            assertEquals(it.name(), it == Item.APEX_RETRY ? 1 : 0, f.retry);
            assertEquals(it.name(), it == Item.REGRAB ? 1 : 0, f.regrab);
            assertEquals("hides right after an item", Mode.HIDDEN, m.mode());
        }
    }

    @Test
    public void showingAndHidingCallsNoAction() {
        Fake f = new Fake();
        ArbsStreamMenu m = new ArbsStreamMenu(f);
        m.onStreamStart(0, true);
        m.onTouch(100, true);
        m.onIconTap(200);
        m.onIconTap(300);
        m.tick(10_000, true);
        assertEquals(0, f.stop + f.retry + f.regrab);
    }

    // ---- nothing on screen all the time ----

    @Test
    public void newMenuIsHiddenWithNoItemsShown() {
        ArbsStreamMenu m = new ArbsStreamMenu(new Fake());
        assertEquals(Mode.HIDDEN, m.mode());
        assertTrue(m.shownItems(READY, true).isEmpty());
    }

    @Test
    public void startIconHidesAfterTheDelay() {
        ArbsStreamMenu m = new ArbsStreamMenu(new Fake());
        m.onStreamStart(1000, true);
        assertEquals(Mode.ICON, m.mode());
        assertTrue("icon only, no unfolded item", m.shownItems(READY, true).isEmpty());
        m.tick(1000 + ArbsStreamMenu.HIDE_AFTER_MS - 1, true);
        assertEquals(Mode.ICON, m.mode());
        m.tick(1000 + ArbsStreamMenu.HIDE_AFTER_MS, true);
        assertEquals(Mode.HIDDEN, m.mode());
        // stays hidden while nobody touches
        m.tick(60_000, true);
        assertEquals(Mode.HIDDEN, m.mode());
    }

    @Test
    public void startIconWaitsUntilTheApexIsUsableAndShowsOnce() {
        ArbsStreamMenu m = new ArbsStreamMenu(new Fake());
        m.onStreamStart(0, false);
        assertEquals(Mode.HIDDEN, m.mode());
        m.tick(1000, false);
        assertEquals(Mode.HIDDEN, m.mode());
        m.tick(2000, true); // APEX became READY a bit after the stream started
        assertEquals(Mode.ICON, m.mode());
        m.tick(2000 + ArbsStreamMenu.HIDE_AFTER_MS, true);
        assertEquals(Mode.HIDDEN, m.mode());
        m.tick(20_000, true);
        assertEquals("start icon only once", Mode.HIDDEN, m.mode());
    }

    @Test
    public void touchShowsIconThenHides() {
        ArbsStreamMenu m = new ArbsStreamMenu(new Fake());
        m.onTouch(5000, true);
        assertEquals(Mode.ICON, m.mode());
        m.onTouch(7000, true); // another touch keeps it a bit longer
        m.tick(7000 + ArbsStreamMenu.HIDE_AFTER_MS - 1, true);
        assertEquals(Mode.ICON, m.mode());
        m.tick(7000 + ArbsStreamMenu.HIDE_AFTER_MS, true);
        assertEquals(Mode.HIDDEN, m.mode());
    }

    @Test
    public void noApexMeansNothingEverShows() {
        ArbsStreamMenu m = new ArbsStreamMenu(new Fake());
        m.onStreamStart(0, false);
        m.onTouch(100, false);
        m.tick(200, false);
        assertEquals(Mode.HIDDEN, m.mode());
    }

    @Test
    public void expandedListHidesAfterTheDelayAndWhenNothingIsLeft() {
        ArbsStreamMenu m = new ArbsStreamMenu(new Fake());
        m.onTouch(0, true);
        m.onIconTap(1000);
        assertEquals(Mode.EXPANDED, m.mode());
        assertEquals(Arrays.asList(Item.APEX_STOP, Item.APEX_RETRY, Item.REGRAB), m.shownItems(READY, true));
        m.tick(1000 + ArbsStreamMenu.HIDE_AFTER_MS, true);
        assertEquals(Mode.HIDDEN, m.mode());
        assertTrue(m.shownItems(READY, true).isEmpty());

        m.onTouch(10_000, true);
        m.onIconTap(10_100);
        m.tick(10_200, false); // dongle gone and no APEX seen: nothing to show
        assertEquals(Mode.HIDDEN, m.mode());
    }

    @Test
    public void iconTapFoldsBack() {
        ArbsStreamMenu m = new ArbsStreamMenu(new Fake());
        m.onTouch(0, true);
        m.onIconTap(100);
        m.onIconTap(200);
        assertEquals(Mode.ICON, m.mode());
        assertTrue(m.shownItems(READY, true).isEmpty());
        m.onIconTap(300); // HIDDEN tap (not reachable on screen) does not unfold
        m.tick(300 + ArbsStreamMenu.HIDE_AFTER_MS, true);
        m.onIconTap(10_000);
        assertEquals(Mode.HIDDEN, m.mode());
    }

    // ---- Game wiring (source checks) ----

    @Test
    public void gameUsesTheMenuAndTheSameCalls() throws Exception {
        String g = read(src("Game.java"));
        // the same 0.1.5 calls
        String actions = between(g, "new com.limelight.arbs.ArbsStreamMenu.Actions()", "private android.widget.LinearLayout arbsMenuRoot;");
        String stop = between(actions, "public void toggleStop()", "public void retry()");
        assertTrue(stop.contains("h.isUserStopped()") && stop.contains("h.userResume();") && stop.contains("h.userStop();"));
        assertEquals(1, count(stop, "h.userStop();"));
        assertEquals(1, count(stop, "h.userResume();"));
        String retry = between(actions, "public void retry()", "public void regrab()");
        assertEquals(1, count(retry, "com.limelight.arbs.ApexHaptics.get().manualRetry()"));
        assertTrue(retry.contains("\"APEX: \" + r"));
        String regrab = actions.substring(actions.indexOf("public void regrab()"));
        assertEquals(1, count(regrab, "controllerHandler.arbsRegrab()"));
        assertTrue(regrab.contains("arbsRegrabText("));
        // each call exists only there (no second path)
        assertEquals(1, count(g, ".userStop()"));
        assertEquals(1, count(g, ".userResume()"));
        assertEquals(1, count(g, ".manualRetry()"));
        assertEquals(1, count(g, "controllerHandler.arbsRegrab()"));
        assertTrue(g.contains("R.string.arbs_regrab_button"));
        // stop/resume state is shown (toast + icon text)
        assertTrue(stop.contains("R.string.arbs_apex_stopped_toast") && stop.contains("R.string.arbs_apex_resumed_toast"));
        assertTrue(g.contains("R.string.arbs_menu_icon_stopped"));
        // items in the fixed order, stop first
        int a = g.indexOf("arbsMenuButton(com.limelight.arbs.ArbsStreamMenu.Item.APEX_STOP)");
        int b = g.indexOf("arbsMenuButton(com.limelight.arbs.ArbsStreamMenu.Item.APEX_RETRY)");
        int c = g.indexOf("arbsMenuButton(com.limelight.arbs.ArbsStreamMenu.Item.REGRAB)");
        assertTrue(a > 0 && a < b && b < c);
        assertTrue(g.contains("new View[]{arbsMenuStop, arbsMenuRetry, arbsMenuRegrab}"));
    }

    @Test
    public void noAlwaysOnButtonInGame() throws Exception {
        String g = read(src("Game.java"));
        // the three 0.1.5 buttons are gone
        for (String old : new String[]{"arbsApexStopButton", "arbsApexRetryButton", "arbsRegrabButton",
                "arbsShowApexButton", "arbsShowApexRetryButton", "arbsShowRegrabButton",
                "\"APEX 정지\"", "\"APEX 재개\"", "\"APEX 다시 연결\""}) {
            assertFalse(old, g.contains(old));
        }
        // one view added, GONE until the icon shows, created only when the menu is not hidden
        assertEquals(1, count(g, "addContentView("));
        String create = body(g, "private void arbsMenuCreate()");
        assertTrue(create.contains("root.setVisibility(View.GONE);"));
        assertTrue(create.contains("addContentView(root, lp)"));
        String button = body(g, "private android.widget.Button arbsMenuButton(");
        assertTrue(button.contains("b.setVisibility(View.GONE);"));
        String render = body(g, "private void arbsMenuRender()");
        assertTrue(render.contains("arbsMenuRoot.setVisibility(View.GONE);"));
        assertTrue(render.indexOf("Mode.HIDDEN") < render.indexOf("arbsMenuCreate()"));
        assertTrue(render.contains("arbsMenu.shownItems("));
        // stream start and poll go through the menu
        assertTrue(g.contains("arbsMenuStreamStarted();"));
        assertTrue(body(g, "private void arbsApexUiPoll()").contains("arbsMenu.tick("));
    }

    @Test
    public void touchIsOnlyObserved() throws Exception {
        String g = read(src("Game.java"));
        String t = body(g, "public boolean onTouch(View view, MotionEvent event)");
        int down = t.indexOf("if (event.getAction() == MotionEvent.ACTION_DOWN)");
        int seen = t.indexOf("arbsMenuTouched();");
        int end = t.indexOf("return handleMotionEvent(view, event);");
        assertTrue(down >= 0 && down < seen && seen < end);
        assertEquals(1, count(t, "return "));
    }

    // ---- RG-02 ----

    @Test
    public void rg02NoStaticStateInMenu() throws Exception {
        // RG-02: no singleton, only compile-time constants as static fields (Game owns one instance per stream screen)
        String t = read(src("arbs/ArbsStreamMenu.java"));
        int constants = 0;
        for (String line : t.split("\n")) {
            String s = line.trim();
            if (s.startsWith("*") || s.startsWith("//") || s.startsWith("/*")) {
                continue;
            }
            if (s.contains("static ") && s.contains("=")) {
                assertTrue("non-constant static: " + s, s.matches("public static final (int|long) \\w+ = [0-9xA-F_]+L?;"));
                constants++;
            }
            assertFalse("static block: " + s, s.startsWith("static {") || s.startsWith("static{"));
        }
        assertEquals(1, constants);
        assertFalse(t.contains("static ArbsStreamMenu"));
        assertFalse("pure Java", t.contains("import android."));
        String g = read(src("Game.java"));
        assertTrue(g.contains("private final com.limelight.arbs.ArbsStreamMenu arbsMenu = new com.limelight.arbs.ArbsStreamMenu("));
        assertFalse(g.contains("static com.limelight.arbs.ArbsStreamMenu"));
    }

    // ---- strings ----

    @Test
    public void stringsInEnglishAndKorean() throws Exception {
        String en = read(res("values/strings.xml"));
        String ko = read(res("values-ko/strings.xml"));
        String[] keys = {"arbs_menu_icon", "arbs_menu_icon_stopped", "arbs_apex_stop", "arbs_apex_resume", "arbs_apex_retry",
                "arbs_apex_stopped_toast", "arbs_apex_resumed_toast", "arbs_regrab_button"};
        for (String k : keys) {
            assertEquals(k, 1, count(en, "<string name=\"" + k + "\">"));
            assertEquals(k, 1, count(ko, "<string name=\"" + k + "\">"));
        }
        assertTrue(ko.contains("<string name=\"arbs_apex_stop\">APEX 정지</string>"));
        assertTrue(ko.contains("<string name=\"arbs_apex_resume\">APEX 재개</string>"));
        assertTrue(ko.contains("<string name=\"arbs_apex_retry\">APEX 다시 연결</string>"));
        assertTrue(ko.contains("<string name=\"arbs_menu_icon_stopped\">APEX 정지됨</string>"));
        assertTrue(en.contains("<string name=\"arbs_apex_stop\">Stop APEX</string>"));
    }

    // ---- helpers (same as ArbsPadHandoffTest: CRLF and LF checkouts) ----

    private static File src(String rel) {
        File f = new File("src/main/java/com/limelight/" + rel);
        if (!f.isFile()) f = new File("app/src/main/java/com/limelight/" + rel);
        return f;
    }

    private static File res(String rel) {
        File f = new File("src/main/res/" + rel);
        if (!f.isFile()) f = new File("app/src/main/res/" + rel);
        return f;
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r", "");
    }

    private static String body(String text, String start) {
        int a = text.indexOf(start);
        assertTrue("missing: " + start, a >= 0);
        int b = text.indexOf("\n    }\n", a);
        return text.substring(a, b);
    }

    private static String between(String text, String start, String end) {
        int a = text.indexOf(start);
        assertTrue("missing: " + start, a >= 0);
        int b = text.indexOf(end, a);
        assertTrue("missing: " + end, b > a);
        return text.substring(a, b);
    }

    private static int count(String text, String what) {
        int n = 0;
        for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length())) {
            n++;
        }
        return n;
    }
}
