// Copied from Kyant's AndroidLiquidGlass catalog (Apache License 2.0), https://github.com/Kyant0/AndroidLiquidGlass
package app.morphe.iosglass.kyant

import androidx.compose.runtime.withFrameNanos

/**
 * Waits for the next frame, of the frame clock of the composition.
 */
suspend fun awaitFrame() {
    withFrameNanos { }
}
