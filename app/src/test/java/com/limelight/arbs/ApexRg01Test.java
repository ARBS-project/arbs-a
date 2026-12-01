package com.limelight.arbs;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;

/**
 * H033 RG-01 "APEX 잔류 진동" 회귀 시험(docs/REGRESSION_WATCH.md §4-1). 실제 ApexHaptics 엔진 루프를 가상 시계·모의 포트로
 * 같은 스레드에서 돌린다(장치·네트워크·실제 대기 없음). 방식은 ARBS Core tests/fakes.h 와 같다.
 * 공통 판정: 각 상황이 끝난 뒤 APEX 에 마지막으로 보낸 그립 값 = 0(중립), 무음 구간에 고립 중립 0x57 이 계속 나가지 않음.
 * 실행: build.ps1 -Tasks testNonRootDebugUnitTest (전체) 또는 gradlew :app:testNonRootDebugUnitTest --tests "*Rg01*" --tests "*ArbsSettingsTest.rg01*"
 */
public class ApexRg01Test {
    static final long MS = 1_000_000L;
    /** H033(EA-H033-R-02): 앱이 엔진에 넘기는 무음 처리 = 항상 4(설정 항목 없음, Game.java). */
    static final int SILENCE_DEFAULT = ApexHaptics.SILENCE_STOP_SENDING;

    // ------------------------------------------------------------------ 모의 시계·포트

    static final class FakeClock implements ApexHaptics.Clock {
        long now = 1_000_000_000L;
        private long seq;
        private final PriorityQueue<long[]> order = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        private final List<Runnable> fns = new ArrayList<>();
        long limitNs;
        Runnable onLimit;
        boolean limitHit;
        /** 이 시각 이후 첫 parkNanos 에서 예외(엔진 루프 안의 예상 못 한 오류 흉내). 0 = 없음. */
        long throwInParkAt;

        void at(long tNs, Runnable fn) {
            fns.add(fn);
            order.add(new long[]{tNs, seq++, fns.size() - 1});
        }

        void advanceTo(long deadline) {
            while (!order.isEmpty() && order.peek()[0] <= deadline) {
                long[] e = order.poll();
                if (e[0] > now) now = e[0];
                fns.get((int) e[2]).run();
            }
            if (deadline > now) now = deadline;
            if (!limitHit && limitNs > 0 && now > limitNs) {
                limitHit = true;
                if (onLimit != null) onLimit.run();
            }
        }

        @Override public long nanoTime() { return now; }
        @Override public long uptimeMillis() { return now / MS; }
        @Override public void sleepMs(long ms) { advanceTo(now + Math.max(0, ms) * MS); }

        @Override public void parkNanos(long ns) {
            if (throwInParkAt > 0 && now >= throwInParkAt) {
                throwInParkAt = 0;
                throw new IllegalStateException("test: unexpected error in engine loop");
            }
            advanceTo(now + Math.max(0, ns));
        }
    }

    static final class Written {
        final long t;
        final byte[] f;
        final boolean ok;

        Written(long t, byte[] f, boolean ok) {
            this.t = t;
            this.f = f;
            this.ok = ok;
        }

        int cmd() { return f[2] & 0xFF; }
        boolean is57() { return cmd() == ApexProtocol.CMD_REALTIME; }

        /** 0x57 그립 좌우 바이트가 모두 0x80(= 0). */
        boolean gripNeutral() {
            for (int i = 0; i < 8; i++) if ((f[6 + i * 3] & 0xFF) != 0x80 || (f[7 + i * 3] & 0xFF) != 0x80) return false;
            return true;
        }

        /** 그립 + 트리거 채널 모두 0x80. */
        boolean allNeutral() {
            if (!gripNeutral()) return false;
            for (int i = 0; i < 8; i++) if ((f[5 + i * 3] & 0xFF) != 0x80) return false;
            return true;
        }
    }

