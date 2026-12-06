/*
 * iOS theme: the tab bar of iOS 26, as a view of its own over the app.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.LiquidGlass;

/**
 * The tab bar of iOS 26, drawn by a view of its own laid over the app, not by the navigation bar of the app.
 * <p>
 * The navigation bar of the app stays where it is, invisible, so the app keeps laying its pages out and
 * selecting its pages as it always does. This view follows its place on the screen (also while the app slides it
 * away) and draws, in its place, a floating capsule of Liquid Glass: the page behind blurred and bent at the rim
 * by a lens ({@link LiquidGlass}), the icons and labels of the buttons spread evenly in it, and the selected button
 * in a glass pill.
 * <p>
 * The pill moves like the one of iOS, with springs: touching the bar lifts it into a larger bubble of clear glass,
 * which reaches out of the capsule and magnifies the page under it; it follows the finger along the bar, stretched
 * by its speed, with a tick at each button; let go, it settles on the nearest button, which the app then opens.
 */
@SuppressLint("ViewConstructor")
public final class IosTabBarView extends View {

    /**
     * The navigation bar of the app.
     */
    public interface Host {
        /**
         * @return The navigation bar of the app, or null.
         */
        @Nullable
        View getBar();

        /**
         * @return The shown buttons of the app, in their order.
         */
        List<View> getTabs();

        @Nullable
        View getSelected();

        /**
         * @return The view that shows the icon of a button, or null.
         */
        @Nullable
        View getIcon(View tab);

        @Nullable
        TextView getLabel(View tab);

        /**
         * Opens the page of a button, as a tap on it does.
         */
        void click(View tab);

        void longClick(View tab);

        boolean isDark();

        /**
         * @return If the icon is drawn in the colors of the tab bar, not a picture such as of an account.
         */
        default boolean isTintable(View icon) {
            return true;
        }

        /**
         * Called before each frame, such as to color the icons.
         */
        default void beforeDraw() {
        }
    }

    // Sizes of the tab bar of iOS 26.
    private static final float CAPSULE_HEIGHT = Dim.dp(62);
    private static final float SIDE_MARGIN = Dim.dp(16);
    /**
     * Room between the bottom of the capsule and the bottom of the screen, above the gesture handle.
     */
    private static final float MIN_BOTTOM_GAP = Dim.dp(10);
    private static final float CAPSULE_PADDING = Dim.dp(4);
    private static final float PILL_INSET = Dim.dp(4);
    private static final int ICON_SIZE = Dim.dp(26);
    private static final float LABEL_GAP = Dim.dp(3);
    private static final float LABEL_SIZE = Dim.dp(11);
    private static final float MIN_LABEL_SIZE = Dim.dp(8.5f);
    /**
     * How far the lifted bubble reaches out of the capsule.
     */
    private static final float BUBBLE_OVERFLOW_Y = Dim.dp(9);
    private static final float BUBBLE_OVERFLOW_X = Dim.dp(12);
    private static final float BLUR_RADIUS = Dim.dp(14);

    private final Host host;
    private final int touchSlop;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF capsule = new RectF();
    private final RectF pill = new RectF();
    private final Path glassPath = new Path();
    private final List<View> tabs = new ArrayList<>();
    private final List<View> viewsBehind = new ArrayList<>();

    @Nullable
    private GlassBackdrop backdrop;
    private boolean backdropFailed;

    // The springs of the pill: its center, and how far it is lifted into a bubble.
    private final Spring pillX = new Spring(380, 0.78f);
    private final Spring lift = new Spring(520, 0.62f);
    private long lastFrameNanos;
    private boolean pillPlaced;

    // The touch.
    private boolean touching;
    private boolean dragging;
    private boolean longPressed;
    private float downX;
    private float downY;
    private int lastTouchedIndex = -1;
    @Nullable
    private View pressedTab;
    private float lastMoveX;
    private long lastMoveTime;
    private float dragVelocity;

    private int selectedIndex = -1;
    private final Runnable longPress = this::onLongPress;

