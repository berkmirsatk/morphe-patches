/*
 * iOS theme: the tab bar of iOS 26, drawn over the glass navigation bar.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.LiquidGlass;

/**
 * The tab bar of iOS 26, drawn as the foreground of the navigation bar of the app: a floating capsule of Liquid
 * Glass with the buttons spread evenly in it, each an icon above a small label, the selected one in the accent
 * color, and the search button as a round piece of the same glass at the end.
 * <p>
 * The buttons of the app stay where they are, but they are not shown: their icons and labels are drawn here, in
 * the places of the tab bar of iOS. The touches are handled by {@link GlassTabSwipe}, which finds the button under
 * the finger with {@link #findTab(float)}.
 */
public final class IosTabBar extends Drawable {

    /**
     * The buttons of the app.
     */
    public interface Source {
        /**
         * @return The group that holds the buttons, or null.
         */
        @Nullable
        ViewGroup getTabs();

        /**
         * @return The button shown as the round accessory, such as search, or null.
         */
        @Nullable
        View getAccessory();

        /**
         * @return The selected button, or null.
         */
        @Nullable
        View getSelected();

        /**
         * @return The view that shows the icon of a button, or null.
         */
        @Nullable
        View getIcon(View tab);

        /**
         * @return The label of a button, or null.
         */
        @Nullable
        TextView getLabel(View tab);

        /**
         * @return If the bar is drawn over a dark background, such as with the dark theme.
         */
        boolean isDark();
    }

    // Sizes of the tab bar of iOS 26.
    private static final int SIDE_MARGIN = Dim.dp(16);
    private static final int ACCESSORY_GAP = Dim.dp(10);
    private static final int ICON_SIZE = Dim.dp(26);
    private static final int ACCESSORY_ICON_SIZE = Dim.dp(24);
    /**
     * Room between the icon and its label.
     */
    private static final int LABEL_GAP = Dim.dp(4);
    private static final float LABEL_SIZE = Dim.dp(12);
    private static final float MIN_LABEL_SIZE = Dim.dp(9);
    /**
     * Room between the buttons at the ends and the ends of the capsule.
     */
    private static final int CAPSULE_PADDING = Dim.dp(4);

    private final Source source;
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF capsule = new RectF();
    private final RectF accessory = new RectF();
    private boolean hasAccessory;
    private final List<View> tabs = new ArrayList<>();

    public IosTabBar(Source source) {
        this.source = source;
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(LABEL_SIZE);
    }

