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
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.LayerDrawable;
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
 * The touch of the tab bar of iOS on the glass navigation bar.
 * <ul>
 * <li>Touching the bar shows a glass bubble under the finger. The views of the app never see the touch, so none
 * of their own effects (ripples, presses, bounces) is drawn: a tap clicks the button under the finger, and a long
 * press long-clicks it.</li>
 * <li>Sliding the finger along the bar moves the bubble from button to button, with a tick at each one, and the
 * button under the finger is selected when it is lifted.</li>
 * <li>The round accessory, the search button, is lit while it is touched and clicked when it is let go.</li>
 * </ul>
 * The touches are seen before the views of the window ({@link WindowTouchInterceptor}), so no view of the app is
 * patched.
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

        /**
         * @return The button shown as the round accessory, such as search, or null.
         */
        @Nullable
        default View getAccessoryTab() {
            return null;
        }

        default void setAccessoryPressed(boolean pressed) {
        }

        /**
         * @return The button under this x of the bar if the host lays the buttons out itself, or null to find it
         *         from the places of the views.
         */
        @Nullable
        default View findTabAt(float barX) {
            return null;
        }

        /**
         * @return If this point of the bar is on the round accessory, if the host lays it out itself.
         */
        default boolean isOnAccessory(float barX, float barY) {
            return false;
        }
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
     * Takes the press effects off the buttons: ripples, also inside other drawables, and press animations.
     * Called before each frame, as the app can give them back.
     */
    public static void removeRipples(@Nullable ViewGroup tabs) {
        if (tabs == null) return;
        for (int i = 0, count = tabs.getChildCount(); i < count; i++) {
            removeRipples(tabs.getChildAt(i));
        }
    }

    private static void removeRipples(View view) {
        Drawable background = view.getBackground();
        if (background != null && holdsRipple(background)) view.setBackground(null);
        Drawable foreground = view.getForeground();
        if (foreground != null && holdsRipple(foreground)) view.setForeground(null);
        if (view.getStateListAnimator() != null) view.setStateListAnimator(null);
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                removeRipples(group.getChildAt(i));
            }
        }
    }

    private static boolean holdsRipple(Drawable drawable) {
        if (drawable instanceof RippleDrawable) return true;
        if (drawable.getClass().getSimpleName().contains("Ripple")) return true;
        if (drawable instanceof LayerDrawable layers) {
            for (int i = 0, count = layers.getNumberOfLayers(); i < count; i++) {
                Drawable layer = layers.getDrawable(i);
                if (layer != null && holdsRipple(layer)) return true;
            }
            return false;
        }
        if (drawable instanceof DrawableWrapper wrapper) {
            Drawable inner = wrapper.getDrawable();
            return inner != null && holdsRipple(inner);
        }
        if (drawable instanceof DrawableContainer container
                && container.getConstantState() instanceof DrawableContainer.DrawableContainerState state) {
            for (Drawable child : state.getChildren()) {
                if (child != null && holdsRipple(child)) return true;
            }
        }
        return false;
    }

    private final Bar host;
    private final int touchSlop;
    private final long longPressTimeout;
    private final int[] barLocation = new int[2];

    private boolean tracking;
    private boolean sliding;
    private boolean onAccessory;
    private boolean longPressed;
    private float downX;
    private float downY;
    @Nullable
    private View lastTab;
    @Nullable
    private View pressedTab;

    private final Runnable longPress = this::onLongPress;

    private GlassTabSwipe(Context context, Bar host) {
        this.host = host;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        longPressTimeout = ViewConfiguration.getLongPressTimeout();
    }

    @Override
    public boolean onWindowTouchEvent(WindowTouchInterceptor source, MotionEvent event) {
        try {
            return handle(event);
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "Glass tab swipe failure", ex);
            endTouch();
            return false;
        }
    }

    private boolean handle(MotionEvent event) {
        final int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            endTouch();
            View bar = host.getBar();
            GlassCapsuleDrawable glass = host.getGlass();
            if (bar == null || glass == null || !isOnBar(bar, event)) return false;

            tracking = true;
            downX = event.getRawX();
            downY = event.getRawY();
            View accessory = host.getAccessoryTab();
            bar.getLocationOnScreen(barLocation);
            final boolean accessoryTouched = accessory != null
                    && (host.isOnAccessory(event.getRawX() - barLocation[0], event.getRawY() - barLocation[1])
                    || (host.findTabAt(0) == null && contains(accessory, event.getRawX(), event.getRawY())));
            if (accessoryTouched) {
                onAccessory = true;
                pressedTab = accessory;
                host.setAccessoryPressed(true);
                glass.invalidateSelf();
            } else {
                pressedTab = findTab(event.getRawX());
                lastTab = pressedTab;
                glass.startTouch(toBarX(bar, event.getRawX()));
            }
            bar.postDelayed(longPress, longPressTimeout);
            // The views of the app never see the touch, so they draw none of their own effects.
            return true;
        }

        if (!tracking) return false;

        View bar = host.getBar();
        GlassCapsuleDrawable glass = host.getGlass();
        if (bar == null || glass == null) {
            endTouch();
            return true;
        }

        switch (action) {
            case MotionEvent.ACTION_MOVE -> {
                final float dx = event.getRawX() - downX;
                final float dy = event.getRawY() - downY;
                if (!sliding && !longPressed && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                    bar.removeCallbacks(longPress);
                    if (!onAccessory && Math.abs(dx) > Math.abs(dy)) {
                        sliding = true;
                    } else if (onAccessory && !isOnAccessory(bar, event)) {
                        // Leaving the accessory lets it go without a click.
                        host.setAccessoryPressed(false);
                        glass.invalidateSelf();
                        pressedTab = null;
                    }
                }
                if (sliding) {
                    glass.moveTouch(toBarX(bar, event.getRawX()));
                    View tab = findTab(event.getRawX());
                    if (tab != null && tab != lastTab) {
                        lastTab = tab;
                        bar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                View target = null;
                if (!longPressed) {
                    target = sliding ? findTab(event.getRawX()) : pressedTab;
                }
                endTouch();
                if (target != null && !click(target)) target.performClick();
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
                endTouch();
                return true;
            }
            default -> {
                // A second finger.
                return true;
            }
        }
    }

    private boolean isOnAccessory(View bar, MotionEvent event) {
        bar.getLocationOnScreen(barLocation);
        if (host.isOnAccessory(event.getRawX() - barLocation[0], event.getRawY() - barLocation[1])) return true;
        return host.findTabAt(0) == null && contains(pressedTab, event.getRawX(), event.getRawY());
    }

    private void onLongPress() {
        if (!tracking || sliding || pressedTab == null) return;
        longPressed = true;
        View bar = host.getBar();
        if (bar != null) bar.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        longClick(pressedTab);
    }

    private void endTouch() {
        View bar = host.getBar();
        if (bar != null) bar.removeCallbacks(longPress);
        if (tracking) {
            GlassCapsuleDrawable glass = host.getGlass();
            if (onAccessory) {
                host.setAccessoryPressed(false);
                if (glass != null) glass.invalidateSelf();
            } else if (glass != null) {
                glass.endTouch();
            }
        }
        tracking = false;
        sliding = false;
        onAccessory = false;
        longPressed = false;
        lastTab = null;
        pressedTab = null;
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

    private static boolean longClick(View view) {
        if (view.isLongClickable() && view.performLongClick()) return true;
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                if (longClick(group.getChildAt(i))) return true;
            }
        }
        return false;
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
                && y >= bar.getPaddingTop() && y <= bar.getHeight() - bar.getPaddingBottom();
    }

    private static final int[] viewLocation = new int[2];

    private static boolean contains(@Nullable View view, float rawX, float rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        view.getLocationOnScreen(viewLocation);
        return rawX >= viewLocation[0] && rawX < viewLocation[0] + view.getWidth()
                && rawY >= viewLocation[1] && rawY < viewLocation[1] + view.getHeight();
    }

    /**
     * @return The shown button under this x, or the nearest one at the ends of the bar. The accessory is left out.
     */
    @Nullable
    private View findTab(float rawX) {
        View bar = host.getBar();
        if (bar != null) {
            View laidOut = host.findTabAt(toBarX(bar, rawX));
            if (laidOut != null) return laidOut;
        }
        ViewGroup tabs = host.getTabs();
        if (tabs == null) return null;
        View accessory = host.getAccessoryTab();

        View nearest = null;
        float nearestDistance = Float.MAX_VALUE;
        for (int i = 0, count = tabs.getChildCount(); i < count; i++) {
            View tab = tabs.getChildAt(i);
            if (tab == accessory || tab.getVisibility() != View.VISIBLE || tab.getWidth() <= 0) continue;
            tab.getLocationOnScreen(viewLocation);
            final float left = viewLocation[0];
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
