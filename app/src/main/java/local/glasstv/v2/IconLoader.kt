package local.glasstv.v2

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

internal data class IconPair(val idle: Bitmap, val focus: Bitmap) {
    fun drawable(side: Int): Drawable = ResolutionAwareIcon(idle, focus, side)
    val bytes get() = idle.byteCount + if (idle === focus) 0 else focus.byteCount
}

internal class IconLoader(private val context: Context) {
    private data class Key(val pkg: String, val activity: String, val side: Int)
    private val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, LinkedBlockingQueue())
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<Key, IconPair>(8 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: IconPair) = value.bytes
    }
    @Volatile private var generation = 0

    fun nextGrid() {
        generation++
        worker.queue.clear()
    }

    fun bind(view: ImageView, app: HomeApp, side: Int) {
        val key = Key(app.pkg, app.activity, side)
        cache.get(key)?.let { view.setImageDrawable(it.drawable(side)); return }
        view.setImageDrawable(Initial(app.label))
        val epoch = generation
        worker.execute {
            if (generation != epoch) return@execute
            val focusSide = ceil(side * 1.08).toInt().coerceAtLeast(side)
            val source by lazy { LogoArt.load(context, app) }
            val pair = try {
                BrandArtwork.render(context, app.pkg, side, focusSide) { source }
                    ?: IconPair(IconRaster.render(source, side), IconRaster.render(source, focusSide))
            } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
            if (pair != null && generation == epoch) main.post {
                if (generation == epoch) {
                    cache.put(key, pair)
                    view.setImageDrawable(pair.drawable(side))
                }
            }
        }
    }

    fun invalidatePackage(pkg: String?) {
        if (pkg == null) cache.evictAll()
        else for (key in cache.snapshot().keys) if (key.pkg == pkg) cache.remove(key)
    }

    fun close() {
        nextGrid()
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
        cache.evictAll()
    }

    private class Initial(label: String) : Drawable() {
        private val initial = label.trim().take(1).uppercase()
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        override fun draw(canvas: Canvas) {
            pen.textSize = minOf(bounds.width(), bounds.height()) * .52f
            canvas.drawText(initial, bounds.exactCenterX(),
                bounds.exactCenterY() - (pen.ascent() + pen.descent()) / 2, pen)
        }
        override fun setAlpha(value: Int) { pen.alpha = value; invalidateSelf() }
        override fun setColorFilter(value: ColorFilter?) { pen.colorFilter = value; invalidateSelf() }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