    static final class FakePort implements ApexHaptics.Port {
        private final FakeClock clock;
        final List<Written> writes = new ArrayList<>();
        int features = 0x9F;            // 그립 0x80 + 트리거 0x10 (ASB 표본)
        int fail57At, throw57At;        // N 번째 0x57 쓰기 실패(-1) / 예외, 0 = 없음
        long allFailFrom;               // 이 시각부터 모든 쓰기 실패(동글 분리 흉내), 0 = 없음
        private int n57;
        private final List<long[]> rxTimes = new ArrayList<>();
        private final List<byte[]> rx = new ArrayList<>();

        FakePort(FakeClock clock) { this.clock = clock; }

        @Override public int maxPacketSize() { return 64; }

        @Override public int bulkOut(byte[] f, int len, int timeoutMs) {
            byte[] c = f.clone();
            boolean ok = true;
            boolean thr = false;
            if ((c[2] & 0xFF) == ApexProtocol.CMD_REALTIME) {
                n57++;
                if (n57 == fail57At) ok = false;
                if (n57 == throw57At) thr = true;
            }
            if (allFailFrom > 0 && clock.now >= allFailFrom) ok = false;
            writes.add(new Written(clock.now, c, ok && !thr));
            if (thr) throw new IllegalStateException("test: USB exception");
            if (!ok) return -1;
            if ((c[2] & 0xFF) == ApexProtocol.CMD_GET_INFO) {
                byte[] r = new byte[32];
                r[0] = (byte) 0x5A;
                r[1] = (byte) 0xA5;
                r[2] = 0x01;
                r[3] = 0x1C;
                r[5] = (byte) 0x96;
                r[6] = 0x02;
                r[11] = 0x37;
                r[29] = (byte) features;
                r[31] = (byte) ApexProtocol.checksum(r);
                rxTimes.add(new long[]{clock.now + 2 * MS});
                rx.add(r);
            }
            return len;
        }

        @Override public int bulkIn(byte[] buf, int len, int timeoutMs) {
            long until = clock.now + timeoutMs * MS;
            if (!rx.isEmpty() && rxTimes.get(0)[0] <= until) {
                if (rxTimes.get(0)[0] > clock.now) clock.advanceTo(rxTimes.get(0)[0]);
                byte[] r = rx.remove(0);
                rxTimes.remove(0);
                int n = Math.min(len, r.length);
                System.arraycopy(r, 0, buf, 0, n);
                return n;
            }
            clock.advanceTo(until);
            return -1;
        }
    }

    // ------------------------------------------------------------------ 시험 틀

    static final class Rig {
        final FakeClock clock = new FakeClock();
        final ApexHaptics h = new ApexHaptics(clock);
        final FakePort port = new FakePort(clock);
        final long t0 = clock.now;

        long at(long relMs) { return t0 + relMs * MS; }

        long rel(long t) { return (t - t0) / MS; }

        void event(long relMs, Runnable fn) { clock.at(at(relMs), fn); }

        void sessionStart(int silence, boolean trigger) {
            h.onSessionStart(127, 1.0f, 0, 0f, silence, true, 321, trigger, 100);
        }

        void run(long untilRelMs) {
            event(1, h::onInputReport);   // 첫 IF0 입력 리포트(동글 연결 직후)
            clock.limitNs = at(untilRelMs);
            clock.onLimit = () -> h.requestTerminate("test end");
            h.runInlineForTest(port);
        }

        /** PCM 5 ms 패킷(240 프레임, 스테레오) [count] 개를 [fromRelMs] 부터. silent = 0 샘플. */
        void pcm(long fromRelMs, int count, boolean silent) {
            for (int k = 0; k < count; k++) {
                final int kk = k;
                event(fromRelMs + 5L * k, () -> {
                    short[] p = new short[480];
                    if (!silent) {
                        for (int i = 0; i < 240; i++) {
                            short s = (short) Math.round(8000 * Math.sin(2 * Math.PI * 100.0 * (kk * 240 + i) / 48000.0));
                            p[2 * i] = s;
                            p[2 * i + 1] = s;
                        }
                    }
                    h.onPcm((short) 0, kk, p, 240);
                });
            }
        }

