package com.ios27.controlcenter.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import com.ios27.controlcenter.hooks.StatusBarStateMonitor;
import com.ios27.controlcenter.prefs.ModulePrefs;

/**
 * Duo Status Bar unified circular indicator:
 * - Single SIM: left/right battery arc, 4 bottom signal dots, Wi-Fi + battery % (normal or inverted).
 * - Dual SIM: 4 left SIM1 dots, 4 right SIM2 dots, bottom battery arc, Wi-Fi + battery % (normal or inverted).
 */
public class DuoStatusBarView extends View implements StatusBarStateMonitor.StateListener {

    private static final int COLOR_CHARGING = 0xFF30D158;
    private static final int COLOR_LOW_BATTERY = 0xFFFF453A;

    private final Paint mArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mWifiPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mArcRect = new RectF();
    private final RectF mWifiRect = new RectF();
    private final Rect mTextBounds = new Rect();

    private boolean mAutoSync = true;
    private int mIconTint = Color.WHITE;

    private int mBatteryLevel = 74;
    private float mAnimatedBattery = 74f;
    private boolean mCharging = false;
    private boolean mWifiConnected = true;
    private int mWifiLevel = 3;
    private int mSim1Level = 4;
    private int mSim2Level = 4;

    private boolean mDualSim = false;
    private boolean mInvertCenter = false;
    private boolean mChargingColors = true;
    private int mSizeDp = 22;

    public DuoStatusBarView(Context context) {
        this(context, true);
    }

    public DuoStatusBarView(Context context, android.util.AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public DuoStatusBarView(Context context, android.util.AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mAutoSync = false;
        initPaints();
    }

    public DuoStatusBarView(Context context, boolean autoSync) {
        super(context);
        mAutoSync = autoSync;
        initPaints();
        if (mAutoSync) {
            syncFromPrefsAndMonitor();
            mAnimatedBattery = mBatteryLevel;
        }
    }

    private void initPaints() {
        mArcPaint.setStyle(Paint.Style.STROKE);
        mArcPaint.setStrokeCap(Paint.Cap.ROUND);

        mTrackPaint.setStyle(Paint.Style.STROKE);
        mTrackPaint.setStrokeCap(Paint.Cap.ROUND);

        mDotPaint.setStyle(Paint.Style.FILL);

        mTextPaint.setTextAlign(Paint.Align.CENTER);
        mTextPaint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));

        mWifiPaint.setStyle(Paint.Style.STROKE);
        mWifiPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setIconTint(int tint) {
        if (mIconTint != tint) {
            mIconTint = tint;
            invalidate();
        }
    }

    public void setPreviewConfig(int battery, boolean charging, boolean wifiConnected, int wifiLevel,
                                 int sim1Level, int sim2Level, boolean dualSim, boolean invertCenter,
                                 boolean chargingColors, int sizeDp) {
        mAutoSync = false;
        mBatteryLevel = clamp(battery, 0, 100);
        mAnimatedBattery = mBatteryLevel;
        mCharging = charging;
        mWifiConnected = wifiConnected;
        mWifiLevel = clamp(wifiLevel, 0, 4);
        mSim1Level = clamp(sim1Level, 0, 4);
        mSim2Level = clamp(sim2Level, 0, 4);
        mDualSim = dualSim;
        mInvertCenter = invertCenter;
        mChargingColors = chargingColors;
        mSizeDp = clamp(sizeDp, 16, 30);
        requestLayout();
        invalidate();
    }

