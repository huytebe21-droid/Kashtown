package local.glasstv.v2

import android.content.Context
import android.graphics.*
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View

/** The ordinary ImageView covers the surface until its first UHD buffer is ready. */
internal class NativeWallpaper(context: Context, bufferWidth: Int, private val ready: (Boolean) -> Unit) :
    SurfaceView(context), SurfaceHolder.Callback2 {
    private var artwork: Bitmap? = null
    private var presented = false
    private val pen = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val rect = Rect()

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
        holder.setFormat(PixelFormat.OPAQUE)
        holder.setFixedSize(bufferWidth, bufferWidth * 9 / 16)
        holder.addCallback(this)
        visibility = View.GONE
    }

    fun present(bitmap: Bitmap) {
        if (artwork === bitmap && presented) return
        clearCover()
        artwork = bitmap
        visibility = View.VISIBLE
        if (holder.surface.isValid) render(holder)
    }

    private fun clearCover() {
        presented = false
        ready(false)
    }

    fun clear() {
        clearCover()
        artwork = null
        visibility = View.GONE
    }

    private fun render(h: SurfaceHolder) {
        val image = artwork ?: return
        if (!h.surface.isValid) return
        try {
            val canvas = try { h.lockHardwareCanvas() } catch (e: Exception) { h.lockCanvas() } ?: return
            try {
                rect.set(0, 0, canvas.width, canvas.height)
                canvas.drawBitmap(image, null, rect, pen)
            } finally { h.unlockCanvasAndPost(canvas) }
            presented = true
            postOnAnimation {
                if (artwork === image && presented && h.surface.isValid && isShown) ready(true)
            }
        } catch (e: Exception) {
            clearCover()
            Log.w("GlassQuality", "Using the wallpaper preview", e)
        } catch (e: OutOfMemoryError) { clearCover() }
    }

    override fun surfaceCreated(h: SurfaceHolder) { clearCover() }
    override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) { render(h) }
    override fun surfaceDestroyed(h: SurfaceHolder) { clearCover() }
    override fun surfaceRedrawNeeded(h: SurfaceHolder) { if (!presented) render(h) }
}
