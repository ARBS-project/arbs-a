package com.limelight.arbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.limelight.binding.input.driver.ApexController;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * ARBS-A 0.1.5 (PAD1 S2): APEX plugged in / pulled out during a session, "Re-detect controller", the log-only detectors.
 * The client side is a fake {@link ArbsPadHandoff.Port} that copies ControllerHandler's number bookkeeping; the wire copies
 * moonlight-common-c's controller packet merging (InputStream.c) and the host copies ARBS-H input.cpp passthrough
 * (arrival "already allocated", mask removal, legacy allocation) - so the tests check what the host ends up with.
 */
public class ArbsPadHandoffTest {
    private static final int TYPE_XBOX = 1;
    private static final int TYPE_PS = 2;
    private static final int TYPE_LEGACY = 0;

    // ------------------------------------------------------------------ fakes

    /** Host slots: type per number, -1 = empty. Copies host/arbs-h/src/input.cpp passthrough (arrival + multi-controller). */
    static final class FakeHost {
        final int[] slot = {-1, -1, -1, -1};
        final List<String> events = new ArrayList<>();

        void arrival(int n, int type) {
            if (slot[n] >= 0) {
                events.add("already allocated " + n);
                return;
            }
            slot[n] = type;
            events.add("alloc " + n + " type " + type);
        }

        void mc(int n, int mask) {
            for (int i = 0; i < slot.length; i++) {
                if ((mask & (1 << i)) == 0 && slot[i] >= 0) {
                    slot[i] = -1;
                    events.add("reset " + i);
                }
            }
            if ((mask & (1 << n)) != 0 && slot[n] < 0) {
                slot[n] = TYPE_LEGACY;
                events.add("legacy alloc " + n);
            }
        }
    }

    /** Queued packets. A zero MC packet merges into a still-queued (not yet latched) MC packet of the same number. */
    static final class FakeWire {
        static final class Pkt {
            final boolean arrival;
            final int n, type;
            int mask;

            Pkt(boolean arrival, int n, int type, int mask) {
                this.arrival = arrival;
                this.n = n;
                this.type = type;
                this.mask = mask;
            }
        }

        final List<Pkt> queue = new ArrayList<>();
        final Pkt[] currentQueued = new Pkt[4];
        final FakeHost host;

        FakeWire(FakeHost host) {
            this.host = host;
        }

        void mcZero(int n, int mask) {
            Pkt q = currentQueued[n];
            if (q != null) {
                q.mask = mask; // same buttons (0) and triggers at rest: batched into the queued packet
                return;
            }
            Pkt p = new Pkt(false, n, 0, mask);
            queue.add(p);
            currentQueued[n] = p;
        }

        void arrival(int n, int mask, int type) {
            queue.add(new Pkt(true, n, type, mask));
            mcZero(n, mask); // sendControllerArrivalEvent ends with LiSendMultiControllerEvent(n, mask, 0...)
        }

        /** The input send thread: latches and sends everything queued. */
        void drain() {
            for (Pkt p : queue) {
                if (currentQueued[p.n] == p) {
                    currentQueued[p.n] = null;
                }
                if (p.arrival) {
                    host.arrival(p.n, p.type);
                }
                else {
                    host.mc(p.n, p.mask);
                }
            }
            queue.clear();
        }
    }

    /** Copies ControllerHandler: initialControllers bit 0 = built-in pad counted at start, APEX reserves bit 0. */
    static final class FakeClient implements ArbsPadHandoff.Port {
        final FakeWire wire;
        final List<String> log = new ArrayList<>();
        final List<long[]> postedAt = new ArrayList<>();
        final List<Runnable> posted = new ArrayList<>();
        long now;
        boolean live = true, apexPresent, apexAssigned, builtinContext = true, builtinAssigned, dongle;
        short initial = 1, current;
        int rumbleStops;

        FakeClient(FakeWire wire) {
            this.wire = wire;
        }

