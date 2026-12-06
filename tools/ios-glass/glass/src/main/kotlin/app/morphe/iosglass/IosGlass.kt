package app.morphe.iosglass

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.morphe.iosglass.kyant.LiquidBottomTab
import app.morphe.iosglass.kyant.LiquidBottomTabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The navigation bar of the app, for the tab bar of iOS.
 */
interface TabBarHost {
    /** The navigation bar of the app, which is followed and not shown, or null. */
    fun bar(): View?

    /** The shown buttons of the app, in their order. */
    fun tabs(): List<View>

    /** The index of the selected button in [tabs], or -1. */
    fun selectedIndex(): Int

    /** The view that shows the icon of a button, or null. */
    fun icon(tab: View): View?

    /** If the icon is drawn in the color of the text, not a picture such as of an account. */
    fun isTintable(icon: View): Boolean

    fun label(tab: View): String

    /** Opens the page of a button, as a tap on it does. */
    fun select(tab: View)

    fun isDark(): Boolean

    /** The color of the selected button. */
    fun accentColor(): Int

    /** A view left out of the glass, such as the player, or null. */
    fun excluded(): View?
}

/**
 * The tab bar of iOS 26, drawn with Kyant's Liquid Glass (https://github.com/Kyant0/AndroidLiquidGlass,
 * Apache License 2.0) in a Compose view laid over the app.
 */
object IosGlass {

    /**
     * Lays the tab bar over the activity of the navigation bar, once per activity.
     *
     * @return If the tab bar is shown.
     */
    @JvmStatic
    fun attachTabBar(bar: View, host: TabBarHost): Boolean {
        return try {
            val activity = findActivity(bar.context) ?: return false
            val content = activity.findViewById<ViewGroup>(android.R.id.content) as? FrameLayout ?: return false
            for (i in 0 until content.childCount) {
                if (content.getChildAt(i).getTag(TAG_KEY) == TAG_VALUE) return true
            }
            try {
                TabBarOverlay(activity, content, host).attach()
            } catch (ex: Throwable) {
                // Nothing half made is left over.
                for (i in content.childCount - 1 downTo 0) {
                    if (content.getChildAt(i).getTag(TAG_KEY) == TAG_VALUE) content.removeViewAt(i)
                }
                throw ex
            }
            true
        } catch (ex: Throwable) {
            android.util.Log.e("Morphe", "iOS glass tab bar failure", ex)
            showError(bar.context, ex)
            false
        }
    }

    /**
     * Shows why the tab bar could not start, so it can be reported.
     */
    private fun showError(context: Context, ex: Throwable) {
        try {
            var cause: Throwable = ex
            while (cause.cause != null && cause.cause !== cause) cause = cause.cause!!
            val frame = cause.stackTrace.firstOrNull { it.className.startsWith("app.morphe") }
                ?: cause.stackTrace.firstOrNull()
            val text = "iOS glass: ${cause.javaClass.simpleName}: ${cause.message}\n" +
                "${frame?.className?.substringAfterLast('.')}.${frame?.methodName}:${frame?.lineNumber}"
            android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
        }
    }

    private fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    // A tag that marks the overlay. A key of the framework, so it is a valid resource id in any app.
    internal val TAG_KEY = android.R.id.custom
    internal const val TAG_VALUE = "morphe_ios_glass_tab_bar"
}

/**
 * The lifecycle of the Compose view, which follows the activity. The views of the app hold their own lifecycle,
 * of their own copy of the libraries, which the Compose of the glass cannot read.
 */
private class GlassOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    init {
        savedState.performAttach()
        savedState.performRestore(null)
    }

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    fun move(state: Lifecycle.State) {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = state
    }
}

