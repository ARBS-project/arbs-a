package com.limelight.arbs;

import java.util.Locale;

/**
 * ARBS-A 0.1.5 (PAD1 S2, docs/analysis/PAD1.md N-01/N-02): who owns controller number 0 - the built-in pad or the APEX.
 *
 * <ul>
 *   <li>APEX plugged in during a session: the built-in pad gives up number 0 (zero values + a mask without bit 0, so the
 *       host removes that pad), then the APEX is reported (arrival) after {@link #REPORT_DELAY_MS}.</li>
 *   <li>APEX pulled out: nothing new here - the built-in pad takes number 0 again on its next input (current behavior).</li>
 *   <li>"Re-detect controller" in the stream screen: release number 0 and report the other side again (built-in &lt;-&gt; APEX).</li>
 *   <li>Logs only, no automatic switch: the dongle is there, the APEX sends nothing and the built-in buttons are pressed
 *       (user decision 3, CC_TASK_PAD1_S2), and the start race (built-in got number 0 before the APEX was ready).</li>
 * </ul>
 *
 * Why the delay: the release packet and the APEX arrival both go to gamepad channel 0. moonlight-common-c merges a new
 * all-zero controller packet into a still-queued one for the same number (InputStream.c batching) and the arrival ends with
 * such a packet carrying the full mask - so without a gap the "mask without bit 0" could be overwritten before it is sent
 * and the host would answer the arrival with "already allocated".
 *
 * Plain Java (no Android classes) so it runs in JVM unit tests. No singleton and no non-constant static fields (RG-02):
 * ControllerHandler owns one instance per stream.
 */
public final class ArbsPadHandoff {
    /** Flydigi APEX 6 dongle, same values as ApexController.VID / PID (checked by ArbsPadHandoffTest). */
    public static final int APEX_VID = 0x37D7;
    public static final int APEX_PID = 0x2502;
    /** Gap between the release packet and the new arrival (see class comment). */
    public static final long REPORT_DELAY_MS = 300;
    /** The APEX counts as "silent" after this long without a pressed button / moved stick / pulled trigger. */
    public static final long APEX_IDLE_MS = 5000;

    public enum Result { TO_APEX, TO_BUILTIN, NOT_LIVE, BUSY, APEX_FIRST_OFF }

    /** What ControllerHandler does for us. Everything is called on the main thread except {@link #log}. */
    public interface Port {
        boolean apexPresent();
        /** The APEX context is assigned and holds number 0. */
        boolean apexHoldsZero();
        /** An InputDevice (built-in pad) context is assigned and holds number 0. */
        boolean builtinHoldsZero();
        /** Un-assigns the InputDevice contexts holding number 0 (and stops their local rumble). Returns how many. */
        int releaseBuiltinZero();
        /** Un-assigns the APEX context if it holds number 0 (and stops its rumble). Returns how many. */
        int releaseApexZero();
        short activeMask();
        /** Sends one all-zero controller packet for [number] with [mask]. */
        void sendZero(short number, short mask);
        /** Assigns number 0 to the APEX and sends its arrival (no-op when the stream is not live or the APEX is gone). */
        void reportApex();
        /** Assigns number 0 to the built-in pad and sends its arrival if it already has a context (else on its next input). */
        void reportBuiltin();
        /** The dongle is in the USB device list (enumeration only, no permission prompt). */
        boolean dongleEnumerated();
        void post(Runnable r, long delayMs);
        void log(String line);
    }

    private final Port port;
    private volatile boolean pending;
    private volatile boolean builtinOverride;
    private volatile boolean used;
    private boolean raceSeen;
    private long sessionStartMs = -1;
    private final IdleWatch watch = new IdleWatch();

    public ArbsPadHandoff(Port port) {
        this.port = port;
    }

    public static boolean isApexUsb(int vid, int pid) {
        return (vid & 0xFFFF) == APEX_VID && (pid & 0xFFFF) == APEX_PID;
    }

    public static short maskWithout(short mask, int number) {
        return (short) (mask & ~(1 << number) & 0xFFFF);
    }

    /** A release is waiting for its report: APEX and InputDevice input is dropped meanwhile. */
    public boolean isPending() {
        return pending;
    }

