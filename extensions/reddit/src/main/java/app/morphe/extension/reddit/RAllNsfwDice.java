/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;

/**
 * The dice on Reddit's top toolbar while a Random NSFW pick is open in Reddit (r/all can't show 18+ subreddits
 * when it isn't signed in). A tap goes back from the pick, which returns to r/all, and r/all then opens another
 * Random NSFW pick in Reddit. So picks replace each other and Back still lands on r/all.
 *
 * <p>Every Reddit screen reports its attach and detach (hooked in BaseScreen), so the dice knows which screen is on
 * top. It shows only while the pick's subreddit screen is on top, so posts and other subreddits opened from the
 * pick don't get it.
 */
final class RAllNsfwDice {
    private static final String TAG = "redditpatch_rall_nsfw_dice";
    /** A dice tap asks r/all for a new pick when it next resumes, if that happens within this time. */
    private static final long REROLL_WINDOW_MS = 8000L;
    /** Reddit's subreddit screen and the feed screen it hosts. */
    private static final String SUBREDDIT_PAGER = "com.reddit.screens.pager.v2.SubredditPagerV2Screen";
    private static final String SUBREDDIT_FEED = "com.reddit.screens.listing.compose.SubredditFeedScreen";
    /** Used when no toolbar icon is found: Reddit's subreddit toolbar has about 152dp of icons on the right. */
    private static final int FALLBACK_END_MARGIN_DP = 156;

    /** While true, Reddit's main screen may show the dice. Set when r/all opens a Random NSFW pick in Reddit. */
    private static volatile boolean active;
    private static volatile long rerollRequestedAtMs;
    /** The first subreddit screen that attached after the pick was opened: the pick itself. */
    private static WeakReference<Object> pickScreen = new WeakReference<>(null);
    /** Attached Reddit screens, oldest first. The last one is on top. */
    private static final ArrayList<WeakReference<Object>> attached = new ArrayList<>();

    private RAllNsfwDice() {}

    /** Called by r/all right before it opens a Random NSFW pick in Reddit. */
    static void onPickOpenedInReddit() {
        active = true;
        pickScreen = new WeakReference<>(null);
    }

    /** r/all is showing again, or Reddit went back to Home: the pick is closed, so the dice goes away. */
    static void onPickClosed(Activity mainActivity) {
        active = false;
        pickScreen = new WeakReference<>(null);
        if (mainActivity != null) remove(mainActivity);
    }

    /** True once, when r/all resumes right after a dice tap: it should open another Random NSFW pick. */
    static boolean consumeReroll() {
        long at = rerollRequestedAtMs;
        rerollRequestedAtMs = 0L;
        return at != 0L && System.currentTimeMillis() - at < REROLL_WINDOW_MS;
    }

    /** A Reddit screen attached its view. */
    static void onScreenAttached(Object screen, View view) {
        if (screen == null) return;
        forget(screen);
        attached.add(new WeakReference<>(screen));
        if (active && pickScreen.get() == null && isSubredditScreen(screen)) {
            pickScreen = new WeakReference<>(screen);
        }
        refresh(activityOf(view));
    }

    /** A Reddit screen detached its view. */
    static void onScreenDetached(Object screen, View view) {
        if (screen == null) return;
        forget(screen);
        refresh(activityOf(view));
    }

    /** Called when Reddit's main activity resumes. */
    static void update(Activity activity) {
        refresh(activity);
    }

    private static void forget(Object screen) {
        Iterator<WeakReference<Object>> it = attached.iterator();
        while (it.hasNext()) {
            Object s = it.next().get();
            if (s == null || s == screen) it.remove();
        }
    }

    private static boolean isSubredditScreen(Object screen) {
        String name = screen.getClass().getName();
        return SUBREDDIT_PAGER.equals(name) || SUBREDDIT_FEED.equals(name);
    }

    /** True when the pick, or a feed screen it hosts, is the top screen. */
    static boolean pickOnTop() {
        Object pick = pickScreen.get();
        if (!active || pick == null) return false;
        int n = attached.size();
        Object top = n > 0 ? attached.get(n - 1).get() : null;
        if (top == null) return false;
        if (top == pick) return true;
        Object below = n > 1 ? attached.get(n - 2).get() : null;
        return below == pick && isSubredditScreen(top);
    }

    private static Activity activityOf(View view) {
        if (view == null) return null;
        Context c = view.getContext();
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    private static void refresh(Activity activity) {
        if (activity == null) return;
        try {
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            if (!pickOnTop()) {
                remove(activity);
                return;
            }
            View dice = decor.findViewWithTag(TAG);
            if (dice == null) {
                dice = build(activity);
                decor.addView(dice);
            }
            // Place it after the new screen has laid out its toolbar.
            View placed = dice;
            decor.post(() -> place(activity, placed));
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
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        lp.topMargin = statusBarHeight(activity) + (Math.round(56 * density) - size) / 2;
        lp.setMarginEnd(Math.round(FALLBACK_END_MARGIN_DP * density));
        dice.setLayoutParams(lp);
        dice.setOnApplyWindowInsetsListener((v, insets) -> {
            place(activity, v);
            return insets;
        });
        return dice;
    }

    /**
     * Puts the dice in the toolbar row, just left of Reddit's leftmost icon on the right side (search), so it
     * stays clear of the subreddit name that moves into the toolbar when the feed scrolls.
     */
    private static void place(Activity activity, View dice) {
        try {
            if (dice.getParent() == null) return;
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            float density = activity.getResources().getDisplayMetrics().density;
            int size = Math.round(36 * density);
            int statusBar = statusBarHeight(activity);
            int toolbar = Math.round(56 * density);
            int width = decor.getWidth();
            int iconsLeft = leftmostToolbarIcon(decor, dice, statusBar, statusBar + toolbar, width / 2, density);
            int endMargin = iconsLeft > 0
                ? width - iconsLeft + Math.round(4 * density)
                : Math.round(FALLBACK_END_MARGIN_DP * density);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dice.getLayoutParams();
            int top = statusBar + (toolbar - size) / 2;
            if (lp.topMargin != top || lp.getMarginEnd() != endMargin) {
                lp.topMargin = top;
                lp.setMarginEnd(endMargin);
                dice.setLayoutParams(lp);
            }
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllNsfwDice", t);
        }
    }

    /** Left edge, in window pixels, of the leftmost clickable icon in the right half of the toolbar row, or -1. */
    private static int leftmostToolbarIcon(View v, View dice, int rowTop, int rowBottom, int minLeft, float density) {
        if (v == dice || !v.isShown()) return -1;
        int best = -1;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                int l = leftmostToolbarIcon(g.getChildAt(i), dice, rowTop, rowBottom, minLeft, density);
                if (l >= 0 && (best < 0 || l < best)) best = l;
            }
        }
        if (v.isClickable() && v.getWidth() >= 24 * density && v.getWidth() <= 72 * density) {
            int[] at = new int[2];
            v.getLocationInWindow(at);
            int centerY = at[1] + v.getHeight() / 2;
            if (at[0] >= minLeft && centerY > rowTop && centerY < rowBottom && (best < 0 || at[0] < best)) {
                best = at[0];
            }
        }
        return best;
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
