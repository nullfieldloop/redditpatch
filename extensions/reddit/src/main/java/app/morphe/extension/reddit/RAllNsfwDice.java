/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * The dice on Reddit's top toolbar while a Random NSFW pick is open in Reddit (r/all can't show 18+ subreddits
 * when it isn't signed in). A tap goes back from the pick, which returns to r/all, and r/all then opens another
 * Random NSFW pick in Reddit. So picks replace each other and Back still lands on r/all.
 */
final class RAllNsfwDice {
    private static final String TAG = "redditpatch_rall_nsfw_dice";
    /** A dice tap asks r/all for a new pick when it next resumes, if that happens within this time. */
    private static final long REROLL_WINDOW_MS = 8000L;

    /** While true, Reddit's main screen shows the dice. Set when r/all opens a Random NSFW pick in Reddit. */
    private static volatile boolean active;
    private static volatile long rerollRequestedAtMs;

    private RAllNsfwDice() {}

    /** Called by r/all right before it opens a Random NSFW pick in Reddit. */
    static void onPickOpenedInReddit() {
        active = true;
    }

    /** r/all is showing again, or Reddit went back to Home: the pick is closed, so the dice goes away. */
    static void onPickClosed(Activity mainActivity) {
        active = false;
        if (mainActivity != null) remove(mainActivity);
    }

    /** True once, when r/all resumes right after a dice tap: it should open another Random NSFW pick. */
    static boolean consumeReroll() {
        long at = rerollRequestedAtMs;
        rerollRequestedAtMs = 0L;
        return at != 0L && System.currentTimeMillis() - at < REROLL_WINDOW_MS;
    }

    /** Called when Reddit's main activity resumes. */
    static void update(Activity activity) {
        if (activity == null) return;
        if (!active) {
            remove(activity);
            return;
        }
        try {
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            if (decor.findViewWithTag(TAG) != null) return;
            decor.addView(build(activity));
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllNsfwDice", t);
        }
    }

    private static void remove(Activity activity) {
        try {
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            View dice = decor.findViewWithTag(TAG);
            if (dice != null) decor.removeView(dice);
        } catch (Throwable ignored) {
        }
    }

    private static View build(Activity activity) {
        float density = activity.getResources().getDisplayMetrics().density;
        int size = Math.round(36 * density);
        ImageView dice = RAllUi.icon(activity, RAllUi.Icon.DICE, Color.WHITE);
        dice.setTag(TAG);
        int pad = Math.round(7 * density);
        dice.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xCCFF4500);
        dice.setBackground(bg);
        dice.setElevation(4 * density);
        dice.setContentDescription("Another random NSFW subreddit");
        dice.setOnClickListener(v -> reroll(activity));

        // Sits in the middle of Reddit's top toolbar row, below the status bar, clear of the back arrow on the left
        // and the action icons on the right.
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        int toolbar = Math.round(56 * density);
        lp.topMargin = statusBarHeight(activity) + (toolbar - size) / 2;
        dice.setLayoutParams(lp);
        dice.setOnApplyWindowInsetsListener((v, insets) -> {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
            p.topMargin = insets.getInsets(WindowInsets.Type.statusBars()).top + (toolbar - size) / 2;
            v.setLayoutParams(p);
            return insets;
        });
        return dice;
    }

    private static int statusBarHeight(Activity activity) {
        try {
            WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
            if (insets != null) return insets.getInsets(WindowInsets.Type.statusBars()).top;
        } catch (Throwable ignored) {
        }
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24,
            activity.getResources().getDisplayMetrics()));
    }

    /** Back out of the current pick; r/all comes back and opens the next one (see {@link #consumeReroll}). */
    private static void reroll(Activity activity) {
        rerollRequestedAtMs = System.currentTimeMillis();
        remove(activity);
        try {
            activity.onBackPressed();
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllNsfwDice", t);
        }
    }
}
