/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Attaches a compact RIF-style quick toolbar (Refresh + one-tap Incognito toggle)
 * onto MainActivity's bottom overlay so both controls are always 1 tap away.
 */
public final class RifBottomToolbarHelper {
    private static final String MAIN_ACTIVITY_CLASS = "com.reddit.launch.main.MainActivity";
    private static final String TOOLBAR_TAG = "redditpatch_rif_bottom_toolbar";

    private static volatile boolean registered = false;

    private RifBottomToolbarHelper() {}

    public static void init(Context context) {
        if (context == null || registered) return;
        Context app = context.getApplicationContext();
        if (!(app instanceof Application)) return;
        registered = true;

        ((Application) app).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                if (activity != null && MAIN_ACTIVITY_CLASS.equals(activity.getClass().getName())) {
                    attachIfNeeded(activity);
                }
            }

            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
    }

    private static void attachIfNeeded(Activity activity) {
        try {
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content == null) return;
            if (content.findViewWithTag(TOOLBAR_TAG) != null) return;

            LinearLayout bar = new LinearLayout(activity);
            bar.setTag(TOOLBAR_TAG);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            int padH = dp(activity, 10);
            int padV = dp(activity, 6);
            bar.setPadding(padH, padV, padH, padV);

            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#E61E1E1E"));
            bg.setCornerRadius(dp(activity, 20));
            bg.setStroke(dp(activity, 1), Color.parseColor("#3D3D3D"));
            bar.setBackground(bg);
            bar.setElevation(dp(activity, 6));

            TextView refreshBtn = makePillButton(activity, "↻ Refresh", "#E8E8E8");
            refreshBtn.setOnClickListener(v -> triggerPullToRefresh(activity));
            bar.addView(refreshBtn);

            View divider = new View(activity);
            divider.setBackgroundColor(Color.parseColor("#3D3D3D"));
            LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                dp(activity, 1), dp(activity, 16)
            );
            divLp.setMargins(dp(activity, 8), 0, dp(activity, 8), 0);
            bar.addView(divider, divLp);

            TextView anonBtn = makePillButton(activity, anonLabel(), anonColor());
            anonBtn.setOnClickListener(v -> {
                if (IncognitoQuickToggleHelper.triggerQuickToggle()) {
                    anonBtn.setText(anonLabel());
                    anonBtn.setTextColor(Color.parseColor(anonColor()));
                } else {
                    boolean next = !IncognitoQuickToggleHelper.isIncognitoActive();
                    if (!next) {
                        IncognitoPersistenceHelper.markExplicitExit();
                    }
                    IncognitoQuickToggleHelper.setIncognitoActive(next);
                    anonBtn.setText(anonLabel());
                    anonBtn.setTextColor(Color.parseColor(anonColor()));
                    Toast.makeText(
                        activity,
                        next ? "Anonymous mode: ON" : "Anonymous mode: OFF",
                        Toast.LENGTH_SHORT
                    ).show();
                }
            });
            bar.addView(anonBtn);

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END
            );
            lp.rightMargin = dp(activity, 14);
            lp.bottomMargin = dp(activity, 72);
            content.addView(bar, lp);
        } catch (Throwable t) {
            CrashLogHelper.logException("RifBottomToolbarHelper", t);
        }
    }

    private static String anonLabel() {
        return IncognitoQuickToggleHelper.isIncognitoActive() ? "Anon: ON" : "Anon";
    }

    private static String anonColor() {
        return IncognitoQuickToggleHelper.isIncognitoActive() ? "#FF8B60" : "#E8E8E8";
    }

    private static TextView makePillButton(Activity activity, String text, String hexColor) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(hexColor));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(activity, 4), dp(activity, 2), dp(activity, 4), dp(activity, 2));
        return tv;
    }

    /**
     * Dispatches a smooth synthetic pull-to-refresh gesture on MainActivity's decorView
     * so both Compose and legacy feeds refresh in-place without losing the current tab.
     */
    private static void triggerPullToRefresh(Activity activity) {
        try {
            View decor = activity.getWindow().getDecorView();
            if (decor == null) return;
            final float x = decor.getWidth() * 0.5f;
            final float startY = decor.getHeight() * 0.30f;
            final float endY = decor.getHeight() * 0.72f;
            final long downTime = SystemClock.uptimeMillis();

            MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, startY, 0);
            decor.dispatchTouchEvent(down);
            down.recycle();

            Handler handler = new Handler(Looper.getMainLooper());
            final int steps = 8;
            for (int i = 1; i <= steps; i++) {
                final int step = i;
                handler.postDelayed(() -> {
                    long t = SystemClock.uptimeMillis();
                    float y = startY + (endY - startY) * (step / (float) steps);
                    MotionEvent move = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_MOVE, x, y, 0);
                    decor.dispatchTouchEvent(move);
                    move.recycle();
                }, step * 20L);
            }
            handler.postDelayed(() -> {
                long t = SystemClock.uptimeMillis();
                MotionEvent up = MotionEvent.obtain(downTime, t, MotionEvent.ACTION_UP, x, endY, 0);
                decor.dispatchTouchEvent(up);
                up.recycle();
            }, (steps + 1) * 20L);
        } catch (Throwable t) {
            CrashLogHelper.logException("RifBottomToolbarHelper", t);
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()
        ));
    }
}
