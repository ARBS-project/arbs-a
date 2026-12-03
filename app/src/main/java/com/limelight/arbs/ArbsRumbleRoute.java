package com.limelight.arbs;

import java.util.Arrays;
import java.util.Locale;

/**
 * ARBS-A 0.1.5 versionCode 322 (PAD1 U-02 / R-06, docs/analysis/PAD1_U02.md §3): where a host rumble for one controller
 * number goes, and the device vibrator bookkeeping that keeps "0 = stop" true for it (RG-01).
 *
 * <p>Rules (checked in this order, see {@link #decide}):
 * <ol>
 *   <li>a pad on that number rumbled with its own vibrator(s) / the Shield API -&gt; {@link Route#PAD}</li>
 *   <li>a USB context (APEX or another USB pad) has that number -&gt; {@link Route#APEX} / {@link Route#USB}</li>
 *   <li>otherwise a device vibrator route is picked: an internal pad context that owns the device vibrator (upstream),
 *       the automatic fallback for number 0 (an assigned pad without a vibrator, internal or external - the old
 *       "emulate rumble" option is not read any more) or the on-screen controls; while an APEX is connected every one of
 *       them becomes {@link Route#DEVICE_OFF_APEX} (device vibration 0)</li>
 * </ol>
 * The arrival capabilities sent to the host are not touched (the decision is made per rumble on the client).
 *
 * <p>The instance remembers the last route per number (one ARBS log line on the first rumble of a session and on every
 * change, never per value) and which numbers left the device vibrator running (cancelled when the route changes, the
 * APEX is plugged in, the pad is released or removed, and on stop).
 *
 * <p>Plain Java (no Android classes) so it runs in JVM unit tests. No singleton and no non-constant static fields
 * (RG-02): ControllerHandler owns one instance per stream. Methods are synchronized (rumble = control thread, plug-in /
 * hand-over / removal = other threads).
 */
public final class ArbsRumbleRoute {
    /** Controller numbers 0..15 (ControllerHandler.MAX_GAMEPADS). */
    public static final int MAX_NUMBERS = 16;

    public enum Route {
        /** The pad's own vibrator(s) or the Shield controller API. */
        PAD,
        /** A USB pad handled by ARBS-A's USB driver (not the APEX). */
        USB,
        /** The APEX dongle. */
        APEX,
        /** An internal pad context that uses the device vibrator (upstream: internal pad without its own vibrator). */
        DEVICE_BUILTIN,
        /** Automatic: number 0, assigned pad without a vibrator, no APEX - device vibrator with the strength setting. */
        DEVICE,
        /** On-screen controls (number 0 without a pad, "vibrate" on-screen option). */
        DEVICE_OSC,
        /** A device vibrator route was blocked because an APEX is connected. */
        DEVICE_OFF_APEX,
        /** Number 0 would use the device vibrator but the device has none. */
        NONE_NO_DEVICE_VIBRATOR,
        /** Nothing vibrates (no pad on that number, a pad without vibrator on a number other than 0, unassigned pad). */
        NONE
    }

    /** What ControllerHandler does for us. */
    public interface Port {
        /** One-shot rumble on the device vibrator (values already scaled). Not called with two zeros. */
        void vibrateDevice(short lowFreqMotor, short highFreqMotor);
        /** Cancels the device vibrator (single and, on Android 12+, the vibrator manager). Idempotent. */
        void cancelDevice();
        void log(String line);
    }

    /** Facts gathered by ControllerHandler.handleRumble for one rumble call. */
    public static final class Facts {
        public final short number;
        public final boolean apexPresent;
        public final boolean deviceHasVibrator;
        /** On-screen controls on, not "L3/R3 only", "vibrate on-screen controls" on (upstream condition). */
        public final boolean oscWanted;
        /** seekbar_vibrate_fallback_strength (percent). */
        public final int strength;

        boolean found, padOwn, builtinDevice, builtinBlocked, usb, usbApex, assignedPad;
        String padName;
        boolean padExternal, nameFromAssigned;

        public Facts(short number, boolean apexPresent, boolean deviceHasVibrator, boolean oscWanted, int strength) {
            this.number = number;
            this.apexPresent = apexPresent;
            this.deviceHasVibrator = deviceHasVibrator;
            this.oscWanted = oscWanted;
            this.strength = strength;
        }

        /**
         * An InputDevice context with this number.
         * @param usesDeviceVibrator the context owns the device vibrator (internal pad, upstream)
         * @param rumbled the context's vibrator / the Shield API took the values (false when it was skipped or has none)
         */
        public Facts pad(boolean assigned, boolean external, String name, boolean usesDeviceVibrator, boolean rumbled) {
            found = true;
            if (usesDeviceVibrator) {
                if (rumbled) {
                    builtinDevice = true;
                } else if (apexPresent) {
                    builtinBlocked = true;
                }
            } else if (rumbled) {
                padOwn = true;
            }
            // name for the log: an assigned pad wins over an unassigned one, else the first one
            if (padName == null || (assigned && !nameFromAssigned)) {
                padName = name == null ? "(이름 없음)" : name;
                padExternal = external;
                nameFromAssigned = assigned;
            }
            if (assigned && !rumbled && !usesDeviceVibrator) {
                assignedPad = true;
            }
            return this;
        }