    /**
     * Lays the tab bar out in the navigation bar.
     *
     * @param width  The width of the navigation bar.
     * @param top    The top of the capsule.
     * @param bottom The bottom of the capsule.
     */
    public void layout(int width, float top, float bottom) {
        tabs.clear();
        View accessoryTab = source.getAccessory();
        ViewGroup group = source.getTabs();
        if (group != null) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View tab = group.getChildAt(i);
                if (tab != accessoryTab && tab.getVisibility() == View.VISIBLE) tabs.add(tab);
            }
        }

        final float height = bottom - top;
        hasAccessory = accessoryTab != null && accessoryTab.getVisibility() == View.VISIBLE;
        float right = width - SIDE_MARGIN;
        if (hasAccessory) {
            accessory.set(right - height, top, right, bottom);
            right -= height + ACCESSORY_GAP;
        }
        capsule.set(SIDE_MARGIN, top, right, bottom);
    }

    public RectF getCapsule() {
        return capsule;
    }

    /**
     * @return If there is a round accessory, set to out.
     */
    public boolean getAccessory(RectF out) {
        if (!hasAccessory) return false;
        out.set(accessory);
        return true;
    }

    /**
     * @return If the place of the button in the capsule was set to out.
     */
    public boolean getSlot(@Nullable View tab, RectF out) {
        final int index = tab == null ? -1 : tabs.indexOf(tab);
        if (index < 0) return false;
        final float slotWidth = (capsule.width() - 2 * CAPSULE_PADDING) / tabs.size();
        final float left = capsule.left + CAPSULE_PADDING + slotWidth * index;
        out.set(left, capsule.top, left + slotWidth, capsule.bottom);
        return true;
    }

    /**
     * @return The button under this x of the navigation bar, or the nearest one, the accessory left out.
     */
    @Nullable
    public View findTab(float x) {
        if (tabs.isEmpty()) return null;
        final float slotWidth = (capsule.width() - 2 * CAPSULE_PADDING) / tabs.size();
        if (slotWidth <= 0) return null;
        final int index = (int) Math.floor((x - capsule.left - CAPSULE_PADDING) / slotWidth);
        return tabs.get(Math.max(0, Math.min(tabs.size() - 1, index)));
    }

    public boolean isOnAccessory(float x, float y) {
        return hasAccessory && x >= accessory.left - ACCESSORY_GAP / 2f && x <= accessory.right
                && y >= accessory.top && y <= accessory.bottom;
    }

    /**
     * A summary of what is drawn, which changes when the bar has to be drawn again: the selected button, and the
     * icons and labels of the buttons.
     */
    public int contentHash() {
        int hash = System.identityHashCode(source.getSelected());
        hash = 31 * hash + (source.isDark() ? 1 : 0);
        hash = 31 * hash + LiquidGlass.getAccentColor();
        ViewGroup group = source.getTabs();
        if (group == null) return hash;
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View tab = group.getChildAt(i);
            hash = 31 * hash + System.identityHashCode(tab) + tab.getVisibility();
            View icon = source.getIcon(tab);
            hash = 31 * hash + iconHash(icon);
            TextView label = source.getLabel(tab);
            if (label != null) hash = 31 * hash + Objects.hashCode(label.getText().toString());
        }
        return hash;
    }

    private static int iconHash(@Nullable View view) {
        if (view == null) return 0;
        int hash = view.getWidth() * 31 + view.getHeight();
        if (view instanceof ImageView image) {
            hash = 31 * hash + System.identityHashCode(image.getDrawable());
        } else if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                hash = 31 * hash + iconHash(group.getChildAt(i));
            }
        }
        return hash;
    }

    private final RectF slot = new RectF();

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (capsule.width() <= 0) return;
        final int accent = LiquidGlass.getAccentColor();
        final int normal = source.isDark() ? 0xFFFFFFFF : 0xFF000000;
        View selected = source.getSelected();

        // The icon and the label are in the middle of the capsule, as one block.
        labelPaint.setTextSize(LABEL_SIZE);
        Paint.FontMetrics metrics = labelPaint.getFontMetrics();
        final float labelHeight = metrics.descent - metrics.ascent;
        final float blockTop = capsule.centerY() - (ICON_SIZE + LABEL_GAP + labelHeight) / 2;
        final float iconCenterY = blockTop + ICON_SIZE / 2f;
        final float baseline = blockTop + ICON_SIZE + LABEL_GAP - metrics.ascent;

        for (View tab : tabs) {
            if (!getSlot(tab, slot)) continue;
            final int color = tab == selected ? accent : normal;

            View icon = source.getIcon(tab);
            if (icon != null) {
                drawView(canvas, icon, slot.centerX(), iconCenterY, ICON_SIZE);
            }

            TextView label = source.getLabel(tab);
            if (label != null && !TextUtils.isEmpty(label.getText())) {
                labelPaint.setColor(color);
                labelPaint.setTypeface(label.getTypeface());
                // A long label is made smaller to fit, as on iOS, and only then cut.
                final String text = label.getText().toString();
                final float room = slot.width() - Dim.dp(6);
                float size = LABEL_SIZE;
                labelPaint.setTextSize(size);
                final float width = labelPaint.measureText(text);
                if (width > room && width > 0) {
                    size = Math.max(MIN_LABEL_SIZE, size * room / width);
                    labelPaint.setTextSize(size);
                }
                CharSequence fitted = TextUtils.ellipsize(text, new android.text.TextPaint(labelPaint),
                        room, TextUtils.TruncateAt.END);
                canvas.drawText(fitted.toString(), slot.centerX(), baseline, labelPaint);
            }
        }

        if (hasAccessory) {
            View accessoryTab = source.getAccessory();
            View icon = accessoryTab == null ? null : source.getIcon(accessoryTab);
            if (icon != null) {
                drawView(canvas, icon, accessory.centerX(), accessory.centerY(), ACCESSORY_ICON_SIZE);
            }
        }
    }

    /**
     * Draws a view scaled into a square of this size around a center.
     */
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

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        invalidateSelf();
    }
}
