/*
 * iOS theme: switches drawn like the switches of iOS.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.CompoundButton;
import android.widget.Switch;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Gives every switch of the app, its settings included, the look of an iOS switch: a green pill with a white knob.
 * The switches are found in the views of each activity after each layout, so no switch of the app has to be patched.
 * Switches the app draws itself, such as with Litho in the feed, are left as they are.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class IosSwitches {

    private static boolean installed;

    /**
     * The switches already given the iOS look.
     */
    private static final Set<CompoundButton> styled = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The activities a layout listener was added to.
     */
    private static final Set<Activity> watched = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The methods of the switch classes of the libraries of the app, by class, or null if a class has none.
     */
    private static final Map<Class<?>, Method[]> switchMethods = new WeakHashMap<>();

    /**
     * Least time between two searches of the views of an activity.
     */
    private static final long SEARCH_INTERVAL_MILLISECONDS = 250;

    /**
     * Starts giving the switches of the app the iOS look. Safe to call more than once.
     */
    public static void install(Context context) {
        if (installed) return;
        installed = true;

        try {
            if (!(context.getApplicationContext() instanceof Application application)) return;

            application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {
                }

                @Override
                public void onActivityStarted(@NonNull Activity activity) {
                }

                @Override
                public void onActivityResumed(@NonNull Activity activity) {
                    watch(activity);
                }

                @Override
                public void onActivityPaused(@NonNull Activity activity) {
                }

                @Override
                public void onActivityStopped(@NonNull Activity activity) {
                }

                @Override
                public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {
                }

                @Override
                public void onActivityDestroyed(@NonNull Activity activity) {
                    watched.remove(activity);
                }
            });

            Activity activity = findActivity(context);
            if (activity != null) watch(activity);
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "iOS switches install failure", ex);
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

    private static void watch(Activity activity) {
        if (!watched.add(activity) || activity.getWindow() == null) return;

        final View decor = activity.getWindow().getDecorView();
        final long[] lastSearch = {0};
        final boolean[] scheduled = {false};
        final Runnable search = () -> {
            scheduled[0] = false;
            lastSearch[0] = System.currentTimeMillis();
            styleSwitches(decor);
        };

        decor.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                if (scheduled[0]) return;
                scheduled[0] = true;
                final long wait = Math.max(0,
                        SEARCH_INTERVAL_MILLISECONDS - (System.currentTimeMillis() - lastSearch[0]));
                decor.postDelayed(search, wait);
            }
        });
        decor.post(search);
    }

    private static void styleSwitches(View view) {
        try {
            if (view instanceof CompoundButton button) {
                if (!styled.contains(button) && style(button)) {
                    styled.add(button);
                }
                return;
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    styleSwitches(group.getChildAt(i));
                }
            }
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "iOS switches failure", ex);
        }
    }

    // Indexes of switchMethods.
    private static final int SET_THUMB = 0;
    private static final int SET_TRACK = 1;
    private static final int SET_THUMB_TINT = 2;
    private static final int SET_TRACK_TINT = 3;
    private static final int SET_MIN_WIDTH = 4;
    private static final int SET_TRACK_DECORATION = 5;
    private static final int SET_THUMB_ICON = 6;

    /**
     * @return If the button is a switch and was given the iOS look.
     */
    private static boolean style(CompoundButton button) {
        final Context context = button.getContext();
        final IosTrack track = new IosTrack(context);
        final IosThumb thumb = new IosThumb(context);

        if (button instanceof Switch platformSwitch) {
            platformSwitch.setThumbTintList(null);
            platformSwitch.setTrackTintList(null);
            platformSwitch.setSwitchMinWidth(0);
            platformSwitch.setThumbTextPadding(0);
            platformSwitch.setShowText(false);
            platformSwitch.setThumbDrawable(thumb);
            platformSwitch.setTrackDrawable(track);
            platformSwitch.requestLayout();
            return true;
        }

        // A switch of a library of the app, such as of AppCompat or Material.
        Method[] methods = getSwitchMethods(button.getClass());
        if (methods == null) return false;

        try {
            invoke(button, methods[SET_THUMB_TINT], (ColorStateList) null);
            invoke(button, methods[SET_TRACK_TINT], (ColorStateList) null);
            invoke(button, methods[SET_TRACK_DECORATION], (Drawable) null);
            invoke(button, methods[SET_THUMB_ICON], (Drawable) null);
            invoke(button, methods[SET_MIN_WIDTH], 0);
            methods[SET_THUMB].invoke(button, thumb);
            methods[SET_TRACK].invoke(button, track);
            button.requestLayout();
            return true;
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "iOS switch failure: " + button.getClass().getName(), ex);
            return false;
        }
    }

    private static void invoke(Object target, @Nullable Method method, Object argument) throws Exception {
        if (method != null) method.invoke(target, argument);
    }

    @Nullable
    private static Method[] getSwitchMethods(Class<?> type) {
        if (switchMethods.containsKey(type)) return switchMethods.get(type);

        Method[] methods = new Method[7];
        methods[SET_THUMB] = findMethod(type, "setThumbDrawable", Drawable.class);
        methods[SET_TRACK] = findMethod(type, "setTrackDrawable", Drawable.class);
        if (methods[SET_THUMB] == null || methods[SET_TRACK] == null) {
            // Not a switch, or its methods were renamed.
            methods = null;
        } else {
            methods[SET_THUMB_TINT] = findMethod(type, "setThumbTintList", ColorStateList.class);
            methods[SET_TRACK_TINT] = findMethod(type, "setTrackTintList", ColorStateList.class);
            methods[SET_MIN_WIDTH] = findMethod(type, "setSwitchMinWidth", int.class);
            methods[SET_TRACK_DECORATION] = findMethod(type, "setTrackDecorationDrawable", Drawable.class);
            methods[SET_THUMB_ICON] = findMethod(type, "setThumbIconDrawable", Drawable.class);
        }
        switchMethods.put(type, methods);
        return methods;
    }

    @Nullable
    private static Method findMethod(Class<?> type, String name, Class<?> parameter) {
        for (Class<?> current = type; current != null && current != CompoundButton.class;
             current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameter);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    private static boolean isDark(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static boolean hasState(int[] state, int attribute) {
        for (int value : state) {
            if (value == attribute) return true;
        }
        return false;
    }

    // Sizes of the iOS switch, in dp.
    private static final float TRACK_WIDTH = 51;
    private static final float TRACK_HEIGHT = 31;
    private static final float KNOB_INSET = 2;
    private static final float KNOB_RADIUS = 13;

    /**
     * The pill, green when on, which fades between its colors.
     */
    private static final class IosTrack extends Drawable {
        private final float density;
        private final int onColor;
        private final int offColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final ValueAnimator animator = ValueAnimator.ofFloat(0, 1);

        private float checkedFraction = -1;
        private boolean checked;
        private boolean enabled = true;

        IosTrack(Context context) {
            density = context.getResources().getDisplayMetrics().density;
            final boolean dark = isDark(context);
            onColor = dark ? Color.rgb(48, 209, 88) : Color.rgb(52, 199, 89);
            offColor = dark ? Color.rgb(57, 57, 61) : Color.rgb(233, 233, 234);
            animator.setDuration(200);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(animation -> invalidateSelf());
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(@NonNull int[] state) {
            final boolean newChecked = hasState(state, android.R.attr.state_checked);
            final boolean newEnabled = hasState(state, android.R.attr.state_enabled);
            boolean changed = newEnabled != enabled;
            enabled = newEnabled;
            if (checkedFraction < 0) {
                // The first state, not animated.
                checked = newChecked;
                checkedFraction = newChecked ? 1 : 0;
                return true;
            }
            if (newChecked != checked) {
                checked = newChecked;
                final float from = currentFraction();
                animator.cancel();
                animator.setFloatValues(from, newChecked ? 1 : 0);
                animator.start();
                changed = true;
            }
            return changed;
        }

        private float currentFraction() {
            if (animator.isRunning()) return (float) animator.getAnimatedValue();
            return checked ? 1 : 0;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final Rect bounds = getBounds();
            final float fraction = Math.max(0, Math.min(1, currentFraction()));
            paint.setColor(blend(offColor, onColor, fraction));
            paint.setAlpha(enabled ? 255 : 128);
            // The pill keeps the height of the iOS switch, in the middle of the bounds.
            final float height = Math.min(bounds.height(), TRACK_HEIGHT * density);
            final float top = bounds.exactCenterY() - height / 2;
            rect.set(bounds.left, top, bounds.right, top + height);
            canvas.drawRoundRect(rect, height / 2, height / 2, paint);
        }

        private static int blend(int from, int to, float fraction) {
            return Color.rgb(
                    Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * fraction),
                    Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * fraction),
                    Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * fraction));
        }

        @Override
        public boolean getPadding(@NonNull Rect padding) {
            final int inset = Math.round(KNOB_INSET * density);
            padding.set(inset, inset, inset, inset);
            return true;
        }

        @Override
        public int getIntrinsicWidth() {
            return Math.round(TRACK_WIDTH * density);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round(TRACK_HEIGHT * density);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * The white knob, with a soft shadow.
     */
    private static final class IosThumb extends Drawable {
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean enabled = true;

        IosThumb(Context context) {
            density = context.getResources().getDisplayMetrics().density;
            paint.setColor(Color.WHITE);
            paint.setShadowLayer(2.5f * density, 0, 1.5f * density, Color.argb(60, 0, 0, 0));
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(@NonNull int[] state) {
            final boolean newEnabled = hasState(state, android.R.attr.state_enabled);
            if (newEnabled == enabled) return false;
            enabled = newEnabled;
            return true;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final Rect bounds = getBounds();
            paint.setAlpha(enabled ? 255 : 160);
            canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), KNOB_RADIUS * density, paint);
        }

        /**
         * Two knobs and the insets fill the width of the track: the switch moves the knob by the rest.
         */
        @Override
        public int getIntrinsicWidth() {
            return Math.round((TRACK_WIDTH - 2 * KNOB_INSET) / 2 * density);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round(TRACK_HEIGHT * density);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private IosSwitches() {
    }
}