    private IosTabBarView(Context context, Host host) {
        super(context);
        this.host = host;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        shadowPaint.setColor(Color.TRANSPARENT);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Dim.dp(1));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        setWillNotDraw(false);
    }

    /**
     * Lays the tab bar over the activity of the navigation bar, once.
     *
     * @return The tab bar, or null if it could not be added.
     */
    @Nullable
    public static IosTabBarView attach(View bar, Host host) {
        try {
            Activity activity = findActivity(bar.getContext());
            if (activity == null) return null;
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (!(content instanceof FrameLayout frame)) return null;

            for (int i = 0, count = frame.getChildCount(); i < count; i++) {
                if (frame.getChildAt(i) instanceof IosTabBarView existing) return existing;
            }

            IosTabBarView view = new IosTabBarView(activity, host);
            frame.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round(CAPSULE_HEIGHT + BUBBLE_OVERFLOW_Y * 2 + MIN_BOTTOM_GAP), Gravity.BOTTOM));
            view.follow(bar);
            return view;
        } catch (Exception ex) {
            android.util.Log.e("Morphe", "iOS tab bar attach failure", ex);
            return null;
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

    private final int[] barLocation = new int[2];
    private final int[] ownLocation = new int[2];

    /**
     * Follows the navigation bar of the app: its place on the screen, its height, and whether it is shown.
     * The bar itself is not shown.
     */
    private void follow(View bar) {
        bar.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                try {
                    View current = host.getBar();
                    if (current == null || !isAttachedToWindow()) return true;
                    if (current.getAlpha() != 0) current.setAlpha(0);
                    host.beforeDraw();

                    final boolean shown = current.isShown() && current.getHeight() > 0;
                    final int visibility = shown ? VISIBLE : GONE;
                    if (getVisibility() != visibility) setVisibility(visibility);
                    if (!shown) return true;

                    // The bottom of this view follows the bottom of the bar, also while the app slides it away.
                    current.getLocationInWindow(barLocation);
                    final int barBottom = barLocation[1] + current.getHeight();
                    final int bottomRoom = Math.max(current.getPaddingBottom(), Math.round(MIN_BOTTOM_GAP));
                    final int height = Math.round(CAPSULE_HEIGHT + BUBBLE_OVERFLOW_Y * 2) + bottomRoom;
                    ViewGroup.LayoutParams params = getLayoutParams();
                    if (params != null && params.height != height) {
                        params.height = height;
                        setLayoutParams(params);
                    }
                    getLocationInWindow(ownLocation);
                    final float ownBottom = ownLocation[1] - getTranslationY() + getHeight();
                    final float translation = barBottom - ownBottom;
                    if (Math.abs(translation - getTranslationY()) > 0.5f) setTranslationY(translation);

                    final float capsuleBottom = getHeight() - bottomRoom;
                    capsule.set(SIDE_MARGIN, capsuleBottom - CAPSULE_HEIGHT, getWidth() - SIDE_MARGIN, capsuleBottom);

                    updateTabs();
                    invalidate();
                } catch (Exception ex) {
                    android.util.Log.e("Morphe", "iOS tab bar follow failure", ex);
                }
                return true;
            }
        });
    }

    private void updateTabs() {
        tabs.clear();
        tabs.addAll(host.getTabs());
        final int index = tabs.indexOf(host.getSelected());
        if (index != selectedIndex) {
            selectedIndex = index;
            if (index >= 0 && !touching) {
                pillX.target = slotCenter(index);
                if (!pillPlaced) {
                    pillX.value = pillX.target;
                    pillPlaced = true;
                }
            }
        } else if (index >= 0 && !touching && !pillPlaced) {
            pillX.value = pillX.target = slotCenter(index);
            pillPlaced = true;
        }
    }

    private float slotWidth() {
        return tabs.isEmpty() ? 0 : (capsule.width() - 2 * CAPSULE_PADDING) / tabs.size();
    }

    private float slotCenter(int index) {
        return capsule.left + CAPSULE_PADDING + slotWidth() * (index + 0.5f);
    }

    private int slotAt(float x) {
        final float width = slotWidth();
        if (width <= 0) return -1;
        final int index = (int) Math.floor((x - capsule.left - CAPSULE_PADDING) / width);
        return Math.max(0, Math.min(tabs.size() - 1, index));
    }

    // Drawing.

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (capsule.width() <= 0 || tabs.isEmpty()) return;
        final boolean moving = stepSprings();
        final boolean dark = host.isDark();
        final float radius = capsule.height() / 2;

        computePill();
        final float lifted = Math.max(0, Math.min(1, lift.value));

        // A soft shadow under the capsule.
        shadowPaint.setShadowLayer(Dim.dp(12), 0, Dim.dp(3), Color.argb(dark ? 90 : 40, 0, 0, 0));
        canvas.drawRoundRect(capsule, radius, radius, shadowPaint);

        // The page behind, blurred and bent by the lens, inside the capsule and the bubble.
        glassPath.reset();
        glassPath.addRoundRect(capsule, radius, radius, Path.Direction.CW);
        final float pillRadius = pill.height() / 2;
        if (lifted > 0.01f) glassPath.addRoundRect(pill, pillRadius, pillRadius, Path.Direction.CW);
        final int save = canvas.save();
        canvas.clipPath(glassPath);
        final boolean lens = drawBackdrop(canvas, dark, radius, lifted, pillRadius);
        canvas.restoreToCount(save);

        // A faint tint of the theme over the glass.
        fillPaint.setColor(dark ? Color.argb(110, 18, 18, 20) : Color.argb(140, 250, 250, 252));
        canvas.drawRoundRect(capsule, radius, radius, fillPaint);
        if (!lens) {
            // Before Android 13, a lit rim instead of the lens.
            rimPaint.setShader(null);
            rimPaint.setColor(Color.argb(dark ? 70 : 150, 255, 255, 255));
            canvas.drawRoundRect(capsule, radius, radius, rimPaint);
        }

        // The pill of the selected button, which turns into clear glass as it is lifted.
        pillPaint.setColor(dark
                ? Color.argb(Math.round(52 * (1 - lifted * 0.7f)), 255, 255, 255)
                : Color.argb(Math.round(26 * (1 - lifted * 0.7f)), 0, 0, 0));
        canvas.drawRoundRect(pill, pillRadius, pillRadius, pillPaint);
        if (lifted > 0.01f) {
            bubbleFillPaint.setColor(Color.argb(Math.round((dark ? 14 : 40) * lifted), 255, 255, 255));
            canvas.drawRoundRect(pill, pillRadius, pillRadius, bubbleFillPaint);
            rimPaint.setShader(new LinearGradient(0, pill.top, 0, pill.bottom,
                    Color.argb(Math.round(230 * lifted), 255, 255, 255),
                    Color.argb(Math.round(70 * lifted), 255, 255, 255), Shader.TileMode.CLAMP));
            canvas.drawRoundRect(pill, pillRadius, pillRadius, rimPaint);
            rimPaint.setShader(null);
        }

        drawTabs(canvas, dark);

        if (moving) postInvalidateOnAnimation();
    }

    private void computePill() {
        final float slot = slotWidth();
        float width = slot - 2 * PILL_INSET;
        float height = capsule.height() - 2 * PILL_INSET;
        final float lifted = lift.value;
        // Lifted, the pill is a wide bubble, as on iOS.
        width += (slot * 0.3f + 2 * BUBBLE_OVERFLOW_X) * lifted;
        height += 2 * (PILL_INSET + BUBBLE_OVERFLOW_Y) * lifted;

        // Stretched along its way by its speed, like a drop.
        final float speed = Math.min(1, Math.abs(dragging ? dragVelocity : pillX.velocity) / Dim.dp(1800));
        width *= 1 + 0.22f * speed;
        height *= 1 - 0.10f * speed;

        float center = pillX.value;
        center = Math.max(capsule.left + width / 2 - BUBBLE_OVERFLOW_X * lifted,
                Math.min(capsule.right - width / 2 + BUBBLE_OVERFLOW_X * lifted, center));
        pill.set(center - width / 2, capsule.centerY() - height / 2, center + width / 2, capsule.centerY() + height / 2);
    }

    /**
     * @return If the lens was drawn.
     */
    private boolean drawBackdrop(Canvas canvas, boolean dark, float radius, float lifted, float pillRadius) {
        final int background = dark ? Color.BLACK : Color.WHITE;
        if (backdropFailed || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !canvas.isHardwareAccelerated()
                || GlassBackdrop.isRecording()) {
            canvas.drawColor(dark ? Color.argb(200, 20, 20, 22) : Color.argb(210, 245, 245, 247));
            return false;
        }
        try {
            GlassViewsBehind.collect(this, null, viewsBehind);
            if (backdrop == null) backdrop = new GlassBackdrop("IosTabBar", BLUR_RADIUS);
            final boolean lens = LiquidGlass.isLensAvailable();
            if (lens) {
                LiquidGlass.setPendingLens(capsule, radius, dark, null);
                LiquidGlass.setPendingBubble(lifted > 0.01f ? pill : null, pillRadius, lifted);
            }
            backdrop.setExcluded(host.getBar() == null ? null : findPlayer());
            backdrop.draw(canvas, this, viewsBehind, background);
            return lens;
        } catch (Exception ex) {
            backdropFailed = true;
            android.util.Log.e("Morphe", "iOS tab bar backdrop failure", ex);
            return false;
        } finally {
            LiquidGlass.clearPendingLens();
            viewsBehind.clear();
        }
    }

    private int watchPlayerId = -1;

    /**
     * @return The player, which is left out of the glass: it is black around the video.
     */
    @Nullable
    private View findPlayer() {
        if (watchPlayerId < 0) {
            watchPlayerId = getResources().getIdentifier("watch_player", "id", getContext().getPackageName());
        }
        return watchPlayerId == 0 ? null : getRootView().findViewById(watchPlayerId);
    }

    private final RectF slotRect = new RectF();
    private final java.util.Map<View, Integer> iconColors = new java.util.WeakHashMap<>();

    private void drawTabs(Canvas canvas, boolean dark) {
        final int accent = LiquidGlass.getAccentColor();
        final int normal = dark ? Color.WHITE : Color.BLACK;

        labelPaint.setTextSize(LABEL_SIZE);
        Paint.FontMetrics metrics = labelPaint.getFontMetrics();
        final float labelHeight = metrics.descent - metrics.ascent;
        final float blockTop = capsule.centerY() - (ICON_SIZE + LABEL_GAP + labelHeight) / 2;
        final float iconCenterY = blockTop + ICON_SIZE / 2f;
        final float baseline = blockTop + ICON_SIZE + LABEL_GAP - metrics.ascent;
        final float slot = slotWidth();

        // While the finger is on the bar, the button under the pill is the one shown as selected.
        final int highlighted = touching ? slotAt(pillX.value) : selectedIndex;

        for (int i = 0, count = tabs.size(); i < count; i++) {
            View tab = tabs.get(i);
            final float centerX = slotCenter(i);
            final int color = i == highlighted ? accent : normal;

            View icon = host.getIcon(tab);
            if (icon != null) {
                // The icons follow the pill, the pictures of accounts keep their colors.
                if (icon instanceof android.widget.ImageView image && host.isTintable(icon)) {
                    Integer last = iconColors.get(image);
                    if (last == null || last != color) {
                        iconColors.put(image, color);
                        image.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
                    }
                }
                drawView(canvas, icon, centerX, iconCenterY, ICON_SIZE);
            }

            TextView label = host.getLabel(tab);
            if (label == null || TextUtils.isEmpty(label.getText())) continue;
            final String text = label.getText().toString();
            labelPaint.setColor(color);
            labelPaint.setTypeface(label.getTypeface());
            final float room = slot - Dim.dp(4);
            float size = LABEL_SIZE;
            labelPaint.setTextSize(size);
            final float width = labelPaint.measureText(text);
            if (width > room && width > 0) {
                size = Math.max(MIN_LABEL_SIZE, size * room / width);
                labelPaint.setTextSize(size);
            }
            CharSequence fitted = TextUtils.ellipsize(text, new android.text.TextPaint(labelPaint), room,
                    TextUtils.TruncateAt.END);
            canvas.drawText(fitted.toString(), centerX, baseline, labelPaint);
        }
        slotRect.setEmpty();
    }

    private static void drawView(Canvas canvas, View view, float centerX, float centerY, int size) {
        final int width = view.getWidth();
        final int height = view.getHeight();
        if (width <= 0 || height <= 0) return;
        final float scale = Math.min(1.5f, size / (float) Math.max(width, height));
        final int save = canvas.save();
        canvas.translate(centerX - width * scale / 2, centerY - height * scale / 2);
        canvas.scale(scale, scale);
        view.draw(canvas);
        canvas.restoreToCount(save);
    }

    // Springs.

    /**
     * A damped spring, stepped with the frames.
     */
    private static final class Spring {
        final float stiffness;
        final float damping;
        float value;
        float velocity;
        float target;

        Spring(float stiffness, float dampingRatio) {
            this.stiffness = stiffness;
            this.damping = 2 * dampingRatio * (float) Math.sqrt(stiffness);
        }

        /**
         * @return If it still moves.
         */
        boolean step(float seconds) {
            // Small steps keep the spring stable whatever the frame time.
            float remaining = seconds;
            while (remaining > 0) {
                final float dt = Math.min(remaining, 1 / 240f);
                final float force = -stiffness * (value - target) - damping * velocity;
                velocity += force * dt;
                value += velocity * dt;
                remaining -= dt;
            }
            final boolean moving = Math.abs(value - target) > 0.002f * Math.max(1, Math.abs(target) / 100)
                    || Math.abs(velocity) > 0.01f;
            if (!moving) {
                value = target;
                velocity = 0;
            }
            return moving;
        }
    }

    private boolean stepSprings() {
        final long now = SystemClock.elapsedRealtimeNanos();
        float seconds = lastFrameNanos == 0 ? 1 / 60f : (now - lastFrameNanos) / 1e9f;
        lastFrameNanos = now;
        seconds = Math.min(seconds, 1 / 20f);
        final boolean movingX = pillX.step(seconds);
        final boolean movingLift = lift.step(seconds);
        // The value of the lift may overshoot, which makes the bubble wobble like a drop.
        return movingX || movingLift || touching;
    }

    // Touch.

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        // Touches outside the capsule go to the app.
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            final float y = event.getY();
            if (capsule.isEmpty() || event.getX() < capsule.left || event.getX() > capsule.right
                    || y < capsule.top - Dim.dp(4) || y > capsule.bottom + Dim.dp(4)) {
                return false;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (tabs.isEmpty()) return false;
        final float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                touching = true;
                dragging = false;
                longPressed = false;
                downX = x;
                downY = event.getY();
                lastMoveX = x;
                lastMoveTime = event.getEventTime();
                dragVelocity = 0;
                lastTouchedIndex = slotAt(x);
                pressedTab = tabs.get(lastTouchedIndex);
                // The pill lifts into a bubble and goes to the touched button.
                pillX.target = slotCenter(lastTouchedIndex);
                lift.target = 1;
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!dragging && !longPressed && Math.abs(x - downX) > touchSlop) {
                    dragging = true;
                    removeCallbacks(longPress);
                }
                if (dragging) {
                    final long time = event.getEventTime();
                    if (time > lastMoveTime) {
                        final float velocity = (x - lastMoveX) * 1000f / (time - lastMoveTime);
                        dragVelocity = dragVelocity * 0.6f + velocity * 0.4f;
                    }
                    lastMoveX = x;
                    lastMoveTime = time;
                    // The bubble follows the finger closely, through its spring.
                    pillX.target = Math.max(capsule.left, Math.min(capsule.right, x));
                    final int index = slotAt(x);
                    if (index != lastTouchedIndex) {
                        lastTouchedIndex = index;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress);
                final int index = dragging ? slotAt(pillX.target) : slotAt(downX);
                endTouch(index);
                if (!longPressed && index >= 0 && index < tabs.size()) {
                    host.click(tabs.get(index));
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress);
                endTouch(selectedIndex);
                return true;
            }
            default -> {
                return true;
            }
        }
    }

    private void endTouch(int index) {
        touching = false;
        dragging = false;
        dragVelocity = 0;
        lift.target = 0;
        if (index >= 0) pillX.target = slotCenter(index);
        pressedTab = null;
        invalidate();
    }

    private void onLongPress() {
        if (!touching || dragging || pressedTab == null) return;
        longPressed = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        host.longClick(pressedTab);
    }
}