private class TabBarOverlay(
    private val activity: Activity,
    private val content: FrameLayout,
    private val host: TabBarHost,
) {
    private val owner = GlassOwner()
    private val view = ComposeView(activity)
    private val backdrop = ViewsBackdrop(view) { host.excluded() }

    // What the composition reads.
    private var tabs by mutableStateOf<List<View>>(emptyList())
    private var selected by mutableIntStateOf(-1)
    private var dark by mutableStateOf(true)
    private var accent by mutableIntStateOf(0xFF0A84FF.toInt())
    private var bottomRoom by mutableFloatStateOf(0f)
    private var frame by mutableIntStateOf(0)

    private var lastHash = 0
    private var lastSelectTab: View? = null
    private var lastSelectTime = 0L

    /**
     * Opens a button once: the tap and the end of the drag of the same touch both ask for it.
     */
    private fun select(tab: View) {
        val now = android.os.SystemClock.uptimeMillis()
        if (tab === lastSelectTab && now - lastSelectTime < 350) return
        lastSelectTab = tab
        lastSelectTime = now
        host.select(tab)
    }

    private fun contentHash(tabs: List<View>): Int {
        var hash = 0
        for (tab in tabs) {
            val icon = host.icon(tab)
            hash = 31 * hash + System.identityHashCode(icon)
            if (icon is android.widget.ImageView) hash = 31 * hash + System.identityHashCode(icon.drawable)
            if (icon is ViewGroup) for (i in 0 until icon.childCount) {
                val child = icon.getChildAt(i)
                hash = 31 * hash + (if (child is android.widget.ImageView) System.identityHashCode(child.drawable) else child.width)
            }
            hash = 31 * hash + host.label(tab).hashCode()
        }
        val sources = ArrayList<View>()
        ViewsBackdrop.collectViewsBehind(view, sources)
        for (source in sources) hash = 31 * hash + System.identityHashCode(source)
        return hash
    }

    private val barLocation = IntArray(2)
    private val ownLocation = IntArray(2)

    fun attach() {
        view.setTag(IosGlass.TAG_KEY, IosGlass.TAG_VALUE)
        view.setViewTreeLifecycleOwner(owner)
        view.setViewTreeSavedStateRegistryOwner(owner)

        // A recomposer of its own, not one of the window, which would be looked up in the views of the app.
        val context = AndroidUiDispatcher.CurrentThread
        val recomposer = Recomposer(context)
        CoroutineScope(context).launch { recomposer.runRecomposeAndApplyChanges() }
        view.setParentCompositionContext(recomposer)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        view.setContent { TabBar() }

        val density = activity.resources.displayMetrics.density
        content.addView(
            view,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (120 * density).toInt(), Gravity.BOTTOM)
        )
        owner.move(Lifecycle.State.RESUMED)

        activity.application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) { if (a === activity) owner.move(Lifecycle.State.RESUMED) }
            override fun onActivityPaused(a: Activity) { if (a === activity) owner.move(Lifecycle.State.STARTED) }
            override fun onActivityStopped(a: Activity) { if (a === activity) owner.move(Lifecycle.State.CREATED) }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {
                if (a === activity) {
                    owner.move(Lifecycle.State.DESTROYED)
                    recomposer.cancel()
                    activity.application.unregisterActivityLifecycleCallbacks(this)
                }
            }
        })

        follow()
    }

    /**
     * Follows the navigation bar of the app, which is not shown: its place, also while the app slides it away,
     * whether it is shown, and its buttons.
     */
    private fun follow() {
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                try {
                    if (!view.isAttachedToWindow) return true
                    val bar = host.bar()
                    if (bar == null) {
                        if (view.visibility != View.GONE) view.visibility = View.GONE
                        return true
                    }
                    if (bar.alpha != 0f) bar.alpha = 0f
                    val shown = bar.isShown && bar.height > 0
                    val visibility = if (shown) View.VISIBLE else View.GONE
                    if (view.visibility != visibility) view.visibility = visibility
                    if (!shown) return true

                    val density = activity.resources.displayMetrics.density
                    bar.getLocationInWindow(barLocation)
                    val barBottom = barLocation[1] + bar.height
                    val room = maxOf(bar.paddingBottom.toFloat(), 8 * density)
                    val height = (96 * density + room).toInt()
                    val params = view.layoutParams
                    if (params.height != height) {
                        params.height = height
                        view.layoutParams = params
                    }
                    view.getLocationInWindow(ownLocation)
                    val ownBottom = ownLocation[1] - view.translationY + view.height
                    val translation = barBottom - ownBottom
                    if (kotlin.math.abs(translation - view.translationY) > 0.5f) view.translationY = translation

                    val newTabs = host.tabs()
                    if (newTabs != tabs) tabs = newTabs
                    val index = host.selectedIndex()
                    if (index != selected) selected = index
                    val isDark = host.isDark()
                    if (isDark != dark) dark = isDark
                    val color = host.accentColor()
                    if (color != accent) accent = color
                    if (room / density != bottomRoom) bottomRoom = room / density
                    backdrop.generation++
                    // Drawn again only when the icons or the views behind change, not on every frame.
                    val hash = contentHash(newTabs)
                    if (hash != lastHash) {
                        lastHash = hash
                        frame++
                    }
                } catch (ex: Throwable) {
                    android.util.Log.e("Morphe", "iOS glass tab bar follow failure", ex)
                }
                return true
            }
        })
    }

    @Composable
    private fun TabBar() {
        val currentTabs = tabs
        if (currentTabs.isEmpty()) return
        val light = !dark
        val contentColor = if (light) Color.Black else Color.White
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 16.dp, bottom = bottomRoom.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            key(currentTabs.size) {
                LiquidBottomTabs(
                    selectedTabIndex = { selected.coerceIn(0, currentTabs.size - 1) },
                    onTabSelected = { index -> currentTabs.getOrNull(index)?.let { select(it) } },
                    backdrop = backdrop,
                    tabsCount = currentTabs.size,
                    isLightTheme = light,
                    accentColor = Color(accent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    currentTabs.forEachIndexed { index, tab ->
                        LiquidBottomTab({ select(tab) }) {
                            TabIcon(tab, contentColor)
                            BasicText(
                                host.label(tab),
                                style = TextStyle(contentColor, 11.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                                    minFontSize = 8.sp, maxFontSize = 11.sp
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * The icon of a button of the app, drawn from its view.
     */
    @Composable
    private fun TabIcon(tab: View, color: Color) {
        // Read here, so the icon is drawn again when it changes.
        val redraw = frame
        Box(
            Modifier
                .size(26.dp)
                .drawBehind {
                    redraw.hashCode()
                    val icon = host.icon(tab) ?: return@drawBehind
                    if (icon.width <= 0 || icon.height <= 0) return@drawBehind
                    if (host.isTintable(icon) && icon is android.widget.ImageView) {
                        val argb = android.graphics.Color.argb(
                            (color.alpha * 255).toInt(), (color.red * 255).toInt(),
                            (color.green * 255).toInt(), (color.blue * 255).toInt()
                        )
                        if (icon.getTag(TINT_KEY) != argb) {
                            icon.setTag(TINT_KEY, argb)
                            icon.setColorFilter(argb, android.graphics.PorterDuff.Mode.SRC_IN)
                        }
                    }
                    val scale = minOf(1.5f, size.width / maxOf(icon.width, icon.height))
                    drawIntoCanvas { canvas ->
                        val native = canvas.nativeCanvas
                        val save = native.save()
                        native.translate(
                            (size.width - icon.width * scale) / 2f,
                            (size.height - icon.height * scale) / 2f
                        )
                        native.scale(scale, scale)
                        icon.draw(native)
                        native.restoreToCount(save)
                    }
                }
        )
    }

    private companion object {
        // A key of the framework for the tint of an icon, a valid resource id in any app.
        val TINT_KEY = android.R.id.icon
    }
}
