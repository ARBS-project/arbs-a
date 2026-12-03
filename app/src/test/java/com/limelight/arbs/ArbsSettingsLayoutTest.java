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

    /** Number of table rows with this tier, counted from the table itself (UI2 R-03: no fixed numbers in the tests). */
    private static int count(List<ArbsSettingsLayout.Row> rows, String tier) {
        int n = 0;
        for (ArbsSettingsLayout.Row r : rows) if (r.tier.equals(tier)) n++;
        return n;
    }

    /** Rows of one section and tier in screen order (order, ties keep the table order), computed from the table. */
    private static List<String> keysOf(List<ArbsSettingsLayout.Row> rows, String section, String tier) {
        List<ArbsSettingsLayout.Row> sel = new ArrayList<>();
        for (ArbsSettingsLayout.Row r : rows) if (r.section.equals(section) && r.tier.equals(tier)) sel.add(r);
        Collections.sort(sel, (a, b) -> Integer.compare(a.order, b.order));
        List<String> k = new ArrayList<>();
        for (ArbsSettingsLayout.Row r : sel) k.add(r.key);
        return k;
    }

    /** Hidden rows with a fixed value (these are written to the stored settings). Read from the table, never listed by hand. */
    static List<ArbsSettingsLayout.Row> fixedRows() {
        List<ArbsSettingsLayout.Row> out = new ArrayList<>();
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) {
            if (r.isHidden() && r.fixed != null && ArbsSettingsLayout.valueType(r.key) != ArbsSettingsLayout.ValueType.NONE) out.add(r);
        }
        return out;
    }

    /** The stored form of a row's fixed value (what enforceHidden writes). */
    static Object fixedStored(ArbsSettingsLayout.Row r) {
        switch (ArbsSettingsLayout.valueType(r.key)) {
            case BOOL: return Boolean.parseBoolean(r.fixed);
            case INT: return Integer.parseInt(r.fixed);
            default: return r.fixed;
        }
    }

    /**
     * A valid stored value of the right type that differs from the fixed value (an "old" value from an earlier app version).
     * ARBS lists take another allowed value (ArbsSettings.migrate would otherwise also replace it); if there is none, the
     * fixed value itself (then nothing changes - see {@link #changedByEnforce}).
     */
    static Object otherStored(ArbsSettingsLayout.Row r) {
        switch (ArbsSettingsLayout.valueType(r.key)) {
            case BOOL: return !Boolean.parseBoolean(r.fixed);
            case INT: return Integer.parseInt(r.fixed) + 1;
            default:
                ArbsSettings.Spec s = ArbsSettings.spec(r.key);
                if (s == null) return r.fixed + "_old";
                for (String v : s.allowed) if (!v.equals(r.fixed)) return v;
                return r.fixed;
        }
    }

    /** Number of hidden fixed rows whose {@link #otherStored} value really differs (= change lines of enforceHidden). */
    static int changedByEnforce(List<ArbsSettingsLayout.Row> fixed) {
        int n = 0;
        for (ArbsSettingsLayout.Row r : fixed) if (!otherStored(r).equals(fixedStored(r))) n++;
        return n;
    }

    // ---------------- the table against preferences.xml ----------------

    /**
     * Rules and format only. Which option is basic/advanced/hidden is decided by the table alone (CC_TASK_UI2_S2 §2,
     * EA-UI2-R-03), so no tier, count or Q1/Q3/Q5 decision is fixed here: a one-line table edit must not break this test.
     */
    @Test
    public void tableIsValidAndHasAFixedFormat() throws Exception {
        List<ArbsSettingsLayout.Row> rows = ArbsSettingsLayout.rows();
        assertTrue(ArbsSettingsLayout.validate(rows).toString(), ArbsSettingsLayout.validate(rows).isEmpty());
        assertEquals("one row per preferences.xml option", xmlPrefs().size(), rows.size());
        assertEquals("every row has one known tier", rows.size(),
                count(rows, "basic") + count(rows, "advanced") + count(rows, "hidden"));
        for (ArbsSettingsLayout.Row r : rows) {
            assertEquals(r.key, r.isHidden() ? r.fixed : null, ArbsSettingsLayout.fixedValue(r.key));
        }
        assertNull(ArbsSettingsLayout.fixedValue("no_such_key"));
        assertEquals(Arrays.asList("display", "controller", "audio", "input", "connection", "diagnostics", "about"), ArbsSettingsLayout.SECTIONS);
        assertEquals(Arrays.asList("basic", "advanced", "hidden"), ArbsSettingsLayout.TIERS);
        assertEquals(Arrays.asList("key", "common_id", "section", "tier", "order", "fixed", "label_key"), ArbsSettingsLayout.COLUMNS);
    }

    /**
     * RG-01 safety guard (intended, keep): ARBS-A has no silence handling option since 0.1.2 (mode 4 always, EA-H033-R-02).
     * Adding a silence row to the table or preferences.xml must fail here on purpose.
     */
    @Test
    public void rg01NoSilenceOptionInTheTableIntendedGuard() throws Exception {
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) {
            assertFalse(r.key, r.key.contains("silence"));
            assertFalse(r.key, r.commonId.contains("silence"));
        }
        assertNull(xmlByKey().get("list_arbs_silence_mode"));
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
            // (UI2 R-03) no "fixed = XML default" rule: the fixed value is a table decision like the tier
        }
    }

    /**
     * R2: a hidden dependency target never makes android.preference look up a missing key - the plan turns it into a static
     * state with the target's fixed value (StreamSettings clears the XML dependency). Which targets are hidden is the table's
     * choice, so this is checked for whatever the table says. Q1 code change: checkbox_usb_bind_all has no XML dependency.
     */
    @Test
    public void hiddenDependencyTargetsBecomeStaticR2() throws Exception {
        Map<String, String> deps = xmlDeps();
        ArbsSettingsLayout.Plan open = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), null, true, deps);
        for (ArbsSettingsLayout.Dep d : open.deps.values()) {
            ArbsSettingsLayout.Row target = ArbsSettingsLayout.row(d.target);
            if (!target.isHidden()) continue;
            assertFalse(d.key, d.register);
            assertEquals(d.key, target.fixed, d.targetFixed);
        }
        assertNull(xmlByKey().get("checkbox_usb_bind_all").dependency);
    }

    // ---------------- plan: hidden, collapse / expand ----------------

    @Test
    public void hiddenOptionsAreNeverPlaced() throws Exception {
        List<ArbsSettingsLayout.Row> rows = ArbsSettingsLayout.rows();
        for (boolean expanded : new boolean[]{false, true}) {
            List<String> visible = ArbsSettingsLayout.plan(rows, null, expanded, xmlDeps()).visibleKeys();
            for (ArbsSettingsLayout.Row r : rows) if (r.isHidden()) assertFalse(r.key, visible.contains(r.key));
            assertEquals("each placed once", new HashSet<>(visible).size(), visible.size());
        }
        List<String> all = ArbsSettingsLayout.plan(rows, null, true, xmlDeps()).visibleKeys();
        assertEquals("placed = table rows that are not hidden", rows.size() - count(rows, "hidden"), all.size());
    }

    /** Screen plan against the counts and groups computed from the table (UI2 R-03: nothing fixed by hand). */
    @Test
    public void advancedCollapseAndExpand() throws Exception {
        List<ArbsSettingsLayout.Row> rows = ArbsSettingsLayout.rows();
        Map<String, String> deps = xmlDeps();
        ArbsSettingsLayout.Plan closed = ArbsSettingsLayout.plan(rows, null, false, deps);
        ArbsSettingsLayout.Plan open = ArbsSettingsLayout.plan(rows, null, true, deps);
        int basic = count(rows, "basic");
        int advanced = count(rows, "advanced");
        assertEquals(advanced > 0, closed.hasToggle());
        assertEquals(advanced > 0, open.hasToggle());
        assertEquals("collapsed = basic rows of the table", basic, closed.visibleKeys().size());
        assertEquals("expanded = basic + advanced rows of the table", basic + advanced, open.visibleKeys().size());
        checkPlan(rows, closed, false, deps);
        checkPlan(rows, open, true, deps);
        // groups: basic sections in screen order, toggle, (advanced sections), tail sections; keys in "order"
        assertEquals(expectedShape(rows, false), shape(closed));
        assertEquals(expectedShape(rows, true), shape(open));
        for (ArbsSettingsLayout.Plan p : new ArbsSettingsLayout.Plan[]{closed, open}) {
            for (ArbsSettingsLayout.Group g : p.groups) {
                if (g.section == null) continue;
                assertEquals(g.kind + ":" + g.section, keysOf(rows, g.section, g.kind), g.keys);
            }
        }
        // nothing advanced on this device -> no toggle
        Set<String> allAdvanced = new HashSet<>();
        for (ArbsSettingsLayout.Row r : rows) if (r.tier.equals("advanced")) allAdvanced.add(r.key);
        assertFalse(ArbsSettingsLayout.plan(rows, allAdvanced, true, deps).hasToggle());
    }

    private static List<String> expectedShape(List<ArbsSettingsLayout.Row> rows, boolean expanded) {
        List<String> s = new ArrayList<>();
        for (String sec : ArbsSettingsLayout.SECTIONS) {
            if (!ArbsSettingsLayout.TAIL_SECTIONS.contains(sec) && !keysOf(rows, sec, "basic").isEmpty()) s.add("basic:" + sec);
        }
        if (count(rows, "advanced") > 0) {
            s.add("toggle:null");
            if (expanded) {
                for (String sec : ArbsSettingsLayout.SECTIONS) if (!keysOf(rows, sec, "advanced").isEmpty()) s.add("advanced:" + sec);
            }
        }
        for (String sec : ArbsSettingsLayout.SECTIONS) {
            if (ArbsSettingsLayout.TAIL_SECTIONS.contains(sec) && !keysOf(rows, sec, "basic").isEmpty()) s.add("basic:" + sec);
        }
        return s;
    }

    @Test
    public void deviceHiddenOptionsAreLeftOut() throws Exception {
        // the rows used here are set to advanced in a copy, so the check does not depend on their tier in the table
        List<ArbsSettingsLayout.Row> rows = new ArrayList<>(ArbsSettingsLayout.rows());
        for (String k : new String[]{"checkbox_enable_hdr", "checkbox_show_onscreen_controls", "checkbox_vibrate_osc", "checkbox_only_show_L3R3"}) {
            ArbsSettingsLayout.Row r = ArbsSettingsLayout.row(k);
            replace(rows, k, r.section, "advanced", null);
        }
        Set<String> dev = new HashSet<>(Arrays.asList("checkbox_enable_hdr", "checkbox_show_onscreen_controls", "checkbox_vibrate_osc"));
        ArbsSettingsLayout.Plan p = ArbsSettingsLayout.plan(rows, dev, true, xmlDeps());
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
        assertEquals(base.size() * 3 * 7 * 2, plans);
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
        // start state of the rows involved, set in the copy (independent of the real table)
        replace(rows, "list_arbs_apex_gain", "controller", "advanced", null);
        replace(rows, "checkbox_stretch_video", "display", "basic", null);
        replace(rows, "checkbox_mouse_emulation", "controller", "advanced", null);
        replace(rows, "analog_scrolling", "controller", "advanced", null);
        replace(rows, "checkbox_show_onscreen_controls", "input", "advanced", null);
        replace(rows, "seekbar_osc_opacity", "input", "advanced", null);
        // advanced -> basic
        replace(rows, "list_arbs_apex_gain", "controller", "basic", null);
        // basic -> hidden with a fixed value
        replace(rows, "checkbox_stretch_video", "display", "hidden", "false");
        // a dependency target hidden with a fixed value
        replace(rows, "checkbox_mouse_emulation", "controller", "hidden", "false");
        // a dependent moved to basic in another section while its target stays advanced
        replace(rows, "seekbar_osc_opacity", "display", "basic", null);
        ArbsSettingsLayout.Plan closed = ArbsSettingsLayout.plan(rows, null, false, deps);
        assertTrue(group(closed, "basic", "controller").keys.contains("list_arbs_apex_gain"));
        assertFalse(closed.visibleKeys().contains("checkbox_stretch_video"));
        assertTrue(group(closed, "basic", "display").keys.contains("seekbar_osc_opacity"));
        assertFalse(closed.deps.get("seekbar_osc_opacity").register);         // target collapsed
        ArbsSettingsLayout.Plan open = ArbsSettingsLayout.plan(rows, null, true, deps);
        assertTrue(open.deps.get("seekbar_osc_opacity").register);            // target now on screen
        ArbsSettingsLayout.Dep scroll = open.deps.get("analog_scrolling");
        assertFalse(scroll.register);
        assertEquals("false", scroll.targetFixed);                            // greyed out like the fixed target
    }

    private static ArbsSettingsLayout.Group group(ArbsSettingsLayout.Plan p, String kind, String section) {
        for (ArbsSettingsLayout.Group g : p.groups) if (g.kind.equals(kind) && section.equals(g.section)) return g;
        fail(kind + ":" + section);
        return null;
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
        ArbsSettingsLayout.Row status = ArbsSettingsLayout.row("arbs_apex_status");
        bad.add(with(base, base.indexOf(status), status.with("controller", "hidden", "x")));   // fixed on a display row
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

    /**
     * Every hidden row with a fixed value (read from the table, e.g. usb_driver true / haptics_test false in 0.1.3): an old
     * stored value is replaced, a missing one written, a wrong type corrected, and ArbsSettings reads return the fixed value.
     */
    @Test
    public void hiddenFixedValuesReachTheEngineReads() {
        List<ArbsSettingsLayout.Row> fixed = fixedRows();
        ArbsSettingsTest.Fake f = new ArbsSettingsTest.Fake();
        for (ArbsSettingsLayout.Row r : fixed) f.m.put(r.key, otherStored(r));   // e.g. 0.1.2: user turned the driver off
        // ArbsSettings read already returns the fixed value, even before the stored value is cleaned up
        for (ArbsSettingsLayout.Row r : fixed) {
            ArbsSettings.Spec s = ArbsSettings.spec(r.key);
            if (s == null) continue;
            if (s.isBool) assertEquals(r.key, Boolean.parseBoolean(r.fixed), ArbsSettings.getBool(f, r.key));
            else assertEquals(r.key, r.fixed, ArbsSettings.getList(f, r.key));
        }
        List<String> ch = ArbsSettingsLayout.enforceHidden(f);
        assertEquals(ch.toString(), changedByEnforce(fixed), ch.size());
        for (ArbsSettingsLayout.Row r : fixed) assertEquals(r.key, fixedStored(r), f.m.get(r.key));   // what PreferenceConfiguration reads
        assertTrue(ArbsSettingsLayout.enforceHidden(f).isEmpty());
        // missing keys are written silently
        ArbsSettingsTest.Fake empty = new ArbsSettingsTest.Fake();
        assertTrue(ArbsSettingsLayout.enforceHidden(empty).isEmpty());
        for (ArbsSettingsLayout.Row r : fixed) assertEquals(r.key, fixedStored(r), empty.m.get(r.key));
        // wrong stored type is corrected too
        ArbsSettingsTest.Fake odd = new ArbsSettingsTest.Fake();
        for (ArbsSettingsLayout.Row r : fixed) odd.m.put(r.key, fixedStored(r) instanceof String ? (Object) Integer.valueOf(7) : r.fixed);
        ArbsSettingsLayout.enforceHidden(odd);
        for (ArbsSettingsLayout.Row r : fixed) assertEquals(r.key, fixedStored(r), odd.m.get(r.key));
        // rows that are not hidden are never touched
        ArbsSettingsTest.Fake shown = new ArbsSettingsTest.Fake();
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) if (!r.isHidden()) shown.m.put(r.key, "stored");
        ArbsSettingsLayout.enforceHidden(shown);
        for (ArbsSettingsLayout.Row r : ArbsSettingsLayout.rows()) if (!r.isHidden()) assertEquals(r.key, "stored", shown.m.get(r.key));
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
        List<ArbsSettingsLayout.Row> rows = ArbsSettingsLayout.rows();
        assertEquals("header + one line per table row", rows.size() + 1, lines.length);
        Pattern row = Pattern.compile("^[a-zA-Z0-9_]+,[a-z0-9_]+,(display|controller|audio|input|connection|diagnostics|about),(basic|advanced|hidden),[0-9]+,[a-zA-Z0-9_.x-]*,[a-zA-Z0-9_]+$");
        for (int i = 1; i < lines.length; i++) {
            Matcher m = row.matcher(lines[i]);
            assertTrue(lines[i], m.matches());
            ArbsSettingsLayout.Row r = rows.get(i - 1);   // table order
            assertEquals(r.key + "," + r.commonId + "," + r.section + "," + r.tier + "," + r.order + ","
                    + (r.fixed == null ? "" : r.fixed) + "," + r.labelKey, lines[i]);
        }
        // build helper: ARBS_LAYOUT_CSV=<path> writes the file (out/UI2/layout_A.csv)
        String out = System.getenv("ARBS_LAYOUT_CSV");
        if (out != null && !out.isEmpty()) {
            File f = new File(out);
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            Files.write(f.toPath(), csv.getBytes(StandardCharsets.UTF_8));
        }
    }

    // ---------------- PAD1 R-06 (versionCode 322): "emulate rumble" is automatic now ----------------

    /**
     * T13: checkbox_vibrate_fallback is hidden with the fixed value true (the rumble route does not read it any more,
     * ArbsRumbleRoute), an old stored false is corrected with one log line, a stored true is left alone, and the strength
     * slider stays under Advanced with a static enabled state (its XML dependency target is hidden, R2 path).
     */
    @Test
    public void vibrateFallbackIsHiddenFixedTrueAndStrengthStaysAdvancedR06() throws Exception {
        ArbsSettingsLayout.Row fb = ArbsSettingsLayout.row("checkbox_vibrate_fallback");
        assertTrue(fb.isHidden());
        assertEquals("true", fb.fixed);
        assertEquals("true", ArbsSettingsLayout.fixedValue("checkbox_vibrate_fallback"));
        ArbsSettingsLayout.Row strength = ArbsSettingsLayout.row("seekbar_vibrate_fallback_strength");
        assertEquals("advanced", strength.tier);
        assertEquals("controller", strength.section);

        ArbsSettingsLayout.Plan open = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), null, true, xmlDeps());
        assertFalse("not on screen", open.visibleKeys().contains("checkbox_vibrate_fallback"));
        assertTrue("strength on screen (Advanced open)", open.visibleKeys().contains("seekbar_vibrate_fallback_strength"));
        ArbsSettingsLayout.Dep d = open.deps.get("seekbar_vibrate_fallback_strength");
        assertNotNull(d);
        assertEquals("checkbox_vibrate_fallback", d.target);
        assertFalse("static state, no lookup of the hidden key", d.register);
        assertEquals("statically enabled", "true", d.targetFixed);
        ArbsSettingsLayout.Plan closed = ArbsSettingsLayout.plan(ArbsSettingsLayout.rows(), null, false, xmlDeps());
        assertFalse(closed.visibleKeys().contains("checkbox_vibrate_fallback"));

        // stored false (0.1.5 / 321 and older default) -> true, one change line
        ArbsSettingsTest.Fake off = new ArbsSettingsTest.Fake();
        for (ArbsSettingsLayout.Row r : fixedRows()) off.m.put(r.key, fixedStored(r));
        off.m.put("checkbox_vibrate_fallback", Boolean.FALSE);
        off.m.put("seekbar_vibrate_fallback_strength", 70);
        List<String> ch = ArbsSettingsLayout.enforceHidden(off);
        assertEquals(ch.toString(), 1, ch.size());
        assertEquals("설정 고정 checkbox_vibrate_fallback: 저장값 false -> true (숨김 항목)", ch.get(0));
        assertEquals(Boolean.TRUE, off.m.get("checkbox_vibrate_fallback"));
        assertEquals("strength kept", 70, off.m.get("seekbar_vibrate_fallback_strength"));
        assertTrue(ArbsSettingsLayout.enforceHidden(off).isEmpty());
        // stored true (user had turned it on): no change line
        ArbsSettingsTest.Fake on = new ArbsSettingsTest.Fake();
        for (ArbsSettingsLayout.Row r : fixedRows()) on.m.put(r.key, fixedStored(r));
        on.m.put("checkbox_vibrate_fallback", Boolean.TRUE);
        assertTrue(ArbsSettingsLayout.enforceHidden(on).isEmpty());
    }
}