        /** A USB context with this number. */
        public Facts usb(boolean apex) {
            found = true;
            usb = true;
            usbApex |= apex;
            return this;
        }
    }

    /**
     * May an internal pad context that owns the device vibrator rumble now? No while an APEX is connected (U-02: device
     * vibration 0 with the APEX, also for unassigned internal contexts such as volume keys - PAD1_U02.md §2 candidate 1).
     */
    public static boolean deviceAllowed(boolean apexPresent) {
        return !apexPresent;
    }

    /**
     * May this internal context (owns the device vibrator) rumble in handleRumble? Not while an APEX is connected, and an
     * unassigned one (volume keys etc. - default number 0) does not decide the route when an assigned pad (not on the
     * device vibrator) has that number: that pad's own vibrator or the automatic fallback with the strength setting is
     * used instead, so the device is not driven twice (PAD1_U02.md §3.1 "unassigned contexts do not change the route").
     */
    public static boolean builtinMayRumble(boolean apexPresent, boolean contextAssigned, boolean assignedPadOnNumber) {
        return deviceAllowed(apexPresent) && (contextAssigned || !assignedPadOnNumber);
    }

    public static Route decide(Facts f) {
        if (f.padOwn) {
            return Route.PAD;
        }
        if (f.usb) {
            return f.usbApex ? Route.APEX : Route.USB;
        }
        Route r = deviceRoute(f);
        if (f.apexPresent && usesDevice(r)) {
            return Route.DEVICE_OFF_APEX;
        }
        return r;
    }

    private static Route deviceRoute(Facts f) {
        if (f.builtinDevice || f.builtinBlocked) {
            return Route.DEVICE_BUILTIN;
        }
        if (f.number != 0) {
            return Route.NONE;
        }
        if (!f.found) {
            if (!f.oscWanted) {
                return Route.NONE;
            }
            return f.deviceHasVibrator ? Route.DEVICE_OSC : Route.NONE_NO_DEVICE_VIBRATOR;
        }
        if (!f.assignedPad) {
            return Route.NONE;
        }
        return f.deviceHasVibrator ? Route.DEVICE : Route.NONE_NO_DEVICE_VIBRATOR;
    }

    public static boolean usesDevice(Route r) {
        return r == Route.DEVICE_BUILTIN || r == Route.DEVICE || r == Route.DEVICE_OSC;
    }

    /** Upstream strength scaling: unsigned value * percent / 100, capped at 65534. */
    public static short scale(short value, int strengthPercent) {
        return (short) Math.min((((value & 0xffff) * strengthPercent) / 100), Short.MAX_VALUE * 2);
    }

    // ------------------------------------------------------------------ per-stream state

    private final Port port;
    private final Route[] last = new Route[MAX_NUMBERS];
    private final boolean[] deviceActive = new boolean[MAX_NUMBERS];

    public ArbsRumbleRoute(Port port) {
        this.port = port;
    }

    /** New stream session: the next rumble of every number logs its route again. */
    public synchronized void sessionStarted() {
        Arrays.fill(last, null);
    }

    /**
     * Called by handleRumble after the pad and USB loops (internal device-vibrator contexts already rumbled there).
     * Logs the route on the first call / on change, drives the automatic and on-screen device vibration, and cancels a
     * device vibration this number left running when the route no longer uses the device.
     */
    public synchronized Route onRumble(Facts f, short lowFreqMotor, short highFreqMotor) {
        Route r = decide(f);
        int n = f.number;
        boolean tracked = n >= 0 && n < MAX_NUMBERS;
        if (!tracked || last[n] != r) {
            port.log(line(f, r));
            if (tracked) {
                last[n] = r;
            }
        }
        switch (r) {
            case DEVICE:
                device(n, tracked, scale(lowFreqMotor, f.strength), scale(highFreqMotor, f.strength));
                break;
            case DEVICE_OSC:
                device(n, tracked, lowFreqMotor, highFreqMotor);
                break;
            default:
                if (f.builtinDevice) {
                    // An internal context drove the device vibrator in ControllerHandler's loop with the upstream
                    // single/dual/quad code (zero -> cancel there). Tracked whatever the route is (also PAD / USB
                    // in the same call - EA-PAD1-V-07 F1), so a later APEX plug-in / route change can cancel it.
                    if (tracked) {
                        deviceActive[n] = lowFreqMotor != 0 || highFreqMotor != 0;
                    }
                } else if (f.builtinBlocked || r == Route.DEVICE_OFF_APEX) {
                    // APEX connected: a blocked device path still passes "stop" - the device is held at 0 (idempotent)
                    if (tracked) {
                        deviceActive[n] = false;
                    }
                    port.cancelDevice();
                } else if (tracked && deviceActive[n]) {
                    deviceActive[n] = false;
                    port.cancelDevice();
                }
                break;
        }
        return r;
    }

