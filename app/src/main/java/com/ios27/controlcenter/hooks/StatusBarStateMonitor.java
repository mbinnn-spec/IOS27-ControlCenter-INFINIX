package com.ios27.controlcenter.hooks;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Monitors live battery, Wi-Fi, and cellular signal state inside SystemUI
 * using standard Android system services & broadcasts, plus optional hook updates.
 */
public final class StatusBarStateMonitor {

    public interface StateListener {
        void onStateChanged();
    }

    private static final StatusBarStateMonitor INSTANCE = new StatusBarStateMonitor();

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArraySet<StateListener> mListeners = new CopyOnWriteArraySet<>();

    private volatile boolean mInitialized = false;
    private volatile int mBatteryLevel = 100;
    private volatile boolean mCharging = false;
    private volatile boolean mWifiConnected = false;
    private volatile int mWifiLevel = 0;
    private volatile int mSimCount = 1;
    private volatile int mSim1Level = 4;
    private volatile int mSim2Level = 0;

    private Context mAppContext;
    private TelephonyCallback mSim1Callback;
    private TelephonyCallback mSim2Callback;
    private TelephonyManager mSim1Tm;
    private TelephonyManager mSim2Tm;

    private StatusBarStateMonitor() {
    }

    public static StatusBarStateMonitor getInstance() {
        return INSTANCE;
    }

    public void init(Context context) {
        if (mInitialized || context == null) {
            return;
        }
        synchronized (this) {
            if (mInitialized) {
                return;
            }
            mInitialized = true;
            mAppContext = context.getApplicationContext();
            if (mAppContext == null) {
                mAppContext = context;
            }
            registerBatteryReceiver(mAppContext);
            registerWifiMonitor(mAppContext);
            registerCellularMonitor(mAppContext);
        }
    }

    public void addListener(StateListener listener) {
        if (listener != null) {
            mListeners.add(listener);
        }
    }

    public void removeListener(StateListener listener) {
        if (listener != null) {
            mListeners.remove(listener);
        }
    }

    public int getBatteryLevel() {
        return mBatteryLevel;
    }

    public boolean isCharging() {
        return mCharging;
    }

    public boolean isWifiConnected() {
        return mWifiConnected;
    }

    public int getWifiLevel() {
        return mWifiLevel;
    }

    public int getSimCount() {
        return mSimCount;
    }

    public int getSim1Level() {
        return mSim1Level;
    }

    public int getSim2Level() {
        return mSim2Level;
    }

    public void updateBatteryFromHook(int level, boolean pluggedIn, boolean charging) {
        int clamped = Math.max(0, Math.min(100, level));
        boolean isChg = pluggedIn || charging;
        if (mBatteryLevel != clamped || mCharging != isChg) {
            mBatteryLevel = clamped;
            mCharging = isChg;
            notifyListeners();
        }
    }

