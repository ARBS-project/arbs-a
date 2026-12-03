package com.limelight.arbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.limelight.arbs.ArbsRumbleRoute.Facts;
import com.limelight.arbs.ArbsRumbleRoute.Route;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * ARBS-A 0.1.5 versionCode 322 (PAD1 U-02 / R-06, docs/analysis/PAD1_U02.md §5 T1-T14): rumble route and device vibrator
 * bookkeeping. The port is a fake device vibrator that records what ControllerHandler would do; the {@link Facts} are what
 * ControllerHandler.handleRumble gathers from its pad / USB loops (wiring checked by the source tests at the end).
 * T13 (option hidden + fixed true) is in ArbsSettingsLayoutTest.vibrateFallbackIsHiddenFixedTrueAndStrengthStaysAdvancedR06.
 */
public class ArbsRumbleRouteTest {
    /** Fake device vibrator. */
    static final class FakeDevice implements ArbsRumbleRoute.Port {
        final List<String> calls = new ArrayList<>();
        final List<String> log = new ArrayList<>();
        boolean running;

        @Override
        public void vibrateDevice(short low, short high) {
            assertFalse("never asked to vibrate with two zeros", low == 0 && high == 0);
            calls.add("vibrate " + (low & 0xffff) + " " + (high & 0xffff));
            running = true;
        }

        @Override
        public void cancelDevice() {
            calls.add("cancel");
            running = false;
        }

        @Override
        public void log(String line) {
            log.add(line);
        }

        int count(String prefix) {
            int n = 0;
            for (String c : calls) if (c.startsWith(prefix)) n++;
            return n;
        }
    }

    private static final short ON = (short) 0x8000;
    private static final short ZERO = 0;

    /** Odin 2 Portal pad as Android sees it (AL:8): external, no own vibrator, assigned number 0. */
    private static Facts odin(boolean apex) {
        return new Facts((short) 0, apex, true, false, 100).pad(true, true, "Xbox Wireless Controller", false, false);
    }

    // ------------------------------------------------------------------ T1-T6, T11, T12: route

