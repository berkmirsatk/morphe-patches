/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4338
 * https://github.com/MorpheApp/morphe-patches/pull/4621
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.LiquidGlass;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Draws a navigation bar or a miniplayer as a floating, rounded, translucent capsule, shared by the apps.
 * <p>
 * No extra copy of the content behind the bar is made. If the app draws its own blurred background,
 * that background is kept and clipped to the capsule. The frosted look otherwise comes from a tinted fill,
 * a soft gradient, a rim lit from outside, a dark line inside it and a shadow, all drawn by this drawable,
 * which is set as the background of the navigation bar. Everything outside the capsule is left transparent.
 * The selected button has a rounded indicator, which moves to the next selected button.
 */
@SuppressWarnings("deprecation")
public final class GlassCapsuleDrawable extends Drawable {

    /**
     * What the app tells the drawable.
     */
    public interface Host {
        /**
         * Sets where the capsule is drawn.
         *
         * @param bounds  The bounds of the drawable, the size of the navigation bar.
         * @param capsule Set to the capsule.
         */
        void getCapsule(Rect bounds, RectF capsule);

        /**
         * @return The view of the selected button, or null if none.
         */
        @Nullable
        View getSelectedTabView();

        /**
         * @return If the bar is over a player that is always dark, whatever the app theme,
         *         such as the Shorts player. The bar then keeps the color the app gives it there,
         *         or black, around the capsule.
         */
        default boolean isOverDarkPlayer() {
            return false;
        }

        /**
         * @return If the capsule is drawn over a playing video, such as a miniplayer that shows the video
         *         behind its controls. The capsule then has the colors it has over a dark player,
         *         but nothing is drawn around it.
         */
        default boolean isOverVideo() {
            return false;
        }

        /**
         * Draws what is behind the bar, such as blurred, if the app does not give the bar a blurred
         * background. The canvas is clipped to the capsule, and the fill of the glass is drawn over it.
         */
        default void drawBackdrop(Canvas canvas) {
        }

        /**
         * @return If {@link #drawBackdrop(Canvas)} is drawn even if the app gives the bar a blurred background,
         *         such as with the iOS theme, whose lens needs the content behind the bar.
         */
        default boolean prefersOwnBackdrop() {
            return false;
        }

        /**
         * A second, round piece of the same glass beside the capsule, such as the search button of the tab bar
         * of iOS. Called right after {@link #getCapsule(Rect, RectF)}.
         *
         * @return If there is one, set to out.
         */
        default boolean getAccessory(RectF capsule, RectF out) {
            return false;
        }

        /**
         * @return If the accessory is being touched, so it is drawn lit.
         */
        default boolean isAccessoryPressed() {
            return false;
        }

        /**
         * @return If the host lays the buttons out itself, set to the place of the selected button.
         */
        default boolean getSelectedSlot(RectF out) {
            return false;
        }

        /**
         * @return The corner radius of the capsule, by default half its height.
         */
        default float getCornerRadius(RectF capsule) {
            return capsule.height() / 2;
        }
    }

    private static final int STYLE_UNKNOWN = -1;
    private static final int STYLE_LIGHT = 0;
    private static final int STYLE_DARK = 1;
    private static final int STYLE_DARK_PLAYER = 2;

    private static final int SHADOW_LAYERS = 3;

    private static final long INDICATOR_ANIMATION_MILLISECONDS = 200;

    private static final int INDICATOR_INSET = Dim.dp4;
    private static final int INDICATOR_MAX_WIDTH = Dim.dp(96);
    private static final float STROKE_WIDTH = Dim.dp1;
    /**
     * The rim of the capsule, lit from outside, and the dark line inside it, which give the glass its thickness.
     */
    private static final float RIM_WIDTH = Dim.dp(1.5f);
    private static final float BEVEL_WIDTH = Dim.dp1;

    /**
     * The view the drawable is the background of.
     */
    private final View view;
    private final Host host;

    /**
     * How opaque the glass is: 1 keeps the default alphas, 0 is fully clear, 2 doubles them.
     */
    private float opacityScale;

