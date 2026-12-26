package dev.sevin.ctrl.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.ByteArrayOutputStream

data class ScreenshotResult(
    val jpeg: ByteArray?,
    val base64: String?,
    val secureBlack: Boolean,
    val error: String? = null,
)

class ScreenCaptureManager(private val context: Context) {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null

    val ready: Boolean get() = projection != null

    fun start(resultCode: Int, data: Intent) {
        // Consume this consent token once. Android 14+ rejects a reused result Intent.
        if (projection != null) return
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = try {
            mgr.getMediaProjection(resultCode, data)
        } catch (_: Exception) {
            null
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
            }
        }, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        display?.release()
        reader?.close()
        projection?.stop()
        display = null
        reader = null
        projection = null
    }

    fun capture(maxWidth: Int = 720, quality: Int = 55): ScreenshotResult {
        val proj = projection ?: return ScreenshotResult(null, null, false, "Screen capture is not granted")
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val srcW = metrics.widthPixels
        val srcH = metrics.heightPixels
        val scale = if (srcW > maxWidth) maxWidth.toFloat() / srcW else 1f
        val w = (srcW * scale).toInt().coerceAtLeast(1)
        val h = (srcH * scale).toInt().coerceAtLeast(1)

        val imageReader = ImageReader.newInstance(srcW, srcH, PixelFormat.RGBA_8888, 2)
        reader = imageReader
        display = proj.createVirtualDisplay(
            "ctrl-cap",
            srcW,
            srcH,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            null,
        )
        return try {
            Thread.sleep(180)
            val image = imageReader.acquireLatestImage()
                ?: return ScreenshotResult(null, null, false, "No frame")
            image.use { img ->
                val plane = img.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * srcW
                val bitmap = Bitmap.createBitmap(
                    srcW + rowPadding / pixelStride,
                    srcH,
                    Bitmap.Config.ARGB_8888,
                )
                bitmap.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, srcW, srcH)
                val scaled = if (scale < 1f) Bitmap.createScaledBitmap(cropped, w, h, true) else cropped
                val black = isMostlyBlack(scaled)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val bytes = out.toByteArray()
                ScreenshotResult(
                    jpeg = bytes,
                    base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                    secureBlack = black,
                    error = if (black) "Frame is black; the foreground app may use FLAG_SECURE" else null,
                )
            }
        } catch (e: Exception) {
            ScreenshotResult(null, null, false, e.message)
        } finally {
            display?.release()
            imageReader.close()
            display = null
            reader = null
        }
    }

    companion object {
        fun isMostlyBlack(bitmap: Bitmap, threshold: Int = 8, ratio: Float = 0.98f): Boolean {
            val w = bitmap.width
            val h = bitmap.height
            if (w == 0 || h == 0) return true
            var dark = 0
            var total = 0
            val stepX = (w / 24).coerceAtLeast(1)
            val stepY = (h / 24).coerceAtLeast(1)
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    val c = bitmap.getPixel(x, y)
                    val r = (c shr 16) and 0xff
                    val g = (c shr 8) and 0xff
                    val b = c and 0xff
                    if (r <= threshold && g <= threshold && b <= threshold) dark++
                    total++
                    x += stepX
                }
                y += stepY
            }
            return total > 0 && dark.toFloat() / total >= ratio
        }
    }
}
