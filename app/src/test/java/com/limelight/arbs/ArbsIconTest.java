package com.limelight.arbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/**
 * ARBS-A H032 (section 5): the launcher icon is the ARBS icon from arbs/branding/android/res, copied under the same
 * names (R9 option i). The SHA-256 values are the ones in arbs/branding/SHA256SUMS. No round icon (minSdk 21).
 */
public class ArbsIconTest {
    private static final String[][] BRANDING = {
            {"drawable/ic_launcher_foreground.xml", "5e68fccf002a001b17ee5c795e4477d94dd5abbf3953e96feada25752b57f273"},
            {"drawable/ic_launcher_monochrome.xml", "5e68fccf002a001b17ee5c795e4477d94dd5abbf3953e96feada25752b57f273"},
            {"mipmap-anydpi-v26/ic_launcher.xml", "3d24cfc82001fe144e97934b8663a3d098a444095ecfe7d50f14f3d84c207dea"},
            {"values/ic_launcher_background.xml", "a60565e9207710ed27bf6c9017151e368e54471bd7d0268e2ffae7f6d4200a9a"},
            {"mipmap-mdpi/ic_launcher.png", "6e11514451d8198956e5d0f78233523d6a92ac1fbc88d56969c5a8c960a4bc16"},
            {"mipmap-hdpi/ic_launcher.png", "65bfe31c825dea348891e19bb7fcda8c19bcb5db818401cf8f0aa4a310789aa2"},
            {"mipmap-xhdpi/ic_launcher.png", "05ab3b0fc248ae62eca0246a1949b1e0ca319199d207f848e94f4b40f165858c"},
            {"mipmap-xxhdpi/ic_launcher.png", "d2c4de843860c58fe0a3ce5ea37ddaedee43c114d7ad54e01dd5af875e546330"},
            {"mipmap-xxxhdpi/ic_launcher.png", "40423c848ca49fa12a42a6f6db9ef8d69fb3302b077880edf692cfcc53e634dd"},
    };

    private static File main(String rel) {
        File f = new File("src/main/" + rel);
        if (!f.exists()) f = new File("app/src/main/" + rel);
        return f;
    }

    // XML files are hashed with LF line ends, so a Windows checkout with core.autocrlf=true gives the same value.
    private static String sha256(File f) throws Exception {
        byte[] data = Files.readAllBytes(f.toPath());
        if (f.getName().endsWith(".xml")) {
            data = new String(data, StandardCharsets.UTF_8).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
        }
        byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static String text(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void launcherFilesAreTheBrandingCopies() throws Exception {
        for (String[] e : BRANDING) {
            File f = main("res/" + e[0]);
            assertTrue(e[0], f.isFile());
            assertEquals(e[0], e[1], sha256(f));
        }
    }

    @Test
    public void adaptiveIconUsesTheVectorLayers() throws Exception {
        String xml = text(main("res/mipmap-anydpi-v26/ic_launcher.xml"));
        assertTrue(xml.contains("@drawable/ic_launcher_foreground"));
        assertTrue(xml.contains("@drawable/ic_launcher_monochrome"));
        assertFalse(xml.contains("@mipmap/ic_launcher_foreground"));
        assertTrue(text(main("res/values/ic_launcher_background.xml")).contains("#c2410c"));
    }

    @Test
    public void manifestKeepsTheLauncherNameAndHasNoRoundIcon() throws Exception {
        String manifest = text(main("AndroidManifest.xml"));
        assertTrue(manifest.contains("android:icon=\"@mipmap/ic_launcher\""));
        assertFalse(manifest.contains("roundIcon"));
        assertFalse(main("res/mipmap-anydpi-v26/ic_launcher_round.xml").exists());
    }

    @Test
    public void productVersionIs015() throws Exception {
        File gradle = new File("build.gradle");
        if (!new File("src/main").isDirectory()) gradle = new File("app/build.gradle");
        String g = text(gradle);
        assertTrue(g.contains("versionName \"0.1.5\""));
        assertTrue(g.contains("versionCode = 322"));
        assertTrue(g.contains("\"ARBS-A 0.1.5 - based on Moonlight Android 12.2"));
    }
}
