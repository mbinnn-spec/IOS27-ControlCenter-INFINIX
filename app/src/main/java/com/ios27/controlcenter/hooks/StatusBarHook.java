package com.ios27.controlcenter.hooks;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.LinearLayout;

import com.ios27.controlcenter.prefs.ModulePrefs;
import com.ios27.controlcenter.ui.DuoStatusBarView;

import java.util.ArrayList;

/**
 * Replaces stock battery, Wi-Fi, and mobile signal icons in both the system status bar
 * (PhoneStatusBarView / KeyguardStatusBarView) and Control Center header with DuoStatusBarView.
 */
public final class StatusBarHook {

    private static final String CLS_PHONE_STATUS_BAR = "com.android.systemui.statusbar.phone.PhoneStatusBarView";
    private static final String CLS_BATTERY_METER = "com.android.systemui.battery.BatteryMeterView";
    private static final String CLS_STATUS_ICON_CONTAINER = "com.android.systemui.statusbar.phone.StatusIconContainer";

    private static final String TAG_DUO_VIEW = "ios27_duo_status_view";
    private static final int TAG_LISTENER_ATTACHED = 0x7F0F2710;

    private StatusBarHook() {
    }

    public static void install(ClassLoader cl) {
        hookPhoneStatusBarView(cl);
        hookBatteryMeterView(cl);
        hookStatusIconContainer(cl);
    }

    private static void hookPhoneStatusBarView(ClassLoader cl) {
        Class<?> cls = HookHelper.findClass(CLS_PHONE_STATUS_BAR, cl);
        if (cls == null) {
            return;
        }

        HookHelper.hookAfter(cls, "onFinishInflate", (chain, res) -> {
            if (!ModulePrefs.isEnabled() || !ModulePrefs.isDuoStatusBarEnabled()) {
                return;
            }
            ViewGroup statusBar = (ViewGroup) chain.getThisObject();
            StatusBarStateMonitor.getInstance().init(statusBar.getContext());
            injectIntoSystemStatusBar(statusBar);
        });
    }

    private static void hookBatteryMeterView(ClassLoader cl) {
        Class<?> cls = HookHelper.findClass(CLS_BATTERY_METER, cl);
        if (cls == null) {
            return;
        }

        HookHelper.hookAfter(cls, "onBatteryLevelChanged", (chain, res) -> {
            try {
                int level = (int) chain.getArg(0);
                boolean pluggedIn = (boolean) chain.getArg(1);
                boolean charging = (boolean) chain.getArg(2);
                StatusBarStateMonitor.getInstance().updateBatteryFromHook(level, pluggedIn, charging);
            } catch (Throwable ignored) {
            }
        }, int.class, boolean.class, boolean.class);

        HookHelper.hookAfter(cls, "onDarkChanged", (chain, res) -> {
            if (!ModulePrefs.isEnabled() || !ModulePrefs.isDuoStatusBarEnabled()) {
                return;
            }
            try {
                View batteryView = (View) chain.getThisObject();
                int tint = (int) chain.getArg(2);
                propagateTintToNearbyDuo(batteryView, tint);
            } catch (Throwable ignored) {
            }
        }, ArrayList.class, float.class, int.class);

        HookHelper.hookAfter(cls, "onAttachedToWindow", (chain, res) -> {
            if (!ModulePrefs.isEnabled() || !ModulePrefs.isDuoStatusBarEnabled()) {
                return;
            }
            View batteryView = (View) chain.getThisObject();
            StatusBarStateMonitor.getInstance().init(batteryView.getContext());
            if (!isInsideControlCenterHeader(batteryView) && batteryView.getParent() instanceof ViewGroup) {
                ViewGroup parent = (ViewGroup) batteryView.getParent();
                if (parent.findViewWithTag(TAG_DUO_VIEW) == null) {
                    injectIntoSystemIconsGroup(parent, batteryView);
                }
            }
        });
    }