        List<Written> w57(long fromRelMs, long toRelMs) {
            List<Written> v = new ArrayList<>();
            for (Written w : port.writes) if (w.is57() && w.t >= at(fromRelMs) && w.t < at(toRelMs)) v.add(w);
            return v;
        }

        List<Written> all(long fromRelMs, long toRelMs) {
            List<Written> v = new ArrayList<>();
            for (Written w : port.writes) if (w.t >= at(fromRelMs) && w.t < at(toRelMs)) v.add(w);
            return v;
        }

        Written last57() {
            for (int i = port.writes.size() - 1; i >= 0; i--) if (port.writes.get(i).is57()) return port.writes.get(i);
            return null;
        }

        /** 마지막으로 0 이 아닌 그립 값을 보낸 시각(상대 ms), 없으면 -1. */
        long lastDriveRel() {
            long t = -1;
            for (Written w : port.writes) if (w.is57() && !w.gripNeutral()) t = rel(w.t);
            return t;
        }

        int count57(long fromRelMs, long toRelMs) { return w57(fromRelMs, toRelMs).size(); }

        boolean anyDrive(long fromRelMs, long toRelMs) {
            for (Written w : w57(fromRelMs, toRelMs)) if (!w.gripNeutral()) return true;
            return false;
        }

        void feedbackTriggerAt(long relMs) {
            event(relMs, () -> {
                h.onTriggerPosition(200, 0);
                byte[] fb = new byte[10];
                fb[0] = (byte) 0xFF;
                fb[1] = 0x03;
                long packed = 0;
                for (int z = 0; z < 10; z++) packed |= 3L << (z * 3);
                for (int i = 0; i < 4; i++) fb[2 + i] = (byte) ((packed >> (8 * i)) & 0xFF);
                h.onTriggerEffects((short) 0, (byte) 0x08, (byte) 0x21, (byte) 0x00, fb, new byte[10]);
            });
        }
    }

    /** 정지 시퀀스(중립 0x57 x3 -> 0x53 01 02 00 -> 0x53 01 12 00)가 [from] 위치부터 순서대로 있는지. */
    static void assertStopSequence(List<Written> w, int from) {
        assertTrue("정지 시퀀스 5건이 있어야 함(남은 " + (w.size() - from) + ")", w.size() - from >= 5);
        for (int i = 0; i < 3; i++) assertArrayEquals("정지 중립 " + i, ApexProtocol.neutralFrame(), w.get(from + i).f);
        byte[][] d = ApexProtocol.disablePair();
        assertArrayEquals(d[0], w.get(from + 3).f);
        assertArrayEquals(d[1], w.get(from + 4).f);
    }

    static int indexOfFirstStop(List<Written> w, int from) {
        byte[] n = ApexProtocol.neutralFrame();
        byte[][] d = ApexProtocol.disablePair();
        for (int i = from; i + 4 < w.size(); i++) {
            if (java.util.Arrays.equals(w.get(i).f, n) && java.util.Arrays.equals(w.get(i + 1).f, n) && java.util.Arrays.equals(w.get(i + 2).f, n)
                    && java.util.Arrays.equals(w.get(i + 3).f, d[0]) && java.util.Arrays.equals(w.get(i + 4).f, d[1])) return i;
        }
        return -1;
    }

    static int indexAtOrAfter(List<Written> w, long t) {
        for (int i = 0; i < w.size(); i++) if (w.get(i).t >= t) return i;
        return w.size();
    }

    // ------------------------------------------------------------------ T0 연결 직후

    /** 연결 직후 아무 명령이 없으면: 0x57 은 모두 0, 기본 무음 모드에서는 유휴 진입 뒤 더 보내지 않음. */
    @Test(timeout = 20000)
    public void rg01T0ConnectNoCommandStaysZero() {
        assertEquals(ApexHaptics.SILENCE_STOP_SENDING, SILENCE_DEFAULT);
        Rig r = new Rig();
        r.sessionStart(SILENCE_DEFAULT, true);
        r.run(10_000);
        List<Written> f = r.w57(0, 10_001);
        assertFalse("0x57 이 하나는 있어야 함", f.isEmpty());
        for (Written w : f) assertTrue("연결 직후 0 이 아닌 값", w.allNeutral());
        assertEquals(-1, r.lastDriveRel());
        // 활성화 뒤 첫 8 프레임(IDLE_ENTER_FRAMES)까지만, 그 뒤 10 초 동안 0x57 송신 0
        long first = r.rel(f.get(0).t);
        assertTrue("유휴 진입 전 프레임 수 " + r.count57(0, first + 200), r.count57(0, first + 200) <= 9);
        assertEquals(0, r.count57(first + 200, 9_990));
    }

