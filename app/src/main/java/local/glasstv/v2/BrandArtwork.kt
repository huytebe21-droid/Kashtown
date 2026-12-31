package local.glasstv.v2

import android.content.Context
import android.graphics.*
import org.json.JSONObject

/**
 * Brand contours were traced from the original high-resolution logos. Their
 * shapes are drawn as anti-aliased paths on the device Canvas, the same way
 * the glass outlines and toolbar symbols are drawn. Complex gradients use a
 * prefiltered texture clipped to the exact vector outline.
 */
internal object BrandArtwork {
    private val packages=mapOf(
        "com.happproxy" to "happ",
        "top.rootu.lampa" to "lampa",
        "com.vk.tv" to "vk",
        "com.google.android.youtube.tv" to "youtube",
        "com.google.android.youtube" to "youtube",
        "ru.kinopoisk.tv" to "kinopoisk",
        "ru.ivi.client" to "ivi",
        "ru.rutube.app.tv" to "rutube",
        "ru.rutube.app" to "rutube",
        "ru.rt.video.app.tv" to "wink",
        "com.google.android.youtube.tvmusic" to "music",
        "com.google.android.apps.youtube.music" to "music",
        "com.lazycatsoftware.lmd" to "lazy",
        "ru.vk.store.tv" to "appstore",
        "org.localsend.localsend_app" to "localsend",
        "com.alphainventor.filemanager" to "files"
    )
    private data class Layer(val path:Path,val color:Int,val gradient:Shader?,val texture:Boolean)
    private data class Spec(val w:Int,val h:Int,val layers:List<Layer>)
    private var catalog:JSONObject?=null
    private val specs=mutableMapOf<String,Spec>()
    @Synchronized
    private fun specification(context: Context, key: String): Spec {
        val data = catalog ?: JSONObject(context.resources.openRawResource(R.raw.brand_paths)
            .bufferedReader(Charsets.UTF_8).use { it.readText() }).also { catalog = it }
        return specs.getOrPut(key) { parse(data.getJSONObject(key)) }
    }

    fun render(context: Context, packageName: String, idle: Int, focus: Int, texture: () -> Bitmap): IconPair? {
        val key = packages[packageName] ?: return null
        val spec = specification(context, key)
        val shader = if (spec.layers.any { it.texture }) {
            val image = texture()
            BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(spec.w.toFloat()/image.width, spec.h.toFloat()/image.height) })
            }
        } else null
        return IconPair(sample(spec, idle, shader), sample(spec, focus, shader))
    }

    // Average subpixel coverage at both endpoints. Focus never switches to a single-sample path.
    private fun sample(spec: Spec, side: Int, texture: Shader?): Bitmap {
        val pixels = side * 3
        val source = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(source)
            val factor = minOf(pixels.toFloat() / spec.w, pixels.toFloat() / spec.h)
            canvas.translate((pixels - spec.w * factor) / 2, (pixels - spec.h * factor) / 2)
            canvas.scale(factor, factor)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            for (layer in spec.layers) {
                paint.color = layer.color
                paint.shader = if (layer.texture) texture else layer.gradient
                canvas.drawPath(layer.path, paint)
            }
            return IconRaster.render(source, side)
        } finally { source.recycle() }
    }

    private fun parse(json:JSONObject):Spec {
        val w=json.getInt("w")
        val h=json.getInt("h")
        val array=json.getJSONArray("layers")
        val layers=(0 until array.length()).map {i ->
            val l=array.getJSONObject(i)
            val path=Path().apply {fillType=Path.FillType.EVEN_ODD}
            val cmds=l.getJSONArray("cmd")
            for(j in 0 until cmds.length()) {
                val command=cmds.getJSONArray(j)
                fun f(index:Int)=command.getDouble(index).toFloat()
                when(command.getInt(0)) {
                    0->path.moveTo(f(1),f(2))
                    1->path.lineTo(f(1),f(2))
                    2->path.cubicTo(f(1),f(2),f(3),f(4),f(5),f(6))
                    3->path.close()
                }
            }
            val gradient=l.optJSONObject("gradient")?.let { g ->
                val end=g.getJSONArray("end")
                val colors=g.getJSONArray("colors")
                val positions=g.getJSONArray("stops")
                LinearGradient(0f,0f,end.getDouble(0).toFloat(),end.getDouble(1).toFloat(),
                    IntArray(colors.length()) {Color.parseColor(colors.getString(it))},
                    FloatArray(positions.length()) {positions.getDouble(it).toFloat()},
                    Shader.TileMode.CLAMP)
            }
            Layer(path,Color.parseColor(l.getString("color")),gradient,l.optBoolean("texture"))
        }
        return Spec(w,h,layers)
    }

}
