/*
 * iOS theme: switches drawn like the switches of iOS.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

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
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.CompoundButton;
import android.widget.Switch;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Gives every switch of the app, its settings included, the look of the switch of iOS 26: a green pill with a wide
 * white knob, which turns into clear glass and grows while it is pressed or dragged, and stretches as it moves.
 * The design follows the LiquidToggle of Kyant's AndroidLiquidGlass (Apache License 2.0),
 * https://github.com/Kyant0/AndroidLiquidGlass, redrawn here for views.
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

    /**
     * Gives the switches of a dialog the iOS look, such as of a settings screen, which is shown in a dialog.
     * Does nothing if {@link #install(Context)} was not called.
     */
    public static void watch(@Nullable android.app.Dialog dialog) {
        if (!installed || dialog == null || dialog.getWindow() == null) return;
        try {
            watchWindow(dialog.getWindow().getDecorView());
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "iOS switches dialog failure", ex);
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
        watchWindow(activity.getWindow().getDecorView());
    }

    private static final Set<View> watchedDecors = Collections.newSetFromMap(new WeakHashMap<>());

    private static void watchWindow(View decor) {
        if (!watchedDecors.add(decor)) return;

        final long[] lastSearch = {0};
        final boolean[] scheduled = {false};
        final Runnable search = () -> {
            scheduled[0] = false;
            lastSearch[0] = System.currentTimeMillis();
            styleSwitches(decor);
        };

        final Runnable schedule = () -> {
            if (scheduled[0]) return;
            scheduled[0] = true;
            final long wait = Math.max(0,
                    SEARCH_INTERVAL_MILLISECONDS - (System.currentTimeMillis() - lastSearch[0]));
            decor.postDelayed(search, wait);
        };
        ViewTreeObserver observer = decor.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(schedule::run);
        // A scrolled list adds its rows without a layout of the window, so a scroll searches too.
        observer.addOnScrollChangedListener(schedule::run);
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
        final IosThumb thumb = new IosThumb(context, track);
        track.thumb = thumb;

        if (button instanceof Switch platformSwitch) {
            platformSwitch.setThumbTintList(null);
            platformSwitch.setTrackTintList(null);
            platformSwitch.setSwitchMinWidth(Math.round(SWITCH_WIDTH * track.density));
            platformSwitch.setThumbTextPadding(0);
            platformSwitch.setShowText(false);
            platformSwitch.setThumbDrawable(thumb);
            platformSwitch.setTrackDrawable(track);
            platformSwitch.requestLayout();
            return true;
        }

        // A switch of a library of the app, such as of AppCompat or Material.
        Method[] methods = getSwitchMethods(button.getClass());
        if (methods == null) return styleByFields(button, thumb, track);

        try {
            invoke(button, methods[SET_THUMB_TINT], (ColorStateList) null);
            invoke(button, methods[SET_TRACK_TINT], (ColorStateList) null);
            invoke(button, methods[SET_TRACK_DECORATION], (Drawable) null);
            invoke(button, methods[SET_THUMB_ICON], (Drawable) null);
            invoke(button, methods[SET_MIN_WIDTH], Math.round(SWITCH_WIDTH * track.density));
            methods[SET_THUMB].invoke(button, thumb);
            methods[SET_TRACK].invoke(button, track);
            button.requestLayout();
            return true;
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "iOS switch failure: " + button.getClass().getName(), ex);
            return false;
        }
    }

    /**
     * The fields of the thumb and the track of switch classes whose methods were renamed, such as the
     * switch of AppCompat in the app, by class, or null if a class is not such a switch.
     */
    private static final Map<Class<?>, java.lang.reflect.Field[]> switchFields = new WeakHashMap<>();

    /**
     * Gives the look to a switch of a library of the app whose methods were renamed: its thumb and track are
     * the two drawables it holds that the class of a check box or radio button does not.
     */
    private static boolean styleByFields(CompoundButton button, IosThumb thumb, IosTrack track) {
        if (button instanceof android.widget.CheckBox || button instanceof android.widget.RadioButton
                || button instanceof android.widget.ToggleButton) return false;
        try {
            java.lang.reflect.Field[] fields = getSwitchFields(button);
            if (fields == null) return false;
            Drawable oldThumb = (Drawable) fields[0].get(button);
            Drawable oldTrack = (Drawable) fields[1].get(button);
            if (oldThumb != null) oldThumb.setCallback(null);
            if (oldTrack != null) oldTrack.setCallback(null);
            fields[0].set(button, thumb);
            fields[1].set(button, track);
            thumb.setCallback(button);
            track.setCallback(button);
            thumb.setState(button.getDrawableState());
            track.setState(button.getDrawableState());
            button.requestLayout();
            button.invalidate();
            return true;
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "iOS switch fields failure: " + button.getClass().getName(), ex);
            return false;
        }
    }

    /**
     * @return The thumb and the track, or null. The track is the wider of the two drawables.
     */
    @Nullable
    private static java.lang.reflect.Field[] getSwitchFields(CompoundButton button) throws Exception {
        final Class<?> type = button.getClass();
        if (switchFields.containsKey(type)) return switchFields.get(type);

        java.util.List<java.lang.reflect.Field> drawables = new java.util.ArrayList<>();
        for (Class<?> current = type; current != null && current != CompoundButton.class;
             current = current.getSuperclass()) {
            for (java.lang.reflect.Field field : current.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                if (field.getType() != Drawable.class) continue;
                field.setAccessible(true);
                if (field.get(button) != null) drawables.add(field);
            }
        }
        java.lang.reflect.Field[] result = null;
        // A switch of AppCompat holds exactly a thumb and a track. A switch of Material can also hold
        // the icon of the thumb and the decoration of the track, which are smaller or equal.
        if (drawables.size() >= 2) {
            java.lang.reflect.Field widest = null;
            java.lang.reflect.Field narrowest = null;
            for (java.lang.reflect.Field field : drawables) {
                final int width = ((Drawable) field.get(button)).getIntrinsicWidth();
                if (widest == null || width > ((Drawable) widest.get(button)).getIntrinsicWidth()) widest = field;
                if (narrowest == null || width < ((Drawable) narrowest.get(button)).getIntrinsicWidth()) narrowest = field;
            }
            if (widest != narrowest && ((Drawable) widest.get(button)).getIntrinsicWidth()
                    > ((Drawable) narrowest.get(button)).getIntrinsicWidth()) {
                result = new java.lang.reflect.Field[]{narrowest, widest};
            }
        }
        switchFields.put(type, result);
        return result;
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

    // Sizes of the switch of iOS 26, in dp.
    /**
     * The pill.
     */
    private static final float TRACK_WIDTH = 64;
    private static final float TRACK_HEIGHT = 28;
    /**
     * The knob, a wide pill, and the room around it inside the pill.
     */
    private static final float KNOB_WIDTH = 40;
    private static final float KNOB_HEIGHT = 24;
    private static final float KNOB_INSET = 2;
    /**
     * How much the knob grows while it is pressed. The switch is wider and taller than the pill,
     * so the grown knob is not cut by the bounds of the switch.
     */
    private static final float PRESSED_SCALE = 1.5f;
    private static final float SWITCH_WIDTH = TRACK_WIDTH + KNOB_WIDTH * (PRESSED_SCALE - 1) / 2 * 2;
    private static final float SWITCH_HEIGHT = KNOB_HEIGHT * PRESSED_SCALE;
    /**
     * The width the switch moves its own thumb by, which is not the width of the knob: the switch is
     * always two thumbs wide. The knob is drawn where the place of the thumb says, see {@link IosThumb#fraction()}.
     */
    private static final float THUMB_WIDTH = SWITCH_WIDTH / 2;
    /**
     * The lens of the glass knob, in dp: how far the pill is moved at the rim, and how wide the rim is.
     */
    private static final float LENS_REFRACTION = 16;
    private static final float LENS_DEPTH = 14;

    /**
     * The pill, which fades from gray to green as the knob moves across it.
     */
    private static final class IosTrack extends Drawable {
        final float density;
        private final int onColor;
        private final int offColor;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        @Nullable
        IosThumb thumb;
        boolean enabled = true;

        IosTrack(Context context) {
            density = context.getResources().getDisplayMetrics().density;
            final boolean dark = isDark(context);
            onColor = dark ? Color.rgb(48, 209, 88) : Color.rgb(52, 199, 89);
            offColor = dark ? Color.argb(92, 120, 120, 128) : Color.argb(51, 120, 120, 120);
        }

        /**
         * @return The pill, in the middle of the bounds.
         */
        RectF pill(Rect bounds) {
            final float width = TRACK_WIDTH * density;
            final float height = TRACK_HEIGHT * density;
            final float left = bounds.exactCenterX() - width / 2;
            final float top = bounds.exactCenterY() - height / 2;
            rect.set(left, top, left + width, top + height);
            return rect;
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
            final float fraction = thumb == null ? 0 : thumb.fraction();
            paint.setColor(blend(offColor, onColor, fraction));
            if (!enabled) paint.setAlpha(paint.getAlpha() / 2);
            RectF pill = pill(getBounds());
            canvas.drawRoundRect(pill, pill.height() / 2, pill.height() / 2, paint);
        }

        private static int blend(int from, int to, float fraction) {
            return Color.argb(
                    Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * fraction),
                    Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * fraction),
                    Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * fraction),
                    Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * fraction));
        }

        @Override
        public boolean getPadding(@NonNull Rect padding) {
            padding.set(0, 0, 0, 0);
            return true;
        }

        @Override
        public int getIntrinsicWidth() {
            return Math.round(SWITCH_WIDTH * density);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round(SWITCH_HEIGHT * density);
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
     * The knob: white, and clear glass with a lit rim while it is pressed.
     */
    private static final class IosThumb extends Drawable {
        private final float density;
        private final IosTrack track;
        private final boolean dark;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerShadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF knob = new RectF();
        private final ValueAnimator pressAnimator = ValueAnimator.ofFloat(0, 1);
        private float press;
        private boolean pressed;

        /**
         * The lens of the glass knob (LiquidGlass.Lens) and the render node the pill is drawn into for it,
         * Android 13 and later. Kept as objects so the class still loads on older versions.
         */
        @Nullable
        private Object lens;
        @Nullable
        private Object node;
        private final Path knobPath = new Path();

        IosThumb(Context context, IosTrack track) {
            density = context.getResources().getDisplayMetrics().density;
            this.track = track;
            dark = isDark(context);
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(density);
            innerShadePaint.setStyle(Paint.Style.STROKE);
            innerShadePaint.setStrokeWidth(3 * density);
            pressAnimator.setDuration(220);
            pressAnimator.setInterpolator(new DecelerateInterpolator(1.5f));
            pressAnimator.addUpdateListener(animation -> {
                press = (float) animation.getAnimatedValue();
                invalidateSelf();
            });
        }

        /**
         * @return Where the switch has its thumb: 0 off, 1 on, between while it moves or is dragged.
         */
        float fraction() {
            final Rect bounds = getBounds();
            final Rect trackBounds = track.getBounds();
            final float travel = trackBounds.width() - bounds.width();
            if (travel <= 0) return 0;
            return Math.max(0, Math.min(1, (bounds.left - trackBounds.left) / travel));
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(@NonNull int[] state) {
            final boolean newPressed = hasState(state, android.R.attr.state_pressed);
            if (newPressed == pressed) return false;
            pressed = newPressed;
            pressAnimator.cancel();
            pressAnimator.setFloatValues(press, newPressed ? 1 : 0);
            pressAnimator.start();
            return true;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            final float fraction = fraction();
            RectF pill = track.pill(track.getBounds());
            final float inset = KNOB_INSET * density;
            final float width = KNOB_WIDTH * density;
            final float height = KNOB_HEIGHT * density;
            final float centerX = pill.left + inset + width / 2 + (pill.width() - 2 * inset - width) * fraction;
            final float centerY = pill.centerY();

            // Larger while pressed, and stretched while it moves across.
            final float stretch = (float) Math.sin(Math.PI * fraction) * 0.12f;
            final float scale = 1 + (PRESSED_SCALE - 1) * press;
            final float halfWidth = width / 2 * scale * (1 + stretch);
            final float halfHeight = height / 2 * scale * (1 - stretch / 2);
            knob.set(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight);
            final float radius = halfHeight;
            final int alpha = track.enabled ? 255 : 160;

            // The knob is clear glass while it is pressed, and while it moves across, as on iOS:
            // the pill under it is seen through a lens.
            final float glass = Math.max(press, (float) Math.sin(Math.PI * fraction));
            if (glass > 0.01f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && canvas.isHardwareAccelerated()) {
                drawLens(canvas, glass, radius);
            }

            // The knob turns into clear glass, and its shadow fades.
            fillPaint.setColor(Color.WHITE);
            fillPaint.setAlpha(Math.round(alpha * (1 - glass * 0.92f)));
            if (glass < 1) {
                fillPaint.setShadowLayer(4 * density, 0, density,
                        Color.argb(Math.round((dark ? 60 : 30) * (1 - glass)), 0, 0, 0));
            } else {
                fillPaint.clearShadowLayer();
            }
            canvas.drawRoundRect(knob, radius, radius, fillPaint);

            if (glass > 0) {
                final float press = glass;
                // The thickness of the glass: a soft shade inside the rim, and the rim lit from the top.
                innerShadePaint.setColor(Color.argb(Math.round(40 * press), 0, 0, 0));
                knob.inset(1.5f * density, 1.5f * density);
                canvas.drawRoundRect(knob, radius - 1.5f * density, radius - 1.5f * density, innerShadePaint);
                knob.inset(-1.5f * density, -1.5f * density);

                rimPaint.setColor(Color.argb(Math.round(230 * press), 255, 255, 255));
                knob.inset(density / 2, density / 2);
                canvas.drawRoundRect(knob, radius, radius, rimPaint);
            }
        }

        /**
         * Draws the pill under the knob through a lens, inside the knob.
         */
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private void drawLens(Canvas canvas, float glass, float radius) {
            try {
                final Rect trackBounds = track.getBounds();
                if (trackBounds.isEmpty()) return;
                LiquidGlass.Lens knobLens = lens instanceof LiquidGlass.Lens l ? l : null;
                if (knobLens == null) {
                    knobLens = new LiquidGlass.Lens(density);
                    lens = knobLens;
                }
                RenderNode pillNode = node instanceof RenderNode n ? n : null;
                if (pillNode == null) {
                    pillNode = new RenderNode("IosSwitchLens");
                    node = pillNode;
                }

                pillNode.setPosition(0, 0, trackBounds.width(), trackBounds.height());
                RecordingCanvas recording = pillNode.beginRecording(trackBounds.width(), trackBounds.height());
                try {
                    recording.translate(-trackBounds.left, -trackBounds.top);
                    track.draw(recording);
                } finally {
                    pillNode.endRecording();
                }

                // The knob in the coordinates of the node.
                RectF shape = new RectF(knob);
                shape.offset(-trackBounds.left, -trackBounds.top);
                pillNode.setRenderEffect(knobLens.effect(shape, radius,
                        LENS_REFRACTION * density * glass, LENS_DEPTH * density * glass, dark));

                knobPath.reset();
                knobPath.addRoundRect(knob, radius, radius, Path.Direction.CW);
                final int save = canvas.save();
                canvas.clipPath(knobPath);
                canvas.translate(trackBounds.left, trackBounds.top);
                canvas.drawRenderNode(pillNode);
                canvas.restoreToCount(save);
            } catch (Exception ex) {
                android.util.Log.e("Morphe", "iOS switch lens failure", ex);
            }
        }

        @Override
        public int getIntrinsicWidth() {
            return Math.round(THUMB_WIDTH * density);
        }

        @Override
        public int getIntrinsicHeight() {
            return Math.round(SWITCH_HEIGHT * density);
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
