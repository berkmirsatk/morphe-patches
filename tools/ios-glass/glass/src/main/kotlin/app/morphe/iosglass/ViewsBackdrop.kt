package app.morphe.iosglass

import android.graphics.Canvas
import android.graphics.RenderNode
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.Backdrop

/**
 * A backdrop for Kyant's Liquid Glass made of the Android views behind a view, such as the pages of the app
 * behind the tab bar. The views are recorded into a render node, which only refers to their drawings, so it is
 * fast and follows them by itself. Videos (surface and texture views) and one excluded view, such as the player,
 * are left out.
 */
class ViewsBackdrop(
    private val host: View,
    private val excluded: () -> View?,
) : Backdrop {

    override val isCoordinatesDependent: Boolean = true

    private val node = RenderNode("IosGlassBackdrop")
    private val hostLocation = IntArray(2)
    private val sourceLocation = IntArray(2)
    private val sources = ArrayList<View>()
    private var recordedGeneration = -1L
    private var recording = false

    /**
     * Changed before each frame, so the views are recorded once per frame.
     */
    var generation = 0L

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?
    ) {
        val coordinates = coordinates ?: return
        drawIntoCanvas { composeCanvas ->
            val canvas = composeCanvas.nativeCanvas
            if (!canvas.isHardwareAccelerated || recording) return@drawIntoCanvas
            record()
            val position = coordinates.positionInWindow()
            val save = canvas.save()
            // The node is in the coordinates of the window.
            canvas.translate(-position.x, -position.y)
            canvas.drawRenderNode(node)
            canvas.restoreToCount(save)
        }
    }

    private fun record() {
        if (recordedGeneration == generation && node.hasDisplayList()) return
        recordedGeneration = generation
        val root = host.rootView ?: return
        val width = root.width
        val height = root.height
        if (width <= 0 || height <= 0) return

        sources.clear()
        collectViewsBehind(host, sources)
        node.setPosition(0, 0, width, height)
        val recordingCanvas = node.beginRecording(width, height)
        recording = true
        try {
            val skip = excluded()
            for (source in sources) {
                source.getLocationInWindow(sourceLocation)
                val save = recordingCanvas.save()
                recordingCanvas.translate(sourceLocation[0].toFloat(), sourceLocation[1].toFloat())
                drawSkipping(recordingCanvas, source, skip)
                recordingCanvas.restoreToCount(save)
            }
        } finally {
            recording = false
            node.endRecording()
            sources.clear()
        }
    }

    companion object {
        /**
         * The views drawn before the host, in the order they are drawn.
         */
        fun collectViewsBehind(target: View, out: MutableList<View>) {
            var child: View = target
            var parent: ViewParent? = target.parent
            while (parent is ViewGroup) {
                val index = parent.indexOfChild(child)
                var insertAt = 0
                for (i in 0 until index) {
                    val view = parent.getChildAt(i)
                    if (view.visibility == View.VISIBLE && view.width > 0 && view.height > 0 && view.alpha > 0) {
                        out.add(insertAt++, view)
                    }
                }
                child = parent
                parent = parent.parent
            }
        }

        private fun isSurface(view: View) = view is SurfaceView || view is TextureView

        private fun holdsSkipped(group: ViewGroup, skip: View?): Boolean {
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child === skip || isSurface(child)) return true
                if (child is ViewGroup && holdsSkipped(child, skip)) return true
            }
            return false
        }

        /**
         * Draws a view without its surface views and the skipped view. Only the groups that hold one of them are
         * drawn view by view; the others are drawn from their own render nodes.
         */
        private fun drawSkipping(canvas: Canvas, view: View, skip: View?) {
            if (view === skip || isSurface(view)) return
            if (view !is ViewGroup || !holdsSkipped(view, skip)) {
                view.draw(canvas)
                return
            }
            val save = canvas.save()
            view.background?.let { background ->
                canvas.translate(view.scrollX.toFloat(), view.scrollY.toFloat())
                background.draw(canvas)
                canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
            }
            if (view.clipToPadding) {
                canvas.clipRect(
                    view.scrollX + view.paddingLeft, view.scrollY + view.paddingTop,
                    view.scrollX + view.width - view.paddingRight, view.scrollY + view.height - view.paddingBottom
                )
            }
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                if (child.visibility != View.VISIBLE || child.alpha <= 0 || child === skip || isSurface(child)) continue
                val childSave = canvas.save()
                canvas.translate(child.left.toFloat(), child.top.toFloat())
                canvas.concat(child.matrix)
                if (view.clipChildren) canvas.clipRect(0, 0, child.width, child.height)
                if (child.alpha < 1) canvas.saveLayerAlpha(0f, 0f, child.width.toFloat(), child.height.toFloat(), (255 * child.alpha).toInt())
                canvas.translate(-child.scrollX.toFloat(), -child.scrollY.toFloat())
                drawSkipping(canvas, child, skip)
                canvas.restoreToCount(childSave)
            }
            canvas.restoreToCount(save)
        }
    }
}
