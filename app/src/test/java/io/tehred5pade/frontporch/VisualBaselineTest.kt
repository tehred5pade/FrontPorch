package io.tehred5pade.frontporch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Baseline screenshot test for the legacy XML layout `view_offline_video_player.xml`.
 * Captures the inflated PlayerView (match_parent, resize_mode=fit, useController=false,
 * shutter background black) across its initial state.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class VisualBaselineTest {

    private fun saveScreenshot(bitmap: Bitmap, fileName: String) {
        val localDir = File("build/outputs/screenshots/${this::class.java.simpleName}")
        if (!localDir.exists()) {
            localDir.mkdirs()
        }
        val file = File(localDir, "$fileName.png")
        try {
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            println("SCREENSHOT_DIR: ${localDir.absolutePath}")
        } catch (e: java.io.IOException) {
            e.printStackTrace()
        }
    }

    @Test
    fun captureViewOfflineVideoPlayer() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Inflate the target layout with the app theme.
        val view = LayoutInflater.from(context).inflate(R.layout.view_offline_video_player, null)

        // Real assertions on the inflated view.
        assertTrue("Expected a PlayerView", view is PlayerView)
        val playerView = view as PlayerView
        assertFalse("PlayerView must have controller disabled (use_controller=false)", playerView.useController)

        // Measure and lay out with the display size so match_parent resolves.
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        assertTrue("Inflated PlayerView must occupy the display size", view.measuredWidth > 0 && view.measuredHeight > 0)
        assertTrue("Inflated PlayerView must be enabled", view.isEnabled)

        // Capture: draw the view onto a Canvas (takeScreenshot is not available for
        // non-Activity views under Robolectric) with an opaque white background.
        val bitmap = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        view.draw(canvas)
        saveScreenshot(bitmap, "captureViewOfflineVideoPlayer_01_initial")
    }
}