        @Override public boolean apexPresent() { return apexPresent; }
        @Override public boolean apexHoldsZero() { return apexPresent && apexAssigned; }
        @Override public boolean builtinHoldsZero() { return builtinAssigned; }

        @Override
        public int releaseBuiltinZero() {
            if (!builtinAssigned) return 0;
            builtinAssigned = false;
            rumbleStops++;
            return 1;
        }

        @Override
        public int releaseApexZero() {
            if (!apexHoldsZero()) return 0;
            apexAssigned = false;
            current &= ~1;
            rumbleStops++;
            return 1;
        }

        @Override public short activeMask() { return (short) (initial | current); }
        @Override public void sendZero(short number, short mask) { wire.mcZero(number, mask & 0xFFFF); }

        @Override
        public void reportApex() {
            if (!live || !apexPresent || apexAssigned) return;
            apexAssigned = true;
            current |= 1;
            wire.arrival(0, activeMask(), TYPE_PS);
        }

        @Override
        public void reportBuiltin() {
            if (!live || !builtinContext || builtinAssigned) return;
            builtinAssigned = true;
            wire.arrival(0, activeMask(), TYPE_XBOX);
        }

        @Override public boolean dongleEnumerated() { return dongle; }

        @Override
        public void post(Runnable r, long delayMs) {
            posted.add(r);
            postedAt.add(new long[]{now + delayMs});
        }

        @Override public void log(String line) { log.add(line); }

        /** Advances the clock; the send thread drains first (it runs within a millisecond), then due main-thread jobs run. */
        void advance(long ms) {
            wire.drain();
            now += ms;
            for (int i = 0; i < posted.size(); i++) {
                if (postedAt.get(i)[0] <= now) {
                    Runnable r = posted.remove(i);
                    postedAt.remove(i);
                    i--;
                    r.run();
                }
            }
            wire.drain();
        }

        boolean logHas(String s) {
            for (String l : log) if (l.contains(s)) return true;
            return false;
        }
    }

    private FakeHost host;
    private FakeClient c;
    private ArbsPadHandoff h;

    /** Live session, built-in pad reported as controller 0 (host has an Xbox pad in slot 0). */
    private void builtinSession() {
        host = new FakeHost();
        c = new FakeClient(new FakeWire(host));
        h = new ArbsPadHandoff(c);
        h.sessionStarted(c.now);
        c.reportBuiltin();
        c.advance(1);
        assertEquals(TYPE_XBOX, host.slot[0]);
    }

    /** Live session started with the APEX: APEX = controller 0 (DualSense), built-in pad suppressed. */
    private void apexSession() {
        host = new FakeHost();
        c = new FakeClient(new FakeWire(host));
        h = new ArbsPadHandoff(c);
        c.apexPresent = true;
        c.initial = 0b11;
        h.sessionStarted(c.now);
        c.reportApex();
        c.advance(1);
        assertEquals(TYPE_PS, host.slot[0]);
    }

    private void plugApex() {
        c.apexPresent = true;
        h.apexArriving();
        assertTrue(h.blockApexInput());
        h.onApexAdded(c.live, true, c.now);
    }

    // ------------------------------------------------------------------ plug in during a session

