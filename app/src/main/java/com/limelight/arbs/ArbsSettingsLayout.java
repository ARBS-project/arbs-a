package com.limelight.arbs;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ARBS-A UI2 (CC_TASK_UI2_S2 §2): settings-screen layout table - the single place that decides where each option appears.
 *
 * HOW TO CHANGE AN OPTION: edit its row in {@link #TABLE} below (one line).
 *  - tier "basic"    = shown on the main screen in its section
 *  - tier "advanced" = shown under the collapsed "Advanced" block, grouped by section
 *  - tier "hidden"   = not shown; if "fixed" is set, that value is written to the stored setting at app start and before
 *                      every settings read (PreferenceConfiguration.readPreferences, ArbsSettings.get*), so the engine uses it
 *  - section = one of {@link #SECTIONS}; order = sort key inside the section
 * Option definitions (title, values, default) stay in res/xml/preferences.xml; strings only in res/values(-ko)/strings.xml.
 * Columns are the same for ARBS-W and ARBS-A (common_id = shared name for the same meaning, "a_" = ARBS-A only).
 * Unit tests (ArbsSettingsLayoutTest) check: every preferences.xml key is here exactly once, hidden rows are never
 * placed, fixed values are valid, and any single-row change still produces a valid layout.
 */
public final class ArbsSettingsLayout {
    /** Section ids in screen order (fixed list shared with ARBS-W). "about" is shown after the Advanced block. */
    public static final List<String> SECTIONS = Collections.unmodifiableList(Arrays.asList(
            "display", "controller", "audio", "input", "connection", "diagnostics", "about"));
    public static final List<String> TIERS = Collections.unmodifiableList(Arrays.asList("basic", "advanced", "hidden"));
    /** Basic rows of these sections are placed below the Advanced block (screen order 1-5, Advanced, 7). */
    public static final Set<String> TAIL_SECTIONS = Collections.singleton("about");
    /** Machine-readable column order (also the CSV header). */
    public static final List<String> COLUMNS = Collections.unmodifiableList(Arrays.asList(
            "key", "common_id", "section", "tier", "order", "fixed", "label_key"));

    public static final String BASIC = "basic";
    public static final String ADVANCED = "advanced";
    public static final String HIDDEN = "hidden";

    // ---------------------------------------------------------------------------------------------------------------
    // THE TABLE. One option per line:  key, common_id, section, tier, order, fixed (only for hidden, else ""), label_key
    // ---------------------------------------------------------------------------------------------------------------
    private static final String[][] TABLE = {
            // 1 display
            {"list_resolution",                   "resolution",                  "display",     "basic",    "10",  "",      "title_resolution_list"},
            {"list_fps",                          "fps",                         "display",     "basic",    "20",  "",      "title_fps_list"},
            {"seekbar_bitrate_kbps",              "bitrate",                     "display",     "basic",    "30",  "",      "title_seekbar_bitrate"},
            {"checkbox_stretch_video",            "display_mode",                "display",     "basic",    "40",  "",      "title_checkbox_stretch_video"},
            {"frame_pacing",                      "frame_pacing",                "display",     "advanced", "50",  "",      "title_frame_pacing"},
            {"video_format",                      "video_codec",                 "display",     "advanced", "60",  "",      "title_video_format"},
            {"checkbox_enable_hdr",               "hdr",                         "display",     "advanced", "70",  "",      "title_enable_hdr"},
            {"checkbox_full_range",               "a_full_range",                "display",     "advanced", "80",  "",      "title_full_range"},
            {"checkbox_unlock_fps",               "a_unlock_fps",                "display",     "advanced", "90",  "",      "title_unlock_fps"},
            {"checkbox_reduce_refresh_rate",      "a_reduce_refresh_rate",       "display",     "advanced", "100", "",      "title_checkbox_reduce_refresh_rate"},
            // 2 controller / APEX
            {"arbs_apex_status",                  "apex_status",                 "controller",  "basic",    "10",  "",      "title_arbs_apex_status"},
            {"list_arbs_apex_amp",                "apex_haptics_strength",       "controller",  "basic",    "20",  "",      "title_arbs_apex_amp"},
            {"checkbox_arbs_trigger",             "apex_trigger_rumble",         "controller",  "basic",    "30",  "",      "title_arbs_trigger"},
            {"list_arbs_trigger_strength",        "apex_trigger_strength",       "controller",  "basic",    "40",  "",      "title_arbs_trigger_strength"},
            {"arbs_restore_defaults",             "apex_reset_defaults",         "controller",  "basic",    "50",  "",      "title_arbs_restore_defaults"},
            {"checkbox_arbs_apex_first",          "apex_first_controller",       "controller",  "advanced", "60",  "",      "title_arbs_apex_first"},
            {"list_arbs_apex_gain",               "apex_haptics_gain",           "controller",  "advanced", "70",  "",      "title_arbs_apex_gain"},
            {"list_arbs_gate",                    "apex_noise_gate",             "controller",  "advanced", "80",  "",      "title_arbs_gate"},
            {"list_arbs_curve",                   "apex_amp_curve",              "controller",  "advanced", "90",  "",      "title_arbs_curve"},
            {"list_arbs_filter",                  "apex_filter_length",          "controller",  "advanced", "100", "",      "title_arbs_filter"},
            {"list_arbs_jitter_fixed",            "apex_jitter_buffer",          "controller",  "advanced", "110", "",      "title_arbs_jitter_fixed"},
            {"checkbox_multi_controller",         "gamepad1_always_connected",   "controller",  "advanced", "120", "",      "title_arbs_gamepad1_always"},
            {"checkbox_flip_face_buttons",        "swap_face_buttons",           "controller",  "advanced", "130", "",      "title_checkbox_flip_face_buttons"},
            {"checkbox_mouse_emulation",          "gamepad_mouse",               "controller",  "advanced", "140", "",      "title_checkbox_mouse_emulation"},
            {"analog_scrolling",                  "a_analog_scrolling",          "controller",  "advanced", "150", "",      "title_analog_scrolling"},
            {"seekbar_deadzone",                  "a_deadzone",                  "controller",  "advanced", "160", "",      "title_seekbar_deadzone"},
            {"checkbox_gamepad_touchpad_as_mouse", "a_gamepad_touchpad_as_mouse", "controller", "advanced", "170", "",      "title_checkbox_gamepad_touchpad_as_mouse"},
            {"checkbox_gamepad_motion_sensors",   "a_gamepad_motion_sensors",    "controller",  "advanced", "180", "",      "title_checkbox_gamepad_motion_sensors"},
            {"checkbox_gamepad_motion_fallback",  "a_gamepad_motion_fallback",   "controller",  "advanced", "190", "",      "title_checkbox_gamepad_motion_fallback"},
            {"checkbox_vibrate_fallback",         "a_vibrate_fallback",          "controller",  "advanced", "200", "",      "title_checkbox_vibrate_fallback"},
            {"seekbar_vibrate_fallback_strength", "a_vibrate_fallback_strength", "controller",  "advanced", "210", "",      "title_seekbar_vibrate_fallback_strength"},
            {"checkbox_usb_bind_all",             "a_usb_bind_all",              "controller",  "advanced", "220", "",      "title_checkbox_usb_bind_all"},
            {"checkbox_usb_driver",               "a_usb_driver",                "controller",  "hidden",   "900", "true",  "title_checkbox_xb1_driver"},
            // 3 audio
            {"list_audio_config",                 "audio_config",                "audio",       "basic",    "10",  "",      "title_audio_config_list"},
            {"checkbox_host_audio",               "host_audio",                  "audio",       "advanced", "20",  "",      "title_checkbox_host_audio"},
            {"checkbox_enable_audiofx",           "a_audio_fx",                  "audio",       "advanced", "30",  "",      "title_checkbox_enable_audiofx"},
            // 4 input
            {"checkbox_touchscreen_trackpad",     "touchscreen_trackpad",        "input",       "basic",    "10",  "",      "title_checkbox_touchscreen_trackpad"},
            {"checkbox_absolute_mouse_mode",      "absolute_mouse_mode",         "input",       "advanced", "20",  "",      "title_checkbox_absolute_mouse_mode"},
            {"checkbox_mouse_nav_buttons",        "a_mouse_nav_buttons",         "input",       "advanced", "30",  "",      "title_checkbox_mouse_nav_buttons"},
            {"checkbox_show_onscreen_controls",   "a_onscreen_controls",         "input",       "advanced", "40",  "",      "title_checkbox_show_onscreen_controls"},
            {"checkbox_vibrate_osc",              "a_onscreen_vibrate",          "input",       "advanced", "50",  "",      "title_checkbox_vibrate_osc"},
            {"checkbox_only_show_L3R3",           "a_onscreen_l3r3_only",        "input",       "advanced", "60",  "",      "title_only_l3r3"},
            {"checkbox_show_guide_button",        "a_onscreen_guide_button",     "input",       "advanced", "70",  "",      "title_show_guide_button"},
            {"seekbar_osc_opacity",               "a_onscreen_opacity",          "input",       "advanced", "80",  "",      "dialog_title_osc_opacity"},
            {"button_reset_osc",                  "a_onscreen_reset",            "input",       "advanced", "90",  "",      "title_reset_osc"},
            // 5 connection
            {"checkbox_enable_sops",              "game_optimization",           "connection",  "advanced", "10",  "",      "title_checkbox_enable_sops"},
            // diagnostics / log
            {"arbs_open_log",                     "open_log",                    "diagnostics", "advanced", "10",  "",      "title_arbs_open_log"},
            {"checkbox_arbs_verbose_log",         "verbose_log",                 "diagnostics", "advanced", "20",  "",      "title_arbs_verbose_log"},
            {"checkbox_enable_perf_overlay",      "perf_overlay",                "diagnostics", "advanced", "30",  "",      "title_enable_perf_overlay"},
            {"checkbox_enable_post_stream_toast", "a_post_stream_stats",         "diagnostics", "advanced", "40",  "",      "title_enable_post_stream_toast"},
            {"checkbox_arbs_input_diag",          "a_apex_input_diag",           "diagnostics", "advanced", "50",  "",      "title_arbs_input_diag"},
            {"checkbox_arbs_haptics_test",        "a_haptics_test",              "diagnostics", "hidden",   "900", "false", "title_arbs_haptics_test"},
            // 7 about (and the "app" sub-group of the analysis CSV)
            {"arbs_about",                        "about",                       "about",       "basic",    "10",  "",      "title_arbs_about"},
            {"checkbox_arbs_check_updates",       "check_updates",               "about",       "basic",    "20",  "",      "title_arbs_check_updates"},
            {"list_languages",                    "language",                    "about",       "advanced", "30",  "",      "title_language_list"},
            {"checkbox_small_icon_mode",          "a_small_icon",                "about",       "advanced", "40",  "",      "title_checkbox_small_icon_mode"},
            {"checkbox_enable_pip",               "a_pip",                       "about",       "advanced", "50",  "",      "title_checkbox_enable_pip"},
            {"checkbox_disable_warnings",         "a_disable_warnings",          "about",       "advanced", "60",  "",      "title_checkbox_disable_warnings"},
    };

    /** Rows that are buttons or read-only displays (no stored value, so they can never have a fixed value). */
    public static final Set<String> ACTION_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "arbs_apex_status", "arbs_restore_defaults", "arbs_open_log", "arbs_about", "button_reset_osc")));

    /** Checkboxes whose check mark is shown inverted (stored key and value unchanged). UI2 §1: "1번 컨트롤러 항상 연결". */
    public static final Set<String> DISPLAY_INVERTED = Collections.unmodifiableSet(new HashSet<>(Collections.singletonList(
            "checkbox_multi_controller")));

    public static final class Row {
        public final String key, commonId, section, tier, fixed, labelKey;
        public final int order;

        public Row(String key, String commonId, String section, String tier, int order, String fixed, String labelKey) {
            this.key = key;
            this.commonId = commonId;
            this.section = section;
            this.tier = tier;
            this.order = order;
            this.fixed = fixed == null || fixed.isEmpty() ? null : fixed;
            this.labelKey = labelKey;
        }

        /** Copy with another tier/section/fixed (used by tests to check that a one-line change still lays out). */
        public Row with(String newSection, String newTier, String newFixed) {
            return new Row(key, commonId, newSection, newTier, order, newFixed, labelKey);
        }

        public boolean isHidden() {
            return HIDDEN.equals(tier);
        }
    }

    public enum ValueType {NONE, BOOL, INT, STRING}

    private static volatile List<Row> rows;

    private ArbsSettingsLayout() {
    }

    /** The validated table (throws IllegalStateException if the table itself is broken - covered by unit tests). */
    public static List<Row> rows() {
        List<Row> r = rows;
        if (r == null) {
            List<Row> parsed = new ArrayList<>();
            for (String[] t : TABLE) {
                parsed.add(new Row(t[0], t[1], t[2], t[3], Integer.parseInt(t[4]), t[5], t[6]));
            }
            List<String> errors = validate(parsed);
            if (!errors.isEmpty()) throw new IllegalStateException("ArbsSettingsLayout: " + errors);
            rows = r = Collections.unmodifiableList(parsed);
        }
        return r;
    }

    public static Row row(String key) {
        for (Row r : rows()) if (r.key.equals(key)) return r;
        return null;
    }

    public static ValueType valueType(String key) {
        if (ACTION_KEYS.contains(key)) return ValueType.NONE;
        if (key.startsWith("checkbox_")) return ValueType.BOOL;
        if (key.startsWith("seekbar_")) return ValueType.INT;
        return ValueType.STRING;
    }

    /** Fixed value of a hidden row, or null (not hidden / no fixed value / unknown key). */
    public static String fixedValue(String key) {
        try {
            Row r = row(key);
            return r != null && r.isHidden() ? r.fixed : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Problems in a table (empty = valid). */
    public static List<String> validate(List<Row> table) {
        List<String> e = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        Map<String, String> commonIds = new HashMap<>();
        for (Row r : table) {
            if (r.key == null || r.key.isEmpty()) { e.add("empty key"); continue; }
            if (!keys.add(r.key)) e.add("duplicate key " + r.key);
            if (r.commonId == null || !r.commonId.matches("[a-z][a-z0-9_]*")) e.add("bad common_id " + r.key);
            else if (commonIds.put(r.commonId, r.key) != null) e.add("duplicate common_id " + r.commonId);
            if (!SECTIONS.contains(r.section)) e.add("bad section " + r.key + "=" + r.section);
            if (!TIERS.contains(r.tier)) e.add("bad tier " + r.key + "=" + r.tier);
            if (r.labelKey == null || r.labelKey.isEmpty()) e.add("empty label_key " + r.key);
            if (r.fixed != null) {
                if (!r.isHidden()) e.add("fixed only allowed for hidden rows: " + r.key);
                ValueType t = valueType(r.key);
                if (t == ValueType.NONE) e.add("button/display row cannot have a fixed value: " + r.key);
                if (t == ValueType.BOOL && !("true".equals(r.fixed) || "false".equals(r.fixed))) e.add("fixed must be true/false: " + r.key);
                if (t == ValueType.INT) {
                    try { Integer.parseInt(r.fixed); } catch (NumberFormatException ex) { e.add("fixed must be an integer: " + r.key); }
                }
            }
        }
        return e;
    }

    // ---- layout plan (pure, no Android views: StreamSettings turns it into preference categories) ----

    public static final String GROUP_BASIC = "basic";
    public static final String GROUP_TOGGLE = "toggle";
    public static final String GROUP_ADVANCED = "advanced";

    public static final class Group {
        public final String kind;      // GROUP_BASIC / GROUP_TOGGLE / GROUP_ADVANCED
        public final String section;   // null for the toggle
        public final List<String> keys;

        Group(String kind, String section, List<String> keys) {
            this.kind = kind;
            this.section = section;
            this.keys = Collections.unmodifiableList(keys);
        }
    }

    /** How a preferences.xml android:dependency is handled after re-layout. */
    public static final class Dep {
        public final String key, target;
        /** true = register the dependency (target is on screen); false = static enabled state */
        public final boolean register;
        /** for static: fixed value of a hidden target, or null = use the target's current value */
        public final String targetFixed;

        Dep(String key, String target, boolean register, String targetFixed) {
            this.key = key;
            this.target = target;
            this.register = register;
            this.targetFixed = targetFixed;
        }
    }

    public static final class Plan {
        public final List<Group> groups;
        public final Map<String, Dep> deps;   // only for dependents that are on screen

        Plan(List<Group> groups, Map<String, Dep> deps) {
            this.groups = Collections.unmodifiableList(groups);
            this.deps = Collections.unmodifiableMap(deps);
        }

        public List<String> visibleKeys() {
            List<String> k = new ArrayList<>();
            for (Group g : groups) k.addAll(g.keys);
            return k;
        }

        public boolean hasToggle() {
            for (Group g : groups) if (GROUP_TOGGLE.equals(g.kind)) return true;
            return false;
        }
    }

    /**
     * Screen layout: basic groups (section order, tail sections last), the Advanced toggle (only if any advanced row is
     * placeable) and - when expanded - advanced groups by section.
     * @param table        rows (normally {@link #rows()})
     * @param deviceHidden keys this device cannot use (feature checks in StreamSettings) - never placed
     * @param expanded     Advanced block open
     * @param dependencies preferences.xml android:dependency, dependent key -> target key
     */
    public static Plan plan(List<Row> table, Collection<String> deviceHidden, boolean expanded, Map<String, String> dependencies) {
        List<String> errors = validate(table);
        if (!errors.isEmpty()) throw new IllegalArgumentException("invalid layout table: " + errors);
        Set<String> skip = deviceHidden == null ? Collections.<String>emptySet() : new HashSet<>(deviceHidden);
        List<Group> groups = new ArrayList<>();
        for (String s : SECTIONS) {
            if (TAIL_SECTIONS.contains(s)) continue;
            addGroup(groups, GROUP_BASIC, s, table, BASIC, skip);
        }
        boolean anyAdvanced = false;
        for (Row r : table) if (ADVANCED.equals(r.tier) && !skip.contains(r.key)) anyAdvanced = true;
        if (anyAdvanced) {
            groups.add(new Group(GROUP_TOGGLE, null, new ArrayList<String>()));
            if (expanded) {
                for (String s : SECTIONS) addGroup(groups, GROUP_ADVANCED, s, table, ADVANCED, skip);
            }
        }
        for (String s : SECTIONS) {
            if (TAIL_SECTIONS.contains(s)) addGroup(groups, GROUP_BASIC, s, table, BASIC, skip);
        }

        Set<String> visible = new HashSet<>();
        for (Group g : groups) visible.addAll(g.keys);
        Map<String, Dep> deps = new LinkedHashMap<>();
        if (dependencies != null) {
            for (Map.Entry<String, String> d : dependencies.entrySet()) {
                if (!visible.contains(d.getKey())) continue;
                boolean reg = visible.contains(d.getValue());
                String fx = null;
                if (!reg) {
                    for (Row r : table) if (r.key.equals(d.getValue()) && r.isHidden()) fx = r.fixed;
                }
                deps.put(d.getKey(), new Dep(d.getKey(), d.getValue(), reg, fx));
            }
        }
        return new Plan(groups, deps);
    }

    private static void addGroup(List<Group> out, String kind, String section, List<Row> table, String tier, Set<String> skip) {
        List<Row> sel = new ArrayList<>();
        for (Row r : table) {
            if (r.section.equals(section) && r.tier.equals(tier) && !skip.contains(r.key)) sel.add(r);
        }
        if (sel.isEmpty()) return;
        // Collections.sort is stable: equal order keeps table order
        Collections.sort(sel, (a, b) -> Integer.compare(a.order, b.order));
        List<String> keys = new ArrayList<>();
        for (Row r : sel) keys.add(r.key);
        out.add(new Group(kind, section, keys));
    }

    /** Rows for preferences that exist in preferences.xml but are missing from the table (should be none - tested). */
    public static List<Row> withExtras(List<Row> table, Collection<String> extraKeys) {
        List<Row> out = new ArrayList<>(table);
        int n = 0;
        for (String k : extraKeys) {
            out.add(new Row(k, "a_unlisted_" + (n++), "about", ADVANCED, 100000 + n, null, "-"));
        }
        return out;
    }

    // ---- hidden fixed values ----

    /**
     * Writes the fixed value of every hidden row into the stored settings (old saved values, e.g. usb_driver=false or
     * haptics_test=true from 0.1.2 and earlier, are corrected). Missing keys are written silently.
     * @return one line per corrected stored value (for the ARBS log), empty if nothing changed
     */
    public static List<String> enforceHidden(SharedPreferences prefs) {
        List<String> changes = new ArrayList<>();
        Map<String, ?> all;
        try {
            all = prefs.getAll();
        } catch (RuntimeException e) {
            return changes;
        }
        SharedPreferences.Editor ed = null;
        for (Row r : rows()) {
            if (!r.isHidden() || r.fixed == null) continue;
            Object stored = all.get(r.key);
            Object want;
            switch (valueType(r.key)) {
                case BOOL: want = Boolean.parseBoolean(r.fixed); break;
                case INT: want = Integer.parseInt(r.fixed); break;
                case STRING: want = r.fixed; break;
                default: continue;
            }
            if (want.equals(stored)) continue;
            if (ed == null) ed = prefs.edit();
            if (want instanceof Boolean) ed.putBoolean(r.key, (Boolean) want);
            else if (want instanceof Integer) ed.putInt(r.key, (Integer) want);
            else ed.putString(r.key, (String) want);
            if (stored != null) changes.add("설정 고정 " + r.key + ": 저장값 " + stored + " -> " + r.fixed + " (숨김 항목)");
        }
        if (ed != null) ed.apply();
        return changes;
    }

    // ---- export ----

    /** The table as CSV (UTF-8, LF, header = {@link #COLUMNS}); used for out/UI2/layout_A.csv and docs/ui. */
    public static String toCsv(List<Row> table) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < COLUMNS.size(); i++) sb.append(i == 0 ? "" : ",").append(COLUMNS.get(i));
        sb.append('\n');
        for (Row r : table) {
            sb.append(csv(r.key)).append(',').append(csv(r.commonId)).append(',').append(csv(r.section)).append(',')
                    .append(csv(r.tier)).append(',').append(r.order).append(',').append(csv(r.fixed == null ? "" : r.fixed))
                    .append(',').append(csv(r.labelKey)).append('\n');
        }
        return sb.toString();
    }

    private static String csv(String v) {
        if (v.indexOf(',') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0) return v;
        return '"' + v.replace("\"", "\"\"") + '"';
    }
}