    /**
     * A device vibrator path outside handleRumble was blocked because an APEX is connected (trigger rumble of an
     * internal context on the device's quad vibrators): hold the device at 0 (idempotent) - the blocked call would
     * otherwise also swallow the "stop" (EA-PAD1-V-07 F1 (c)).
     */
    public synchronized void deviceBlocked() {
        Arrays.fill(deviceActive, false);
        port.cancelDevice();
    }

    private void device(int n, boolean tracked, short low, short high) {
        if (low == 0 && high == 0) {
            port.cancelDevice();
            if (tracked) {
                deviceActive[n] = false;
            }
            return;
        }
        port.vibrateDevice(low, high);
        if (tracked) {
            deviceActive[n] = true;
        }
    }

    /** True if some number may have left the device vibrator running. */
    public synchronized boolean deviceActive() {
        for (boolean b : deviceActive) {
            if (b) {
                return true;
            }
        }
        return false;
    }

    private boolean cancelAll() {
        boolean was = false;
        for (int i = 0; i < MAX_NUMBERS; i++) {
            was |= deviceActive[i];
            deviceActive[i] = false;
        }
        if (was) {
            port.cancelDevice();
        }
        return was;
    }

    /**
     * An APEX was plugged in: stop a device vibration right away (the next rumble picks the APEX route). The device is
     * cancelled every time, tracked or not (idempotent): after this every device path is blocked, so a vibration this
     * class did not see (e.g. trigger rumble on the device's quad vibrators) would otherwise stay until stop()
     * (EA-PAD1-V-07 F1). Logs only when a tracked vibration was running.
     */
    public synchronized boolean apexAdded() {
        boolean was = false;
        for (int i = 0; i < MAX_NUMBERS; i++) {
            was |= deviceActive[i];
            deviceActive[i] = false;
        }
        port.cancelDevice();
        if (was) {
            port.log("진동 경로: APEX 연결 → 기기 진동 끔");
        }
        return was;
    }

    /**
     * A pad context gave up its number (hand-over to the APEX / "Re-detect controller"). Cancels the device vibrator if
     * that context owns it or a device vibration is running (fixes: an external pad without vibrator on fallback left
     * the device vibrating for up to 60 s after the hand-over).
     */
    public synchronized void released(boolean usesDeviceVibrator) {
        boolean was = cancelAll();
        if (usesDeviceVibrator && !was) {
            port.cancelDevice();
        }
    }

    /**
     * A pad context was removed. If no assigned pad is left on its number (ControllerHandler does not count unassigned
     * contexts such as volume keys - EA-PAD1-V-07 O1), a device vibration of that number is cancelled.
     */
    public synchronized void padRemoved(short number, boolean numberStillUsed) {
        if (number < 0 || number >= MAX_NUMBERS || numberStillUsed || !deviceActive[number]) {
            return;
        }
        deviceActive[number] = false;
        port.cancelDevice();
    }

    /** Stream stopped: always cancel the device vibrator (single and manager). */
    public synchronized void stopped() {
        Arrays.fill(deviceActive, false);
        port.cancelDevice();
    }

    // ------------------------------------------------------------------ log line (no IP / token)

    static String line(Facts f, Route r) {
        String pad;
        if (!f.found) {
            pad = "없음";
        } else if (f.padName == null) {
            pad = f.usbApex ? "APEX" : "USB 패드";
        } else {
            pad = f.padName + "(" + (f.padExternal ? "외장" : "내장")
                    + (f.padOwn ? ", 자체 진동기" : f.builtinDevice || f.builtinBlocked ? ", 기기 진동기" : ", 진동기 없음") + ")";
        }
        return String.format(Locale.US, "진동 경로: 번호=%d 패드=%s → %s", f.number, pad, target(f, r));
    }

    private static String target(Facts f, Route r) {
        switch (r) {
            case PAD: return "패드 자체 진동기";
            case USB: return "USB 컨트롤러";
            case APEX: return "APEX";
            case DEVICE_BUILTIN: return "기기 진동기(내장 패드)";
            case DEVICE: return "기기 진동기(APEX 없음, 자동, 세기 " + f.strength + "%)";
            case DEVICE_OSC: return "기기 진동기(화면 컨트롤러)";
            case DEVICE_OFF_APEX: return "기기 진동 끔(APEX 연결 중)";
            case NONE_NO_DEVICE_VIBRATOR: return "없음(기기 진동기 없음)";
            default:
                if (!f.found) return "없음(이 번호의 패드 없음)";
                if (f.number != 0) return "없음(번호 0이 아닌 진동기 없는 패드)";
                return "없음(번호 미할당 패드)";
        }
    }
}