    /** The user picked the built-in pad while the APEX is attached ("Re-detect controller"). */
    public boolean isBuiltinOverride() {
        return builtinOverride;
    }

    /** Number 0 was released by this class at least once in this session. */
    public boolean wasUsed() {
        return used;
    }

    public boolean blockApexInput() {
        return pending || builtinOverride;
    }

    public boolean blockInputDeviceInput() {
        return pending;
    }

    /** Any thread: an APEX context was just added and {@link #onApexAdded} is posted to the main thread. */
    public void apexArriving() {
        pending = true;
    }

    public synchronized void sessionStarted(long nowMs) {
        sessionStartMs = nowMs;
        pending = false;
        builtinOverride = false;
        used = false;
        raceSeen = false;
        watch.reset(nowMs);
    }

    public synchronized void sessionEnded(long nowMs) {
        logEpisode(watch.end(nowMs, "세션 끝"));
        pending = false;
        builtinOverride = false;
        raceSeen = false;
    }

    /** Main thread, after {@link #apexArriving}. */
    public synchronized void onApexAdded(boolean live, boolean apexFirst, long nowMs) {
        builtinOverride = false;
        watch.reset(nowMs);
        if (!live || !apexFirst) {
            pending = false;
            if (live) {
                port.log("APEX 도착(세션 중): 'APEX를 1번 컨트롤러로' 꺼짐 → 기존 방식(첫 입력 때 빈 번호)");
            }
            return;
        }
        String cause = raceSeen ? "시작 경쟁(APEX 준비 전에 내장 패드가 먼저 번호 0)" : "세션 중 꽂기";
        raceSeen = false;
        if (port.builtinHoldsZero()) {
            int n = port.releaseBuiltinZero();
            short mask = maskWithout(port.activeMask(), 0);
            port.sendZero((short) 0, mask);
            used = true;
            port.log(String.format(Locale.US,
                    "APEX 도착(세션 중, 원인=%s): 내장 패드 번호 0 해제 %d개(0값 + 마스크 0x%X) → %dms 뒤 APEX 보고",
                    cause, n, mask & 0xFFFF, REPORT_DELAY_MS));
            schedule(true);
        }
        else if (port.apexHoldsZero()) {
            pending = false; // already reported (session start)
        }
        else {
            port.log("APEX 도착(세션 중): 번호 0 비어 있음 → APEX 바로 보고");
            try {
                port.reportApex();
            } finally {
                pending = false;
            }
        }
    }

    /** Any thread: the APEX context was removed (the host is told by the existing release code). */
    public synchronized void onApexRemoved(long nowMs) {
        logEpisode(watch.end(nowMs, "APEX 빠짐"));
        builtinOverride = false;
        port.log(String.format(Locale.US,
                "APEX 빠짐: 다음 내장 입력부터 내장 패드가 번호 0을 이어받음(현행 자동 승계), 활성 마스크 0x%X",
                port.activeMask() & 0xFFFF));
    }

    /** Main thread: built-in pad (InputDevice, not external) just got number 0. */
    public synchronized void onBuiltinAssignedZero(boolean live, boolean apexFirst, boolean apexReady, long nowMs) {
        if (!live || !apexFirst || apexReady || !port.dongleEnumerated()) {
            return;
        }
        raceSeen = true;
        port.log(String.format(Locale.US,
                "시작 경쟁 의심: 동글은 꽂혀 있으나 APEX 준비 전(권한창·연결 대기)에 내장 패드가 먼저 번호 0을 받음, 세션 시작 후 %d ms"
                        + " → APEX가 준비되면 내장 해제 후 APEX 보고",
                sessionStartMs < 0 ? -1 : nowMs - sessionStartMs));
    }

