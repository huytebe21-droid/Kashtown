package local.glasstv.v2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View

/**
 * A dedicated, static wallpaper buffer, separate from the logical UI buffer.
 * SurfaceFlinger can composite this buffer at the panel resolution when the
 * device supports it. The normal ImageView remains underneath as a fallback.
 */
internal class NativeWallpaper(context:Context, private val bufferWidth:Int):SurfaceView(context),SurfaceHolder.Callback2 {
    private var artwork:Bitmap?=null
    private var presented=false
    private val pen=Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val rect=Rect()
    init {
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable=false
        isClickable=false
        setZOrderOnTop(false)
        holder.setFormat(PixelFormat.OPAQUE)
        holder.setFixedSize(bufferWidth,bufferWidth*9/16)
        holder.addCallback(this)
        visibility=View.GONE
    }
    fun present(bitmap:Bitmap) {
        artwork=bitmap
        presented=false
        visibility=View.VISIBLE
        if(holder.surface.isValid)render(holder)
        postDelayed({
            if(artwork===bitmap && !presented)fallback("surface did not present")
        },1800L)
    }
    fun clear() {
        artwork=null
        presented=false
        visibility=View.GONE
    }
    private fun fallback(reason:String) {
        Log.w("GlassQuality",reason)
        artwork=null
        presented=false
        // Never alter a SurfaceView's visibility inside its holder callback.
        post {if(artwork==null)visibility=View.GONE}
    }
    private fun render(h:SurfaceHolder) {
        val bitmap=artwork ?: return
        if(!h.surface.isValid)return
        try {
            val canvas=h.lockCanvas() ?: return
            try {
                canvas.drawColor(Color.BLACK)
                rect.set(0,0,canvas.width,canvas.height)
                canvas.drawBitmap(bitmap,null,rect,pen)
            } finally {h.unlockCanvasAndPost(canvas)}
            presented=true
            Log.i("GlassQuality","Wallpaper buffer ${rect.width()}x${rect.height()}, artwork ${bitmap.width}x${bitmap.height}")
        } catch(e:Exception) {fallback("Native wallpaper unavailable: ${e.javaClass.simpleName}")}
        catch(e:OutOfMemoryError) {fallback("Native wallpaper exceeds available memory")}
    }
    override fun surfaceCreated(h:SurfaceHolder) {}
    override fun surfaceChanged(h:SurfaceHolder,format:Int,width:Int,height:Int) {render(h)}
    override fun surfaceDestroyed(h:SurfaceHolder) {presented=false}
    override fun surfaceRedrawNeeded(h:SurfaceHolder) {if(!presented)render(h)}
}