    /** 호스트가 재접속 때 마지막 rumble(0 아님)을 다시 보내도(활성 전 도착) 3 초 무갱신 정지로 끝나고 그 뒤 0. */
    @Test(timeout = 20000)
    public void rg01T0StaleRumbleBeforeActivationEndsWithinTimeout() {
        Rig r = new Rig();
        r.sessionStart(SILENCE_DEFAULT, true);
        r.event(0, () -> r.h.onRumble(0x8000, 0x8000));
        r.run(8_000);
        long lastDrive = r.lastDriveRel();
        assertTrue("rumble 이 실제로 나갔어야 함", lastDrive > 0);
        assertTrue("마지막 구동 " + lastDrive + "ms", lastDrive <= 3_000 + 8);
        assertFalse(r.anyDrive(3_010, 8_000));
        assertEquals(0, r.count57(3_300, 7_990));
        assertFalse(r.h.rumble.isActive());
    }

    // ------------------------------------------------------------------ T1 끝 = 0

    @Test(timeout = 20000)
    public void rg01T1EndOfSignalIsZero() {
        Rig r = new Rig();
        r.sessionStart(SILENCE_DEFAULT, true);
        r.pcm(300, 200, false);                                  // 300 .. 1295 ms 소리 있는 PCM
        r.event(300, () -> r.h.onRumble(0xFFFF, 0xFFFF));
        r.event(1_300, () -> r.h.onRumble(0, 0));                // 게임이 rumble 0 을 보냄
        r.run(6_000);
        assertTrue(r.anyDrive(300, 1_300));
        long lastDrive = r.lastDriveRel();
        assertTrue("마지막 구동 " + lastDrive + "ms", lastDrive < 1_300 + 300);
        Written last = r.last57();
        assertTrue("마지막 0x57 은 0", last.allNeutral());
        assertEquals("신호 끝 뒤 유휴 진입 후 0x57 송신 0", 0, r.count57(1_300 + 500, 5_990));
    }

    // ------------------------------------------------------------------ T2 끊김 = 0

    private Rig playing(boolean trigger) {
        Rig r = new Rig();
        r.sessionStart(SILENCE_DEFAULT, trigger);
        r.pcm(300, 400, false);                                  // 300 .. 2295 ms
        r.event(300, () -> r.h.onRumble(0xFFFF, 0xFFFF));
        if (trigger) r.feedbackTriggerAt(300);
        return r;
    }

    private void assertStoppedAfter(Rig r, long eventRelMs, boolean expectBatteryGetInfo) {
        List<Written> w = r.port.writes;
        int e = indexAtOrAfter(w, r.at(eventRelMs));
        int s = indexOfFirstStop(w, e);
        assertTrue("정지 시퀀스 없음", s >= 0);
        int getInfo = 0, extra57 = 0;
        for (int i = e; i < s; i++) {
            if (w.get(i).cmd() == ApexProtocol.CMD_GET_INFO) getInfo++;
            else if (w.get(i).is57()) extra57++;
        }
        assertEquals("배터리 GetInfo(세션 끝일 때만 1회)", expectBatteryGetInfo ? 1 : 0, getInfo);
        // 이벤트와 정지 시퀀스 사이에는 많아야 이미 진행 중이던 틱 1~2개
        assertTrue("정지 전 추가 0x57 " + extra57, extra57 <= 2);
        assertEquals(s - e, getInfo + extra57);
        assertStopSequence(w, s);
        assertEquals("정지 시퀀스 뒤 아무것도 보내지 않음", s + 5, w.size());
        assertFalse(r.h.isActive());
        assertFalse(r.h.rumble.isActive());
        assertFalse(r.h.trig.anyEffect());
    }

