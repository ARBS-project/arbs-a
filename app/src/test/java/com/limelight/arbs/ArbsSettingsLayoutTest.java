package com.limelight.arbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * ARBS-A UI2 (CC_TASK_UI2_S2 §2-4): the settings layout table (ArbsSettingsLayout) against res/xml/preferences.xml,
 * strings, the hidden fixed values, the Advanced collapse/expand plan and one-line table changes. JVM only.
 */
public class ArbsSettingsLayoutTest {
    // ---------------- helpers ----------------

    private static File base() {
        return new File("src/main").isDirectory() ? new File(".") : new File("app");
    }

    private static File res(String rel) {
        return new File(base(), "src/main/res/" + rel);
    }

    private static String src(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(base(), "src/main/java/com/limelight/" + rel).toPath()), StandardCharsets.UTF_8);
    }

    private static Document parse(File f) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f);
    }

    /** One preferences.xml option. */
    static final class XmlPref {
        String tag, key, title, def, dependency, entries, entryValues;
    }

    private static String ref(String v) {
        return v == null || v.isEmpty() ? v : v.substring(v.indexOf('/') + 1);
    }

    private static String attr(Element e, String name) {
        return e.hasAttribute(name) ? e.getAttribute(name) : null;
    }

    /** All options of preferences.xml in file order (categories and the root screen are not options). */
    static List<XmlPref> xmlPrefs() throws Exception {
        List<XmlPref> out = new ArrayList<>();
        walk(parse(res("xml/preferences.xml")).getDocumentElement(), out);
        return out;
    }

    private static void walk(Element e, List<XmlPref> out) {
        NodeList nl = e.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (!(n instanceof Element)) continue;
            Element c = (Element) n;
            String tag = c.getTagName();
            if (tag.equals("PreferenceCategory") || tag.equals("PreferenceScreen")) {
                walk(c, out);
                continue;
            }
            XmlPref p = new XmlPref();
            p.tag = tag.substring(tag.lastIndexOf('.') + 1);
            p.key = attr(c, "android:key");
            p.title = ref(attr(c, "android:title"));
            p.def = attr(c, "android:defaultValue");
            p.dependency = attr(c, "android:dependency");
            p.entries = ref(attr(c, "android:entries"));
            p.entryValues = ref(attr(c, "android:entryValues"));
            out.add(p);
        }
    }

    static Map<String, XmlPref> xmlByKey() throws Exception {
        Map<String, XmlPref> m = new LinkedHashMap<>();
        for (XmlPref p : xmlPrefs()) m.put(p.key, p);
        return m;
    }

    static Map<String, String> xmlDeps() throws Exception {
        Map<String, String> d = new LinkedHashMap<>();
        for (XmlPref p : xmlPrefs()) if (p.dependency != null) d.put(p.key, p.dependency);
        return d;
    }

    private static Map<String, String> strings(String valuesDir) throws Exception {
        Map<String, String> m = new HashMap<>();
        NodeList nl = parse(res(valuesDir + "/strings.xml")).getElementsByTagName("string");
        for (int i = 0; i < nl.getLength(); i++) {
            Element e = (Element) nl.item(i);
            m.put(e.getAttribute("name"), e.getTextContent());
        }
        return m;
    }

    private static Map<String, List<String>> arrays(String valuesDir) throws Exception {
        Map<String, List<String>> m = new HashMap<>();
        NodeList nl = parse(res(valuesDir + "/strings.xml")).getElementsByTagName("string-array");
        for (int i = 0; i < nl.getLength(); i++) {
            Element e = (Element) nl.item(i);
            List<String> items = new ArrayList<>();
            NodeList it = e.getElementsByTagName("item");
            for (int j = 0; j < it.getLength(); j++) items.add(it.item(j).getTextContent());
            m.put(e.getAttribute("name"), items);
        }
        return m;
    }

    private static Set<String> keysOf(List<ArbsSettingsLayout.Row> rows) {
        Set<String> s = new HashSet<>();
        for (ArbsSettingsLayout.Row r : rows) s.add(r.key);
        return s;
    }

    private static int count(String tier) {
        int n = 0;
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) if (r.tier.equals(tier)) n++;
        return n;
    }

    // ---------------- the table against preferences.xml ----------------

    @Test
    public void tableIsValidAndHasTheAgreedTiers() {
        List<ArbsSettingsLayout.Row> rows = ArbsSettingsLayout.rows();
        assertTrue(ArbsSettingsLayout.validate(rows).toString(), ArbsSettingsLayout.validate(rows).isEmpty());
        assertEquals(58, rows.size());              // UI2_OPTIONS.csv app=A rows
        assertEquals(13, count("basic"));
        assertEquals(43, count("advanced"));        // 42 + sops (보류 -> Q5 advanced)
        assertEquals(2, count("hidden"));
        // Q3: basic vibration items
        for (String k : new String[]{"arbs_apex_status", "list_arbs_apex_amp", "checkbox_arbs_trigger", "list_arbs_trigger_strength", "arbs_restore_defaults"}) {
            assertEquals(k, "basic", ArbsSettingsLayout.row(k).tier);
            assertEquals(k, "controller", ArbsSettingsLayout.row(k).section);
        }
        for (String k : new String[]{"list_arbs_apex_gain", "list_arbs_gate", "list_arbs_curve", "list_arbs_filter", "list_arbs_jitter_fixed"}) {
            assertEquals(k, "advanced", ArbsSettingsLayout.row(k).tier);
        }
        // Q5
        assertEquals("advanced", ArbsSettingsLayout.row("checkbox_enable_sops").tier);
        // Q1 + test-only option
        assertEquals("hidden", ArbsSettingsLayout.row("checkbox_usb_driver").tier);
        assertEquals("true", ArbsSettingsLayout.fixedValue("checkbox_usb_driver"));
        assertEquals("hidden", ArbsSettingsLayout.row("checkbox_arbs_haptics_test").tier);
        assertEquals("false", ArbsSettingsLayout.fixedValue("checkbox_arbs_haptics_test"));
        assertNull(ArbsSettingsLayout.fixedValue("list_resolution"));
        assertNull(ArbsSettingsLayout.fixedValue("no_such_key"));
        assertEquals(Arrays.asList("display", "controller", "audio", "input", "connection", "diagnostics", "about"), ArbsSettingsLayout.SECTIONS);
        assertEquals(Arrays.asList("key", "common_id", "section", "tier", "order", "fixed", "label_key"), ArbsSettingsLayout.COLUMNS);
    }

    @Test
    public void everyPreferencesXmlOptionIsInTheTableExactlyOnce() throws Exception {
        List<XmlPref> xml = xmlPrefs();
        Set<String> xmlKeys = new HashSet<>();
        for (XmlPref p : xml) {
            assertNotNull("preferences.xml option without android:key (" + p.tag + " " + p.title + ")", p.key);
            assertTrue("duplicate key in preferences.xml " + p.key, xmlKeys.add(p.key));
        }
        Map<String, Integer> inTable = new HashMap<>();
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) {
            Integer n = inTable.get(r.key);
            inTable.put(r.key, n == null ? 1 : n + 1);
        }
        for (String k : xmlKeys) assertEquals("table count of " + k, Integer.valueOf(1), inTable.get(k));
        for (String k : inTable.keySet()) assertTrue("table row without preferences.xml option: " + k, xmlKeys.contains(k));
        assertEquals(xmlKeys.size(), ArbsSettingsLayout.rows().size());
        // every ARBS setting the engine reads is in the table
        for (String k : ArbsSettings.keys()) assertNotNull(k, ArbsSettingsLayout.row(k));
    }

    @Test
    public void valueTypesAndButtonsMatchXmlWidgets() throws Exception {
        for (XmlPref p : xmlPrefs()) {
            ArbsSettingsLayout.ValueType t = ArbsSettingsLayout.valueType(p.key);
            switch (p.tag) {
                case "Preference":
                case "ConfirmDeleteOscPreference":
                    assertEquals(p.key, ArbsSettingsLayout.ValueType.NONE, t);
                    assertTrue(p.key, ArbsSettingsLayout.ACTION_KEYS.contains(p.key));
                    break;
                case "CheckBoxPreference":
                case "SmallIconCheckboxPreference":
                    assertEquals(p.key, ArbsSettingsLayout.ValueType.BOOL, t);
                    break;
                case "SeekBarPreference":
                    assertEquals(p.key, ArbsSettingsLayout.ValueType.INT, t);
                    break;
                case "ListPreference":
                case "LanguagePreference":
                    assertEquals(p.key, ArbsSettingsLayout.ValueType.STRING, t);
                    break;
                default:
                    fail("unknown preference widget " + p.tag + " " + p.key);
            }
        }
        assertEquals(5, ArbsSettingsLayout.ACTION_KEYS.size());
    }

    @Test
    public void labelKeysAreTheXmlTitlesAndAreTranslated() throws Exception {
        Map<String, XmlPref> xml = xmlByKey();
        Map<String, String> en = strings("values");
        Map<String, String> ko = strings("values-ko");
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) {
            assertEquals("label_key of " + r.key, xml.get(r.key).title, r.labelKey);
            assertTrue("missing English label " + r.labelKey, en.containsKey(r.labelKey));
            if (!r.isHidden()) assertTrue("missing Korean label " + r.labelKey, ko.containsKey(r.labelKey));
        }
        for (String s : ArbsSettingsLayout.SECTIONS) {
            assertTrue(s, en.containsKey("arbs_section_" + s));
            assertTrue(s, ko.containsKey("arbs_section_" + s));
        }
        for (String k : new String[]{"title_arbs_advanced", "summary_arbs_advanced_collapsed", "summary_arbs_advanced_expanded", "arbs_advanced_section_title"}) {
            assertTrue(k, en.containsKey(k));
            assertTrue(k, ko.containsKey(k));
        }
        assertEquals("고급 · 화면", String.format(Locale.ROOT, ko.get("arbs_advanced_section_title"), ko.get("arbs_section_display")));
    }

    @Test
    public void hiddenFixedValuesAreValidForTheirOption() throws Exception {
        Map<String, XmlPref> xml = xmlByKey();
        Map<String, List<String>> arr = arrays("values");
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) {
            if (r.fixed == null) continue;
            assertTrue(r.key, r.isHidden());
            XmlPref p = xml.get(r.key);
            if (p.entryValues != null) assertTrue(r.key + " fixed " + r.fixed, arr.get(p.entryValues).contains(r.fixed));
            ArbsSettings.Spec s = ArbsSettings.spec(r.key);
            if (s != null && !s.isBool) assertTrue(r.key, s.allowed.contains(r.fixed));
            // the fixed values chosen in UI2 equal the XML defaults (an older app version reads the same thing)
            assertEquals(r.key, p.def, r.fixed);
        }
    }

    @Test
    public void noXmlDependencyPointsToAHiddenOptionR2() throws Exception {
        for (Map.Entry<String, String> d : xmlDeps().entrySet()) {
            assertFalse(d.getKey() + " depends on hidden " + d.getValue(), ArbsSettingsLayout.row(d.getValue()).isHidden());
        }
        assertNull(xmlByKey().get("checkbox_usb_bind_all").dependency);
    }

    // ---------------- plan: hidden, collapse / expand ----------------

    @Test
    public void hiddenOptionsAreNeverPlaced() throws Exception {
        for (boolean expanded : new boolean[]{false, true}) {
            List<String> visible = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), null, expanded, xmlDeps()).visibleKeys();
            assertFalse(visible.contains("checkbox_usb_driver"));
            assertFalse(visible.contains("checkbox_arbs_haptics_test"));
            assertEquals("each placed once", new HashSet<>(visible).size(), visible.size());
        }
        List<String> all = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), null, true, xmlDeps()).visibleKeys();
        assertEquals(58 - 2, all.size());
    }

    @Test
    public void advancedCollapseAndExpand() throws Exception {
        ArbsSettingsLayout.Plan closed = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), null, false, xmlDeps());
        ArbsSettingsLayout.Plan open = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), null, true, xmlDeps());
        assertTrue(closed.hasToggle());
        assertTrue(open.hasToggle());
        assertEquals(13, closed.visibleKeys().size());
        assertEquals(13 + 43, open.visibleKeys().size());
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) {
            assertEquals(r.key, r.tier.equals("basic"), closed.visibleKeys().contains(r.key));
            assertEquals(r.key, !r.isHidden(), open.visibleKeys().contains(r.key));
        }
        // collapsed: display, controller, audio, input | toggle | about  (connection/diagnostics have no basic rows)
        assertEquals(Arrays.asList("basic:display", "basic:controller", "basic:audio", "basic:input", "toggle:null", "basic:about"), shape(closed));
        assertEquals(Arrays.asList("basic:display", "basic:controller", "basic:audio", "basic:input", "toggle:null",
                "advanced:display", "advanced:controller", "advanced:audio", "advanced:input", "advanced:connection",
                "advanced:diagnostics", "advanced:about", "basic:about"), shape(open));
        assertEquals(Arrays.asList("list_resolution", "list_fps", "seekbar_bitrate_kbps", "checkbox_stretch_video"), closed.groups.get(0).keys);
        assertEquals(Arrays.asList("arbs_apex_status", "list_arbs_apex_amp", "checkbox_arbs_trigger", "list_arbs_trigger_strength", "arbs_restore_defaults"),
                closed.groups.get(1).keys);
        // every dependency registers when both sides are on screen
        for (ArbsSettingsLayout.Dep d : open.deps.values()) assertTrue(d.key, d.register);
        assertEquals(xmlDeps().size(), open.deps.size());
        assertTrue(closed.deps.isEmpty());   // no basic option has a dependency
        // nothing advanced on this device -> no toggle
        Set<String> allAdvanced = new HashSet<>();
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) if (r.tier.equals("advanced")) allAdvanced.add(r.key);
        assertFalse(ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), allAdvanced, true, xmlDeps()).hasToggle());
    }

    @Test
    public void deviceHiddenOptionsAreLeftOut() throws Exception {
        Set<String> dev = new HashSet<>(Arrays.asList("checkbox_enable_hdr", "checkbox_show_onscreen_controls", "checkbox_vibrate_osc"));
        ArbsSettingsLayout.Plan p = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), dev, true, xmlDeps());
        for (String k : dev) assertFalse(k, p.visibleKeys().contains(k));
        // dependents of a device-hidden target get a static state instead of a missing-target lookup
        ArbsSettingsLayout.Dep d = p.deps.get("checkbox_only_show_L3R3");
        assertFalse(d.register);
        assertNull(d.targetFixed);
    }

    private static List<String> shape(ArbsSettingsLayout.Plan p) {
        List<String> s = new ArrayList<>();
        for (ArbsSettingsLayout.Group g : p.groups) s.add(g.kind + ":" + g.section);
        return s;
    }

    // ---------------- one-line table changes (the way the user will edit it) ----------------

    @Test
    public void everySingleRowChangeStillProducesAValidLayout() throws Exception {
        Map<String, XmlPref> xml = xmlByKey();
        Map<String, String> deps = xmlDeps();
        List<ArbsSettingsLayout.Row> base = ArbsSettingsLayout.rows();
        int plans = 0;
        for (int i = 0; i < base.size(); i++) {
            ArbsSettingsLayout.Row r = base.get(i);
            for (String tier : ArbsSettingsLayout.TIERS) {
                for (String section : ArbsSettingsLayout.SECTIONS) {
                    String fixed = null;
                    if (tier.equals("hidden") && ArbsSettingsLayout.valueType(r.key) != ArbsSettingsLayout.ValueType.NONE) {
                        fixed = xml.get(r.key).def;   // may be null (e.g. bitrate: computed default) = hidden without a fixed value
                    }
                    List<ArbsSettingsLayout.Row> copy = new ArrayList<>(base);
                    copy.set(i, r.with(section, tier, fixed));
                    assertTrue(r.key + "->" + tier + "/" + section, ArbsSettingsLayout.validate(copy).isEmpty());
                    for (boolean expanded : new boolean[]{false, true}) {
                        ArbsSettingsLayout.Plan p = ArbsSettingsLayout.plan(copy, null, expanded, deps);
                        checkPlan(copy, p, expanded, deps);
                        plans++;
                    }
                }
            }
        }
        assertEquals(58 * 3 * 7 * 2, plans);
    }

    private static void checkPlan(List<ArbsSettingsLayout.Row> rows, ArbsSettingsLayout.Plan p, boolean expanded, Map<String, String> deps) {
        List<String> visible = p.visibleKeys();
        assertEquals(new HashSet<>(visible).size(), visible.size());
        Set<String> vis = new HashSet<>(visible);
        for (ArbsSettingsLayout.Row r : rows) {
            boolean want = r.tier.equals("basic") || (expanded && r.tier.equals("advanced"));
            assertEquals(r.key, want, vis.contains(r.key));
        }
        for (Map.Entry<String, String> d : deps.entrySet()) {
            ArbsSettingsLayout.Dep dep = p.deps.get(d.getKey());
            if (!vis.contains(d.getKey())) {
                assertNull(dep);
                continue;
            }
            assertNotNull(d.getKey(), dep);
            // registering is only allowed when the target is on screen (android.preference throws otherwise)
            assertEquals(d.getKey(), vis.contains(d.getValue()), dep.register);
        }
    }

    @Test
    public void exampleOneLineChanges() throws Exception {
        Map<String, String> deps = xmlDeps();
        List<ArbsSettingsLayout.Row> rows = new ArrayList<>(ArbsSettingsLayout.rows());
        // advanced -> basic
        replace(rows, "list_arbs_apex_gain", "controller", "basic", null);
        // basic -> hidden with a fixed value
        replace(rows, "checkbox_stretch_video", "display", "hidden", "false");
        // a dependency target hidden with a fixed value
        replace(rows, "checkbox_mouse_emulation", "controller", "hidden", "false");
        // a dependent moved to basic in another section while its target stays advanced
        replace(rows, "seekbar_osc_opacity", "display", "basic", null);
        ArbsSettingsLayout.Plan closed = ArbsSettingsLayout.plan(rows, null, false, deps);
        assertTrue(closed.groups.get(1).keys.contains("list_arbs_apex_gain"));
        assertFalse(closed.visibleKeys().contains("checkbox_stretch_video"));
        assertTrue(closed.groups.get(0).keys.contains("seekbar_osc_opacity"));
        assertFalse(closed.deps.get("seekbar_osc_opacity").register);         // target collapsed
        ArbsSettingsLayout.Plan open = ArbsSettingsLayout.plan(rows, null, true, deps);
        assertTrue(open.deps.get("seekbar_osc_opacity").register);            // target now on screen
        ArbsSettingsLayout.Dep scroll = open.deps.get("analog_scrolling");
        assertFalse(scroll.register);
        assertEquals("false", scroll.targetFixed);                            // greyed out like the fixed target
    }

    private static void replace(List<ArbsSettingsLayout.Row> rows, String key, String section, String tier, String fixed) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).key.equals(key)) {
                rows.set(i, rows.get(i).with(section, tier, fixed));
                return;
            }
        }
        fail(key);
    }

    @Test
    public void brokenTablesAreRejected() {
        List<ArbsSettingsLayout.Row> base = ArbsSettingsLayout.rows();
        List<List<ArbsSettingsLayout.Row>> bad = new ArrayList<>();
        bad.add(with(base, 0, base.get(0).with("screen", "basic", null)));          // unknown section
        bad.add(with(base, 0, base.get(0).with("display", "folded", null)));        // unknown tier
        bad.add(with(base, 0, base.get(0).with("display", "basic", "1920x1080")));  // fixed on a shown row
        bad.add(with(base, 10, base.get(10).with("controller", "hidden", "x")));    // fixed on a display row (arbs_apex_status)
        bad.add(with(base, base.size() - 1, base.get(0)));                           // duplicate key
        ArbsSettingsLayout.Row usb = ArbsSettingsLayout.row("checkbox_usb_driver");
        bad.add(with(base, base.indexOf(usb), usb.with("controller", "hidden", "yes")));   // not a boolean
        for (List<ArbsSettingsLayout.Row> t : bad) {
            assertFalse(ArbsSettingsLayout.validate(t).isEmpty());
            try {
                ArbsSettingsLayout.plan(t, null, true, Collections.<String, String>emptyMap());
                fail("plan accepted a broken table");
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    private static List<ArbsSettingsLayout.Row> with(List<ArbsSettingsLayout.Row> base, int i, ArbsSettingsLayout.Row r) {
        List<ArbsSettingsLayout.Row> c = new ArrayList<>(base);
        c.set(i, r);
        return c;
    }

    @Test
    public void unlistedXmlOptionsStillGetPlaced() {
        List<ArbsSettingsLayout.Row> t = ArbsSettingsLayout.withExtras(ArbsSettingsLayout.rows(), Arrays.asList("checkbox_new_a", "list_new_b"));
        assertTrue(ArbsSettingsLayout.validate(t).isEmpty());
        assertTrue(ArbsSettingsLayout.plan(t, null, true, null).visibleKeys().containsAll(Arrays.asList("checkbox_new_a", "list_new_b")));
    }

    // ---------------- hidden fixed values reach the engine ----------------

    @Test
    public void hiddenFixedValuesReachTheEngineReads() {
        ArbsSettingsTest.Fake f = new ArbsSettingsTest.Fake();
        f.m.put("checkbox_usb_driver", false);         // 0.1.2: user turned the driver off
        f.m.put("checkbox_arbs_haptics_test", true);   // 0.1.2: test option left on
        // ArbsSettings read already returns the fixed value, even before the stored value is cleaned up
        assertFalse(ArbsSettings.getBool(f, "checkbox_arbs_haptics_test"));
        List<String> ch = ArbsSettingsLayout.enforceHidden(f);
        assertEquals(ch.toString(), 2, ch.size());
        assertEquals(Boolean.TRUE, f.m.get("checkbox_usb_driver"));
        assertEquals(Boolean.FALSE, f.m.get("checkbox_arbs_haptics_test"));
        assertTrue(f.getBoolean("checkbox_usb_driver", false));   // what PreferenceConfiguration reads
        assertTrue(ArbsSettingsLayout.enforceHidden(f).isEmpty());
        // missing keys are written silently
        ArbsSettingsTest.Fake empty = new ArbsSettingsTest.Fake();
        assertTrue(ArbsSettingsLayout.enforceHidden(empty).isEmpty());
        assertEquals(Boolean.TRUE, empty.m.get("checkbox_usb_driver"));
        assertEquals(Boolean.FALSE, empty.m.get("checkbox_arbs_haptics_test"));
        // wrong stored type is corrected too
        ArbsSettingsTest.Fake odd = new ArbsSettingsTest.Fake();
        odd.m.put("checkbox_usb_driver", "false");
        ArbsSettingsLayout.enforceHidden(odd);
        assertEquals(Boolean.TRUE, odd.m.get("checkbox_usb_driver"));
    }

    /** PreferenceConfiguration.readPreferences applies the table before it reads anything (engine settings). */
    @Test
    public void preferenceConfigurationAppliesHiddenValuesBeforeReading() throws Exception {
        String pc = src("preferences/PreferenceConfiguration.java");
        int start = pc.indexOf("public static PreferenceConfiguration readPreferences(Context context)");
        assertTrue(start > 0);
        int enforce = pc.indexOf("ArbsSettingsLayout.enforceHidden(prefs)", start);
        int firstRead = pc.indexOf("prefs.get", start);
        assertTrue(enforce > 0 && enforce < firstRead);
        assertTrue(pc.indexOf("config.usbDriver = prefs.getBoolean(USB_DRIVER_PREF_SRING", start) > enforce);
        // ArbsApp start-up path: migrate() includes the hidden clean-up
        assertTrue(src("arbs/ArbsSettings.java").contains("ArbsSettingsLayout.enforceHidden(prefs)"));
        assertTrue(src("arbs/ArbsApp.java").contains("ArbsSettings.migrate("));
    }

    // ---------------- R1: StreamSettings uses the table, not category keys ----------------

    @Test
    public void streamSettingsNoLongerLooksUpCategoryKeysR1() throws Exception {
        String ss = src("preferences/StreamSettings.java");
        assertFalse("category key lookup left", ss.contains("\"category_"));
        assertFalse("removePreference left", ss.contains("removePreference("));
        assertTrue(ss.contains("ArbsSettingsLayout.plan("));
        assertTrue(ss.contains("arbsApplyLayout();"));
        // inverted display only for the table's DISPLAY_INVERTED keys, stored under the same key
        assertTrue(ss.contains("ArbsSettingsLayout.DISPLAY_INVERTED"));
        assertTrue(ss.contains(".putBoolean(k, !Boolean.TRUE.equals(newValue))"));
    }

    @Test
    public void invertedOptionKeepsKeyAndStoredDefault() throws Exception {
        assertEquals(Collections.singleton("checkbox_multi_controller"), ArbsSettingsLayout.DISPLAY_INVERTED);
        XmlPref p = xmlByKey().get("checkbox_multi_controller");
        assertEquals("CheckBoxPreference", p.tag);
        assertEquals("true", p.def);   // stored meaning unchanged: true = automatic detection
        assertEquals("title_arbs_gamepad1_always", p.title);
        assertTrue(src("preferences/PreferenceConfiguration.java").contains("MULTI_CONTROLLER_PREF_STRING = \"checkbox_multi_controller\""));
    }

    // ---------------- Q2 / Q4: new defaults for new installs only ----------------

    @Test
    public void q2q4NewDefaultsInXmlAndCode() throws Exception {
        Map<String, XmlPref> xml = xmlByKey();
        assertEquals("1920x1080", xml.get("list_resolution").def);
        assertEquals("false", xml.get("checkbox_mouse_emulation").def);
        String pc = src("preferences/PreferenceConfiguration.java");
        assertTrue(pc.contains("static final String DEFAULT_RESOLUTION = \"1920x1080\";"));
        assertTrue(pc.contains("private static final boolean DEFAULT_MOUSE_EMULATION = false;"));
    }

    @Test
    public void q2q4NewInstallGetsNewDefaults() {
        ArbsSettingsTest.Fake f = new ArbsSettingsTest.Fake();   // first start: nothing stored, no settings version
        ArbsSettings.migrate(f);
        assertFalse(f.m.containsKey("checkbox_mouse_emulation"));   // XML default (false) is written later by PcView
        assertFalse(f.m.containsKey("list_resolution"));            // XML default (1920x1080)
        assertEquals(ArbsSettings.CURRENT_VERSION, f.m.get(ArbsSettings.VERSION_KEY));
    }

    @Test
    public void q2q4ExistingInstallKeepsItsValues() {
        Object[][] stored = {{true, "1280x720"}, {false, "2560x1440"}, {true, "1920x1080"}};
        for (Object[] s : stored) {
            ArbsSettingsTest.Fake f = new ArbsSettingsTest.Fake();
            f.m.put(ArbsSettings.VERSION_KEY, 1);                  // 0.1.2 or older
            f.m.put("checkbox_mouse_emulation", s[0]);
            f.m.put("list_resolution", s[1]);
            ArbsSettings.migrate(f);
            assertEquals(s[0], f.m.get("checkbox_mouse_emulation"));
            assertEquals(s[1], f.m.get("list_resolution"));
            assertEquals(2, f.m.get(ArbsSettings.VERSION_KEY));
        }
        // 0.1.2 install where the keys were never stored: keeps the old effective defaults
        ArbsSettingsTest.Fake f = new ArbsSettingsTest.Fake();
        f.m.put(ArbsSettings.VERSION_KEY, 1);
        List<String> ch = ArbsSettings.migrate(f);
        assertEquals(Boolean.TRUE, f.m.get("checkbox_mouse_emulation"));
        assertEquals("1280x720", f.m.get("list_resolution"));
        assertEquals(ch.toString(), 3, ch.size());   // 2 kept defaults + version
        // only once: an install that is already version 2 is never touched again
        f.m.remove("checkbox_mouse_emulation");
        f.m.remove("list_resolution");
        assertTrue(ArbsSettings.migrate(f).isEmpty());
        assertFalse(f.m.containsKey("checkbox_mouse_emulation"));
    }

    // ---------------- strings ----------------

    @Test
    public void userStringsHaveNoAsbOrDevStageLabels() throws Exception {
        for (String dir : new String[]{"values", "values-ko"}) {
            Map<String, String> s = strings(dir);
            Map<String, List<String>> a = arrays(dir);
            for (Map.Entry<String, String> e : s.entrySet()) {
                if (!(e.getKey().contains("arbs"))) continue;
                assertFalse(dir + " " + e.getKey(), e.getValue().contains("ASB"));
                assertFalse(dir + " " + e.getKey(), e.getValue().matches(".*\\(A1-[0-9a-z]+\\).*"));
            }
            for (Map.Entry<String, List<String>> e : a.entrySet()) {
                if (!e.getKey().startsWith("arbs_")) continue;
                for (String item : e.getValue()) {
                    assertFalse(dir + " " + e.getKey(), item.contains("ASB"));
                    assertFalse(dir + " " + e.getKey(), item.contains("(A1-"));
                }
            }
        }
    }

    /** Korean ARBS list summaries are drawn with String.format(summary, entry) like English (EA-A1-U-16). */
    @Test
    public void koreanArbsListsFormatAndMatchEnglishLength() throws Exception {
        Map<String, String> ko = strings("values-ko");
        Map<String, List<String>> koArr = arrays("values-ko");
        Map<String, List<String>> enArr = arrays("values");
        int checked = 0;
        for (XmlPref p : xmlPrefs()) {
            if (p.key == null || !p.key.startsWith("list_arbs_")) continue;
            String summary = ko.get(ref("@string/summary_" + p.key.substring("list_".length())));
            assertNotNull("Korean summary for " + p.key, summary);
            assertFalse(p.key + " Korean summary contains %", summary.contains("%"));
            List<String> entries = koArr.get(p.entries);
            assertNotNull("Korean entries " + p.entries, entries);
            assertEquals(p.entries, enArr.get(p.entries).size(), entries.size());
            assertEquals(p.entries, enArr.get(p.entryValues).size(), entries.size());
            for (String e : entries) String.format(Locale.KOREAN, summary, e);
            checked++;
        }
        assertEquals(7, checked);
    }

    // ---------------- machine-readable export ----------------

    @Test
    public void csvExport() throws Exception {
        String csv = ArbsSettingsLayout.toCsv(ArbsSettingsLayout.rows());
        String[] lines = csv.split("\n");
        assertEquals("key,common_id,section,tier,order,fixed,label_key", lines[0]);
        assertEquals(59, lines.length);
        Pattern row = Pattern.compile("^[a-zA-Z0-9_]+,[a-z0-9_]+,(display|controller|audio|input|connection|diagnostics|about),(basic|advanced|hidden),[0-9]+,(true|false|)?,[a-zA-Z0-9_]+$");
        for (int i = 1; i < lines.length; i++) {
            Matcher m = row.matcher(lines[i]);
            assertTrue(lines[i], m.matches());
        }
        assertTrue(csv.contains("\ncheckbox_usb_driver,a_usb_driver,controller,hidden,900,true,title_checkbox_xb1_driver\n"));
        // build helper: ARBS_LAYOUT_CSV=<path> writes the file (out/UI2/layout_A.csv)
        String out = System.getenv("ARBS_LAYOUT_CSV");
        if (out != null && !out.isEmpty()) {
            File f = new File(out);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            Files.write(f.toPath(), csv.getBytes(StandardCharsets.UTF_8));
        }
    }
}