    @Test
    public void plugInReleasesBuiltinThenReportsApex() {
        builtinSession();
        plugApex();
        assertTrue("APEX input waits for the report", h.blockApexInput());
        assertTrue("built-in input waits too", h.blockInputDeviceInput());
        assertFalse(c.builtinAssigned);
        assertEquals(1, c.rumbleStops);
        c.advance(1);
        assertEquals("release (zero values + mask without bit 0) removed the built-in pad", -1, host.slot[0]);
        assertTrue(host.events.contains("reset 0"));
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS - 2);
        assertTrue("not before the delay", h.isPending());
        c.advance(1);
        assertFalse(h.isPending());
        assertFalse(h.blockApexInput());
        assertEquals("host now has the APEX as DualSense", TYPE_PS, host.slot[0]);
        assertFalse(host.events.contains("already allocated 0"));
        assertTrue(c.logHas("원인=세션 중 꽂기"));
        assertTrue(c.logHas("마스크 0x0"));
        assertTrue(h.wasUsed());
    }

    @Test
    public void releaseAndArrivalWithoutGapWouldLoseTheRelease() {
        // Why REPORT_DELAY_MS: same channel, the arrival's trailing zero packet merges into the queued release.
        builtinSession();
        c.apexPresent = true;
        c.releaseBuiltinZero();
        c.sendZero((short) 0, ArbsPadHandoff.maskWithout(c.activeMask(), 0));
        c.reportApex(); // no drain in between
        c.wire.drain();
        assertEquals("built-in pad still there", TYPE_XBOX, host.slot[0]);
        assertTrue(host.events.contains("already allocated 0"));
        assertTrue(ArbsPadHandoff.REPORT_DELAY_MS >= 100);
    }

    @Test
    public void plugInWithNumberZeroFreeReportsApexAtOnce() {
        builtinSession();
        c.releaseBuiltinZero(); // e.g. built-in never pressed
        host.slot[0] = -1;
        plugApex();
        assertFalse(h.isPending());
        c.advance(1);
        assertEquals(TYPE_PS, host.slot[0]);
        assertTrue(c.logHas("APEX 바로 보고"));
    }

    @Test
    public void plugInBeforeLiveOrApexFirstOffDoesNothing() {
        builtinSession();
        c.live = false;
        plugApex();
        assertFalse(h.isPending());
        c.advance(1000);
        assertEquals(TYPE_XBOX, host.slot[0]);
        assertTrue(c.builtinAssigned);

        builtinSession();
        c.apexPresent = true;
        h.apexArriving();
        h.onApexAdded(true, false, c.now);
        assertFalse(h.isPending());
        c.advance(1000);
        assertEquals(TYPE_XBOX, host.slot[0]);
        assertTrue(c.logHas("꺼짐"));
    }

    @Test
    public void apexAlreadyReportedAtSessionStartIsLeftAlone() {
        apexSession();
        h.apexArriving();
        h.onApexAdded(true, true, c.now); // posted add ran after arbsSessionStarted
        assertFalse(h.isPending());
        c.advance(1000);
        assertEquals(TYPE_PS, host.slot[0]);
        assertEquals(0, c.log.size());
    }

    // ------------------------------------------------------------------ pull out

    @Test
    public void pullOutKeepsTheCurrentTakeOver() {
        apexSession();
        int before = c.wire.queue.size();
        h.onApexRemoved(c.now);
        assertEquals("no packet from the hand-over code (ControllerHandler.releaseControllerNumber sends as before)",
                before, c.wire.queue.size());
        assertFalse(h.isBuiltinOverride());
        assertFalse(h.blockApexInput());
        assertTrue(c.logHas("현행 자동 승계"));
        assertTrue(c.logHas("활성 마스크 0x3"));
    }

    @Test
    public void plugOutAndInAgainHandsBackToApex() {
        builtinSession();
        plugApex();
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        assertEquals(TYPE_PS, host.slot[0]);
        // pull out: ControllerHandler releases the APEX number (mask keeps bit 0 from the start count)
        c.apexPresent = false;
        c.apexAssigned = false;
        c.current &= ~1;
        h.onApexRemoved(c.now);
        c.reportBuiltin(); // built-in input: takes number 0 again (arrival ignored = keeps the slot, current behavior)
        c.advance(1);
        assertTrue(c.builtinAssigned);
        // plug in again
        plugApex();
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        assertEquals(TYPE_PS, host.slot[0]);
        assertTrue(c.apexAssigned);
    }

    // ------------------------------------------------------------------ re-detect

    @Test
    public void regrabSwitchesApexToBuiltinAndBack() {
        apexSession();
        assertEquals(ArbsPadHandoff.Result.TO_BUILTIN, h.regrab(true, true, c.now));
        assertTrue(h.isBuiltinOverride());
        assertTrue(h.blockApexInput());
        assertEquals(1, c.rumbleStops);
        c.advance(1);
        assertEquals(-1, host.slot[0]);
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS);
        assertEquals("built-in pad reported as itself", TYPE_XBOX, host.slot[0]);
        assertTrue("APEX input stays blocked while the user chose the built-in pad", h.blockApexInput());
        assertTrue(c.logHas("대상=내장 패드"));

        assertEquals(ArbsPadHandoff.Result.TO_APEX, h.regrab(true, true, c.now));
        assertFalse(h.isBuiltinOverride());
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        assertEquals(TYPE_PS, host.slot[0]);
        assertFalse(h.blockApexInput());
        assertFalse(host.events.contains("already allocated 0"));
    }

    @Test
    public void regrabAfterStartRaceGetsApexReported() {
        // APEX holds 0 locally but the host ignored its arrival (built-in was first): re-detect twice ends with the APEX.
        apexSession();
        host.slot[0] = TYPE_XBOX; // what the host kept
        assertEquals(ArbsPadHandoff.Result.TO_BUILTIN, h.regrab(true, true, c.now));
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        assertEquals(ArbsPadHandoff.Result.TO_APEX, h.regrab(true, true, c.now));
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        assertEquals(TYPE_PS, host.slot[0]);
    }

    @Test
    public void regrabWithoutApexReReportsBuiltin() {
        builtinSession();
        host.slot[0] = TYPE_PS; // e.g. the DualSense slot kept after the APEX was pulled out
        assertEquals(ArbsPadHandoff.Result.TO_BUILTIN, h.regrab(true, true, c.now));
        assertFalse("no override without an APEX", h.isBuiltinOverride());
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        assertEquals(TYPE_XBOX, host.slot[0]);
    }

    @Test
    public void regrabRefusals() {
        builtinSession();
        assertEquals(ArbsPadHandoff.Result.NOT_LIVE, h.regrab(false, true, c.now));
        h.regrab(true, true, c.now);
        assertEquals(ArbsPadHandoff.Result.BUSY, h.regrab(true, true, c.now));
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        c.apexPresent = true;
        int q = host.events.size();
        assertEquals(ArbsPadHandoff.Result.APEX_FIRST_OFF, h.regrab(true, false, c.now));
        c.advance(1);
        assertEquals(q, host.events.size());
    }

    @Test
    public void sessionEndClearsState() {
        apexSession();
        h.regrab(true, true, c.now);
        h.sessionEnded(c.now);
        assertFalse(h.isPending());
        assertFalse(h.isBuiltinOverride());
        h.sessionStarted(c.now);
        assertFalse(h.wasUsed());
    }

    // ------------------------------------------------------------------ start race (log)

    @Test
    public void startRaceIsLoggedAndNamedOnApexArrival() {
        builtinSession();
        c.dongle = true;
        c.now = 1500;
        h.onBuiltinAssignedZero(true, true, false, c.now);
        assertTrue(c.logHas("시작 경쟁 의심"));
        assertTrue(c.logHas("세션 시작 후 1500 ms"));
        plugApex();
        assertTrue(c.logHas("원인=시작 경쟁"));
        c.advance(ArbsPadHandoff.REPORT_DELAY_MS + 1);
        assertEquals(TYPE_PS, host.slot[0]);
    }

    @Test
    public void noStartRaceLogWithoutDongleOrWhenApexReady() {
        builtinSession();
        h.onBuiltinAssignedZero(true, true, false, c.now); // no dongle
        c.dongle = true;
        h.onBuiltinAssignedZero(true, true, true, c.now); // APEX ready
        h.onBuiltinAssignedZero(false, true, false, c.now); // not live
        h.onBuiltinAssignedZero(true, false, false, c.now); // APEX first off
        assertFalse(c.logHas("시작 경쟁"));
    }

    // ------------------------------------------------------------------ APEX silent + built-in pressed (log only)

    @Test
    public void silentApexWithBuiltinPressesLogsOneLine() {
        apexSession();
        long wall = 1_700_000_000_000L;
        h.onApexInput(1000, false); // neutral reports do not count as input
        h.onBuiltinSuppressed(4000, wall, true); // only 4 s silent: no episode
        assertEquals(0, c.log.size());
        h.onBuiltinSuppressed(6000, wall + 2000, true);
        h.onBuiltinSuppressed(7000, wall + 3000, false); // release: not counted
        h.onBuiltinSuppressed(9500, wall + 5500, true);
        assertEquals("nothing until it ends", 0, c.log.size());
        h.onApexInput(12000, true);
        assertEquals(1, c.log.size());
        String l = c.log.get(0);
        assertTrue(l, l.startsWith("APEX 무입력 중 내장 버튼 사용: 시작 "));
        assertTrue(l, l.contains(String.format("%tT", wall + 2000)));
        assertTrue(l, l.contains("지속 3.5초"));
        assertTrue(l, l.contains("내장 입력 2회"));
        assertTrue(l, l.contains("APEX 무입력 6.0초"));
        assertTrue(l, l.contains("끝=APEX 입력 다시 옴"));
        assertTrue(l, l.contains("자동 전환 안 함"));
        assertFalse("no automatic switch", h.isBuiltinOverride());
        assertFalse(h.isPending());
    }

    @Test
    public void silentApexEpisodeClosedBySessionEndOrUnplug() {
        apexSession();
        h.onBuiltinSuppressed(6000, 0, true);
        h.sessionEnded(8000);
        assertTrue(c.logHas("끝=세션 끝"));

        apexSession();
        h.onBuiltinSuppressed(6000, 0, true);
        h.onApexRemoved(7000);
        assertTrue(c.logHas("끝=APEX 빠짐"));
    }

    @Test
    public void activeApexPreventsEpisode() {
        apexSession();
        for (long t = 0; t < 20000; t += 1000) {
            h.onApexInput(t, true);
            h.onBuiltinSuppressed(t + 500, 0, true);
        }
        h.sessionEnded(20000);
        assertFalse(c.logHas("APEX 무입력"));
    }

    // ------------------------------------------------------------------ helpers / constants

    @Test
    public void helpers() {
        assertEquals(ApexController.VID, ArbsPadHandoff.APEX_VID);
        assertEquals(ApexController.PID, ArbsPadHandoff.APEX_PID);
        assertTrue(ArbsPadHandoff.isApexUsb(0x37D7, 0x2502));
        assertFalse(ArbsPadHandoff.isApexUsb(0x37D7, 0x2503));
        assertFalse(ArbsPadHandoff.isApexUsb(0x045E, 0x2502));
        assertEquals(0b10, ArbsPadHandoff.maskWithout((short) 0b11, 0));
        assertEquals(0, ArbsPadHandoff.maskWithout((short) 1, 0));
        assertEquals((short) 0xFFFE, ArbsPadHandoff.maskWithout((short) 0xFFFF, 0));
        assertNull(new ArbsPadHandoff.IdleWatch().end(0, "x"));
    }

    // ------------------------------------------------------------------ wiring (source checks, LF and CRLF)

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

    @Test
    public void controllerHandlerWiring() throws Exception {
        String t = read(src("binding/input/ControllerHandler.java"));
        String added = body(t, "public void deviceAdded(AbstractController controller)");
        assertTrue(added.indexOf("arbsHandoff.apexArriving()") < added.indexOf("mainThreadHandler.post("));
        assertTrue(added.indexOf("arbsHandoff.apexArriving()") < added.indexOf("usbDeviceContexts.put("));
        assertTrue(body(t, "public void deviceRemoved(AbstractController controller)").contains("arbsHandoff.onApexRemoved("));
        String send = body(t, "private void sendControllerInputPacket(GenericControllerContext originalContext)");
        assertTrue(send.indexOf("arbsHandoff.blockApexInput()") < send.indexOf("assignControllerNumberIfNeeded(originalContext)"));
        assertTrue(send.indexOf("arbsHandoff.blockInputDeviceInput()") < send.indexOf("assignControllerNumberIfNeeded(originalContext)"));
        assertTrue(send.contains("arbsHandoff.onBuiltinSuppressed("));
        assertTrue(body(t, "private boolean arbsApexPriority()").contains("!arbsHandoff.isBuiltinOverride()"));
        String unassign = body(t, "private void arbsUnassign(GenericControllerContext c)");
        assertTrue("release stops the APEX rumble (RG-01)", unassign.contains(".device.rumble((short) 0, (short) 0)"));
        assertTrue(unassign.contains("vibratorManager.cancel()") && unassign.contains("vibrator.cancel()"));
        assertTrue(body(t, "public void arbsSessionEnded()").contains("arbsHandoff.sessionEnded("));
        assertTrue(body(t, "public void arbsSessionStarted()").contains("arbsHandoff.sessionStarted("));
        assertTrue(body(t, "public void reportControllerState(int controllerId").contains("arbsHandoff.onApexInput("));
    }

    @Test
    public void pcListNeverAsksForUsbPermission() throws Exception {
        String t = read(src("PcView.java"));
        assertTrue(t.contains("ArbsPadHandoff.isApexUsb("));
        assertTrue(t.contains("getDeviceList()"));
        assertFalse(t.contains("requestPermission"));
        assertFalse(t.contains("openDevice"));
        assertTrue(t.contains("arbsWatchUsb(true)") && t.contains("arbsWatchUsb(false)"));
        for (String l : new String[]{"layout/activity_pc_view.xml", "layout-land/activity_pc_view.xml"}) {
            assertTrue(l, read(res(l)).contains("@+id/arbsApexStatus"));
        }
        String g = read(src("Game.java"));
        assertTrue(g.contains("controllerHandler.arbsRegrab()"));
        assertTrue(g.contains("R.string.arbs_regrab_button"));
    }

    @Test
    public void stringsInEnglishAndKorean() throws Exception {
        String en = read(res("values/strings.xml"));
        String ko = read(res("values-ko/strings.xml"));
        for (String k : new String[]{"arbs_apex_connected", "arbs_apex_none", "arbs_regrab_button", "arbs_regrab_to_apex",
                "arbs_regrab_to_builtin", "arbs_regrab_busy", "arbs_regrab_not_live", "arbs_regrab_apex_first_off"}) {
            assertTrue(k, en.contains("<string name=\"" + k + "\">"));
            assertTrue(k, ko.contains("<string name=\"" + k + "\">"));
        }
        assertTrue(ko.contains(">APEX 연결됨<") && ko.contains(">APEX 없음<") && ko.contains(">컨트롤러 다시 잡기<"));
    }

    @Test
    public void rg02NoStaticStateInHandoff() throws Exception {
        // RG-02: no singleton, only compile-time constants as static fields (one instance per stream in ControllerHandler)
        String t = read(src("arbs/ArbsPadHandoff.java"));
        for (String line : t.split("\n")) {
            String s = line.trim();
            if (s.contains(" static ") && s.contains("=") && !s.startsWith("*") && !s.startsWith("//")) {
                assertTrue("non-constant static: " + s, s.matches("public static final (int|long) \\w+ = [0-9xA-F_]+L?;"));
            }
        }
        assertFalse(t.contains("static ArbsPadHandoff"));
    }
}