    private static void hookStatusIconContainer(ClassLoader cl) {
        Class<?> cls = HookHelper.findClass(CLS_STATUS_ICON_CONTAINER, cl);
        if (cls == null) {
            return;
        }

        HookHelper.hookAfter(cls, "onViewAdded", (chain, res) -> {
            if (!ModulePrefs.isEnabled() || !ModulePrefs.isDuoStatusBarEnabled()) {
                return;
            }
            ViewGroup container = (ViewGroup) chain.getThisObject();
            View child = (View) chain.getArg(0);
            if (shouldHideStatusIcon(child)) {
                child.setVisibility(View.GONE);
            }
        }, View.class);
    }

    private static void injectIntoSystemStatusBar(ViewGroup statusBar) {
        View systemIcons = ControlCenterHook.findViewByIdName(statusBar, "system_icons");
        View batteryView = ControlCenterHook.findViewByIdName(statusBar, "battery");
        View statusIcons = ControlCenterHook.findViewByIdName(statusBar, "statusIcons");

        if (statusIcons instanceof ViewGroup) {
            hideReplacedIconsRecursive((ViewGroup) statusIcons);
            attachHierarchyHider((ViewGroup) statusIcons);
        }

        if (systemIcons instanceof ViewGroup) {
            injectIntoSystemIconsGroup((ViewGroup) systemIcons, batteryView);
        } else if (batteryView != null && batteryView.getParent() instanceof ViewGroup) {
            injectIntoSystemIconsGroup((ViewGroup) batteryView.getParent(), batteryView);
        }
    }

    private static void injectIntoSystemIconsGroup(ViewGroup systemIcons, View batteryView) {
        if (systemIcons == null) {
            return;
        }
        hideReplacedIconsRecursive(systemIcons);
        attachHierarchyHider(systemIcons);

        if (batteryView != null) {
            shrinkKeepAliveBattery(batteryView);
        }

        DuoStatusBarView existing = systemIcons.findViewWithTag(TAG_DUO_VIEW);
        if (existing == null) {
            DuoStatusBarView duo = new DuoStatusBarView(systemIcons.getContext(), true);
            duo.setTag(TAG_DUO_VIEW);
            duo.setIconTint(Color.WHITE);

            float density = systemIcons.getResources().getDisplayMetrics().density;
            int margin = Math.round(3f * density);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMarginStart(margin);
            lp.setMarginEnd(margin);
            duo.setLayoutParams(lp);

            int insertIdx = batteryView != null ? systemIcons.indexOfChild(batteryView) : -1;
            if (insertIdx >= 0) {
                systemIcons.addView(duo, insertIdx);
            } else {
                systemIcons.addView(duo);
            }
        }
    }

    /**
     * Called from ControlCenterHook.styleHeader() to replace battery/wifi/mobile icons
     * inside the Control Center header status strip.
     */
    public static void applyToControlCenterHeader(ViewGroup header, View statusContainer, View statusIcons, float density) {
        if (header == null || !ModulePrefs.isDuoStatusBarEnabled()) {
            return;
        }
        StatusBarStateMonitor.getInstance().init(header.getContext());

        if (statusContainer instanceof ViewGroup) {
            hideReplacedIconsRecursive((ViewGroup) statusContainer);
            attachHierarchyHider((ViewGroup) statusContainer);
        }
        if (statusIcons instanceof ViewGroup) {
            hideReplacedIconsRecursive((ViewGroup) statusIcons);
            attachHierarchyHider((ViewGroup) statusIcons);
        }

        ViewGroup targetGroup = statusIcons instanceof ViewGroup
                ? (ViewGroup) statusIcons
                : (statusContainer instanceof ViewGroup ? (ViewGroup) statusContainer : null);
        if (targetGroup == null) {
            return;
        }

        DuoStatusBarView duo = targetGroup.findViewWithTag(TAG_DUO_VIEW);
        if (duo == null) {
            duo = new DuoStatusBarView(targetGroup.getContext(), true);
            duo.setTag(TAG_DUO_VIEW);
            duo.setIconTint(Color.WHITE);
            int margin = Math.round(4f * density);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMarginStart(margin);
            lp.setMarginEnd(margin);
            duo.setLayoutParams(lp);
            targetGroup.addView(duo);
        } else {
            duo.setIconTint(Color.WHITE);
            duo.syncFromPrefsAndMonitor();
        }
    }

