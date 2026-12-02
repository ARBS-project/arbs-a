package com.limelight.arbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RG-02 "세션 시작 직후 앱 크래시"(docs/REGRESSION_WATCH.md, EA-A014-R-01) 회귀 시험.
 * 0.1.2·0.1.3: ApexHaptics.INSTANCE 가 SYSTEM_CLOCK 보다 위에 선언 -> 정적 초기화 순서 때문에 clock = null ->
 * Game.connectionStarted 의 onSessionStart 에서 NullPointerException. RG-01 시험은 가짜 시계(new ApexHaptics(clock))만 써서 못 잡았다.
 * 여기서는 가짜 시계 주입 없이 앱과 같은 경로(ApexHaptics.get(), 실제 정적 초기화)만 쓴다.
 * JVM 단위 시험에는 android.os.SystemClock 구현이 없다(android.jar 스텁 = "not mocked" RuntimeException). uptimeMillis 를 쓰는
 * 진입점(onInputReport·onSessionEnd)은 "SYSTEM_CLOCK 을 거쳐 SystemClock 스텁까지 도달"을 확인한다(기기에서는 정상 값). NPE 는 실패.
 * 실행: gradlew :app:testNonRootDebugUnitTest --tests "*Rg02*"
 */
public class ApexRg02Test {

    private static ApexHaptics.Clock clockOf(ApexHaptics h) throws Exception {
        Field f = ApexHaptics.class.getDeclaredField("clock");
        f.setAccessible(true);
        return (ApexHaptics.Clock) f.get(h);
    }

    /** 실제 싱글톤의 clock 이 null 이 아니고, 앱 시스템 시계(SYSTEM_CLOCK) 그 자체다. */
    @Test
    public void rg02SingletonClockIsSystemClock() throws Exception {
        ApexHaptics h = ApexHaptics.get();
        assertNotNull(h);
        assertNotNull("SYSTEM_CLOCK", ApexHaptics.SYSTEM_CLOCK);
        ApexHaptics.Clock c = clockOf(h);
        assertNotNull("ApexHaptics.get() 의 clock = null (정적 초기화 순서, RG-02)", c);
        assertSame("싱글톤이 SYSTEM_CLOCK 보다 먼저 만들어짐(RG-02)", ApexHaptics.SYSTEM_CLOCK, c);
        long t0 = c.nanoTime();
        assertTrue(c.nanoTime() >= t0);
    }

    /** Game.java:2516 과 같은 호출(무음 4 고정)과 세션 중 콜백들이 예외 없이 끝난다. */
    @Test
    public void rg02SessionStartAndCallbacksDoNotThrow() {
        ApexHaptics h = ApexHaptics.get();
        h.setVerboseLog(false);
        try {
            h.onSessionStart(127, 1.0f, 0, 0f, ApexHaptics.SILENCE_STOP_SENDING, true, 321, true, 100);
            h.onRumble(0x8000, 0x4000);
            h.onRumble(0, 0);
            h.onPcm((short) 0, 1, new short[128], 64);
            h.onTriggerPosition(0, 255);
            h.onTriggerEffects((short) 0, (byte) 0x0C, (byte) 0, (byte) 0, new byte[10], new byte[10]);
            h.onMoonlightRtt(20);
            assertNotNull(h.statusLine());
            assertNotNull(h.statusText());
            h.onCrash();
        } catch (NullPointerException e) {
            throw new AssertionError("세션 시작 경로 NullPointerException(RG-02)", e);
        } finally {
            endSession(h);
        }
    }

    /** ApexController.handleRead(:114) -> onInputReport: clock.uptimeMillis 가 NPE 없이 SYSTEM_CLOCK(SystemClock)로 간다. */
    @Test
    public void rg02InputReportReachesSystemClock() {
        expectSystemClockStubOrNothing("onInputReport", () -> ApexHaptics.get().onInputReport());
    }