    private void registerBatteryReceiver(Context ctx) {
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    try {
                        parseBatteryIntent(intent);
                    } catch (Throwable ignored) {
                    }
                }
            };
            Intent sticky;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                sticky = ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                sticky = ctx.registerReceiver(receiver, filter);
            }
            if (sticky != null) {
                parseBatteryIntent(sticky);
            }
        } catch (Throwable t) {
            HookHelper.log("DuoStatusBar battery receiver err", t);
        }
    }

    private void parseBatteryIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);

        if (level >= 0 && scale > 0) {
            int pct = Math.max(0, Math.min(100, Math.round((level * 100f) / scale)));
            boolean charging = plugged != 0
                    || status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
            if (mBatteryLevel != pct || mCharging != charging) {
                mBatteryLevel = pct;
                mCharging = charging;
                notifyListeners();
            }
        }
    }

    @SuppressLint("MissingPermission")
    private void registerWifiMonitor(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);

            if (cm != null) {
                NetworkRequest req = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .build();
                ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(Network network) {
                        try {
                            mWifiConnected = true;
                            refreshWifiLevel(cm, wm, network);
                            notifyListeners();
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                        try {
                            mWifiConnected = true;
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && caps != null) {
                                Object info = caps.getTransportInfo();
                                if (info instanceof WifiInfo) {
                                    mWifiLevel = calculateWifiBars(wm, ((WifiInfo) info).getRssi());
                                    notifyListeners();
                                    return;
                                }
                            }
                            refreshWifiLevel(cm, wm, network);
                            notifyListeners();
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public void onLost(Network network) {
                        try {
                            mWifiConnected = false;
                            mWifiLevel = 0;
                            notifyListeners();
                        } catch (Throwable ignored) {
                        }
                    }
                };
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    cm.registerNetworkCallback(req, cb, mMainHandler);
                } else {
                    cm.registerNetworkCallback(req, cb);
                }
            }

            IntentFilter wifiFilter = new IntentFilter();
            wifiFilter.addAction(WifiManager.RSSI_CHANGED_ACTION);
            wifiFilter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            wifiFilter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
            BroadcastReceiver wifiReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    refreshWifiFromManager(cm, wm);
                }
            };
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(wifiReceiver, wifiFilter, Context.RECEIVER_EXPORTED);
            } else {
                ctx.registerReceiver(wifiReceiver, wifiFilter);
            }

            refreshWifiFromManager(cm, wm);
        } catch (Throwable t) {
            HookHelper.log("DuoStatusBar wifi monitor err", t);
        }
    }

    @SuppressLint("MissingPermission")
    private void refreshWifiLevel(ConnectivityManager cm, WifiManager wm, Network network) {
        try {
            if (wm != null) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null && info.getNetworkId() != -1) {
                    mWifiConnected = true;
                    mWifiLevel = calculateWifiBars(wm, info.getRssi());
                    return;
                }
            }
            if (cm != null && network != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    mWifiConnected = true;
                    if (mWifiLevel == 0) {
                        mWifiLevel = 3;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void refreshWifiFromManager(ConnectivityManager cm, WifiManager wm) {
        try {
            boolean connected = false;
            int level = 0;
            if (cm != null) {
                Network active = cm.getActiveNetwork();
                if (active != null) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                    if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        connected = true;
                    }
                }
            }
            if (wm != null && wm.isWifiEnabled()) {
                WifiInfo info = wm.getConnectionInfo();
                if (info != null && info.getNetworkId() != -1) {
                    connected = true;
                    level = calculateWifiBars(wm, info.getRssi());
                }
            }
            if (mWifiConnected != connected || mWifiLevel != level) {
                mWifiConnected = connected;
                mWifiLevel = level;
                notifyListeners();
            }
        } catch (Throwable ignored) {
        }
    }

    private static int calculateWifiBars(WifiManager wm, int rssi) {
        if (rssi <= -127) {
            return 0;
        }
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int max = wm.getMaxSignalLevel();
            if (max > 0) {
                int lv = wm.calculateSignalLevel(rssi);
                return Math.max(0, Math.min(4, Math.round((lv * 4f) / max)));
            }
        }
        return Math.max(0, Math.min(4, WifiManager.calculateSignalLevel(rssi, 5)));
    }

    @SuppressLint("MissingPermission")
    private void registerCellularMonitor(Context ctx) {
        try {
            SubscriptionManager sm = (SubscriptionManager) ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            TelephonyManager baseTm = (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
            if (baseTm == null) {
                return;
            }

            Runnable refreshSubs = () -> updateSubscriptions(ctx, sm, baseTm);
            refreshSubs.run();

            if (sm != null) {
                sm.addOnSubscriptionsChangedListener(ctx.getMainExecutor(), new SubscriptionManager.OnSubscriptionsChangedListener() {
                    @Override
                    public void onSubscriptionsChanged() {
                        refreshSubs.run();
                    }
                });
            }
        } catch (Throwable t) {
            HookHelper.log("DuoStatusBar cellular monitor err", t);
        }
    }

    @SuppressLint("MissingPermission")
    private void updateSubscriptions(Context ctx, SubscriptionManager sm, TelephonyManager baseTm) {
        try {
            unregisterTelephonyCallbacks();
            List<SubscriptionInfo> subs = sm != null ? sm.getActiveSubscriptionInfoList() : null;
            if (subs == null || subs.isEmpty()) {
                mSimCount = 1;
                registerSlotCallback(ctx, baseTm, 0);
                return;
            }

            mSimCount = Math.min(2, subs.size());
            for (int i = 0; i < mSimCount; i++) {
                SubscriptionInfo info = subs.get(i);
                TelephonyManager slotTm = baseTm.createForSubscriptionId(info.getSubscriptionId());
                registerSlotCallback(ctx, slotTm, i);
            }
            notifyListeners();
        } catch (Throwable ignored) {
        }
    }

    @SuppressLint("MissingPermission")
    private void registerSlotCallback(Context ctx, TelephonyManager tm, int slotIndex) {
        if (tm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return;
        }
        try {
            SignalStrength current = tm.getSignalStrength();
            if (current != null) {
                int lv = Math.max(0, Math.min(4, current.getLevel()));
                if (slotIndex == 0) {
                    mSim1Level = lv;
                } else {
                    mSim2Level = lv;
                }
            }

            class SlotCb extends TelephonyCallback implements TelephonyCallback.SignalStrengthsListener {
                @Override
                public void onSignalStrengthsChanged(SignalStrength signalStrength) {
                    int lv = signalStrength != null ? Math.max(0, Math.min(4, signalStrength.getLevel())) : 0;
                    if (slotIndex == 0) {
                        if (mSim1Level != lv) {
                            mSim1Level = lv;
                            notifyListeners();
                        }
                    } else {
                        if (mSim2Level != lv) {
                            mSim2Level = lv;
                            notifyListeners();
                        }
                    }
                }
            }

            SlotCb cb = new SlotCb();
            tm.registerTelephonyCallback(ctx.getMainExecutor(), cb);
            if (slotIndex == 0) {
                mSim1Tm = tm;
                mSim1Callback = cb;
            } else {
                mSim2Tm = tm;
                mSim2Callback = cb;
            }
        } catch (Throwable ignored) {
        }
    }

    private void unregisterTelephonyCallbacks() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (mSim1Tm != null && mSim1Callback != null) {
                    mSim1Tm.unregisterTelephonyCallback(mSim1Callback);
                }
            } catch (Throwable ignored) {
            }
            try {
                if (mSim2Tm != null && mSim2Callback != null) {
                    mSim2Tm.unregisterTelephonyCallback(mSim2Callback);
                }
            } catch (Throwable ignored) {
            }
        }
        mSim1Tm = null;
        mSim1Callback = null;
        mSim2Tm = null;
        mSim2Callback = null;
    }

    private void notifyListeners() {
        mMainHandler.post(() -> {
            for (StateListener listener : mListeners) {
                try {
                    listener.onStateChanged();
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