    public void syncFromPrefsAndMonitor() {
        if (!mAutoSync) {
            return;
        }
        mDualSim = ModulePrefs.isDuoDualSim();
        mInvertCenter = ModulePrefs.isDuoInvertCenter();
        mChargingColors = ModulePrefs.isDuoChargingColors();
        int newSize = ModulePrefs.getDuoSizeDp();
        if (newSize != mSizeDp) {
            mSizeDp = newSize;
            requestLayout();
        }

        StatusBarStateMonitor monitor = StatusBarStateMonitor.getInstance();
        mBatteryLevel = monitor.getBatteryLevel();
        mCharging = monitor.isCharging();
        mWifiConnected = monitor.isWifiConnected();
        mWifiLevel = monitor.getWifiLevel();
        mSim1Level = monitor.getSim1Level();
        mSim2Level = monitor.getSim2Level();
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mAutoSync) {
            StatusBarStateMonitor.getInstance().init(getContext());
            StatusBarStateMonitor.getInstance().addListener(this);
            syncFromPrefsAndMonitor();
            mAnimatedBattery = mBatteryLevel;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mAutoSync) {
            StatusBarStateMonitor.getInstance().removeListener(this);
        }
        super.onDetachedFromWindow();
    }

    @Override
    public void onStateChanged() {
        syncFromPrefsAndMonitor();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float density = getResources().getDisplayMetrics().density;
        int desired = Math.round(mSizeDp * density);
        int w = resolveSize(desired, widthMeasureSpec);
        int h = resolveSize(desired, heightMeasureSpec);
        int side = Math.min(w, h);
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            side = desired;
        }
        setMeasuredDimension(side, side);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        try {
            drawContent(canvas);
        } catch (Throwable ignored) {
        }
    }

    private void drawContent(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        if (mAutoSync) {
            mDualSim = ModulePrefs.isDuoDualSim();
            mInvertCenter = ModulePrefs.isDuoInvertCenter();
            mChargingColors = ModulePrefs.isDuoChargingColors();
        }

        float size = Math.min(w, h);
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float radius = size * 0.41f;
        float stroke = Math.max(1.5f, size * 0.085f);

        // Smooth battery interpolation
        float diff = mBatteryLevel - mAnimatedBattery;
        boolean needsAnim = false;
        if (Math.abs(diff) > 0.25f) {
            mAnimatedBattery += diff * 0.22f;
            needsAnim = true;
        } else {
            mAnimatedBattery = mBatteryLevel;
        }

        int dimTint = withAlpha(mIconTint, 0.26f);
        int batteryColor = resolveBatteryColor();

        if (mCharging && mChargingColors) {
            float pulse = 0.80f + 0.20f * (float) Math.sin(SystemClock.uptimeMillis() / 360.0);
            batteryColor = withAlpha(batteryColor, pulse);
            needsAnim = true;
        }

        mArcPaint.setStrokeWidth(stroke);
        mTrackPaint.setStrokeWidth(stroke);
        mTrackPaint.setColor(dimTint);
        mArcPaint.setColor(batteryColor);
        mArcRect.set(cx - radius, cy - radius, cx + radius, cy + radius);

        if (!mDualSim) {
            drawSingleSimRing(canvas, cx, cy, radius, stroke, dimTint);
        } else {
            drawDualSimRing(canvas, cx, cy, radius, stroke, dimTint);
        }

        drawCenterAndTop(canvas, cx, cy, radius, size, dimTint, batteryColor);

        if (needsAnim) {
            postInvalidateOnAnimation();
        }
    }

    private void drawSingleSimRing(Canvas canvas, float cx, float cy, float radius, float stroke, int dimTint) {
        // Left arc: 132 deg -> 236 deg (104 deg span)
        // Right arc: 304 deg -> 408 deg (104 deg span)
        float totalSpan = 208f;
        canvas.drawArc(mArcRect, 132f, 104f, false, mTrackPaint);
        canvas.drawArc(mArcRect, 304f, 104f, false, mTrackPaint);

        float fillDeg = (clampFloat(mAnimatedBattery, 0f, 100f) / 100f) * totalSpan;
        if (fillDeg > 0.5f) {
            float leftSweep = Math.min(fillDeg, 104f);
            canvas.drawArc(mArcRect, 132f, leftSweep, false, mArcPaint);
            if (fillDeg > 104f) {
                float rightSweep = Math.min(fillDeg - 104f, 104f);
                canvas.drawArc(mArcRect, 304f, rightSweep, false, mArcPaint);
            }
        }

        // Bottom 4 signal dots (left-to-right: 116, 99, 81, 64 deg)
        float dotRadius = stroke * 0.56f;
        float[] angles = {116f, 99f, 81f, 64f};
        for (int i = 0; i < 4; i++) {
            mDotPaint.setColor(i < mSim1Level ? mIconTint : dimTint);
            drawDotAtAngle(canvas, cx, cy, radius, angles[i], dotRadius);
        }
    }

    private void drawDualSimRing(Canvas canvas, float cx, float cy, float radius, float stroke, int dimTint) {
        float dotRadius = stroke * 0.56f;

        // SIM 1: 4 dots on left arc (bottom-to-top)
        float[] leftAngles = {145f, 168f, 192f, 215f};
        for (int i = 0; i < 4; i++) {
            mDotPaint.setColor(i < mSim1Level ? mIconTint : dimTint);
            drawDotAtAngle(canvas, cx, cy, radius, leftAngles[i], dotRadius);
        }

        // SIM 2: 4 dots on right arc (bottom-to-top)
        float[] rightAngles = {35f, 12f, 348f, 325f};
        for (int i = 0; i < 4; i++) {
            mDotPaint.setColor(i < mSim2Level ? mIconTint : dimTint);
            drawDotAtAngle(canvas, cx, cy, radius, rightAngles[i], dotRadius);
        }

        // Bottom battery arc (130 deg counter-clockwise -80 deg to 50 deg)
        canvas.drawArc(mArcRect, 130f, -80f, false, mTrackPaint);
        float fillSweep = -80f * (clampFloat(mAnimatedBattery, 0f, 100f) / 100f);
        if (Math.abs(fillSweep) > 0.5f) {
            canvas.drawArc(mArcRect, 130f, fillSweep, false, mArcPaint);
        }
    }

    private void drawCenterAndTop(Canvas canvas, float cx, float cy, float radius, float size,
                                  int dimTint, int batteryColor) {
        String pctText = String.valueOf(mBatteryLevel);
        int textColor = (mCharging && mChargingColors) || (mBatteryLevel <= 15 && mChargingColors)
                ? batteryColor
                : mIconTint;
        mTextPaint.setColor(textColor);

        if (!mInvertCenter) {
            // Top: battery percentage
            float textSize = size * 0.25f;
            mTextPaint.setTextSize(textSize);
            mTextPaint.getTextBounds(pctText, 0, pctText.length(), mTextBounds);
            float topY = cy - radius * 0.72f + mTextBounds.height() * 0.35f;
            canvas.drawText(pctText, cx, topY, mTextPaint);

            // Center: Wi-Fi icon
            drawWifiIcon(canvas, cx, cy + size * 0.14f, size * 0.23f, dimTint);
        } else {
            // Top: Wi-Fi icon
            drawWifiIcon(canvas, cx, cy - radius * 0.54f, size * 0.16f, dimTint);

            // Center: battery percentage
            float textSize = size * 0.34f;
            mTextPaint.setTextSize(textSize);
            mTextPaint.getTextBounds(pctText, 0, pctText.length(), mTextBounds);
            float centerY = cy + mTextBounds.height() * 0.48f;
            canvas.drawText(pctText, cx, centerY, mTextPaint);
        }
    }

    private void drawWifiIcon(Canvas canvas, float cx, float baseY, float wifiRadius, int dimTint) {
        float stroke = Math.max(1.2f, wifiRadius * 0.19f);
        mWifiPaint.setStrokeWidth(stroke);

        int activeBars = mWifiConnected ? Math.max(1, Math.min(3, (mWifiLevel + 1) / 2 + (mWifiLevel >= 3 ? 1 : 0))) : 0;
        // Map 0..4 wifiLevel to 0..3 visual elements (dot + 2 arcs)
        if (mWifiConnected) {
            if (mWifiLevel <= 1) activeBars = 1;
            else if (mWifiLevel <= 2) activeBars = 2;
            else activeBars = 3;
        }

        // Bottom dot
        mDotPaint.setColor(activeBars >= 1 ? mIconTint : dimTint);
        canvas.drawCircle(cx, baseY - stroke * 0.35f, stroke * 0.65f, mDotPaint);

        // Middle arc
        float r1 = wifiRadius * 0.56f;
        mWifiRect.set(cx - r1, baseY - r1, cx + r1, baseY + r1);
        mWifiPaint.setColor(activeBars >= 2 ? mIconTint : dimTint);
        canvas.drawArc(mWifiRect, -135f, 90f, false, mWifiPaint);

        // Outer arc
        float r2 = wifiRadius * 0.98f;
        mWifiRect.set(cx - r2, baseY - r2, cx + r2, baseY + r2);
        mWifiPaint.setColor(activeBars >= 3 ? mIconTint : dimTint);
        canvas.drawArc(mWifiRect, -135f, 90f, false, mWifiPaint);
    }

    private void drawDotAtAngle(Canvas canvas, float cx, float cy, float radius, float angleDeg, float dotRadius) {
        double rad = Math.toRadians(angleDeg);
        float x = cx + (float) (radius * Math.cos(rad));
        float y = cy + (float) (radius * Math.sin(rad));
        canvas.drawCircle(x, y, dotRadius, mDotPaint);
    }

    private int resolveBatteryColor() {
        if (mChargingColors) {
            if (mCharging) {
                return COLOR_CHARGING;
            }
            if (mBatteryLevel <= 15) {
                return COLOR_LOW_BATTERY;
            }
        }
        return mIconTint;
    }

    private static int withAlpha(int color, float factor) {
        int a = Math.max(0, Math.min(255, Math.round(Color.alpha(color) * factor)));
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float clampFloat(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
