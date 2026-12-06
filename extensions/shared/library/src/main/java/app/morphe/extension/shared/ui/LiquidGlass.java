/*
 * iOS theme: Liquid Glass lens for the glass capsules.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

/**
 * Bends the blurred content behind a glass capsule like the Liquid Glass of iOS: the content is magnified
 * toward the edge of the capsule as through a lens with a rounded rim, the colors split slightly at the rim,
 * and the rim catches a light from the top left. Drawn by a runtime shader (AGSL), Android 13 and later,
 * over the blur of {@link GlassBackdrop}.
 * <p>
 * The glass capsule drawable sets the capsule right before it asks its host to draw the backdrop
 * ({@link #setPendingLens}), so every host that draws a glass backdrop gets the lens with no change of its own.
 */
public final class LiquidGlass {

    /**
     * If the iOS theme is turned on. Set once by the app, before the first glass is drawn.
     */
    private static volatile boolean enabled;

    public static void setEnabled(boolean enabled) {
        LiquidGlass.enabled = enabled;
    }

    /**
     * @return If the iOS theme is turned on, whatever the Android version.
     */
    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * @return If the lens can be drawn: the iOS theme is on and the runtime shaders are available.
     */
    public static boolean isLensAvailable() {
        return enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    /**
     * iOS blue.
     */
    public static final int DEFAULT_ACCENT_COLOR = Color.rgb(0, 122, 255);

    private static volatile int accentColor = DEFAULT_ACCENT_COLOR;

    /**
     * @param color A color such as #007AFF, or anything else for iOS blue.
     */
    public static void setAccentColor(@Nullable String color) {
        int parsed = DEFAULT_ACCENT_COLOR;
        try {
            if (color != null && !color.isEmpty()) parsed = Color.parseColor(color.trim());
        } catch (IllegalArgumentException ignored) {
        }
        accentColor = parsed | 0xFF000000;
    }

    /**
     * @return The accent color of the iOS theme: the selected tab of the tab bar.
     */
    public static int getAccentColor() {
        return accentColor;
    }

    /**
     * The capsule of the backdrop drawn next, in the coordinates of the view the glass is the background of.
     * Only set on the main thread while {@link GlassCapsuleDrawable} draws.
     */
    private static final RectF pendingCapsule = new RectF();
    /**
     * A second shape of the same glass, such as the round search button beside the tab bar, or empty.
     */
    private static final RectF pendingAccessory = new RectF();
    private static float pendingRadius;
    private static boolean pendingDark;
    private static boolean pendingSet;

    public static void setPendingLens(RectF capsule, float radius, boolean dark, @Nullable RectF accessory) {
        pendingCapsule.set(capsule);
        if (accessory == null) pendingAccessory.setEmpty();
        else pendingAccessory.set(accessory);
        pendingRadius = radius;
        pendingDark = dark;
        pendingSet = true;
    }

    private static final RectF pendingBubble = new RectF();
    private static float pendingBubbleRadius;
    private static float pendingBubbleProgress;

    /**
     * The bubble of a touch on the glass, which magnifies the page under it, or null for none.
     */
    public static void setPendingBubble(@Nullable RectF bubble, float radius, float progress) {
        if (bubble == null || progress <= 0) {
            pendingBubble.setEmpty();
            pendingBubbleProgress = 0;
        } else {
            pendingBubble.set(bubble);
            pendingBubbleProgress = progress;
        }
        pendingBubbleRadius = radius;
    }

    public static void clearPendingLens() {
        pendingBubble.setEmpty();
        pendingBubbleProgress = 0;
        pendingSet = false;
    }

    public static boolean hasPendingLens() {
        return pendingSet && isLensAvailable();
    }

    // Values in dp, scaled by the density.
    private static final float REFRACTION_DP = 18;
    private static final float DEPTH_DP = 16;
    private static final float DISPERSION = 0.18f;
    private static final float RIM_DP = 1.0f;

    /**
     * The coordinates are those of the render node of the backdrop, the size of the view.
     * <ul>
     * <li>rect: the capsule (left, top, right, bottom).</li>
     * <li>radius: its corner radius.</li>
     * <li>refraction: how far the content is moved at the very edge, in pixels.</li>
     * <li>depth: how far from the edge the rim of the lens reaches, in pixels.</li>
     * <li>dispersion: how much more the red is moved than the blue at the rim, in parts of the refraction.</li>
     * <li>rim: the width of the lit rim, in pixels.</li>
     * <li>dark: 1 with the dark theme, where the rim is dimmer and the glass slightly darker.</li>
     * </ul>
     */
    private static final String LENS_SHADER = """
            uniform shader content;
            uniform float4 rect;
            uniform float radius;
            uniform float4 rect2;
            uniform float4 rect3;
            uniform float radius3;
            uniform float bubble;
            uniform float refraction;
            uniform float depth;
            uniform float dispersion;
            uniform float rim;
            uniform float dark;

            float sdRoundRect(float2 p, float2 halfSize, float r) {
                float2 q = abs(p) - halfSize + r;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
            }

            // The distance to the edge of the glass: the capsule, and the round accessory if it has a size.
            float sdGlass(float2 c) {
                float2 halfSize = (rect.zw - rect.xy) * 0.5;
                float d = sdRoundRect(c - (rect.xy + rect.zw) * 0.5, halfSize, min(radius, min(halfSize.x, halfSize.y)));
                if (rect2.z > rect2.x) {
                    float2 halfSize2 = (rect2.zw - rect2.xy) * 0.5;
                    float r2 = min(halfSize2.x, halfSize2.y);
                    d = min(d, sdRoundRect(c - (rect2.xy + rect2.zw) * 0.5, halfSize2, r2));
                }
                // The bubble of a touch, which can reach out of the capsule, is part of the glass.
                if (bubble > 0.0 && rect3.z > rect3.x) {
                    float2 halfSize3 = (rect3.zw - rect3.xy) * 0.5;
                    d = min(d, sdRoundRect(c - (rect3.xy + rect3.zw) * 0.5, halfSize3,
                            min(radius3, min(halfSize3.x, halfSize3.y))));
                }
                return d;
            }

            half4 main(float2 coord) {
                float d = sdGlass(coord);
                if (d > 0.0) {
                    return content.eval(coord);
                }

                // The normal of the edge points out of the glass.
                float2 e = float2(1.0, 0.0);
                float2 n = float2(
                    sdGlass(coord + e.xy) - sdGlass(coord - e.xy),
                    sdGlass(coord + e.yx) - sdGlass(coord - e.yx));
                n = n / max(length(n), 0.0001);

                // 0 deep inside, 1 at the edge, with the round profile of a lens rim.
                float t = clamp(1.0 + d / depth, 0.0, 1.0);
                float bend = 1.0 - sqrt(max(1.0 - t * t, 0.0));

                // The bubble of the touch magnifies the page under it, with a rim of its own.
                float2 src = coord;
                float bubbleLine = 0.0;
                if (bubble > 0.0 && rect3.z > rect3.x) {
                    float2 bc = (rect3.xy + rect3.zw) * 0.5;
                    float2 bh = (rect3.zw - rect3.xy) * 0.5;
                    float bd = sdRoundRect(coord - bc, bh, min(radius3, min(bh.x, bh.y)));
                    if (bd < 0.0) {
                        float bt = clamp(1.0 + bd / (depth * 0.8), 0.0, 1.0);
                        float zoom = 1.0 - bubble * (0.14 + 0.18 * bt * bt);
                        src = bc + (coord - bc) * zoom;
                    }
                    bubbleLine = bubble * (1.0 - smoothstep(0.0, rim * 1.5, abs(bd + rim * 0.75)));
                }

                // The content is taken from further inside, so it looks magnified toward the edge.
                float2 offset = -n * bend * refraction;
                half4 color = content.eval(src + offset);
                color.r = content.eval(src + offset * (1.0 + dispersion)).r;
                color.b = content.eval(src + offset * (1.0 - dispersion)).b;

                // The glass is lighter toward its edge, where it is thicker, as light gathers in the rim.
                float band = smoothstep(-depth, 0.0, d);
                color.rgb += half3(band * band * mix(0.10, 0.06, dark));

                // A thin, sharp rim of light: bright where the edge faces the light at the top left,
                // and again, dimmer, at the bottom right, as light passes through the glass.
                float line = 1.0 - smoothstep(0.0, rim, abs(d + rim * 0.5));
                float2 light = normalize(float2(-0.55, -1.0));
                float facing = dot(n, light);
                float shine = 0.25 + 0.75 * pow(max(facing, 0.0), 2.0) + 0.55 * pow(max(-facing, 0.0), 3.0);
                color.rgb = mix(color.rgb, half3(1.0), half(line * shine * mix(0.85, 0.60, dark)));
                color.rgb = mix(color.rgb, half3(1.0), half(bubbleLine * mix(0.7, 0.5, dark)));

                return color;
            }
            """;

    /**
     * The lens of one backdrop, made again only when the capsule changes.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    public static final class Lens {
        private final RuntimeShader shader = new RuntimeShader(LENS_SHADER);
        private final float density;

        private final RectF lastCapsule = new RectF();
        private final RectF lastAccessory = new RectF();
        private final RectF lastBubble = new RectF();
        private float lastBubbleProgress = -1;
        private float lastRadius = -1;
        private float lastOffsetY;
        private boolean lastDark;
        @Nullable
        private RenderEffect effect;

        public Lens(float density) {
            this.density = density;
            setStrength(REFRACTION_DP * density, DEPTH_DP * density);
            shader.setFloatUniform("dispersion", DISPERSION);
            shader.setFloatUniform("rim", RIM_DP * density);
        }

        private void setStrength(float refraction, float depth) {
            shader.setFloatUniform("refraction", refraction);
            shader.setFloatUniform("depth", Math.max(depth, 0.001f));
        }

        /**
         * @param blur The blur of the backdrop, which the lens is drawn over.
         * @return The effect of the pending capsule, or null if it did not change since the last call.
         */
        @Nullable
        public RenderEffect update(RenderEffect blur, boolean blurChanged, float offsetY) {
            final RectF capsule = pendingCapsule;
            if (!blurChanged && effect != null && capsule.equals(lastCapsule) && offsetY == lastOffsetY
                    && pendingAccessory.equals(lastAccessory)
                    && pendingBubble.equals(lastBubble) && pendingBubbleProgress == lastBubbleProgress
                    && pendingRadius == lastRadius && pendingDark == lastDark) {
                return null;
            }
            lastCapsule.set(capsule);
            lastAccessory.set(pendingAccessory);
            lastOffsetY = offsetY;
            lastBubble.set(pendingBubble);
            lastBubbleProgress = pendingBubbleProgress;
            lastRadius = pendingRadius;
            lastDark = pendingDark;

            // The node of the backdrop can start above the view, by offsetY.
            shader.setFloatUniform("rect", capsule.left, capsule.top + offsetY, capsule.right, capsule.bottom + offsetY);
            shader.setFloatUniform("rect2", pendingAccessory.left, pendingAccessory.top + offsetY,
                    pendingAccessory.right, pendingAccessory.bottom + offsetY);
            shader.setFloatUniform("radius", pendingRadius);
            shader.setFloatUniform("rect3", pendingBubble.left, pendingBubble.top + offsetY,
                    pendingBubble.right, pendingBubble.bottom + offsetY);
            shader.setFloatUniform("radius3", pendingBubbleRadius);
            shader.setFloatUniform("bubble", pendingBubbleProgress);
            shader.setFloatUniform("dark", pendingDark ? 1 : 0);
            // The lens bends the blurred content: the blur is drawn first.
            effect = RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(shader, "content"), blur);
            return effect;
        }

        /**
         * A lens of its own size, such as the knob of a switch, over sharp content.
         *
         * @param refraction How far the content is moved at the edge, in pixels.
         * @param depth      How far from the edge the rim reaches, in pixels.
         */
        public RenderEffect effect(RectF shape, float radius, float refraction, float depth, boolean dark) {
            setStrength(refraction, depth);
            shader.setFloatUniform("rect", shape.left, shape.top, shape.right, shape.bottom);
            shader.setFloatUniform("rect2", 0, 0, 0, 0);
            shader.setFloatUniform("rect3", 0, 0, 0, 0);
            shader.setFloatUniform("radius3", 0);
            shader.setFloatUniform("bubble", 0);
            shader.setFloatUniform("radius", radius);
            shader.setFloatUniform("dark", dark ? 1 : 0);
            return RenderEffect.createRuntimeShaderEffect(shader, "content");
        }

        public void reset() {
            effect = null;
        }
    }

    private LiquidGlass() {
    }
}