    private static void endSession(ApexHaptics h) {
        // onSessionEnd -> waitInactive -> clock.uptimeMillis(): JVM 에서는 SystemClock 스텁 예외까지만 간다(세션 표시는 그 전에 내려감).
        expectSystemClockStubOrNothing("onSessionEnd", () -> h.onSessionEnd("rg02"));
    }

    private static void expectSystemClockStubOrNothing(String what, Runnable r) {
        try {
            r.run();
        } catch (NullPointerException e) {
            throw new AssertionError(what + " NullPointerException(RG-02: clock = null)", e);
        } catch (RuntimeException e) {
            StackTraceElement top = e.getStackTrace().length > 0 ? e.getStackTrace()[0] : null;
            boolean stub = top != null && "android.os.SystemClock".equals(top.getClassName())
                    && String.valueOf(e.getMessage()).contains("not mocked");
            if (!stub) throw new AssertionError(what + " 예상 밖 예외", e);
            boolean viaSystemClock = false;
            for (StackTraceElement s : e.getStackTrace()) {
                if (s.getClassName().startsWith(ApexHaptics.class.getName() + "$SystemClockImpl")) viaSystemClock = true;
            }
            assertTrue(what + ": SYSTEM_CLOCK 을 거치지 않음", viaSystemClock);
        }
    }

    // ------------------------------------------------------------------ 소스 검사