    @Test
    public void t1ExternalPadWithoutVibratorUsesDeviceAutomatically() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        // the stored option value is not an input at all (Facts has no field for it) - stored false = same result
        assertEquals(Route.DEVICE, r.onRumble(odin(false), ON, ON));
        assertEquals(1, d.count("vibrate"));
        assertTrue(d.running);
        assertEquals(1, d.log.size());
        assertEquals("진동 경로: 번호=0 패드=Xbox Wireless Controller(외장, 진동기 없음) → 기기 진동기(APEX 없음, 자동, 세기 100%)",
                d.log.get(0));
    }

    @Test
    public void t1StrengthIsApplied() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        Facts f = new Facts((short) 0, false, true, false, 50).pad(true, true, "pad", false, false);
        r.onRumble(f, (short) 0xFFFF, (short) 0x1000);
        assertEquals("vibrate 32767 2048", d.calls.get(0));
        assertEquals((short) 65534, ArbsRumbleRoute.scale((short) 0xFFFF, 200));
        assertEquals(0, ArbsRumbleRoute.scale((short) 1, 50));
    }

    @Test
    public void t2InternalPadWithoutVibratorAlsoUsesDevice() {
        // internal pad on the upstream device-vibrator branch: it rumbled the device itself in the loop
        Facts f = new Facts((short) 0, false, true, false, 100).pad(true, false, "builtin", true, true);
        assertEquals(Route.DEVICE_BUILTIN, ArbsRumbleRoute.decide(f));
        // internal pad without a device vibrator context (e.g. no amplitude control): automatic fallback, same as external
        Facts g = new Facts((short) 0, false, true, false, 100).pad(true, false, "builtin", false, false);
        assertEquals(Route.DEVICE, ArbsRumbleRoute.decide(g));
    }

    @Test
    public void t3PadWithOwnVibratorNeverUsesDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        Facts f = new Facts((short) 0, false, true, false, 100).pad(true, true, "DualSense", false, true);
        assertEquals(Route.PAD, r.onRumble(f, ON, ON));
        assertEquals(0, d.calls.size());
        // an unassigned volume-key context on number 0 does not drive the device next to an assigned pad
        assertFalse(ArbsRumbleRoute.builtinMayRumble(false, false, true));
        assertTrue(ArbsRumbleRoute.builtinMayRumble(false, false, false));
        assertTrue(ArbsRumbleRoute.builtinMayRumble(false, true, true));
    }

    @Test
    public void t4ApexHoldsNumberZeroNoDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        assertEquals(Route.APEX, r.onRumble(new Facts((short) 0, true, true, false, 100).usb(true), ON, ON));
        // after a hand-over the built-in pad holds 0 and the APEX context still has number 0 (arbsUnassign only clears the flag)
        Facts h = new Facts((short) 0, true, true, false, 100).pad(true, true, "Xbox Wireless Controller", false, false).usb(true);
        assertEquals(Route.APEX, r.onRumble(h, ON, ON));
        assertEquals(0, d.calls.size());
        assertEquals("진동 경로: 번호=0 패드=APEX → APEX", d.log.get(0));
    }

    @Test
    public void t5ApexFirstOffApexOnOneBuiltinOnZeroNoDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        assertEquals(Route.DEVICE_OFF_APEX, r.onRumble(odin(true), ON, ON));
        assertEquals(Route.APEX, r.onRumble(new Facts((short) 1, true, true, false, 100).usb(true), ON, ON));
        assertEquals(0, d.count("vibrate"));
        assertEquals("진동 경로: 번호=0 패드=Xbox Wireless Controller(외장, 진동기 없음) → 기기 진동 끔(APEX 연결 중)", d.log.get(0));
    }

    @Test
    public void t6UnassignedInternalContextWithApexIsBlocked() {
        assertFalse(ArbsRumbleRoute.deviceAllowed(true));
        assertFalse(ArbsRumbleRoute.builtinMayRumble(true, false, false));
        assertFalse(ArbsRumbleRoute.builtinMayRumble(true, true, false));
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        // volume-key context (internal, unassigned, default number 0) was skipped in the loop; APEX holds number 1
        Facts f = new Facts((short) 0, true, true, false, 100).pad(false, false, "gpio-keys", true, false);
        assertEquals(Route.DEVICE_OFF_APEX, r.onRumble(f, ON, ON));
        // on-screen controls with an APEX: blocked too
        assertEquals(Route.DEVICE_OFF_APEX, ArbsRumbleRoute.decide(new Facts((short) 0, true, true, true, 100)));
        assertEquals(Route.DEVICE_OSC, ArbsRumbleRoute.decide(new Facts((short) 0, false, true, true, 100)));
        assertEquals(0, d.count("vibrate"));
    }

    @Test
    public void t11NumberOneWithoutVibratorNoDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        Facts f = new Facts((short) 1, false, true, false, 100).pad(true, true, "pad2", false, false);
        assertEquals(Route.NONE, r.onRumble(f, ON, ON));
        assertEquals(0, d.calls.size());
        assertEquals("진동 경로: 번호=1 패드=pad2(외장, 진동기 없음) → 없음(번호 0이 아닌 진동기 없는 패드)", d.log.get(0));
    }

    @Test
    public void t12NoDeviceVibrator() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        Facts f = new Facts((short) 0, false, false, false, 100).pad(true, true, "pad", false, false);
        assertEquals(Route.NONE_NO_DEVICE_VIBRATOR, r.onRumble(f, ON, ON));
        assertEquals(0, d.calls.size());
        assertTrue(d.log.get(0).endsWith("→ 없음(기기 진동기 없음)"));
    }

    @Test
    public void unassignedOrMissingPadDoesNotUseDevice() {
        assertEquals(Route.NONE, ArbsRumbleRoute.decide(new Facts((short) 0, false, true, false, 100)));
        assertEquals(Route.NONE, ArbsRumbleRoute.decide(
                new Facts((short) 0, false, true, false, 100).pad(false, true, "keyboard", false, false)));
    }

    // ------------------------------------------------------------------ T7-T9: stop = 0 (RG-01)

    @Test
    public void t7ZeroCancelsDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        r.onRumble(odin(false), ON, ON);
        r.onRumble(odin(false), ZERO, ZERO);
        assertEquals("cancel", d.calls.get(d.calls.size() - 1));
        assertFalse(d.running);
        assertFalse(r.deviceActive());
        // a value that scales to 0 also cancels
        Facts weak = new Facts((short) 0, false, true, false, 1).pad(true, true, "pad", false, false);
        r.onRumble(weak, ON, ON);
        r.onRumble(weak, (short) 50, (short) 50);
        assertEquals("cancel", d.calls.get(d.calls.size() - 1));
    }

    @Test
    public void t8RouteChangeApexPlugAndHandOverCancel() {
        // DEVICE -> APEX plugged in (deviceAdded)
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        r.onRumble(odin(false), ON, ON);
        assertTrue(d.running);
        assertTrue(r.apexAdded());
        assertFalse(d.running);
        assertEquals("진동 경로: APEX 연결 → 기기 진동 끔", d.log.get(d.log.size() - 1));
        int logs = d.log.size();
        assertFalse("nothing tracked runs any more", r.apexAdded());
        assertEquals("no second log line", logs, d.log.size());

        // DEVICE -> next rumble takes another route (APEX reported) without deviceAdded: cancelled by the route change
        FakeDevice e = new FakeDevice();
        ArbsRumbleRoute s = new ArbsRumbleRoute(e);
        s.onRumble(odin(false), ON, ON);
        assertEquals(Route.APEX, s.onRumble(new Facts((short) 0, true, true, false, 100).usb(true), ON, ON));
        assertFalse(e.running);
        assertEquals(1, e.count("cancel"));
        // DEVICE -> DEVICE_OFF_APEX (APEX on another number): cancelled
        FakeDevice g = new FakeDevice();
        ArbsRumbleRoute t = new ArbsRumbleRoute(g);
        t.onRumble(odin(false), ON, ON);
        t.onRumble(odin(true), ON, ON);
        assertFalse(g.running);

        // hand-over (arbsUnassign) of the external pad: fixed defect (a) - was "internal && option on" only
        FakeDevice h = new FakeDevice();
        ArbsRumbleRoute u = new ArbsRumbleRoute(h);
        u.onRumble(odin(false), ON, ON);
        u.released(false);
        assertFalse(h.running);
        assertEquals(1, h.count("cancel"));
        // a context on the device vibrator always cancels
        u.released(true);
        assertEquals(2, h.count("cancel"));

        // pad removed: cancel only when no context is left on that number
        FakeDevice k = new FakeDevice();
        ArbsRumbleRoute v = new ArbsRumbleRoute(k);
        v.onRumble(odin(false), ON, ON);
        v.padRemoved((short) 0, true);
        assertTrue(k.running);
        v.padRemoved((short) 0, false);
        assertFalse(k.running);
    }

    @Test
    public void t8BuiltinDeviceRouteIsCancelledWhenApexArrives() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        // the internal context rumbled the device in the loop (ControllerHandler); ArbsRumbleRoute only remembers it
        Facts f = new Facts((short) 0, false, true, false, 100).pad(true, false, "builtin", true, true);
        assertEquals(Route.DEVICE_BUILTIN, r.onRumble(f, ON, ON));
        assertTrue(r.deviceActive());
        Facts blocked = new Facts((short) 0, true, true, false, 100).pad(true, false, "builtin", true, false);
        assertEquals(Route.DEVICE_OFF_APEX, r.onRumble(blocked, ON, ON));
        assertEquals(1, d.count("cancel"));
        assertFalse(r.deviceActive());
    }

    @Test
    public void t9StopAlwaysCancels() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        r.stopped();
        assertEquals(1, d.count("cancel"));
        r.onRumble(odin(false), ON, ON);
        r.stopped();
        assertFalse(d.running);
        assertFalse(r.deviceActive());
    }

    // ------------------------------------------------------------------ T10: log lines

    @Test
    public void t10OneLinePerSessionAndNumberPlusChanges() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        r.sessionStarted();
        for (int i = 0; i < 100; i++) r.onRumble(odin(false), (short) (i * 300), ON);
        assertEquals(1, d.log.size());
        r.onRumble(odin(true), ON, ON);            // APEX plugged in on another number
        assertEquals(2, d.log.size());
        for (int i = 0; i < 50; i++) r.onRumble(odin(true), ON, ON);
        assertEquals(2, d.log.size());
        r.onRumble(new Facts((short) 1, false, true, false, 100).pad(true, true, "p2", false, false), ON, ON);
        assertEquals("number 1 has its own first line", 3, d.log.size());
        r.sessionStarted();
        for (int i = 0; i < 100; i++) r.onRumble(odin(true), ON, ON);
        assertEquals("new session logs again", 4, d.log.size());
        for (String l : d.log) {
            assertFalse(l, l.matches(".*\\d+\\.\\d+\\.\\d+\\.\\d+.*"));   // no IP
        }
    }

    // ------------------------------------------------------------------ wiring in ControllerHandler (source), T14

    private static String controllerHandler() throws Exception {
        File base = new File("src/main").isDirectory() ? new File(".") : new File("app");
        File f = new File(base, "src/main/java/com/limelight/binding/input/ControllerHandler.java");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String between(String s, String from, String to) {
        int a = s.indexOf(from);
        assertTrue(from, a >= 0);
        int b = s.indexOf(to, a + from.length());
        assertTrue(to, b > a);
        return s.substring(a, b);
    }

    @Test
    public void controllerHandlerWiring() throws Exception {
        String ch = controllerHandler();
        String rumble = between(ch, "public void handleRumble(short controllerNumber", "public void handleRumbleTriggers(");
        assertFalse("the option no longer decides", rumble.contains("vibrateFallbackToDevice)"));
        assertFalse(rumble.contains("prefConfig.vibrateFallbackToDevice &&"));
        assertTrue(rumble.contains("prefConfig.vibrateFallbackToDeviceStrength"));
        assertTrue(rumble.contains("ArbsRumbleRoute.builtinMayRumble(apexPresent"));
        assertTrue(rumble.contains("arbsRumbleRoute.onRumble(facts, lowFreqMotor, highFreqMotor)"));
        assertFalse("no direct device vibration outside the route", rumble.contains("rumbleSingleVibrator(deviceVibrator"));
        String triggers = between(ch, "public void handleRumbleTriggers(", "private SensorEventListener createSensorListener(");
        assertTrue(triggers.contains("ArbsRumbleRoute.deviceAllowed(arbsApexPresent())"));
        assertTrue("blocked trigger call holds the device at 0", triggers.contains("arbsRumbleRoute.deviceBlocked();"));
        String still = between(ch, "private boolean arbsNumberStillUsed(short number)", "private final class ArbsRumblePort");
        assertTrue("O1: only assigned pads count", still.contains("c.assignedControllerNumber && c.controllerNumber == number"));
        String stop = between(ch, "public void stop() {", "public void destroy() {");
        assertTrue(stop.contains("arbsRumbleRoute.stopped();"));
        String unassign = between(ch, "private void arbsUnassign(GenericControllerContext c)", "private final class ArbsHandoffPort");
        assertTrue(unassign.contains("arbsRumbleRoute.released(d.usesDeviceVibrator);"));
        assertFalse(unassign.contains("!d.external && prefConfig.vibrateFallbackToDevice"));
        String added = between(ch, "public void deviceAdded(AbstractController controller)", "class GenericControllerContext");
        assertTrue(added.indexOf("arbsRumbleRoute.apexAdded();") > added.indexOf("usbDeviceContexts.put("));
        String removed = between(ch, "public void onInputDeviceRemoved(int deviceId)", "public void onInputDeviceChanged(");
        assertTrue(removed.contains("arbsRumbleRoute.padRemoved(context.controllerNumber"));
        assertTrue(between(ch, "public void arbsSessionStarted()", "private void arbsLogArrival(").contains("arbsRumbleRoute.sessionStarted();"));
        String port = between(ch, "private final class ArbsRumblePort", "public void stop() {");
        assertTrue("device + manager cancel", port.contains("deviceVibrator.cancel();") && port.contains("deviceVibratorManager.cancel();"));
        assertTrue(port.contains("rumbleSingleVibrator(deviceVibrator, lowFreqMotor, highFreqMotor)"));
        // upstream zero handling kept (T7): single -> cancel, dual / quad -> vm.cancel
        String single = between(ch, "private void rumbleSingleVibrator(", "public void handleRumble(");
        assertTrue(single.contains("if (simulatedAmplitude == 0) {") && single.contains("vibrator.cancel();"));
        assertTrue(single.contains("VibrationAttributes.USAGE_MEDIA"));
        String dual = between(ch, "private void rumbleDualVibrators(", "private boolean hasQuadAmplitudeControlledRumbleVibrators(");
        assertTrue(dual.contains("if (lowFreqMotor == 0 && highFreqMotor == 0) {\n            vm.cancel();"));
    }

    /** T14: the arrival capabilities do not depend on the new route (Odin pad stays 0x0041 = no RUMBLE bit). */
    @Test
    public void t14ArrivalCapabilitiesUnchanged() throws Exception {
        String ch = controllerHandler();
        String caps = between(ch, "short capabilities = 0;", "byte reportedType;");
        assertFalse(caps.contains("usesDeviceVibrator"));
        assertFalse(caps.contains("ArbsRumbleRoute"));
        assertFalse(caps.contains("vibrateFallback"));
        assertTrue(caps.contains("else if (vibratorManager != null || vibrator != null) {\n                    capabilities |= MoonBridge.LI_CCAP_RUMBLE;"));
        assertTrue(caps.contains("if (external) {\n                    capabilities |= MoonBridge.LI_CCAP_BATTERY_STATE;"));
        String tail = between(ch, "byte reportedType;", "SOURCE_TOUCHPAD");
        assertTrue(tail.contains("if (vibrator != null) {\n                capabilities |= MoonBridge.LI_CCAP_RUMBLE;"));
        assertFalse(tail.contains("ArbsRumbleRoute"));
        // the device vibrator is still given to internal contexts only (external pad without vibrator: no RUMBLE cap)
        String branch = between(ch, "else if (!context.external) {", "context.usesDeviceVibrator = ");
        assertTrue(branch.contains("context.vibrator = deviceVibrator;"));
    }

    /** RG-02: plain class, no singleton, only constant statics. */
    @Test
    public void noSingletonNoMutableStatics() throws Exception {
        for (java.lang.reflect.Field f : ArbsRumbleRoute.class.getDeclaredFields()) {
            if (!f.isSynthetic() && java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                assertTrue(f.getName(), java.lang.reflect.Modifier.isFinal(f.getModifiers()));
                assertTrue(f.getName(), f.getType().isPrimitive());
            }
        }
    }

    // ------------------------------------------------------------------ EA-PAD1-V-07 F1: device left running after APEX

    /**
     * F1 (a): non-APEX USB pad on number 0 + an unassigned internal context (volume keys) that drove the device vibrator in
     * ControllerHandler's loop in the same call (route USB). Then an APEX is plugged in: the device must stop, and the
     * next calls (context now blocked) keep it at 0.
     */
    @Test
    public void f1aUsbRouteWithInternalDeviceContextThenApexStopsDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        d.running = true;   // the loop drove the device (upstream code, not through the port)
        Facts f = new Facts((short) 0, false, true, false, 100).pad(false, false, "gpio-keys", true, true).usb(false);
        assertEquals(Route.USB, r.onRumble(f, ON, ON));
        assertTrue("tracked although the route is USB", r.deviceActive());
        r.apexAdded();
        assertFalse("APEX plug-in stops the device", d.running);
        d.running = true;   // pretend a racing call drove it again
        Facts g = new Facts((short) 0, true, true, false, 100).pad(false, false, "gpio-keys", true, false).usb(true);
        assertEquals(Route.APEX, r.onRumble(g, ZERO, ZERO));
        assertFalse("blocked context still passes stop", d.running);
    }

    /**
     * F1 (b): "APEX first" off - an assigned internal pad on the device vibrator and an external pad with its own vibrator
     * both on number 0 (route PAD, the device was driven in the same call). APEX plugged in -> device stops; later calls
     * with the internal pad blocked keep the device at 0.
     */
    @Test
    public void f1bPadRouteWithInternalDeviceContextThenApexStopsDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        d.running = true;
        Facts f = new Facts((short) 0, false, true, false, 100)
                .pad(true, false, "builtin", true, true).pad(true, true, "DualSense", false, true);
        assertEquals(Route.PAD, r.onRumble(f, ON, ON));
        r.apexAdded();
        assertFalse(d.running);
        d.running = true;
        Facts g = new Facts((short) 0, true, true, false, 100)
                .pad(true, false, "builtin", true, false).pad(true, true, "DualSense", false, true);
        assertEquals(Route.PAD, r.onRumble(g, ZERO, ZERO));
        assertFalse(d.running);
        // a PAD call that did not touch the device leaves it alone (no cancel when nothing is tracked or blocked)
        FakeDevice e = new FakeDevice();
        ArbsRumbleRoute s = new ArbsRumbleRoute(e);
        s.onRumble(new Facts((short) 0, false, true, false, 100).pad(true, true, "DualSense", false, true), ON, ON);
        assertEquals(0, e.calls.size());
    }

    /**
     * F1 (c): only the trigger rumble of an internal context on the device's quad vibrators is running (not seen by
     * onRumble). APEX plugged in -> device stops; a blocked trigger call (also a stop) holds the device at 0.
     */
    @Test
    public void f1cTriggerOnlyDeviceRumbleThenApexStopsDevice() {
        FakeDevice d = new FakeDevice();
        ArbsRumbleRoute r = new ArbsRumbleRoute(d);
        d.running = true;   // handleRumbleTriggers drove the device's quad vibrators
        r.apexAdded();
        assertFalse("untracked device vibration is cancelled too", d.running);
        d.running = true;
        r.deviceBlocked();
        assertFalse(d.running);
    }
}