    /** Main thread: the "Re-detect controller" button. */
    public synchronized Result regrab(boolean live, boolean apexFirst, long nowMs) {
        if (!live) {
            return Result.NOT_LIVE;
        }
        if (pending) {
            return Result.BUSY;
        }
        boolean apex = port.apexPresent();
        if (apex && !apexFirst) {
            port.log("컨트롤러 다시 잡기: 'APEX를 1번 컨트롤러로' 꺼짐 → 아무것도 안 함");
            return Result.APEX_FIRST_OFF;
        }
        boolean toApex = apex && (builtinOverride || !port.apexHoldsZero());
        pending = true;
        logEpisode(watch.end(nowMs, "컨트롤러 다시 잡기"));
        int a = port.releaseApexZero();
        int b = port.releaseBuiltinZero();
        short mask = maskWithout(port.activeMask(), 0);
        port.sendZero((short) 0, mask);
        used = true;
        builtinOverride = apex && !toApex;
        watch.reset(nowMs);
        port.log(String.format(Locale.US,
                "컨트롤러 다시 잡기: 대상=%s, 번호 0 해제 APEX %d·내장 %d(0값 + 마스크 0x%X) → %dms 뒤 보고",
                toApex ? "APEX" : "내장 패드", a, b, mask & 0xFFFF, REPORT_DELAY_MS));
        schedule(toApex);
        return toApex ? Result.TO_APEX : Result.TO_BUILTIN;
    }

    /** Any thread: an APEX input report (active = a button, stick or trigger is off rest). */
    public synchronized void onApexInput(long nowMs, boolean active) {
        logEpisode(watch.apexInput(nowMs, active));
    }

    /** Main thread: built-in input that was not sent because the APEX owns number 0. */
    public synchronized void onBuiltinSuppressed(long nowMs, long wallMs, boolean active) {
        watch.builtinInput(nowMs, wallMs, active);
    }

    private void schedule(final boolean toApex) {
        pending = true;
        port.post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (toApex) {
                        port.reportApex();
                    }
                    else {
                        port.reportBuiltin();
                    }
                } finally {
                    pending = false;
                }
            }
        }, REPORT_DELAY_MS);
    }

    private void logEpisode(Episode e) {
        if (e != null) {
            port.log(e.line());
        }
    }

    /** One "APEX silent while the built-in buttons are pressed" stretch. */
    public static final class Episode {
        public final long startWallMs, durationMs, apexSilentMs;
        public final int presses;
        public final String endReason;

        Episode(long startWallMs, long durationMs, long apexSilentMs, int presses, String endReason) {
            this.startWallMs = startWallMs;
            this.durationMs = durationMs;
            this.apexSilentMs = apexSilentMs;
            this.presses = presses;
            this.endReason = endReason;
        }

        public String line() {
            return String.format(Locale.US,
                    "APEX 무입력 중 내장 버튼 사용: 시작 %tT, 지속 %.1f초(마지막 내장 입력까지), 내장 입력 %d회,"
                            + " 시작 때 APEX 무입력 %.1f초, 끝=%s (자동 전환 안 함 — 바꾸려면 컨트롤러 다시 잡기)",
                    startWallMs, durationMs / 1000.0, presses, apexSilentMs / 1000.0, endReason);
        }
    }

    /** Detector for user decision 3: log only. Not thread-safe by itself (the owner synchronizes). */
    static final class IdleWatch {
        private long apexActiveMs = -1;
        private boolean open;
        private long startMs, startWallMs, lastBuiltinMs, silentAtStartMs;
        private int presses;

        /** APEX attached / session start / re-detect: the silence is counted from here. */
        void reset(long nowMs) {
            apexActiveMs = nowMs;
            open = false;
            presses = 0;
        }

        Episode apexInput(long nowMs, boolean active) {
            if (!active) {
                return null;
            }
            apexActiveMs = nowMs;
            return end(nowMs, "APEX 입력 다시 옴");
        }

        void builtinInput(long nowMs, long wallMs, boolean active) {
            if (!active) {
                return;
            }
            if (!open) {
                long silent = apexActiveMs < 0 ? Long.MAX_VALUE : nowMs - apexActiveMs;
                if (silent < APEX_IDLE_MS) {
                    return;
                }
                open = true;
                startMs = nowMs;
                startWallMs = wallMs;
                silentAtStartMs = apexActiveMs < 0 ? 0 : silent;
                presses = 0;
            }
            presses++;
            lastBuiltinMs = nowMs;
        }

        Episode end(long nowMs, String reason) {
            if (!open) {
                return null;
            }
            open = false;
            return new Episode(startWallMs, lastBuiltinMs - startMs, silentAtStartMs, presses, reason);
        }

        boolean isOpen() {
            return open;
        }
    }
}
