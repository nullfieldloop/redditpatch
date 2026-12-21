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
import android.view.ViewParent;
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
 * <p>Every Reddit screen reports its attach and detach (hooked in BaseScreen). The dice shows while the pick's
 * subreddit screen is attached and every screen attached after it lives inside the pick's view (its feed and
 * header). A post, a warning or another subreddit opened from the pick hides it.
 *
 * <p>Views are only changed in posted runnables: a screen can detach while the decor view is drawing, and adding or
 * removing a child then crashes in ViewGroup.dispatchDraw.
 */
final class RAllNsfwDice {
    private static final String TAG = "redditpatch_rall_nsfw_dice";
    /** A dice tap asks r/all for a new pick when it next resumes, if that happens within this time. */
    private static final long REROLL_WINDOW_MS = 8000L;
    /** Reddit's subreddit screen and the feed screen it hosts. */
    private static final String SUBREDDIT_PAGER = "com.reddit.screens.pager.v2.SubredditPagerV2Screen";
    private static final String SUBREDDIT_FEED = "com.reddit.screens.listing.compose.SubredditFeedScreen";
    private static final int SIZE_DP = 32;
    /**
     * Distance from the window's right edge to the dice's right edge. Reddit's toolbar is drawn by Compose, so its
     * icons can't be measured. Its right-side icons start 152dp from the edge and move 20dp left when the toolbar
     * collapses on scroll; 180dp clears both, and leaves room for a 21-character subreddit name on the left.
     */
    private static final int END_MARGIN_DP = 180;

    /** While true, Reddit's main screen may show the dice. Set when r/all opens a Random NSFW pick in Reddit. */
    private static volatile boolean active;
    private static volatile long rerollRequestedAtMs;
    /** The first subreddit screen that attached after the pick was opened: the pick itself. */
    private static WeakReference<Object> pickScreen = new WeakReference<>(null);
    /** Attached Reddit screens with their views, oldest first. Main thread only. */
    private static final ArrayList<Entry> attached = new ArrayList<>();

    private static final class Entry {
        final WeakReference<Object> screen;
        final WeakReference<View> view;

        Entry(Object screen, View view) {
            this.screen = new WeakReference<>(screen);
            this.view = new WeakReference<>(view);
        }
    }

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
        if (mainActivity != null) refresh(mainActivity);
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
        attached.add(new Entry(screen, view));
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
        Iterator<Entry> it = attached.iterator();
        while (it.hasNext()) {
            Object s = it.next().screen.get();
            if (s == null || s == screen) it.remove();
        }
    }

    private static boolean isSubredditScreen(Object screen) {
        String name = screen.getClass().getName();
        return SUBREDDIT_PAGER.equals(name) || SUBREDDIT_FEED.equals(name);
    }

    /** True when the pick is attached and every screen attached after it is shown inside the pick's view. */
    static boolean pickOnTop() {
        Object pick = pickScreen.get();
        if (!active || pick == null) return false;
        View pickView = null;
        boolean afterPick = false;
        for (Entry e : attached) {
            Object s = e.screen.get();
            if (s == null) continue;
            if (s == pick) {
                pickView = e.view.get();
                afterPick = true;
                continue;
            }
            if (afterPick && !isInside(e.view.get(), pickView)) return false;
        }
        return afterPick;
    }

    private static boolean isInside(View view, View ancestor) {
        if (view == null || ancestor == null) return false;
        ViewParent p = view.getParent();
        while (p != null) {
            if (p == ancestor) return true;
            p = p.getParent();
        }
        return false;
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

    /** Shows or hides the dice on the next frame, never during a draw or layout pass. */
    private static void refresh(Activity activity) {
        if (activity == null) return;
        try {
            View decor = activity.getWindow().getDecorView();
            decor.post(() -> apply(activity));
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllNsfwDice", t);
        }
    }

    private static void apply(Activity activity) {
        try {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
            View dice = decor.findViewWithTag(TAG);
            boolean show = pickOnTop();
            if (!show) {
                if (dice != null) dice.setVisibility(View.GONE);
                return;
            }
            if (dice == null) {
                dice = build(activity);
                decor.addView(dice);
            }
            dice.setVisibility(View.VISIBLE);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllNsfwDice", t);
        }
    }

    private static View build(Activity activity) {
        float density = activity.getResources().getDisplayMetrics().density;
        int size = Math.round(SIZE_DP * density);
        int toolbar = Math.round(56 * density);
        ImageView dice = RAllUi.icon(activity, RAllUi.Icon.DICE, Color.WHITE);
        dice.setTag(TAG);
        int pad = Math.round(6 * density);
        dice.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xCCFF4500);
        dice.setBackground(bg);
        dice.setElevation(4 * density);
        dice.setContentDescription("Another random NSFW subreddit");
        dice.setOnClickListener(v -> reroll(activity));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        lp.topMargin = statusBarHeight(activity) + (toolbar - size) / 2;
        lp.setMarginEnd(Math.round(END_MARGIN_DP * density));
        dice.setLayoutParams(lp);
        dice.setOnApplyWindowInsetsListener((v, insets) -> {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) v.getLayoutParams();
            int top = insets.getInsets(WindowInsets.Type.statusBars()).top + (toolbar - size) / 2;
            if (p.topMargin != top) {
                p.topMargin = top;
                v.post(() -> v.setLayoutParams(p));
            }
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
        active = false;
        refresh(activity);
        try {
            activity.onBackPressed();
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllNsfwDice", t);
        }
    }
}