    private static File arbsDir() {
        File base = new File("src/main").isDirectory() ? new File(".") : new File("app");
        return new File(base, "src/main/java/com/limelight/arbs");
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** ApexHaptics: INSTANCE 선언이 SYSTEM_CLOCK 선언보다 아래. */
    @Test
    public void rg02ApexHapticsInstanceDeclaredAfterSystemClock() throws Exception {
        String src = read(new File(arbsDir(), "ApexHaptics.java"));
        Matcher clock = Pattern.compile("(?m)^\\s*(?:\\w+\\s+)*static\\s+final\\s+Clock\\s+SYSTEM_CLOCK\\s*=").matcher(src);
        Matcher inst = Pattern.compile("(?m)^\\s*(?:\\w+\\s+)*static\\s+final\\s+ApexHaptics\\s+INSTANCE\\s*=\\s*new\\s+ApexHaptics\\s*\\(").matcher(src);
        assertTrue("SYSTEM_CLOCK 선언 없음", clock.find());
        assertTrue("INSTANCE 선언 없음", inst.find());
        assertTrue("INSTANCE(" + inst.start() + ") 가 SYSTEM_CLOCK(" + clock.start() + ") 보다 위 = RG-02", inst.start() > clock.start());
    }

    private static final Pattern STATIC_FIELD = Pattern.compile(
            "^    (?:(?:private|public|protected)\\s+)?static\\s+(?:final\\s+)?(?:volatile\\s+)?[\\w.<>\\[\\], ]+?\\s+\\w+\\s*=(?!=)(.*)$");

    /**
     * 일반 규칙(arbs 패키지 전체): 자기 클래스 싱글톤(static X n = new X(...)) 아래에는 상수가 아닌 정적 필드 초기화
     * (new·메서드 호출)나 static 블록을 두지 않는다. 생성자가 그 필드를 쓰면 null 로 보이기 때문이다.
     */
    @Test
    public void rg02NoNonConstantStaticBelowSingletonInArbsPackage() throws Exception {
        File[] files = arbsDir().listFiles((d, n) -> n.endsWith(".java"));
        assertNotNull(files);
        assertTrue(files.length > 5);
        int singletons = 0;
        List<String> bad = new ArrayList<>();
        for (File f : files) {
            String cls = f.getName().substring(0, f.getName().length() - 5);
            if (scanSingleton(cls, f.getName(), read(f), bad)) singletons++;
        }
        assertTrue("싱글톤을 하나도 못 찾음(검사 패턴 확인)", singletons >= 1);
        assertTrue("싱글톤 아래 상수 아닌 정적 초기화(RG-02): " + bad, bad.isEmpty());
    }

    /**
     * [text] 에서 자기 클래스 싱글톤 줄을 찾고, 그 아래 상수 아닌 정적 초기화를 [bad] 에 넣는다. 싱글톤이 있으면 true.
     * 줄 끝 LF·CRLF 모두 처리(A014 F1: core.autocrlf=true 체크아웃 = CRLF, '.' 은 \r 와 안 맞음).
     */
    static boolean scanSingleton(String cls, String name, String text, List<String> bad) {
        Pattern single = Pattern.compile("^    (?:(?:private|public|protected)\\s+)?static\\s+(?:final\\s+)?" + cls
                + "\\s+\\w+\\s*=\\s*new\\s+" + cls + "\\s*\\(.*");
        String[] lines = text.split("\\r?\\n|\\r", -1);
        int at = -1;
        for (int i = 0; i < lines.length; i++) {
            if (single.matcher(lines[i]).matches()) {
                at = i;
                break;
            }
        }
        if (at < 0) return false;
        for (int i = at + 1; i < lines.length; i++) {
            String line = lines[i];
            int c = line.indexOf("//");
            if (c >= 0) line = line.substring(0, c);
            if (line.matches("^    static\\s*\\{.*")) {
                bad.add(name + ":" + (i + 1) + " static 블록");
                continue;
            }
            Matcher m = STATIC_FIELD.matcher(line);
            if (m.matches()) {
                String rhs = m.group(1);
                if (rhs.contains("new ") || rhs.contains("(")) bad.add(name + ":" + (i + 1) + " " + line.trim());
            }
        }
        return true;
    }

    /** 검사 패턴 자체 시험: 0.1.2 순서(INSTANCE 위)를 잡는다. */
    @Test
    public void rg02RuleCatchesOldOrder() {
        Matcher m = STATIC_FIELD.matcher("    static final Clock SYSTEM_CLOCK = new Clock() {");
        assertTrue(m.matches());
        assertTrue(m.group(1).contains("new "));
        Matcher k = STATIC_FIELD.matcher("    private static final long KEEPALIVE_MS = 50;");
        assertTrue(k.matches());
        assertFalse(k.group(1).contains("new ") || k.group(1).contains("("));
        assertFalse("메서드는 필드가 아님", STATIC_FIELD.matcher("    private static double avgMs(long sumNs, long n) { return n == 0 ? 0 : 1; }").matches());
        assertFalse("중첩 클래스 안(들여쓰기 8)은 제외", STATIC_FIELD.matcher("        static final Object X = new Object();").matches());

        // 0.1.2 순서 그대로의 소스 조각: LF·CRLF 둘 다 싱글톤을 찾고 위반 1건. 고친 순서는 위반 0(A014 F1).
        String oldOrder = "public final class ApexHaptics {\n"
                + "    private static final ApexHaptics INSTANCE = new ApexHaptics();\n"
                + "    static final Clock SYSTEM_CLOCK = new Clock() {\n"
                + "    private static final long KEEPALIVE_MS = 50;   // (상수)\n"
                + "}\n";
        String fixedOrder = "public final class ApexHaptics {\n"
                + "    static final Clock SYSTEM_CLOCK = new SystemClockImpl();\n"
                + "    private static final ApexHaptics INSTANCE = new ApexHaptics();\n"
                + "    private static final long KEEPALIVE_MS = 50;   // (상수)\n"
                + "}\n";
        for (String eol : new String[]{"\n", "\r\n"}) {
            List<String> bad = new ArrayList<>();
            assertTrue("싱글톤 못 찾음 eol=" + eol.length(), scanSingleton("ApexHaptics", "old", oldOrder.replace("\n", eol), bad));
            assertEquals("eol=" + eol.length() + " " + bad, 1, bad.size());
            List<String> ok = new ArrayList<>();
            assertTrue(scanSingleton("ApexHaptics", "fixed", fixedOrder.replace("\n", eol), ok));
            assertTrue("eol=" + eol.length() + " " + ok, ok.isEmpty());
        }
    }
}