    @Test(timeout = 20000)
    public void rg01T2SessionEndSendsStopSequenceThenNothing() {
        Rig r = playing(true);
        r.event(1_000, () -> r.h.onSessionEnd("test"));
        r.run(4_000);
        assertTrue(r.anyDrive(300, 1_000));
        assertStoppedAfter(r, 1_000, true);
    }

    @Test(timeout = 20000)
    public void rg01T2DeviceDetachSendsStopSequenceAndEndsLoop() {
        Rig r = playing(true);
        r.event(1_000, () -> r.h.requestTerminate("USB/컨트롤러 종료"));   // detach() 의 종료 요청 부분
        r.run(4_000);
        assertFalse("루프가 스스로 끝나야 함", r.clock.limitHit);
        assertStoppedAfter(r, 1_000, false);
        assertEquals(ApexHaptics.State.NONE, r.h.getState());
    }

    @Test(timeout = 20000)
    public void rg01T2PauseSendsStopSequenceThenNothing() {
        Rig r = playing(true);
        r.event(1_000, () -> r.h.onPause());
        r.run(4_000);
        assertStoppedAfter(r, 1_000, false);
    }

    @Test(timeout = 20000)
    public void rg01T2UserStopSendsStopSequenceThenNothing() {
        Rig r = playing(false);
        r.event(1_000, () -> r.h.userStop());
        r.run(4_000);
        assertStoppedAfter(r, 1_000, false);
    }

    // ------------------------------------------------------------------ T3 오류 = 0

    private void assertErrorStop(Rig r) {
        assertFalse("오류 뒤 루프가 스스로 끝나야 함", r.clock.limitHit);
        List<Written> w = r.port.writes;
        int fi = -1;
        for (int i = 0; i < w.size(); i++) if (!w.get(i).ok) { fi = i; break; }
        assertTrue(fi >= 0);
        assertEquals("실패 뒤에는 정지 시퀀스 5건만", fi + 6, w.size());
        assertStopSequence(w, fi + 1);
        assertFalse(r.h.isActive());
        assertFalse(r.h.rumble.isActive());
        assertFalse(r.h.trig.anyEffect());
        assertEquals(ApexHaptics.State.NONE, r.h.getState());
    }

    @Test(timeout = 20000)
    public void rg01T3WriteFailureSendsStopSequence() {
        Rig r = playing(true);
        r.port.fail57At = 100;                                   // 재생 중 0x57 1건 실패(-1)
        r.run(4_000);
        assertErrorStop(r);
    }

    @Test(timeout = 20000)
    public void rg01T3WriteExceptionSendsStopSequence() {
        Rig r = playing(true);
        r.port.throw57At = 100;                                  // 재생 중 USB 예외
        r.run(4_000);
        assertErrorStop(r);
    }

    @Test(timeout = 20000)
    public void rg01T3UnexpectedLoopErrorSendsStopSequence() {
        Rig r = playing(true);
        r.clock.throwInParkAt = r.at(1_000);                     // 루프 안 예상 못 한 예외 -> finally 정지
        r.run(4_000);
        assertFalse(r.clock.limitHit);
        int s = indexOfFirstStop(r.port.writes, indexAtOrAfter(r.port.writes, r.at(1_000)));
        assertTrue(s >= 0);
        assertEquals(s + 5, r.port.writes.size());
        assertFalse(r.h.rumble.isActive());
        assertFalse(r.h.trig.anyEffect());
    }

    @Test(timeout = 20000)
    public void rg01T3DongleGoneStopIsStillAttemptedAndStateCleared() {
        Rig r = playing(true);
        r.port.allFailFrom = r.at(1_000);                        // 동글이 빠짐: 이후 모든 쓰기 실패
        r.run(4_000);
        assertFalse(r.clock.limitHit);
        List<Written> w = r.port.writes;
        int fi = indexAtOrAfter(w, r.at(1_000));
        assertFalse(w.get(fi).ok);
        assertEquals("실패 1건 + 정지 시퀀스 시도 5건", fi + 6, w.size());
        assertStopSequence(w, fi + 1);
        assertFalse(r.h.rumble.isActive());
        assertFalse(r.h.trig.anyEffect());
    }

