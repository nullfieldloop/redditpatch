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
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Reserves a dedicated 40dp bottom strip below MainActivity's root content so
 * RIF quick controls (Refresh + real one-tap Incognito toggle) sit cleanly
 * without ever overlapping Reddit's base bottom navigation buttons.
 */
public final class RifBottomToolbarHelper {
    private static final String MAIN_ACTIVITY_CLASS = "com.reddit.launch.main.MainActivity";
    private static final String TOOLBAR_TAG = "redditpatch_rif_bottom_toolbar";
    private static final String ANON_BTN_TAG = "redditpatch_rif_anon_btn";
    private static final int BAR_HEIGHT_DP = 40;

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
                    attachOrRefresh(activity);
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

    private static void attachOrRefresh(Activity activity) {
        try {
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content == null) return;

            View existing = content.findViewWithTag(TOOLBAR_TAG);
            if (existing != null) {
                TextView anonBtn = existing.findViewWithTag(ANON_BTN_TAG);
                if (anonBtn != null) {
                    updateAnonButton(anonBtn);
                }
                return;
            }

            final int barHeightPx = dp(activity, BAR_HEIGHT_DP);

            // Shift MainActivity's root view up by BAR_HEIGHT_DP so our RIF bar never overlaps
            // Reddit's own bottom navigation buttons.
            final View appRoot = content.getChildCount() > 0 ? content.getChildAt(0) : null;
            if (appRoot != null && appRoot.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams rootLp = (ViewGroup.MarginLayoutParams) appRoot.getLayoutParams();
                if (rootLp.bottomMargin < barHeightPx) {
                    rootLp.bottomMargin = barHeightPx;
                    appRoot.setLayoutParams(rootLp);
                }
            }

            LinearLayout container = new LinearLayout(activity);
            container.setTag(TOOLBAR_TAG);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setBackgroundColor(Color.parseColor("#0E1113"));

            View topBorder = new View(activity);
            topBorder.setBackgroundColor(Color.parseColor("#262626"));
            container.addView(topBorder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1
            ));

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView refreshBtn = makeToolbarButton(activity, "↻  Refresh", "#D7DADC");
            refreshBtn.setContentDescription("Refresh feed");
            refreshBtn.setOnClickListener(v -> triggerPullToRefresh(activity));
            row.addView(refreshBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
            ));

            View divider = new View(activity);
            divider.setBackgroundColor(Color.parseColor("#262626"));
            row.addView(divider, new LinearLayout.LayoutParams(
                1, dp(activity, 20)
            ));

            TextView anonBtn = makeToolbarButton(activity, anonLabel(), anonColor());
            anonBtn.setTag(ANON_BTN_TAG);
            anonBtn.setContentDescription("Toggle Anonymous browsing");
            anonBtn.setOnClickListener(v -> {
                boolean switched = IncognitoQuickToggleHelper.triggerQuickToggle();
                updateAnonButton(anonBtn);
                if (!switched) {
                    Toast.makeText(
                        activity,
                        "Anonymous toggle not ready yet — retry in a moment",
                        Toast.LENGTH_SHORT
                    ).show();
                }
            });
            row.addView(anonBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
            ));

            container.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, barHeightPx - 1
            ));

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            );

            container.setOnApplyWindowInsetsListener((v, insets) -> {
                int navBottom = 0;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Insets navInsets = insets.getInsets(WindowInsets.Type.navigationBars());
                    navBottom = navInsets.bottom;
                } else {
                    navBottom = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(0, 0, 0, navBottom);
                if (appRoot != null && appRoot.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams rootLp = (ViewGroup.MarginLayoutParams) appRoot.getLayoutParams();
                    int desiredMargin = barHeightPx + navBottom;
                    if (rootLp.bottomMargin != desiredMargin) {
                        rootLp.bottomMargin = desiredMargin;
                        appRoot.setLayoutParams(rootLp);
                    }
                }
                return insets;
            });

            content.addView(container, lp);
            container.requestApplyInsets();
        } catch (Throwable t) {
            CrashLogHelper.logException("RifBottomToolbarHelper", t);
        }
    }

    private static void updateAnonButton(TextView anonBtn) {
        anonBtn.setText(anonLabel());
        anonBtn.setTextColor(Color.parseColor(anonColor()));
    }

    private static String anonLabel() {
        return IncognitoQuickToggleHelper.isIncognitoActive() ? "Anon ●" : "Anon";
    }

    private static String anonColor() {
        return IncognitoQuickToggleHelper.isIncognitoActive() ? "#FF8B60" : "#D7DADC";
    }

    private static TextView makeToolbarButton(Activity activity, String text, String hexColor) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(hexColor));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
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
