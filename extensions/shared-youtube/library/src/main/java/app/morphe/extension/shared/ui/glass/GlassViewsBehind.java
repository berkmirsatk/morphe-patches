/*
 * iOS theme: the views behind a glass view.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui.glass;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.util.List;

/**
 * Finds the views drawn before a glass view, which are behind it, for {@link GlassBackdrop}.
 */
public final class GlassViewsBehind {

    /**
     * Adds the views drawn before the target, in the order they are drawn: the earlier siblings of the target
     * and of each of its parents. Views that hold the excluded view are left out, such as the player.
     */
    public static void collect(View target, @Nullable View excluded, List<View> out) {
        View child = target;
        for (ViewParent parent = target.getParent(); parent instanceof ViewGroup group; parent = group.getParent()) {
            final int index = group.indexOfChild(child);
            int insertAt = 0;
            for (int i = 0; i < index; i++) {
                View view = group.getChildAt(i);
                if (view.getVisibility() == View.VISIBLE && view.getWidth() > 0 && view.getHeight() > 0
                        && view.getAlpha() > 0 && !holds(view, excluded)) {
                    // The views of the outer groups are drawn first.
                    out.add(insertAt++, view);
                }
            }
            child = group;
        }
    }

    private static boolean holds(View view, @Nullable View descendant) {
        for (View current = descendant; current != null;
             current = current.getParent() instanceof View parent ? parent : null) {
            if (current == view) return true;
        }
        return false;
    }

    private GlassViewsBehind() {
    }
}
