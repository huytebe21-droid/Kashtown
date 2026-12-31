package local.glasstv.v2

import android.content.ContentResolver
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** The shipped thumbnails and the private photo thumbnail are small enough for the first frame. */
internal class WallpaperPreview(private val image: Bitmap) : Drawable() {
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val shade = Paint()
    private val dest = RectF()

    override fun onBoundsChange(bounds: Rect) {
        val scale = max(bounds.width().toFloat() / image.width, bounds.height().toFloat() / image.height)
        val w = image.width * scale / 2
        val h = image.height * scale / 2
        dest.set(bounds.exactCenterX() - w, bounds.exactCenterY() - h, bounds.exactCenterX() + w, bounds.exactCenterY() + h)
        shade.shader = HorizonArt.shading(bounds.height().coerceAtLeast(1))
    }
    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipRect(bounds)
        canvas.drawBitmap(image, null, dest, imagePaint)
        canvas.drawRect(bounds, shade)
        canvas.restoreToCount(save)
    }
    override fun setAlpha(value: Int) {}
    override fun setColorFilter(value: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE

    companion object {
        fun stock(context: Context, variant: String): WallpaperPreview {
            val id = when (variant) {
                "green" -> R.drawable.green_photo_preview
                "original" -> R.drawable.green_original_preview
                else -> R.drawable.alpine_preview
            }
            return WallpaperPreview(BitmapFactory.decodeResource(context.resources, id))
        }

        fun cachedPhoto(file: File): WallpaperPreview? =
            if (file.isFile) BitmapFactory.decodeFile(file.path)?.let(::WallpaperPreview) else null

        fun photoFile(context: Context, photo: File) =
            File(context.cacheDir, "home-photo-${photo.lastModified()}-${photo.length()}.jpg")

        fun store(target: File, image: Bitmap) {
            val temp = File.createTempFile("home-thumb-", ".tmp", target.parentFile)
            try {
                val saved = temp.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 86, it) }
                if (saved && temp.renameTo(target)) {
                    target.parentFile?.listFiles { f -> f != target && f.name.startsWith("home-photo-") }
                        ?.forEach { it.delete() }
                }
            } finally { temp.delete() }
        }
    }
}

internal object PhotoReader {
    fun read(resolver: ContentResolver, uri: Uri, limit: Int): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val budget = kotlin.math.sqrt(8294400.0 / (w.toDouble() * h))
                val scale = minOf(1.0, limit.toDouble() / max(w, h), budget)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
            }
        }
        // Android 8 and 8.1 have BitmapFactory and the platform EXIF reader.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > limit ||
            bounds.outWidth.toLong() * bounds.outHeight / sample / sample > 8294400) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true }
        val original = checkNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) })
        val exif = try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        } catch (e: Exception) { null }
        val transform = Matrix()
        when (exif) {
            2 -> transform.setScale(-1f, 1f)
            3 -> transform.setRotate(180f)
            4 -> transform.setScale(1f, -1f)
            5 -> { transform.setRotate(90f); transform.postScale(-1f, 1f) }
            6 -> transform.setRotate(90f)
            7 -> { transform.setRotate(270f); transform.postScale(-1f, 1f) }
            8 -> transform.setRotate(270f)
        }
        if (transform.isIdentity) return original
        return Bitmap.createBitmap(original, 0, 0, original.width, original.height, transform, true)
            .also { if (it !== original) original.recycle() }
    }
}
