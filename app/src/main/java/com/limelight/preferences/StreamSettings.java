package com.limelight.preferences;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.MediaCodecInfo;
import android.os.Build;
import android.os.Bundle;
import android.app.Activity;
import android.os.Handler;
import android.os.Vibrator;
import android.preference.CheckBoxPreference;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceManager;
import android.preference.PreferenceScreen;
import android.util.DisplayMetrics;
import android.util.Range;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;

import com.limelight.LimeLog;
import com.limelight.PcView;
import com.limelight.R;
import com.limelight.arbs.ArbsSettingsLayout;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.utils.Dialog;
import com.limelight.utils.UiHelper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class StreamSettings extends Activity {
    private PreferenceConfiguration previousPrefs;
    private int previousDisplayPixelCount;

    // HACK for Android 9
    static DisplayCutout displayCutoutP;

    void reloadSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display.Mode mode = getWindowManager().getDefaultDisplay().getMode();
            previousDisplayPixelCount = mode.getPhysicalWidth() * mode.getPhysicalHeight();
        }
        getFragmentManager().beginTransaction().replace(
                R.id.stream_settings, new SettingsFragment()
        ).commitAllowingStateLoss();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        previousPrefs = PreferenceConfiguration.readPreferences(this);

        UiHelper.setLocale(this);

        setContentView(R.layout.activity_stream_settings);

        UiHelper.notifyNewRootView(this);
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();

        // We have to use this hack on Android 9 because we don't have Display.getCutout()
        // which was added in Android 10.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.P) {
            // Insets can be null when the activity is recreated on screen rotation
            // https://stackoverflow.com/questions/61241255/windowinsets-getdisplaycutout-is-null-everywhere-except-within-onattachedtowindo
            WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
            if (insets != null) {
                displayCutoutP = insets.getDisplayCutout();
            }
        }

        reloadSettings();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display.Mode mode = getWindowManager().getDefaultDisplay().getMode();

            // If the display's physical pixel count has changed, we consider that it's a new display
            // and we should reload our settings (which include display-dependent values).
            //
            // NB: We aren't using displayId here because that stays the same (DEFAULT_DISPLAY) when
            // switching between screens on a foldable device.
            if (mode.getPhysicalWidth() * mode.getPhysicalHeight() != previousDisplayPixelCount) {
                reloadSettings();
            }
        }
    }

    @Override
    // NOTE: This will NOT be called on Android 13+ with android:enableOnBackInvokedCallback="true"
    public void onBackPressed() {
        finish();

        // Language changes are handled via configuration changes in Android 13+,
        // so manual activity relaunching is no longer required.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            PreferenceConfiguration newPrefs = PreferenceConfiguration.readPreferences(this);
            if (!newPrefs.language.equals(previousPrefs.language)) {
                // Restart the PC view to apply UI changes
                Intent intent = new Intent(this, PcView.class);
                intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent, null);
            }
        }
    }

    public static class SettingsFragment extends PreferenceFragment {
        private int nativeResolutionStartIndex = Integer.MAX_VALUE;
        private boolean nativeFramerateShown = false;

        private void setValue(String preferenceKey, String value) {
            ListPreference pref = (ListPreference) arbsPref(preferenceKey);

            pref.setValue(value);
        }

        private void appendPreferenceEntry(ListPreference pref, String newEntryName, String newEntryValue) {
            CharSequence[] newEntries = Arrays.copyOf(pref.getEntries(), pref.getEntries().length + 1);
            CharSequence[] newValues = Arrays.copyOf(pref.getEntryValues(), pref.getEntryValues().length + 1);

            // Add the new option
            newEntries[newEntries.length - 1] = newEntryName;
            newValues[newValues.length - 1] = newEntryValue;

            pref.setEntries(newEntries);
            pref.setEntryValues(newValues);
        }

        private void addNativeResolutionEntry(int nativeWidth, int nativeHeight, boolean insetsRemoved, boolean portrait) {
            ListPreference pref = (ListPreference) arbsPref(PreferenceConfiguration.RESOLUTION_PREF_STRING);

            String newName;

            if (insetsRemoved) {
                newName = getResources().getString(R.string.resolution_prefix_native_fullscreen);
            }
            else {
                newName = getResources().getString(R.string.resolution_prefix_native);
            }

            if (PreferenceConfiguration.isSquarishScreen(nativeWidth, nativeHeight)) {
                if (portrait) {
                    newName += " " + getResources().getString(R.string.resolution_prefix_native_portrait);
                }
                else {
                    newName += " " + getResources().getString(R.string.resolution_prefix_native_landscape);
                }
            }

            newName += " ("+nativeWidth+"x"+nativeHeight+")";

            String newValue = nativeWidth+"x"+nativeHeight;

            // Check if the native resolution is already present
            for (CharSequence value : pref.getEntryValues()) {
                if (newValue.equals(value.toString())) {
                    // It is present in the default list, so don't add it again
                    return;
                }
            }

            if (pref.getEntryValues().length < nativeResolutionStartIndex) {
                nativeResolutionStartIndex = pref.getEntryValues().length;
            }
            appendPreferenceEntry(pref, newName, newValue);
        }

        private void addNativeResolutionEntries(int nativeWidth, int nativeHeight, boolean insetsRemoved) {
            if (PreferenceConfiguration.isSquarishScreen(nativeWidth, nativeHeight)) {
                addNativeResolutionEntry(nativeHeight, nativeWidth, insetsRemoved, true);
            }
            addNativeResolutionEntry(nativeWidth, nativeHeight, insetsRemoved, false);
        }

        private void addNativeFrameRateEntry(float framerate) {
            int frameRateRounded = Math.round(framerate);
            if (frameRateRounded == 0) {
                return;
            }

            ListPreference pref = (ListPreference) arbsPref(PreferenceConfiguration.FPS_PREF_STRING);
            String fpsValue = Integer.toString(frameRateRounded);
            String fpsName = getResources().getString(R.string.resolution_prefix_native) +
                    " (" + fpsValue + " " + getResources().getString(R.string.fps_suffix_fps) + ")";

            // Check if the native frame rate is already present
            for (CharSequence value : pref.getEntryValues()) {
                if (fpsValue.equals(value.toString())) {
                    // It is present in the default list, so don't add it again
                    nativeFramerateShown = false;
                    return;
                }
            }

            appendPreferenceEntry(pref, fpsName, fpsValue);
            nativeFramerateShown = true;
        }

        private void removeValue(String preferenceKey, String value, Runnable onMatched) {
            int matchingCount = 0;

            ListPreference pref = (ListPreference) arbsPref(preferenceKey);

            // Count the number of matching entries we'll be removing
            for (CharSequence seq : pref.getEntryValues()) {
                if (seq.toString().equalsIgnoreCase(value)) {
                    matchingCount++;
                }
            }

            // Create the new arrays
            CharSequence[] entries = new CharSequence[pref.getEntries().length-matchingCount];
            CharSequence[] entryValues = new CharSequence[pref.getEntryValues().length-matchingCount];
            int outIndex = 0;
            for (int i = 0; i < pref.getEntryValues().length; i++) {
                if (pref.getEntryValues()[i].toString().equalsIgnoreCase(value)) {
                    // Skip matching values
                    continue;
                }

                entries[outIndex] = pref.getEntries()[i];
                entryValues[outIndex] = pref.getEntryValues()[i];
                outIndex++;
            }

            if (pref.getValue().equalsIgnoreCase(value)) {
                onMatched.run();
            }

            // Update the preference with the new list
            pref.setEntries(entries);
            pref.setEntryValues(entryValues);
        }

        private void resetBitrateToDefault(SharedPreferences prefs, String res, String fps) {
            if (res == null) {
                res = prefs.getString(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.DEFAULT_RESOLUTION);
            }
            if (fps == null) {
                fps = prefs.getString(PreferenceConfiguration.FPS_PREF_STRING, PreferenceConfiguration.DEFAULT_FPS);
            }

            prefs.edit()
                    .putInt(PreferenceConfiguration.BITRATE_PREF_STRING,
                            PreferenceConfiguration.getDefaultBitrate(res, fps))
                    .apply();
        }

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
            View view = super.onCreateView(inflater, container, savedInstanceState);
            UiHelper.applyStatusBarPadding(view);
            return view;
        }

        // ARBS A1-3b: show the current APEX state (NONE / PROBING n/10 / READY / UNSUPPORTED / USER_STOP)
        private void arbsRefreshApexStatus() {
            Preference p = arbsPref("arbs_apex_status");
            if (p != null) {
                p.setSummary(com.limelight.arbs.ApexHaptics.get().statusText());
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            arbsRefreshApexStatus();
        }

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);

            // ARBS A1-4b: 설정 화면을 그리기 전에 한 번 더 저장값 검증(앱 시작 때 이미 했지만 안전망)
            try {
                for (String c : com.limelight.arbs.ArbsSettings.migrate(PreferenceManager.getDefaultSharedPreferences(getActivity()))) {
                    com.limelight.arbs.ArbsLog.get(getActivity()).line(c);
                }
            } catch (RuntimeException ignored) {
            }
            addPreferencesFromResource(R.xml.preferences);
            // ARBS-A UI2: remember every option object and its XML dependency before the layout table moves them
            arbsCollectPreferences();

            // ARBS A1-1: log screen entry
            com.limelight.arbs.ArbsLog.get(getActivity());
            arbsPref("arbs_open_log").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    startActivity(new android.content.Intent(getActivity(), com.limelight.arbs.ArbsLogActivity.class));
                    return true;
                }
            });
            arbsRefreshApexStatus();
            // ARBS-A R2a: turning the update check on checks once right away (off by default, not part of restore defaults)
            Preference updateCheck = arbsPref(com.limelight.arbs.ArbsUpdateChecker.PREF_KEY);
            if (updateCheck != null) {
                updateCheck.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                    @Override
                    public boolean onPreferenceChange(Preference preference, Object newValue) {
                        if (Boolean.TRUE.equals(newValue)) com.limelight.arbs.ArbsUpdateChecker.checkNow(getActivity());
                        return true;
                    }
                });
            }
            // ARBS A1-4: [ASB 기본값으로 복원] - ARBS 출력 항목만 ASB 기준 기본값으로(APEX first/테스트/입력 진단은 그대로)
            Preference restore = arbsPref("arbs_restore_defaults");
            if (restore != null) {
                restore.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                    @Override
                    public boolean onPreferenceClick(Preference preference) {
                        String[][] lists = {{"list_arbs_apex_amp", "127"}, {"list_arbs_apex_gain", "1.0"}, {"list_arbs_curve", "asb"},
                                {"list_arbs_filter", "321"}, {"list_arbs_gate", "0"},
                                {"list_arbs_jitter_fixed", "0"}, {"list_arbs_trigger_strength", "100"}};
                        // UI2: items may be in the collapsed Advanced block (not on screen) - write the stored value too
                        SharedPreferences.Editor ed = PreferenceManager.getDefaultSharedPreferences(getActivity()).edit();
                        for (String[] kv : lists) {
                            ed.putString(kv[0], kv[1]);
                            Preference p = arbsPref(kv[0]);
                            if (p instanceof android.preference.ListPreference) ((android.preference.ListPreference) p).setValue(kv[1]);
                        }
                        ed.putBoolean("checkbox_arbs_trigger", true);
                        ed.apply();
                        Preference t = arbsPref("checkbox_arbs_trigger");
                        if (t instanceof android.preference.CheckBoxPreference) ((android.preference.CheckBoxPreference) t).setChecked(true);
                        com.limelight.arbs.ArbsLog.i("설정: 기본값으로 복원(상한 127, 이득 1.0, ASB 곡선, 필터 321, 게이트 끔, 지터 자동, 트리거 켬/100%). 다음 스트림 연결 때 적용");
                        android.widget.Toast.makeText(getActivity(), R.string.toast_arbs_restore_defaults, android.widget.Toast.LENGTH_LONG).show();
                        return true;
                    }
                });
            }
            // ARBS-A UI2 (R1): options this device cannot use are collected by key and left out of the layout
            // (no lookup by category key any more, so moving an option to another section is safe).
            PackageManager pm = getActivity().getPackageManager();

            // hide on-screen controls on non touch screen devices
            if (!pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
                arbsDeviceHidden.addAll(Arrays.asList("checkbox_show_onscreen_controls", "checkbox_vibrate_osc",
                        "checkbox_only_show_L3R3", "checkbox_show_guide_button", "seekbar_osc_opacity", "button_reset_osc"));
            }

            // Hide remote desktop mouse mode on pre-Oreo (which doesn't have pointer capture)
            // and NVIDIA SHIELD devices (which support raw mouse input in pointer capture mode)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    pm.hasSystemFeature("com.nvidia.feature.shield")) {
                arbsDeviceHidden.add("checkbox_absolute_mouse_mode");
            }

            // Hide gamepad motion sensor option when running on OSes before Android 12.
            // Support for motion, LED, battery, and other extensions were introduced in S.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                arbsDeviceHidden.add("checkbox_gamepad_motion_sensors");
            }

            // Hide gamepad motion sensor fallback option if the device has no gyro or accelerometer
            if (!pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER) &&
                    !pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_GYROSCOPE)) {
                arbsDeviceHidden.add("checkbox_gamepad_motion_fallback");
            }

            // Hide USB driver options on devices without USB host support
            // (UI2 Q1: checkbox_usb_driver itself is hidden and fixed to true by the layout table)
            if (!pm.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) {
                arbsDeviceHidden.add("checkbox_usb_bind_all");
            }

            // Remove PiP mode on devices pre-Oreo, where the feature is not available (some low RAM devices),
            // and on Fire OS where it violates the Amazon App Store guidelines for some reason.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    !pm.hasSystemFeature("android.software.picture_in_picture") ||
                    pm.hasSystemFeature("com.amazon.software.fireos")) {
                arbsDeviceHidden.add("checkbox_enable_pip");
            }

            // Remove the vibration options if the device can't vibrate
            if (!((Vibrator)getActivity().getSystemService(Context.VIBRATOR_SERVICE)).hasVibrator()) {
                arbsDeviceHidden.addAll(Arrays.asList("checkbox_vibrate_fallback", "seekbar_vibrate_fallback_strength", "checkbox_vibrate_osc"));
            }
            else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    !((Vibrator)getActivity().getSystemService(Context.VIBRATOR_SERVICE)).hasAmplitudeControl() ) {
                // Remove the vibration strength selector of the device doesn't have amplitude control
                arbsDeviceHidden.add("seekbar_vibrate_fallback_strength");
            }

            Display display = getActivity().getWindowManager().getDefaultDisplay();
            float maxSupportedFps = display.getRefreshRate();

            // Hide non-supported resolution/FPS combinations
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                int maxSupportedResW = 0;

                // Add a native resolution with any insets included for users that don't want content
                // behind the notch of their display
                boolean hasInsets = false;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    DisplayCutout cutout;

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        // Use the much nicer Display.getCutout() API on Android 10+
                        cutout = display.getCutout();
                    }
                    else {
                        // Android 9 only
                        cutout = displayCutoutP;
                    }

                    if (cutout != null) {
                        int widthInsets = cutout.getSafeInsetLeft() + cutout.getSafeInsetRight();
                        int heightInsets = cutout.getSafeInsetBottom() + cutout.getSafeInsetTop();

                        if (widthInsets != 0 || heightInsets != 0) {
                            DisplayMetrics metrics = new DisplayMetrics();
                            display.getRealMetrics(metrics);

                            int width = Math.max(metrics.widthPixels - widthInsets, metrics.heightPixels - heightInsets);
                            int height = Math.min(metrics.widthPixels - widthInsets, metrics.heightPixels - heightInsets);

                            addNativeResolutionEntries(width, height, false);
                            hasInsets = true;
                        }
                    }
                }

                // Always allow resolutions that are smaller or equal to the active
                // display resolution because decoders can report total non-sense to us.
                // For example, a p201 device reports:
                // AVC Decoder: OMX.amlogic.avc.decoder.awesome
                // HEVC Decoder: OMX.amlogic.hevc.decoder.awesome
                // AVC supported width range: 64 - 384
                // HEVC supported width range: 64 - 544
                for (Display.Mode candidate : display.getSupportedModes()) {
                    // Some devices report their dimensions in the portrait orientation
                    // where height > width. Normalize these to the conventional width > height
                    // arrangement before we process them.

                    int width = Math.max(candidate.getPhysicalWidth(), candidate.getPhysicalHeight());
                    int height = Math.min(candidate.getPhysicalWidth(), candidate.getPhysicalHeight());

                    // Some TVs report strange values here, so let's avoid native resolutions on a TV
                    // unless they report greater than 4K resolutions.
                    if (!getActivity().getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEVISION) ||
                            (width > 3840 || height > 2160)) {
                        addNativeResolutionEntries(width, height, hasInsets);
                    }

                    if ((width >= 3840 || height >= 2160) && maxSupportedResW < 3840) {
                        maxSupportedResW = 3840;
                    }
                    else if ((width >= 2560 || height >= 1440) && maxSupportedResW < 2560) {
                        maxSupportedResW = 2560;
                    }
                    else if ((width >= 1920 || height >= 1080) && maxSupportedResW < 1920) {
                        maxSupportedResW = 1920;
                    }

                    if (candidate.getRefreshRate() > maxSupportedFps) {
                        maxSupportedFps = candidate.getRefreshRate();
                    }
                }

                // This must be called to do runtime initialization before calling functions that evaluate
                // decoder lists.
                MediaCodecHelper.initialize(getContext(), GlPreferences.readPreferences(getContext()).glRenderer);

                MediaCodecInfo avcDecoder = MediaCodecHelper.findProbableSafeDecoder("video/avc", -1);
                MediaCodecInfo hevcDecoder = MediaCodecHelper.findProbableSafeDecoder("video/hevc", -1);

                if (avcDecoder != null) {
                    Range<Integer> avcWidthRange = avcDecoder.getCapabilitiesForType("video/avc").getVideoCapabilities().getSupportedWidths();

                    LimeLog.info("AVC supported width range: "+avcWidthRange.getLower()+" - "+avcWidthRange.getUpper());

                    // If 720p is not reported as supported, ignore all results from this API
                    if (avcWidthRange.contains(1280)) {
                        if (avcWidthRange.contains(3840) && maxSupportedResW < 3840) {
                            maxSupportedResW = 3840;
                        }
                        else if (avcWidthRange.contains(1920) && maxSupportedResW < 1920) {
                            maxSupportedResW = 1920;
                        }
                        else if (maxSupportedResW < 1280) {
                            maxSupportedResW = 1280;
                        }
                    }
                }

                if (hevcDecoder != null) {
                    Range<Integer> hevcWidthRange = hevcDecoder.getCapabilitiesForType("video/hevc").getVideoCapabilities().getSupportedWidths();

                    LimeLog.info("HEVC supported width range: "+hevcWidthRange.getLower()+" - "+hevcWidthRange.getUpper());

                    // If 720p is not reported as supported, ignore all results from this API
                    if (hevcWidthRange.contains(1280)) {
                        if (hevcWidthRange.contains(3840) && maxSupportedResW < 3840) {
                            maxSupportedResW = 3840;
                        }
                        else if (hevcWidthRange.contains(1920) && maxSupportedResW < 1920) {
                            maxSupportedResW = 1920;
                        }
                        else if (maxSupportedResW < 1280) {
                            maxSupportedResW = 1280;
                        }
                    }
                }

                LimeLog.info("Maximum resolution slot: "+maxSupportedResW);

                if (maxSupportedResW != 0) {
                    if (maxSupportedResW < 3840) {
                        // 4K is unsupported
                        removeValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_4K, new Runnable() {
                            @Override
                            public void run() {
                                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                                setValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1440P);
                                resetBitrateToDefault(prefs, null, null);
                            }
                        });
                    }
                    if (maxSupportedResW < 2560) {
                        // 1440p is unsupported
                        removeValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1440P, new Runnable() {
                            @Override
                            public void run() {
                                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                                setValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1080P);
                                resetBitrateToDefault(prefs, null, null);
                            }
                        });
                    }
                    if (maxSupportedResW < 1920) {
                        // 1080p is unsupported
                        removeValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1080P, new Runnable() {
                            @Override
                            public void run() {
                                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                                setValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_720P);
                                resetBitrateToDefault(prefs, null, null);
                            }
                        });
                    }
                    // Never remove 720p
                }
            }
            else {
                // We can get the true metrics via the getRealMetrics() function (unlike the lies
                // that getWidth() and getHeight() tell to us).
                DisplayMetrics metrics = new DisplayMetrics();
                display.getRealMetrics(metrics);
                int width = Math.max(metrics.widthPixels, metrics.heightPixels);
                int height = Math.min(metrics.widthPixels, metrics.heightPixels);
                addNativeResolutionEntries(width, height, false);
            }

            if (!PreferenceConfiguration.readPreferences(this.getActivity()).unlockFps) {
                // We give some extra room in case the FPS is rounded down
                if (maxSupportedFps < 118) {
                    removeValue(PreferenceConfiguration.FPS_PREF_STRING, "120", new Runnable() {
                        @Override
                        public void run() {
                            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                            setValue(PreferenceConfiguration.FPS_PREF_STRING, "90");
                            resetBitrateToDefault(prefs, null, null);
                        }
                    });
                }
                if (maxSupportedFps < 88) {
                    // 1080p is unsupported
                    removeValue(PreferenceConfiguration.FPS_PREF_STRING, "90", new Runnable() {
                        @Override
                        public void run() {
                            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                            setValue(PreferenceConfiguration.FPS_PREF_STRING, "60");
                            resetBitrateToDefault(prefs, null, null);
                        }
                    });
                }
                // Never remove 30 FPS or 60 FPS
            }
            addNativeFrameRateEntry(maxSupportedFps);

            // Android L introduces the drop duplicate behavior of releaseOutputBuffer()
            // that the unlock FPS option relies on to not massively increase latency.
            arbsPref(PreferenceConfiguration.UNLOCK_FPS_STRING).setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    // HACK: We need to let the preference change succeed before reinitializing to ensure
                    // it's reflected in the new layout.
                    final Handler h = new Handler();
                    h.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            // Ensure the activity is still open when this timeout expires
                            StreamSettings settingsActivity = (StreamSettings) SettingsFragment.this.getActivity();
                            if (settingsActivity != null) {
                                settingsActivity.reloadSettings();
                            }
                        }
                    }, 500);

                    // Allow the original preference change to take place
                    return true;
                }
            });

            // Remove HDR preference for devices below Nougat
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                LimeLog.info("Excluding HDR toggle based on OS");
                arbsDeviceHidden.add("checkbox_enable_hdr");
            }
            else {
                Display.HdrCapabilities hdrCaps = display.getHdrCapabilities();

                // We must now ensure our display is compatible with HDR10
                boolean foundHdr10 = false;
                if (hdrCaps != null) {
                    // getHdrCapabilities() returns null on Lenovo Lenovo Mirage Solo (vega), Android 8.0
                    for (int hdrType : hdrCaps.getSupportedHdrTypes()) {
                        if (hdrType == Display.HdrCapabilities.HDR_TYPE_HDR10) {
                            foundHdr10 = true;
                            break;
                        }
                    }
                }

                if (!foundHdr10) {
                    LimeLog.info("Excluding HDR toggle based on display capabilities");
                    arbsDeviceHidden.add("checkbox_enable_hdr");
                }
                else if (PreferenceConfiguration.isShieldAtvFirmwareWithBrokenHdr()) {
                    LimeLog.info("Disabling HDR toggle on old broken SHIELD TV firmware");
                    CheckBoxPreference hdrPref = (CheckBoxPreference) arbsPref("checkbox_enable_hdr");
                    hdrPref.setEnabled(false);
                    hdrPref.setChecked(false);
                    hdrPref.setSummary("Update the firmware on your NVIDIA SHIELD Android TV to enable HDR");
                }
            }

            // Add a listener to the FPS and resolution preference
            // so the bitrate can be auto-adjusted
            arbsPref(PreferenceConfiguration.RESOLUTION_PREF_STRING).setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                    String valueStr = (String) newValue;

                    // Detect if this value is the native resolution option
                    CharSequence[] values = ((ListPreference)preference).getEntryValues();
                    boolean isNativeRes = true;
                    for (int i = 0; i < values.length; i++) {
                        // Look for a match prior to the start of the native resolution entries
                        if (valueStr.equals(values[i].toString()) && i < nativeResolutionStartIndex) {
                            isNativeRes = false;
                            break;
                        }
                    }

                    // If this is native resolution, show the warning dialog
                    if (isNativeRes) {
                        Dialog.displayDialog(getActivity(),
                                getResources().getString(R.string.title_native_res_dialog),
                                getResources().getString(R.string.text_native_res_dialog),
                                false);
                    }

                    // Write the new bitrate value
                    resetBitrateToDefault(prefs, valueStr, null);

                    // Allow the original preference change to take place
                    return true;
                }
            });
            arbsPref(PreferenceConfiguration.FPS_PREF_STRING).setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                    String valueStr = (String) newValue;

                    // If this is native frame rate, show the warning dialog
                    CharSequence[] values = ((ListPreference)preference).getEntryValues();
                    if (nativeFramerateShown && values[values.length - 1].toString().equals(newValue.toString())) {
                        Dialog.displayDialog(getActivity(),
                                getResources().getString(R.string.title_native_fps_dialog),
                                getResources().getString(R.string.text_native_res_dialog),
                                false);
                    }

                    // Write the new bitrate value
                    resetBitrateToDefault(prefs, null, valueStr);

                    // Allow the original preference change to take place
                    return true;
                }
            });

            // ARBS-A UI2: shown inverted (key and stored value unchanged), then place everything by the layout table
            arbsSetupInverted();
            arbsApplyLayout();
        }

        // ---------------- ARBS-A UI2: layout table (com.limelight.arbs.ArbsSettingsLayout) ----------------

        /** Advanced block open/closed; kept for the app process so a settings reload (unlock FPS) keeps it. */
        private static boolean arbsAdvancedExpanded = false;
        /** every option from preferences.xml by key (also the ones not on screen right now) */
        private final Map<String, Preference> arbsPrefs = new LinkedHashMap<>();
        /** preferences.xml android:dependency: dependent key -> target key */
        private final Map<String, String> arbsDeps = new LinkedHashMap<>();
        /** options this device cannot use (feature checks above) */
        private final Set<String> arbsDeviceHidden = new HashSet<>();
        private Preference arbsAdvancedToggle;

        private Preference arbsPref(String key) {
            Preference p = arbsPrefs.get(key);
            return p != null ? p : findPreference(key);
        }

        private void arbsCollectPreferences() {
            PreferenceScreen screen = getPreferenceScreen();
            for (int i = 0; i < screen.getPreferenceCount(); i++) {
                Preference top = screen.getPreference(i);
                if (top instanceof PreferenceCategory) {
                    PreferenceCategory c = (PreferenceCategory) top;
                    for (int j = 0; j < c.getPreferenceCount(); j++) arbsRemember(c.getPreference(j));
                } else {
                    arbsRemember(top);
                }
            }
        }

        private void arbsRemember(Preference p) {
            if (p.getKey() == null) return;
            arbsPrefs.put(p.getKey(), p);
            if (p.getDependency() != null) arbsDeps.put(p.getKey(), p.getDependency());
        }

        private void arbsSetupInverted() {
            for (String key : ArbsSettingsLayout.DISPLAY_INVERTED) {
                Preference p = arbsPrefs.get(key);
                if (!(p instanceof CheckBoxPreference)) continue;
                final String k = key;
                // Not persisted by the widget: the listener stores the inverted value under the same key.
                p.setPersistent(false);
                p.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                    @Override
                    public boolean onPreferenceChange(Preference preference, Object newValue) {
                        PreferenceManager.getDefaultSharedPreferences(getActivity()).edit()
                                .putBoolean(k, !Boolean.TRUE.equals(newValue)).apply();
                        return true;
                    }
                });
            }
            arbsRefreshInverted();
        }

        private void arbsRefreshInverted() {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getActivity());
            for (String key : ArbsSettingsLayout.DISPLAY_INVERTED) {
                Preference p = arbsPrefs.get(key);
                if (!(p instanceof CheckBoxPreference)) continue;
                boolean stored;
                try {
                    stored = prefs.getBoolean(key, true);
                } catch (RuntimeException e) {
                    stored = true;
                }
                ((CheckBoxPreference) p).setChecked(!stored);
            }
        }

        private String arbsSectionTitle(String section) {
            int id;
            switch (section) {
                case "display": id = R.string.arbs_section_display; break;
                case "controller": id = R.string.arbs_section_controller; break;
                case "audio": id = R.string.arbs_section_audio; break;
                case "input": id = R.string.arbs_section_input; break;
                case "connection": id = R.string.arbs_section_connection; break;
                case "diagnostics": id = R.string.arbs_section_diagnostics; break;
                default: id = R.string.arbs_section_about; break;
            }
            return getString(id);
        }

        /** (Re)builds the screen from the layout table. Called at creation and when Advanced is opened or closed. */
        private void arbsApplyLayout() {
            ArbsSettingsLayout.Plan plan;
            try {
                List<ArbsSettingsLayout.Row> table = ArbsSettingsLayout.rows();
                List<String> extra = new ArrayList<>();
                for (String k : arbsPrefs.keySet()) {
                    if (ArbsSettingsLayout.row(k) == null) extra.add(k);
                }
                if (!extra.isEmpty()) table = ArbsSettingsLayout.withExtras(table, extra);
                Set<String> skip = new HashSet<>(arbsDeviceHidden);
                for (ArbsSettingsLayout.Row r : table) {
                    if (!arbsPrefs.containsKey(r.key)) skip.add(r.key);   // table row without an XML option
                }
                plan = ArbsSettingsLayout.plan(table, skip, arbsAdvancedExpanded, arbsDeps);
            } catch (RuntimeException e) {
                // Broken table: keep the plain preferences.xml layout instead of closing the app
                LimeLog.warning("ARBS settings layout table error, using preferences.xml layout: " + e);
                return;
            }

            PreferenceScreen screen = getPreferenceScreen();
            // 1. detach dependencies so moving options around never looks up a missing target
            for (String k : arbsDeps.keySet()) {
                Preference p = arbsPrefs.get(k);
                if (p == null) continue;
                p.setDependency(null);
                p.onDependencyChanged(p, false);
            }
            // 2. empty the screen (XML categories on the first call, our groups afterwards)
            for (int i = 0; i < screen.getPreferenceCount(); i++) {
                Preference top = screen.getPreference(i);
                if (top instanceof PreferenceCategory) ((PreferenceCategory) top).removeAll();
            }
            screen.removeAll();

            // 3. place by the plan
            int order = 0;
            for (ArbsSettingsLayout.Group g : plan.groups) {
                if (ArbsSettingsLayout.GROUP_TOGGLE.equals(g.kind)) {
                    if (arbsAdvancedToggle == null) {
                        arbsAdvancedToggle = new Preference(getActivity());
                        arbsAdvancedToggle.setPersistent(false);
                        arbsAdvancedToggle.setTitle(R.string.title_arbs_advanced);
                        arbsAdvancedToggle.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                            @Override
                            public boolean onPreferenceClick(Preference preference) {
                                arbsAdvancedExpanded = !arbsAdvancedExpanded;
                                arbsApplyLayout();
                                return true;
                            }
                        });
                    }
                    arbsAdvancedToggle.setSummary(arbsAdvancedExpanded ? R.string.summary_arbs_advanced_expanded
                            : R.string.summary_arbs_advanced_collapsed);
                    arbsAdvancedToggle.setOrder(order++);
                    screen.addPreference(arbsAdvancedToggle);
                    continue;
                }
                PreferenceCategory cat = new PreferenceCategory(getActivity());
                String title = arbsSectionTitle(g.section);
                if (ArbsSettingsLayout.GROUP_ADVANCED.equals(g.kind)) {
                    title = getString(R.string.arbs_advanced_section_title, title);
                }
                cat.setTitle(title);
                cat.setOrder(order++);
                screen.addPreference(cat);
                int inner = 0;
                for (String k : g.keys) {
                    Preference p = arbsPrefs.get(k);
                    if (p == null) continue;
                    p.setOrder(inner++);
                    cat.addPreference(p);
                }
            }

            // 4. dependencies again: registered when both are on screen, otherwise a fixed enabled state
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getActivity());
            for (ArbsSettingsLayout.Dep d : plan.deps.values()) {
                Preference p = arbsPrefs.get(d.key);
                Preference target = arbsPrefs.get(d.target);
                if (p == null) continue;
                if (d.register && target != null) {
                    p.setDependency(d.target);
                    continue;
                }
                boolean on;
                if (d.targetFixed != null) {
                    on = Boolean.parseBoolean(d.targetFixed);
                } else if (target instanceof CheckBoxPreference) {
                    on = ((CheckBoxPreference) target).isChecked();
                } else {
                    try {
                        on = prefs.getBoolean(d.target, true);
                    } catch (RuntimeException e) {
                        on = true;
                    }
                }
                p.onDependencyChanged(target != null ? target : p, !on);
            }
            // re-adding resets non-persisted widgets to their XML default; show the stored (inverted) value again
            arbsRefreshInverted();
            arbsRefreshApexStatus();
        }
    }
}

