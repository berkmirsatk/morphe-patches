/*
 * iOS theme: Liquid Glass lens for the glass capsules.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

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
 * {@link GlassCapsuleDrawable} sets the capsule right before it asks its host to draw the backdrop
 * ({@link #setPendingLens}), so every host that draws a {@link GlassBackdrop} gets the lens with no change of its own.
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
     * The capsule of the backdrop drawn next, in the coordinates of the view the glass is the background of.
     * Only set on the main thread while {@link GlassCapsuleDrawable} draws.
     */
    private static final RectF pendingCapsule = new RectF();
    private static float pendingRadius;
    private static boolean pendingDark;
    private static boolean pendingSet;

    static void setPendingLens(RectF capsule, float radius, boolean dark) {
        pendingCapsule.set(capsule);
        pendingRadius = radius;
        pendingDark = dark;
        pendingSet = true;
    }

    static void clearPendingLens() {
        pendingSet = false;
    }

    static boolean hasPendingLens() {
        return pendingSet && isLensAvailable();
    }

    // Values in dp, scaled by the density.
    private static final float REFRACTION_DP = 14;
    private static final float DEPTH_DP = 18;
    private static final float DISPERSION = 0.35f;
    private static final float RIM_DP = 1.6f;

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
            uniform float refraction;
            uniform float depth;
            uniform float dispersion;
            uniform float rim;
            uniform float dark;

            float sdRoundRect(float2 p, float2 halfSize, float r) {
                float2 q = abs(p) - halfSize + r;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
            }

            half4 main(float2 coord) {
                float2 center = (rect.xy + rect.zw) * 0.5;
                float2 halfSize = (rect.zw - rect.xy) * 0.5;
                float r = min(radius, min(halfSize.x, halfSize.y));
                float2 p = coord - center;
                float d = sdRoundRect(p, halfSize, r);
                if (d > 0.0) {
                    return content.eval(coord);
                }

                // The normal of the edge points out of the capsule.
                float2 e = float2(1.0, 0.0);
                float2 n = float2(
                    sdRoundRect(p + e.xy, halfSize, r) - sdRoundRect(p - e.xy, halfSize, r),
                    sdRoundRect(p + e.yx, halfSize, r) - sdRoundRect(p - e.yx, halfSize, r));
                n = n / max(length(n), 0.0001);

                // 0 deep inside, 1 at the edge, with the round profile of a lens rim.
                float t = clamp(1.0 + d / depth, 0.0, 1.0);
                float bend = 1.0 - sqrt(max(1.0 - t * t, 0.0));

                // The content is taken from further inside, so it looks magnified toward the edge.
                float2 offset = -n * bend * refraction;
                half4 color = content.eval(coord + offset);
                color.r = content.eval(coord + offset * (1.0 + dispersion)).r;
                color.b = content.eval(coord + offset * (1.0 - dispersion)).b;

                // A soft light over the whole glass, stronger at the top.
                float top = clamp((coord.y - rect.y) / max(rect.w - rect.y, 1.0), 0.0, 1.0);
                color.rgb += half3((1.0 - top) * mix(0.06, 0.03, dark));

                // The rim, lit from the top left and less from the bottom right.
                float edge = smoothstep(-rim * 2.0, 0.0, d) * (1.0 - smoothstep(-0.5, 0.5, d));
                float2 light = normalize(float2(-0.45, -1.0));
                float facing = dot(n, light);
                float shine = pow(max(facing, 0.0), 1.5) + 0.45 * pow(max(-facing, 0.0), 2.0);
                color.rgb += half3(edge * shine * mix(0.55, 0.35, dark));

                // A faint inner shade below the rim gives the glass its thickness.
                float inner = smoothstep(-depth, -rim * 2.0, d) * (1.0 - smoothstep(-rim * 2.0, 0.0, d));
                color.rgb *= half3(1.0 - inner * mix(0.04, 0.08, dark));

                return color;
            }
            """;

    /**
     * The lens of one backdrop, made again only when the capsule changes.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    static final class Lens {
        private final RuntimeShader shader = new RuntimeShader(LENS_SHADER);
        private final float density;

        private final RectF lastCapsule = new RectF();
        private float lastRadius = -1;
        private boolean lastDark;
        @Nullable
        private RenderEffect effect;

        Lens(float density) {
            this.density = density;
            shader.setFloatUniform("refraction", REFRACTION_DP * density);
            shader.setFloatUniform("depth", DEPTH_DP * density);
            shader.setFloatUniform("dispersion", DISPERSION);
            shader.setFloatUniform("rim", RIM_DP * density);
        }

        /**
         * @param blur The blur of the backdrop, which the lens is drawn over.
         * @return The effect of the pending capsule, or null if it did not change since the last call.
         */
        @Nullable
        RenderEffect update(RenderEffect blur, boolean blurChanged) {
            final RectF capsule = pendingCapsule;
            if (!blurChanged && effect != null && capsule.equals(lastCapsule)
                    && pendingRadius == lastRadius && pendingDark == lastDark) {
                return null;
            }
            lastCapsule.set(capsule);
            lastRadius = pendingRadius;
            lastDark = pendingDark;

            shader.setFloatUniform("rect", capsule.left, capsule.top, capsule.right, capsule.bottom);
            shader.setFloatUniform("radius", pendingRadius);
            shader.setFloatUniform("dark", pendingDark ? 1 : 0);
            // The lens bends the blurred content: the blur is drawn first.
            effect = RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(shader, "content"), blur);
            return effect;
        }

        void reset() {
            effect = null;
        }
    }

    private LiquidGlass() {
    }
}