    // ------------------------------------------------------------------ T4 무명령 타임아웃 = 0

    @Test(timeout = 20000)
    public void rg01T4NoUpdateForThreeSecondsStopsRumble() {
        Rig r = new Rig();
        r.sessionStart(SILENCE_DEFAULT, true);
        r.event(300, () -> r.h.onRumble(0xFFFF, 0));
        r.run(6_000);
        long lastDrive = r.lastDriveRel();
        assertTrue(r.anyDrive(300, 400));
        assertTrue("마지막 구동 " + lastDrive + "ms (3.0초 + 1틱 이내)", lastDrive <= 300 + 3_000 + 8);
        assertFalse(r.anyDrive(300 + 3_000 + 9, 6_000));
        assertTrue(r.last57().allNeutral());
        assertEquals(0, r.count57(3_500, 5_990));
        assertEquals(1, r.h.stats.get(ArbsSessionStats.RUMBLE_TIMEOUTS));
    }

    // ------------------------------------------------------------------ T5 기본값(복원 버튼)

    @Test
    public void rg01T5NoSilenceOptionAndGamePassesFour() throws Exception {
        File base = new File("src/main").isDirectory() ? new File(".") : new File("app");
        String game = read(base, "src/main/java/com/limelight/Game.java");
        int i = game.indexOf("ApexHaptics.get().onSessionStart(");
        assertTrue(i >= 0);
        String call = game.substring(i, game.indexOf(';', i));
        assertTrue(call, call.contains("ApexHaptics.SILENCE_STOP_SENDING"));
        assertFalse(call, call.contains("arbsSilenceMode"));
        for (String f : new String[]{"src/main/res/xml/preferences.xml", "src/main/res/values/strings.xml",
                "src/main/java/com/limelight/preferences/StreamSettings.java", "src/main/java/com/limelight/preferences/PreferenceConfiguration.java"}) {
            String t = read(base, f);
            assertFalse(f, t.contains("silence_mode"));
        }
        assertEquals(ApexHaptics.SILENCE_STOP_SENDING, SILENCE_DEFAULT);
    }

    private static String read(File base, String rel) throws Exception {
        return new String(Files.readAllBytes(new File(base, rel).toPath()), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ T6 유휴 소리 대리지표

    private int isolatedNeutrals(int silence, boolean silentPcm) {
        Rig r = new Rig();
        r.sessionStart(silence, true);
        if (silentPcm) r.pcm(300, 2_000, true);                  // 게임이 0 PCM 을 계속 보냄(진동 없음)
        r.run(10_500);
        List<Written> f = r.w57(0, 10_501);
        assertFalse(f.isEmpty());
        for (Written w : f) assertTrue(w.allNeutral());
        long first = r.rel(f.get(0).t);
        return r.count57(first + 500, 10_400);                   // 활성 뒤 0.5초 ~ 끝(약 9.8초)의 고립 중립 0x57
    }

    @Test(timeout = 20000)
    public void rg01T6DefaultSilenceSendsNoIsolatedNeutralFrames() {
        assertEquals(0, isolatedNeutrals(SILENCE_DEFAULT, false));
        assertEquals(0, isolatedNeutrals(SILENCE_DEFAULT, true));
    }

    /** 대리지표가 실제로 문제를 잡는지: 이전 기본값(모드 1, 50 ms keepalive)이면 약 10 초에 170 건 이상 -> 실패 쪽. */
    @Test(timeout = 20000)
    public void rg01T6ProxyDetectsOldMode1Keepalive() {
        int n = isolatedNeutrals(ApexHaptics.SILENCE_KEEPALIVE_50, false);
        assertTrue("모드1 고립 중립 " + n, n > 100);
    }
}