    /**
     * If the glass is tinted white with the dark theme.
     */
    private boolean lightTint;

    /**
     * How bright the rim is: 1 keeps the default alphas, 0 draws no rim, 2 doubles them.
     */
    private float rimScale;

    /**
     * The color the glass is tinted with, such as of the album art, or 0 for the colors of the theme.
     */
    @ColorInt
    private int tintColor;

    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bevelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF capsule = new RectF();
    private final Path capsulePath = new Path();
    private final RectF accessory = new RectF();
    private boolean hasAccessory;
    private final Path accessoryPath = new Path();

    /**
     * The blurred background of the app, drawn inside the capsule, or null if the app
     * gave the bar a plain color.
     */
    @Nullable
    private Drawable appBackground;

    /**
     * The plain color the app gave the bar over a dark player, such as the theme color of the navigation bar
     * of the Shorts player, drawn around the capsule there, or 0 if the app gave none yet.
     */
    @ColorInt
    private int darkPlayerBarColor;

    /**
     * If drawing the background of the app failed, so it is no longer drawn.
     */
    private static boolean appBackgroundFailed;

    private final Drawable.Callback appBackgroundCallback = new Drawable.Callback() {
        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }
    };
    private final RectF scratch = new RectF();

    private int style = STYLE_UNKNOWN;
    private int shadowAlpha;
    @ColorInt
    private int sheenTopColor;
    @ColorInt
    private int strokeTopColor;
    @ColorInt
    private int strokeBottomColor;
    /**
     * The rim is brightest at the rounded ends of the capsule, where the light hits the edge.
     */
    @ColorInt
    private int rimEndColor;
    @ColorInt
    private int rimMiddleColor;

    /**
     * The edges of the capsule the gradients were made for.
     */
    private float shaderTop = Float.NaN;
    private float shaderBottom = Float.NaN;
    private float shaderLeft = Float.NaN;
    private float shaderRight = Float.NaN;

    @ColorInt
    private int fillColor;
    /**
     * There is no fill over the blurred background of the app, which has its own tint.
     */
    private boolean fillOverBlur;

    private final ValueAnimator indicatorAnimator = ValueAnimator.ofFloat(0, 1);
    private float animationFromLeft;
    private float animationFromRight;
    private boolean animationFromValid;

    /**
     * The horizontal edges of the selected tab indicator in the last frame.
     */
    /**
     * The touch of the iOS theme: while a finger is on the bar, the indicator is a larger glass bubble
     * under the finger, which follows it when it slides along the bar. See {@link GlassTabSwipe}.
     */
    private boolean touchActive;
    private float touchX;
    private final ValueAnimator pressAnimator = ValueAnimator.ofFloat(0, 1);
    private float pressValue;
    private final Paint bubbleRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final float BUBBLE_GROWTH = Dim.dp(10);
    /**
     * How far the bubble reaches out of the top and the bottom of the capsule, as on iOS. The host leaves room
     * above the capsule for it.
     */
    public static final float BUBBLE_OVERFLOW = Dim.dp(8);
    private final Path bubblePath = new Path();
    private static final long PRESS_ANIMATION_MILLISECONDS = 160;

    private float lastIndicatorLeft;
    private float lastIndicatorRight;
    private boolean lastIndicatorValid;

    /**
     * @param view         The view the drawable is set as the background of.
     * @param opacityScale How opaque the glass is: 1 keeps the default alphas, 0 is fully clear, 2 doubles them.
     */
    public GlassCapsuleDrawable(View view, Host host, float opacityScale) {
        this(view, host, opacityScale, false);
    }

    /**
     * @param lightTint If the glass is tinted white with the dark theme, a lighter and clearer glass,
     *                  instead of with a lighter shade of the background.
     */
    public GlassCapsuleDrawable(View view, Host host, float opacityScale, boolean lightTint) {
        this(view, host, opacityScale, lightTint, 1);
    }

    /**
     * @param rimScale How bright the rim is: 1 keeps the default alphas, 0 draws no rim, 2 doubles them.
     */
    public GlassCapsuleDrawable(View view, Host host, float opacityScale, boolean lightTint, float rimScale) {
        this.view = view;
        this.host = host;
        this.opacityScale = opacityScale;
        this.lightTint = lightTint;
        this.rimScale = rimScale;

        fillPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(Color.BLACK);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(STROKE_WIDTH);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(RIM_WIDTH);
        bevelPaint.setStyle(Paint.Style.STROKE);
        bevelPaint.setStrokeWidth(BEVEL_WIDTH);
        indicatorPaint.setStyle(Paint.Style.FILL);

        indicatorAnimator.setDuration(INDICATOR_ANIMATION_MILLISECONDS);
        indicatorAnimator.setInterpolator(new DecelerateInterpolator());
        indicatorAnimator.addUpdateListener(animation -> invalidateSelf());

        pressAnimator.setDuration(PRESS_ANIMATION_MILLISECONDS);
        pressAnimator.setInterpolator(new DecelerateInterpolator());
        pressAnimator.addUpdateListener(animation -> {
            pressValue = (float) animation.getAnimatedValue();
            invalidateSelf();
        });
        bubbleRimPaint.setStyle(Paint.Style.STROKE);
        bubbleRimPaint.setStrokeWidth(Dim.dp1);
        bubbleFillPaint.setStyle(Paint.Style.FILL);

        updateStyle();
    }

    /**
     * @return The alpha scaled by the opacity, at most fully opaque.
     */
    public static float scaledAlpha(float alpha, float opacityScale) {
        return Math.max(0, Math.min(1, alpha * opacityScale));
    }

    private float scaledAlpha(float alpha) {
        return scaledAlpha(alpha, opacityScale);
    }

    @ColorInt
    private static int withAlpha(@ColorInt int color, float alpha) {
        return (color & 0x00FFFFFF) | (Math.round(Math.max(0, Math.min(1, alpha)) * 255) << 24);
    }

    @ColorInt
    private static int blend(@ColorInt int from, float fraction) {
        final float inverse = 1 - fraction;
        return Color.rgb(
                Math.round(Color.red(from) * inverse + Color.red(Color.WHITE) * fraction),
                Math.round(Color.green(from) * inverse + Color.green(Color.WHITE) * fraction),
                Math.round(Color.blue(from) * inverse + Color.blue(Color.WHITE) * fraction)
        );
    }

    /**
     * Makes a color vivid and bright enough to tint the glass, so a dark or dull color of an album art
     * still gives a clear tint.
     */
    @ColorInt
    public static int toTintColor(@ColorInt int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        if (hsv[1] > 0.06f) {
            hsv[1] = Math.max(0.48f, Math.min(0.88f, hsv[1] * 1.3f));
            hsv[2] = Math.max(0.58f, Math.min(0.88f, hsv[2] * 1.4f));
        } else {
            // Gray stays gray.
            hsv[2] = Math.max(0.50f, Math.min(0.80f, hsv[2]));
        }
        return Color.HSVToColor(hsv);
    }

    /**
     * Changes how opaque the glass is, if it is tinted white and how bright the rim is,
     * such as after the settings changed.
     */
    public void setStyle(float opacityScale, boolean lightTint, float rimScale) {
        if (this.opacityScale == opacityScale && this.lightTint == lightTint && this.rimScale == rimScale) return;
        this.opacityScale = opacityScale;
        this.lightTint = lightTint;
        this.rimScale = rimScale;
        style = STYLE_UNKNOWN;
        updateStyle();
    }

    /**
     * Tints the glass with a color, such as of the album art.
     *
     * @param color The color, made vivid with {@link #toTintColor(int)}, or 0 for the colors of the theme.
     */
    public void setTintColor(@ColorInt int color) {
        final int newTint = color == 0 ? 0 : toTintColor(color);
        if (newTint == tintColor) return;
        tintColor = newTint;
        style = STYLE_UNKNOWN;
        updateStyle();
    }

    /**
     * Updates the colors if the theme changed or the bar moved over or away from a dark player.
     */
    public void updateStyle() {
        final int newStyle = host.isOverDarkPlayer() || host.isOverVideo()
                ? STYLE_DARK_PLAYER
                : Utils.isDarkModeEnabled() ? STYLE_DARK : STYLE_LIGHT;
        if (newStyle == style) return;
        style = newStyle;

        if (tintColor != 0) {
            // The tint is drawn over the blurred background of the app as well.
            final int base = lightTint ? blend(tintColor, 0.55f) : tintColor;
            fillColor = withAlpha(base, scaledAlpha(lightTint ? 0.44f : 0.54f));
            sheenTopColor = withAlpha(blend(tintColor, lightTint ? 0.75f : 0.45f), lightTint ? 0.28f : 0.18f);
            strokeTopColor = withAlpha(blend(tintColor, 0.70f), 0.40f * rimScale);
            strokeBottomColor = withAlpha(tintColor, 0.12f * rimScale);
            rimEndColor = withAlpha(blend(tintColor, 0.80f), 0.60f * rimScale);
            rimMiddleColor = withAlpha(blend(tintColor, 0.50f), 0.18f * rimScale);
            bevelPaint.setColor(withAlpha(Color.BLACK, (lightTint ? 0.18f : 0.30f) * rimScale));
            indicatorPaint.setColor(withAlpha(blend(tintColor, lightTint ? 0.65f : 0.35f), 0.30f));
            shadowAlpha = Math.round(0.14f * 255);
        } else switch (newStyle) {
            case STYLE_DARK_PLAYER -> {
                // The player is always dark, whatever the app theme.
                fillColor = withAlpha(Color.BLACK, scaledAlpha(0.45f));
                sheenTopColor = withAlpha(Color.WHITE, 0.06f);
                strokeTopColor = withAlpha(Color.WHITE, 0.20f * rimScale);
                strokeBottomColor = withAlpha(Color.WHITE, 0.05f * rimScale);
                rimEndColor = withAlpha(Color.WHITE, 0.45f * rimScale);
                rimMiddleColor = withAlpha(Color.WHITE, 0.10f * rimScale);
                bevelPaint.setColor(withAlpha(Color.BLACK, 0.35f * rimScale));
                indicatorPaint.setColor(withAlpha(Color.WHITE, 0.15f));
                shadowAlpha = Math.round(0.10f * 255);
            }
            case STYLE_DARK -> {
                final int background = ThemeUtils.getAppBackgroundColor();
                fillColor = lightTint
                        ? withAlpha(Color.WHITE, scaledAlpha(0.30f))
                        : withAlpha(blend(background, 0.14f), scaledAlpha(0.50f));
                sheenTopColor = withAlpha(Color.WHITE, lightTint ? 0.16f : 0.10f);
                strokeTopColor = withAlpha(Color.WHITE, 0.30f * rimScale);
                strokeBottomColor = withAlpha(Color.WHITE, 0.06f * rimScale);
                rimEndColor = withAlpha(Color.WHITE, 0.50f * rimScale);
                rimMiddleColor = withAlpha(Color.WHITE, 0.12f * rimScale);
                bevelPaint.setColor(withAlpha(Color.BLACK, 0.35f * rimScale));
                indicatorPaint.setColor(withAlpha(Color.WHITE, 0.15f));
                shadowAlpha = Math.round(0.10f * 255);
            }
            default -> {
                final int background = ThemeUtils.getAppBackgroundColor();
                fillColor = withAlpha(blend(background, 0.6f), scaledAlpha(0.50f));
                sheenTopColor = withAlpha(Color.WHITE, 0.35f);
                strokeTopColor = withAlpha(Color.WHITE, 0.95f * rimScale);
                strokeBottomColor = withAlpha(Color.BLACK, 0.07f * rimScale);
                rimEndColor = withAlpha(Color.WHITE, 0.95f * rimScale);
                rimMiddleColor = withAlpha(Color.WHITE, 0.50f * rimScale);
                bevelPaint.setColor(withAlpha(Color.BLACK, 0.08f * rimScale));
                indicatorPaint.setColor(withAlpha(Color.BLACK, 0.08f));
                shadowAlpha = Math.round(0.05f * 255);
            }
        }

        if (tintColor == 0 && LiquidGlass.isLensAvailable()) {
            // The Liquid Glass of iOS is nearly clear: a faint tint of the theme over the bent page,
            // and a brighter rounded indicator under the selected button.
            if (newStyle == STYLE_LIGHT) {
                fillColor = withAlpha(Color.WHITE, scaledAlpha(0.22f));
                indicatorPaint.setColor(withAlpha(Color.BLACK, 0.07f));
                shadowAlpha = Math.round(0.08f * 255);
            } else {
                fillColor = withAlpha(Color.BLACK, scaledAlpha(0.22f));
                indicatorPaint.setColor(withAlpha(Color.WHITE, 0.16f));
                shadowAlpha = Math.round(0.18f * 255);
            }
        }

        updateFillPaint();

        // The gradients are made again with the new colors.
        shaderTop = Float.NaN;
        invalidateSelf();
    }

    /**
     * @param background The background the app gave the navigation bar.
     */
    public void setAppBackground(@Nullable Drawable background) {
        if (appBackground != null && appBackground != background) {
            appBackground.setCallback(null);
        }

        // Only a color given while the bar is over the dark player, so a color of the bar
        // elsewhere, such as white with the light theme, is never drawn over the player.
        if (background instanceof ColorDrawable colorBackground && host.isOverDarkPlayer()
                && Color.alpha(colorBackground.getColor()) == 255) {
            darkPlayerBarColor = colorBackground.getColor();
        }

        // A plain color or an opaque background is the solid bar of the app, such as in
        // the Shorts player, and is left out so the capsule stays translucent.
        appBackground = background == null || appBackgroundFailed
                || background instanceof ColorDrawable
                || background.getOpacity() == PixelFormat.OPAQUE
                ? null
                : background;
        if (appBackground != null) {
            appBackground.setCallback(appBackgroundCallback);
            appBackground.setVisible(true, false);
            appBackground.setBounds(getBounds());
        }
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        if (appBackground != null) {
            appBackground.setBounds(bounds);
        }
    }

    /**
     * Moves the indicator to the selected button.
     */
    /**
     * A finger touched the bar at this x, in the coordinates of the view.
     */
    public void startTouch(float x) {
        touchActive = true;
        touchX = x;
        animatePress(1);
        invalidateSelf();
    }

    public void moveTouch(float x) {
        if (!touchActive) return;
        touchX = x;
        invalidateSelf();
    }

    /**
     * The finger left the bar: the bubble shrinks and moves back to the selected button,
     * or to the button the app selects next.
     */
    public void endTouch() {
        if (!touchActive) return;
        touchActive = false;
        animatePress(0);
        onSelectedTabChanged();
    }

    public boolean isTouchActive() {
        return touchActive;
    }

    private float pressProgress() {
        return pressValue;
    }

    private void animatePress(float to) {
        final float from = pressProgress();
        pressAnimator.cancel();
        pressAnimator.setFloatValues(from, to);
        pressAnimator.start();
    }

    public void onSelectedTabChanged() {
        animationFromValid = lastIndicatorValid;
        animationFromLeft = lastIndicatorLeft;
        animationFromRight = lastIndicatorRight;

        indicatorAnimator.cancel();
        if (animationFromValid) {
            indicatorAnimator.start();
        } else {
            invalidateSelf();
        }
    }

    private void updateShaders() {
        if (capsule.top == shaderTop && capsule.bottom == shaderBottom
                && capsule.left == shaderLeft && capsule.right == shaderRight) return;
        shaderTop = capsule.top;
        shaderBottom = capsule.bottom;
        shaderLeft = capsule.left;
        shaderRight = capsule.right;

        final float radius = host.getCornerRadius(capsule);
        capsulePath.reset();
        capsulePath.addRoundRect(capsule, radius, radius, Path.Direction.CW);

        // Only made again when the size of the capsule or the colors change, not on every frame.
        sheenPaint.setShader(new LinearGradient(0, capsule.top, 0, capsule.bottom,
                sheenTopColor, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        strokePaint.setShader(new LinearGradient(0, capsule.top, 0, capsule.bottom,
                strokeTopColor, strokeBottomColor, Shader.TileMode.CLAMP));
        final float end = Math.min(0.5f, radius / capsule.width());
        rimPaint.setShader(new LinearGradient(capsule.left, 0, capsule.right, 0,
                new int[]{rimEndColor, rimMiddleColor, rimMiddleColor, rimEndColor},
                new float[]{0, end, 1 - end, 1}, Shader.TileMode.CLAMP));
    }

    private void updateFillPaint() {
        // The blurred background of the app is already tinted, unless the glass has a tint of its own.
        fillPaint.setColor(fillOverBlur && tintColor == 0 ? Color.TRANSPARENT : fillColor);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        try {
            host.getCapsule(getBounds(), capsule);
            if (capsule.width() <= 0 || capsule.height() <= 0) return;
            hasAccessory = host.getAccessory(capsule, accessory) && accessory.width() > 0;

            final float radius = host.getCornerRadius(capsule);
            updateShaders();
            // The path of the glass holds the accessory too, so the backdrop and the lens are drawn in both.
            final Path glassPath;
            if (hasAccessory) {
                accessoryPath.reset();
                accessoryPath.addPath(capsulePath);
                accessoryPath.addRoundRect(accessory, accessory.height() / 2, accessory.height() / 2,
                        Path.Direction.CW);
                glassPath = accessoryPath;
            } else {
                glassPath = capsulePath;
            }

            // The dark player can end above the navigation bar, so the background of the window
            // would show around the capsule, which is white with the light theme.
            // The bar keeps the color the app gives it over the player, such as a dark theme color,
            // or black, as the player is always dark.
            if (style == STYLE_DARK_PLAYER && !host.isOverVideo()) {
                canvas.drawColor(darkPlayerBarColor != 0 ? darkPlayerBarColor : Color.BLACK);
            }

            // Soft shadow below the capsule.
            for (int i = SHADOW_LAYERS; i >= 1; i--) {
                scratch.set(capsule);
                scratch.inset(-i * 0.5f * STROKE_WIDTH, -i * 0.5f * STROKE_WIDTH);
                scratch.offset(0, i * STROKE_WIDTH);
                shadowPaint.setAlpha(shadowAlpha / i);
                final float shadowRadius = host.getCornerRadius(scratch);
                canvas.drawRoundRect(scratch, shadowRadius, shadowRadius, shadowPaint);
                if (hasAccessory) {
                    scratch.set(accessory);
                    scratch.inset(-i * 0.5f * STROKE_WIDTH, -i * 0.5f * STROKE_WIDTH);
                    scratch.offset(0, i * STROKE_WIDTH);
                    canvas.drawRoundRect(scratch, scratch.height() / 2, scratch.height() / 2, shadowPaint);
                }
            }

            computeIndicator();
            final Path backdropPath;
            if (indicatorValid && pressProgress() > 0 && LiquidGlass.isLensAvailable()) {
                bubblePath.reset();
                bubblePath.addPath(glassPath);
                bubblePath.addRoundRect(indicatorRect, indicatorRadius, indicatorRadius, Path.Direction.CW);
                backdropPath = bubblePath;
            } else {
                backdropPath = glassPath;
            }
            final boolean overBlur = appBackground != null && style != STYLE_DARK_PLAYER
                    && !host.prefersOwnBackdrop();
            // The lens of the iOS theme draws its own rim, see LiquidGlass.
            boolean lensDrawn = false;
            if (overBlur != fillOverBlur) {
                fillOverBlur = overBlur;
                updateFillPaint();
            }
            if (overBlur) {
                // The blurred background of the app, only inside the capsule.
                final int saveCount = canvas.save();
                try {
                    canvas.clipPath(capsulePath);
                    appBackground.draw(canvas);
                } catch (Exception ex) {
                    // The background of the app may expect to be drawn by the bar itself.
                    Logger.printException(() -> "Glass navigation bar app background failure", ex);
                    appBackgroundFailed = true;
                    setAppBackground(null);
                } finally {
                    canvas.restoreToCount(saveCount);
                }
            } else if (style != STYLE_DARK_PLAYER) {
                final int saveCount = canvas.save();
                try {
                    canvas.clipPath(backdropPath);
                    lensDrawn = LiquidGlass.isLensAvailable() && canvas.isHardwareAccelerated();
                    if (lensDrawn) {
                        LiquidGlass.setPendingLens(capsule, radius, style != STYLE_LIGHT,
                                hasAccessory ? accessory : null);
                        // The bubble of the touch is a lens of its own, which magnifies the page under it.
                        final float press = pressProgress();
                        LiquidGlass.setPendingBubble(indicatorValid && press > 0 ? indicatorRect : null,
                                indicatorRadius, press);
                    }
                    host.drawBackdrop(canvas);
                } finally {
                    LiquidGlass.clearPendingLens();
                    canvas.restoreToCount(saveCount);
                }
            }

            if (Color.alpha(fillPaint.getColor()) != 0) {
                canvas.drawRoundRect(capsule, radius, radius, fillPaint);
                if (hasAccessory) {
                    canvas.drawRoundRect(accessory, accessory.height() / 2, accessory.height() / 2, fillPaint);
                }
            }
            if (hasAccessory && host.isAccessoryPressed()) {
                bubbleFillPaint.setColor(withAlpha(Color.WHITE, style == STYLE_LIGHT ? 0.30f : 0.14f));
                canvas.drawRoundRect(accessory, accessory.height() / 2, accessory.height() / 2, bubbleFillPaint);
            }
            if (!lensDrawn) {
                canvas.drawRoundRect(capsule, radius, radius, sheenPaint);
            }

            drawIndicator(canvas);

            if (rimScale <= 0 || lensDrawn) return;

            // The dark line inside the rim, with corners that follow the capsule.
            final float bevelInset = RIM_WIDTH + BEVEL_WIDTH / 2;
            scratch.set(capsule);
            scratch.inset(bevelInset, bevelInset);
            final float bevelRadius = Math.max(0, radius - bevelInset);
            canvas.drawRoundRect(scratch, bevelRadius, bevelRadius, bevelPaint);

            // The rim lit from outside, brighter at the top.
            scratch.set(capsule);
            scratch.inset(RIM_WIDTH / 2, RIM_WIDTH / 2);
            final float rimRadius = Math.max(0, radius - RIM_WIDTH / 2);
            canvas.drawRoundRect(scratch, rimRadius, rimRadius, rimPaint);
            canvas.drawRoundRect(scratch, rimRadius, rimRadius, strokePaint);
        } catch (Exception ex) {
            Logger.printException(() -> "Glass navigation bar draw failure", ex);
        }
    }

    /**
     * Where the indicator of the selected button, or the bubble of the touch, is drawn in this frame.
     */
    private final RectF indicatorRect = new RectF();
    private float indicatorRadius;
    private boolean indicatorValid;
    private final RectF slot = new RectF();

    private void computeIndicator() {
        indicatorValid = false;
        lastIndicatorValid = false;

        final float minLeft = capsule.left + INDICATOR_INSET;
        final float maxRight = capsule.right - INDICATOR_INSET;
        float targetLeft;
        float targetRight;
        boolean capWidth = true;

        View tab = host.getSelectedTabView();
        if (host.getSelectedSlot(slot)) {
            // The place of the selected button in a tab bar laid out by the host.
            targetLeft = slot.left + INDICATOR_INSET;
            targetRight = slot.right - INDICATOR_INSET;
            capWidth = false;
        } else if (tab != null && tab.getVisibility() == View.VISIBLE && tab.getWidth() > 0
                && !Float.isNaN(GlassNavigationBarLayout.getLeftIn(tab, view))) {
            // The position of the tab inside the navigation bar.
            final float tabLeft = GlassNavigationBarLayout.getLeftIn(tab, view);
            targetLeft = tabLeft + INDICATOR_INSET;
            targetRight = tabLeft + tab.getWidth() - INDICATOR_INSET;
        } else if (touchActive || pressProgress() > 0) {
            // No indicator is shown, but the bubble of the touch is.
            targetLeft = touchX - INDICATOR_MAX_WIDTH / 3f;
            targetRight = touchX + INDICATOR_MAX_WIDTH / 3f;
        } else {
            return;
        }
        if (capWidth && targetRight - targetLeft > INDICATOR_MAX_WIDTH) {
            final float center = (targetLeft + targetRight) / 2;
            targetLeft = center - INDICATOR_MAX_WIDTH / 2f;
            targetRight = center + INDICATOR_MAX_WIDTH / 2f;
        }
        targetLeft = Math.max(targetLeft, minLeft);
        targetRight = Math.min(targetRight, maxRight);

        float left = targetLeft;
        float right = targetRight;
        if (animationFromValid && indicatorAnimator.isRunning()) {
            final float fraction = (float) indicatorAnimator.getAnimatedValue();
            left = animationFromLeft + (targetLeft - animationFromLeft) * fraction;
            right = animationFromRight + (targetRight - animationFromRight) * fraction;
        }
        if (right - left <= 0) return;

        // The bubble of the touch: under the finger, larger, and lit like glass.
        final float press = pressProgress();
        float verticalInset = INDICATOR_INSET;
        if (touchActive || press > 0) {
            final float width = right - left;
            if (touchActive) {
                final float center = Math.max(minLeft + width / 2, Math.min(maxRight - width / 2, touchX));
                left = center - width / 2;
                right = center + width / 2;
            }
            left -= BUBBLE_GROWTH * press;
            right += BUBBLE_GROWTH * press;
            // The bubble reaches out of the capsule, above and below it.
            verticalInset = INDICATOR_INSET - (INDICATOR_INSET + BUBBLE_OVERFLOW) * press;
        }

        // The bubble can reach above the top of the view: the host lets the view draw there.
        indicatorRect.set(left, capsule.top + verticalInset, right,
                Math.min(getBounds().bottom, capsule.bottom - verticalInset));
        if (indicatorRect.height() <= 0) return;
        // The corners follow the corners of the capsule, half the height with a round capsule.
        indicatorRadius = press > 0
                ? indicatorRect.height() / 2
                : getIndicatorRadius(host.getCornerRadius(capsule), indicatorRect.height());
        indicatorValid = true;

        lastIndicatorLeft = left;
        lastIndicatorRight = right;
        lastIndicatorValid = true;
    }

    private void drawIndicator(Canvas canvas) {
        if (!indicatorValid) return;
        final float press = pressProgress();
        final float radius = indicatorRadius;
        scratch.set(indicatorRect);
        canvas.drawRoundRect(scratch, radius, radius, indicatorPaint);
        if (press > 0) {
            final boolean light = style == STYLE_LIGHT;
            bubbleFillPaint.setColor(withAlpha(Color.WHITE, (light ? 0.18f : 0.06f) * press));
            canvas.drawRoundRect(scratch, radius, radius, bubbleFillPaint);
            bubbleRimPaint.setColor(withAlpha(Color.WHITE, (light ? 0.9f : 0.5f) * press));
            scratch.inset(Dim.dp1 / 2f, Dim.dp1 / 2f);
            canvas.drawRoundRect(scratch, radius, radius, bubbleRimPaint);
        }
    }

    /**
     * @return The corner radius of the selected button indicator inside a capsule with this corner radius.
     */
    public static float getIndicatorRadius(float capsuleRadius, float indicatorHeight) {
        return Math.max(0, Math.min(indicatorHeight / 2, capsuleRadius - INDICATOR_INSET));
    }

    @Override
    public void setAlpha(int alpha) {
        // The glass keeps its own translucency.
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        // The colors come from the theme.
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