    private static void shrinkKeepAliveBattery(View batteryView) {
        // Keep BatteryMeterView VISIBLE at 1x1px alpha=0 so DarkIconDispatcher continues
        // calling onDarkChanged(tint) on it.
        batteryView.setAlpha(0f);
        ViewGroup.LayoutParams lp = batteryView.getLayoutParams();
        if (lp != null) {
            lp.width = 1;
            lp.height = 1;
            if (lp instanceof ViewGroup.MarginLayoutParams) {
                ((ViewGroup.MarginLayoutParams) lp).setMarginStart(0);
                ((ViewGroup.MarginLayoutParams) lp).setMarginEnd(0);
            }
            batteryView.setLayoutParams(lp);
        }
    }

    private static void propagateTintToNearbyDuo(View anchor, int tint) {
        ViewParent cur = anchor.getParent();
        for (int depth = 0; depth < 3 && cur instanceof ViewGroup; depth++) {
            ViewGroup vg = (ViewGroup) cur;
            DuoStatusBarView duo = vg.findViewWithTag(TAG_DUO_VIEW);
            if (duo != null) {
                duo.setIconTint(tint);
                return;
            }
            cur = vg.getParent();
        }
    }

    private static boolean isInsideControlCenterHeader(View view) {
        ViewParent cur = view.getParent();
        for (int depth = 0; depth < 6 && cur != null; depth++) {
            String name = cur.getClass().getName();
            if (name.contains("TrControlCenterHeader") || name.contains("TrQSContainer")) {
                return true;
            }
            cur = cur.getParent();
        }
        return false;
    }

    private static void attachHierarchyHider(ViewGroup group) {
        if (Boolean.TRUE.equals(group.getTag(TAG_LISTENER_ATTACHED))) {
            return;
        }
        group.setTag(TAG_LISTENER_ATTACHED, Boolean.TRUE);
        group.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                if (!ModulePrefs.isEnabled() || !ModulePrefs.isDuoStatusBarEnabled()) {
                    return;
                }
                if (shouldHideStatusIcon(child)) {
                    child.setVisibility(View.GONE);
                } else if (child instanceof ViewGroup) {
                    hideReplacedIconsRecursive((ViewGroup) child);
                }
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
            }
        });
    }

    private static void hideReplacedIconsRecursive(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (TAG_DUO_VIEW.equals(child.getTag())) {
                continue;
            }
            if (shouldHideStatusIcon(child)) {
                if (child.getClass().getName().endsWith("BatteryMeterView")) {
                    shrinkKeepAliveBattery(child);
                } else {
                    child.setVisibility(View.GONE);
                }
            } else if (child instanceof ViewGroup) {
                hideReplacedIconsRecursive((ViewGroup) child);
            }
        }
    }

    private static boolean shouldHideStatusIcon(View view) {
        if (view == null || TAG_DUO_VIEW.equals(view.getTag())) {
            return false;
        }
        String cls = view.getClass().getName().toLowerCase();
        if (cls.contains("wifi") || cls.contains("mobile") || cls.contains("signal") || cls.contains("batterymeter")) {
            return true;
        }
        int id = view.getId();
        if (id != View.NO_ID) {
            try {
                String entry = view.getResources().getResourceEntryName(id).toLowerCase();
                if (entry.contains("wifi") || entry.contains("mobile") || entry.contains("signal")
                        || entry.equals("battery") || entry.contains("battery_percent")) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }
}
