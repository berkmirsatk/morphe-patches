/*
 * iOS theme: touch and slide on the glass navigation bar.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ui.WindowTouchInterceptor;

/**
 * The touch of the tab bar of iOS on the glass navigation bar: touching the bar shows a glass bubble under the
 * finger instead of the ripple of the app, and sliding the finger along the bar moves the bubble from button to
 * button, with a tick at each one. The button under the finger is selected when it is lifted.
 * <p>
 * The touches are seen before the views of the window ({@link WindowTouchInterceptor}), so no view of the app is
 * patched. A tap is left to the app; only a slide is kept from the views, which are told the touch was cancelled.
 */
public final class GlassTabSwipe implements WindowTouchInterceptor.TouchHandler {

    /**
     * What the navigation bar of the app tells the touch.
     */
    public interface Bar {
        /**
         * @return The navigation bar, the view the glass is the background of, or null if there is none.
         */
        @Nullable
        View getBar();

        /**
         * @return The group that holds the buttons, or null.
         */
        @Nullable
        ViewGroup getTabs();

        /**
         * @return The glass of the bar, or null if the bar is not drawn as glass right now.
         */
        @Nullable
        GlassCapsuleDrawable getGlass();
    }

    private static final Set<Window> installed = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Starts the touch on the window of the bar. Safe to call more than once.
     */
    public static void install(View bar, Bar host) {
        try {
            Activity activity = findActivity(bar.getContext());
            if (activity == null) return;
            Window window = activity.getWindow();
            if (window == null || !installed.add(window)) return;

            WindowTouchInterceptor.install(window, new GlassTabSwipe(bar.getContext(), host), null);
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "Glass tab swipe install failure", ex);
        }
    }

    @Nullable
    private static Activity findActivity(Context context) {
        while (context instanceof ContextWrapper wrapper) {
            if (context instanceof Activity activity) return activity;
            context = wrapper.getBaseContext();
        }
        return null;
    }

    /**
     * Takes the ripples off the buttons, as the bubble of the glass shows the touch instead.
     */
    public static void removeRipples(@Nullable ViewGroup tabs) {
        if (tabs == null) return;
        for (int i = 0, count = tabs.getChildCount(); i < count; i++) {
            removeRipples(tabs.getChildAt(i));
        }
    }

    private static final Set<View> withoutRipples = Collections.newSetFromMap(new WeakHashMap<>());

    private static void removeRipples(View view) {
        if (!withoutRipples.contains(view)) {
            if (view.getBackground() instanceof RippleDrawable) view.setBackground(null);
            Drawable foreground = view.getForeground();
            if (foreground instanceof RippleDrawable) view.setForeground(null);
            withoutRipples.add(view);
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                removeRipples(group.getChildAt(i));
            }
        }
    }

    private final Bar host;
    private final int touchSlop;
    private final int[] barLocation = new int[2];

    private boolean tracking;
    private boolean sliding;
    private float downX;
    private float downY;
    @Nullable
    private View lastTab;

    private GlassTabSwipe(Context context, Bar host) {
        this.host = host;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean onWindowTouchEvent(WindowTouchInterceptor source, MotionEvent event) {
        try {
            return handle(source, event);
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "Glass tab swipe failure", ex);
            reset();
            return false;
        }
    }

    private boolean handle(WindowTouchInterceptor source, MotionEvent event) {
        final int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            reset();
            View bar = host.getBar();
            GlassCapsuleDrawable glass = host.getGlass();
            if (bar == null || glass == null || !isOnBar(bar, event)) return false;

            tracking = true;
            downX = event.getRawX();
            downY = event.getRawY();
            lastTab = findTab(event.getRawX());
            glass.startTouch(toBarX(bar, event.getRawX()));
            // A tap is left to the app.
            return false;
        }

        if (!tracking) return false;

        View bar = host.getBar();
        GlassCapsuleDrawable glass = host.getGlass();
        if (bar == null || glass == null) {
            reset();
            return false;
        }

        switch (action) {
            case MotionEvent.ACTION_MOVE -> {
                final float dx = event.getRawX() - downX;
                final float dy = event.getRawY() - downY;
                if (!sliding) {
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                        sliding = true;
                        // The views had the touch until now: it is cancelled for them.
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        source.dispatchToViews(cancel);
                        cancel.recycle();
                    } else if (Math.abs(dy) > touchSlop * 2) {
                        // The page is scrolled, not the bar.
                        glass.endTouch();
                        reset();
                        return false;
                    } else {
                        return false;
                    }
                }
                glass.moveTouch(toBarX(bar, event.getRawX()));
                View tab = findTab(event.getRawX());
                if (tab != null && tab != lastTab) {
                    lastTab = tab;
                    bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                final boolean wasSliding = sliding;
                View tab = wasSliding ? findTab(event.getRawX()) : null;
                glass.endTouch();
                reset();
                if (wasSliding) {
                    if (tab != null && !click(tab)) tab.performClick();
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_CANCEL -> {
                final boolean wasSliding = sliding;
                glass.endTouch();
                reset();
                return wasSliding;
            }
            default -> {
                // A second finger: the slide keeps its events.
                return sliding;
            }
        }
    }

    /**
     * Clicks the button, or the view inside it that takes the clicks.
     */
    private static boolean click(View view) {
        if (view.hasOnClickListeners()) return view.performClick();
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                if (click(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private void reset() {
        tracking = false;
        sliding = false;
        lastTab = null;
    }

    private float toBarX(View bar, float rawX) {
        bar.getLocationOnScreen(barLocation);
        return rawX - barLocation[0];
    }

    private boolean isOnBar(View bar, MotionEvent event) {
        if (!bar.isShown() || bar.getAlpha() <= 0 || bar.getWidth() <= 0) return false;
        bar.getLocationOnScreen(barLocation);
        final float x = event.getRawX() - barLocation[0];
        final float y = event.getRawY() - barLocation[1];
        // The room below the buttons is left to the system gestures.
        return x >= bar.getPaddingLeft() && x <= bar.getWidth() - bar.getPaddingRight()
                && y >= 0 && y <= bar.getHeight() - bar.getPaddingBottom();
    }

    /**
     * @return The shown button under this x, or the nearest one at the ends of the bar.
     */
    @Nullable
    private View findTab(float rawX) {
        ViewGroup tabs = host.getTabs();
        if (tabs == null) return null;

        final int[] location = new int[2];
        View nearest = null;
        float nearestDistance = Float.MAX_VALUE;
        for (int i = 0, count = tabs.getChildCount(); i < count; i++) {
            View tab = tabs.getChildAt(i);
            if (tab.getVisibility() != View.VISIBLE || tab.getWidth() <= 0) continue;
            tab.getLocationOnScreen(location);
            final float left = location[0];
            final float right = left + tab.getWidth();
            if (rawX >= left && rawX < right) return tab;
            final float distance = Math.min(Math.abs(rawX - left), Math.abs(rawX - right));
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = tab;
            }
        }
        return nearest;
    }
}
