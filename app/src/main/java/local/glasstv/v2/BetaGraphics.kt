package local.glasstv.v2

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.Choreographer
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Wallpaper is shaded once. A very small blurred copy is shared by every glass surface. */
internal object HorizonArt {
    data class Wallpaper(val image: Bitmap, val glass: Bitmap)

    fun compose(source: Bitmap, viewportWidth: Int): Wallpaper {
        // Preserve full wallpaper detail up to UHD. Crop only to the actual 16:9
        // region, avoiding the old compulsory 1600x900 intermediate bitmap.
        val w=min(viewportWidth.coerceAtMost(3840),min(source.width,(source.height*16f/9f).toInt())).coerceAtLeast(2)
        val h=(w*9f/16f).toInt().coerceAtLeast(1)
        val result=if(source.width==w && source.height==h && source.isMutable) source
            else Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(result)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        if(result!==source) {
            var input=source
            // Downsample in stages before the final center crop. Android never
            // has to stretch an unnecessarily large wallpaper texture per frame.
            while(input.width/2>=w && input.height/2>=h) {
                val smaller=Bitmap.createScaledBitmap(input,input.width/2,input.height/2,true)
                if(input!==source)input.recycle()
                input=smaller
            }
            val ratio=max(w/input.width.toFloat(),h/input.height.toFloat())
            val dw=input.width*ratio; val dh=input.height*ratio
            canvas.drawBitmap(input,null,RectF((w-dw)/2,(h-dh)/2,(w+dw)/2,(h+dh)/2),paint)
            if(input!==source)input.recycle()
        }
        paint.shader=shading(h)
        canvas.drawRect(0f,0f,w.toFloat(),h.toFloat(),paint)
        val small=Bitmap.createScaledBitmap(result,320,180,true)
        val pix=IntArray(320*180)
        val temp=IntArray(pix.size)
        small.getPixels(pix,0,320,0,0,320,180)
        // Two separable box passes give a soft, approximately Gaussian blur.
        repeat(2) {
            blur(pix,temp,320,180,3,true)
            blur(temp,pix,320,180,3,false)
        }
        if (small !== result) small.recycle()
        return Wallpaper(result,Bitmap.createBitmap(pix,320,180,Bitmap.Config.ARGB_8888))
    }

    fun shading(h: Int): Shader = LinearGradient(0f,0f,0f,h.toFloat(),
            intArrayOf(0x85091919.toInt(),0x2910251E,0x0010251E,0x0004160D,0x3004160D),
            floatArrayOf(0f,.24f,.45f,.55f,1f),Shader.TileMode.CLAMP)

    private fun blur(src:IntArray,dst:IntArray,w:Int,h:Int,r:Int,horizontal:Boolean) {
        for(y in 0 until h) for(x in 0 until w) {
            var red=0; var green=0; var blue=0
            for(i in -r..r) {
                val xx=if(horizontal) (x+i).coerceIn(0,w-1) else x
                val yy=if(horizontal) y else (y+i).coerceIn(0,h-1)
                val c=src[yy*w+xx]
                red+=(c shr 16) and 255; green+=(c shr 8) and 255; blue+=c and 255
            }
            val n=r*2+1
            dst[y*w+x]=Color.rgb(red/n,green/n,blue/n)
        }
    }
}

/** Uses the shared blurred image in screen coordinates, then adds the glass tint. */
internal class GlassSurface(
    private val owner: View, private val screen: View,
    private val image: () -> Bitmap?, private val density: Float,
    private val radius: Float
): Drawable() {
    var selected=false
        set(value) { if(field!=value) { field=value; invalidateSelf() } }
    var focused=false
        set(value) { if(field!=value) { field=value; invalidateSelf() } }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clip=Path()
    private val local=RectF()
    private val sourceDest=RectF()
    private val origin=IntArray(2)
    private val location=IntArray(2)
    private var cachedW=0; private var cachedH=0
    private var normalShader:Shader?=null
    private var brightShader:Shader?=null
    override fun draw(canvas:Canvas) {
        local.set(bounds)
        val rad=radius*density
        if(bounds.width()!=cachedW || bounds.height()!=cachedH) {
            cachedW=bounds.width(); cachedH=bounds.height()
            normalShader=LinearGradient(0f,0f,cachedW.toFloat(),cachedH.toFloat(),
                intArrayOf(0x38FFFFFF,0x12D9FFDF,0x1AFFFFFF),floatArrayOf(0f,.55f,1f),Shader.TileMode.CLAMP)
            brightShader=LinearGradient(0f,0f,cachedW.toFloat(),cachedH.toFloat(),
                intArrayOf(0x59FFFFFF,0x1AFFE8DD),floatArrayOf(0f,1f),Shader.TileMode.CLAMP)
        }
        canvas.save()
        clip.reset(); clip.addRoundRect(local,rad,rad,Path.Direction.CW)
        canvas.clipPath(clip)
        paint.shader=null; paint.style=Paint.Style.FILL
        val bitmap=image()
        if(bitmap!=null && screen.width>0 && screen.height>0) {
            screen.getLocationOnScreen(origin); owner.getLocationOnScreen(location)
            val sx=owner.scaleX.coerceAtLeast(.01f); val sy=owner.scaleY.coerceAtLeast(.01f)
            val left=(origin[0]-location[0])/sx; val top=(origin[1]-location[1])/sy
            sourceDest.set(left,top,left+screen.width/sx,top+screen.height/sy)
            paint.color=Color.WHITE
            canvas.drawBitmap(bitmap,null,sourceDest,paint)
        } else {
            paint.color=0x33597662; canvas.drawRect(local,paint)
        }
        paint.shader=if(selected || focused) brightShader else normalShader
        canvas.drawRect(local,paint)
        paint.shader=null
        canvas.restore()
        local.inset(.5f*density,.5f*density)
        paint.style=Paint.Style.STROKE; paint.strokeWidth=density
        paint.color=if(focused) 0xDDFFFFFF.toInt() else if(selected) 0x99FFFFFF.toInt() else 0x5CFFFFFF
        canvas.drawRoundRect(local,rad,rad,paint)
        paint.style=Paint.Style.FILL
    }
    override fun setAlpha(alpha:Int) { }
    override fun setColorFilter(colorFilter:ColorFilter?) { }
    @Deprecated("Deprecated in Java")
    override fun getOpacity()=PixelFormat.TRANSLUCENT
}

/** Exactly one frame follows the actual D-pad focus. Velocity survives target changes. */
internal class FocusRing(context:Context, private val unit:Float): View(context), Choreographer.FrameCallback {
    private val position=FloatArray(5)
    private val goal=FloatArray(5)
    private val velocity=FloatArray(5)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect=RectF()
    private var initialized=false
    private var running=false
    private var last=0L
    init { visibility=INVISIBLE; isFocusable=false; isClickable=false; importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun move(cx:Float,cy:Float,size:Float,corner:Float) {
        val outer=size*1.08f+6f*unit
        val jump = !initialized || visibility != VISIBLE || abs(cx - goal[0]) > size * 2.5f ||
            abs(cy - goal[1]) > size * 2.5f || !android.animation.ValueAnimator.areAnimatorsEnabled()
        goal[0]=cx; goal[1]=cy; goal[2]=outer; goal[3]=outer; goal[4]=corner*1.08f+3f*unit
        visibility=VISIBLE
        if (jump) {
            goal.copyInto(position); velocity.fill(0f); initialized=true
            if (running) Choreographer.getInstance().removeFrameCallback(this)
            running = false
            invalidate()
            return
        }
        invalidate()
        if(!running) { running=true; last=0L; Choreographer.getInstance().postFrameCallback(this) }
    }

    fun conceal() {
        if(running) Choreographer.getInstance().removeFrameCallback(this)
        running=false; initialized=false; visibility=INVISIBLE; velocity.fill(0f)
    }

    override fun doFrame(frameTimeNanos:Long) {
        if(!running || visibility!=VISIBLE) return
        val dt=if(last==0L) 1f/60 else ((frameTimeNanos-last)/1e9f).coerceIn(.001f,.033f)
        last=frameTimeNanos
        val step=dt/4f
        repeat(4) {
            for(i in position.indices) {
                velocity[i]+=(390f*(goal[i]-position[i])-28f*velocity[i])*step
                position[i]+=velocity[i]*step
            }
        }
        invalidate()
        if(position.indices.all { abs(goal[it]-position[it])<.2f*unit && abs(velocity[it])<1f*unit }) {
            goal.copyInto(position); velocity.fill(0f); running=false; invalidate()
        } else Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(canvas:Canvas) {
        if(!initialized) return
        val x=position[0]; val y=position[1]; val rx=position[2]/2; val ry=position[3]/2
        val radius=position[4].coerceAtLeast(1f)
        rect.set(x-rx,y-ry,x+rx,y+ry)
        paint.style=Paint.Style.STROKE
        // One crisp line with a translucent halo, no second independent selection border.
        paint.color=0x19CDFFE0; paint.strokeWidth=10*unit
        canvas.drawRoundRect(rect,radius,radius,paint)
        paint.color=0x36CDFFE0; paint.strokeWidth=5*unit
        canvas.drawRoundRect(rect,radius,radius,paint)
        paint.color=0xFFF8FFF5.toInt(); paint.strokeWidth=2*unit
        canvas.drawRoundRect(rect,radius,radius,paint)
    }
    override fun onDetachedFromWindow() { conceal(); super.onDetachedFromWindow() }
}

internal object LogoArt {
    private const val N=384
    private val foregroundIds=mapOf(
        "com.happproxy" to R.drawable.happ,
        "top.rootu.lampa" to R.drawable.lampa,
        "com.vk.tv" to R.drawable.vk,
        "com.google.android.youtube.tv" to R.drawable.youtube,
        "com.google.android.youtube" to R.drawable.youtube,
        "ru.kinopoisk.tv" to R.drawable.kinopoisk,
        "ru.ivi.client" to R.drawable.ivi,
        "ru.rutube.app.tv" to R.drawable.rutube,
        "ru.rutube.app" to R.drawable.rutube,
        "ru.rt.video.app.tv" to R.drawable.wink,
        "com.google.android.youtube.tvmusic" to R.drawable.music,
        "com.google.android.apps.youtube.music" to R.drawable.music,
        "com.lazycatsoftware.lmd" to R.drawable.lazy,
        "ru.vk.store.tv" to R.drawable.appstore,
        "org.localsend.localsend_app" to R.drawable.localsend,
        "com.alphainventor.filemanager" to R.drawable.files
    )

    fun load(context: Context, app: HomeApp): Bitmap {
        val pkg = app.pkg
        foregroundIds[pkg]?.let { id ->
            BitmapFactory.decodeResource(context.resources,id,BitmapFactory.Options().apply {inScaled=false;inPreferredConfig=Bitmap.Config.ARGB_8888})?.let { return it }
        }
        val pm=context.packageManager
        // Ask Android for the sharpest available launcher resource, even on a
        // TV where the configured logical density is below the panel resolution.
        val info = pm.getActivityInfo(android.content.ComponentName(pkg, app.activity), 0)
        val original = try {
            val id = info.iconResource
            if (id == 0) info.loadIcon(pm)
            else pm.getResourcesForApplication(pkg).getDrawableForDensity(id, 640, null) ?: info.loadIcon(pm)
        } catch (e: Exception) { info.loadIcon(pm) }
        // Keep the full adaptive artwork if the foreground cannot stand on its own.
        if(original is android.graphics.drawable.AdaptiveIconDrawable) {
            val layer=draw(original.foreground)
            val bounds=visibleBounds(layer)
            if(bounds!=null && bounds.width()>N/4 && bounds.height()>N/4 &&
                bounds.width()<N-4 && bounds.height()<N-4) {
                return Bitmap.createBitmap(layer,bounds.left,bounds.top,bounds.width(),bounds.height())
            }
            layer.recycle()
        }
        val bitmap=draw(original)
        // Only strip a solid border if all four corner pixels are essentially the same
        // and the visible mark remains large. Leave complex third-party icons intact.
        val cleaned=removeUniformBorder(bitmap)
        if(cleaned!==bitmap) bitmap.recycle()
        return cleaned
    }

    private fun draw(d:Drawable):Bitmap {
        val b=Bitmap.createBitmap(N,N,Bitmap.Config.ARGB_8888)
        val ratio=min(N.toFloat()/d.intrinsicWidth.coerceAtLeast(1),N.toFloat()/d.intrinsicHeight.coerceAtLeast(1))
        val w=(d.intrinsicWidth.coerceAtLeast(1)*ratio).toInt().coerceAtLeast(1)
        val h=(d.intrinsicHeight.coerceAtLeast(1)*ratio).toInt().coerceAtLeast(1)
        if(d is android.graphics.drawable.BitmapDrawable) {
            d.isFilterBitmap=true
            d.setDither(true)
        }
        d.setBounds((N-w)/2,(N-h)/2,(N+w)/2,(N+h)/2)
        d.draw(Canvas(b))
        return b
    }
    private fun visibleBounds(b:Bitmap):Rect? {
        var l=b.width;var r=-1;var t=b.height;var d=-1
        val pixels=IntArray(b.width*b.height)
        b.getPixels(pixels,0,b.width,0,0,b.width,b.height)
        for(y in 0 until b.height) for(x in 0 until b.width) if(Color.alpha(pixels[y*b.width+x])>48) {
            l=min(l,x);r=max(r,x);t=min(t,y);d=max(d,y)
        }
        return if(r>=l && d>=t) Rect(l,t,r+1,d+1) else null
    }
    private fun close(a:Int,b:Int):Boolean = abs(Color.red(a)-Color.red(b))<24 &&
        abs(Color.green(a)-Color.green(b))<24 && abs(Color.blue(a)-Color.blue(b))<24
    private fun removeUniformBorder(b:Bitmap):Bitmap {
        val pix=IntArray(N*N); b.getPixels(pix,0,N,0,0,N,N)
        val edge=pix[0]
        if(Color.alpha(edge)<200 || !listOf(N-1,N*(N-1),N*N-1).all { close(pix[it],edge) && Color.alpha(pix[it])>200 }) return b
        if(!(Color.red(edge)<42 && Color.green(edge)<42 && Color.blue(edge)<42) &&
            !(Color.red(edge)>218 && Color.green(edge)>218 && Color.blue(edge)>218)) return b
        val queue=IntArray(pix.size); val seen=BooleanArray(pix.size);var read=0;var write=0
        fun push(i:Int) { if(i in pix.indices && !seen[i] && close(pix[i],edge)) {seen[i]=true;queue[write++]=i} }
        for(i in 0 until N) {push(i);push((N-1)*N+i);push(i*N);push(i*N+N-1)}
        while(read<write) {
            val i=queue[read++];pix[i]=0
            if(i%N>0)push(i-1);if(i%N<N-1)push(i+1)
            push(i-N);push(i+N)
        }
        if(write< N*N/12 || write>N*N*8/10) return b
        val copy=Bitmap.createBitmap(pix,N,N,Bitmap.Config.ARGB_8888)
        val bounds=visibleBounds(copy)
        if(bounds==null || bounds.width()<N/4 || bounds.height()<N/4) {copy.recycle();return b}
        val cropped=Bitmap.createBitmap(copy,bounds.left,bounds.top,bounds.width(),bounds.height())
        if(cropped!==copy) copy.recycle()
        return cropped
    }

    val filters=Array(21) { i ->
        val s=i/20f; val gain=1.30f-.25f*s
        val matrix=ColorMatrix().apply { setSaturation(s) }
        matrix.postConcat(ColorMatrix(floatArrayOf(gain,0f,0f,0f,0f,0f,gain,0f,0f,0f,0f,0f,gain,0f,0f,0f,0f,0f,1f,0f)))
        ColorMatrixColorFilter(matrix)
    }
}


/**
 * Make a texture sized for the actual onscreen logo (including its 8% focus
 * scale). A box coverage filter averages *all* source pixels covered by each
 * output pixel, instead of letting the GPU sample only four source pixels
 * from a 512px image. Colors are averaged premultiplied by alpha so the edges
 * of transparent logos remain smooth and do not acquire a white/black fringe.
 */
internal object IconRaster {
    fun render(source:Bitmap, maxSide:Int):Bitmap {
        val sw=source.width; val sh=source.height
        val ratio=maxSide.toFloat()/max(sw,sh)
        val dw=(sw*ratio).roundToInt().coerceAtLeast(1)
        val dh=(sh*ratio).roundToInt().coerceAtLeast(1)
        if(dw==sw && dh==sh) { source.setHasMipMap(true); return source }
        if(dw>=sw || dh>=sh) {
            return Bitmap.createScaledBitmap(source,dw,dh,true).apply {setHasMipMap(true)}
        }
        val input=IntArray(sw*sh)
        source.getPixels(input,0,sw,0,0,sw,sh)
        val output=IntArray(dw*dh)
        if(sw%dw==0 && sh%dh==0) {
            val nx=sw/dw;val ny=sh/dh;val area=nx*ny
            for(y in 0 until dh) for(x in 0 until dw) {
                var a=0L;var r=0L;var g=0L;var b=0L
                for(oy in 0 until ny) for(ox in 0 until nx) {
                    val c=input[(y*ny+oy)*sw+x*nx+ox]
                    val alpha=(c ushr 24) and 255
                    a+=alpha.toLong();r+=alpha.toLong()*((c ushr 16) and 255)
                    g+=alpha.toLong()*((c ushr 8) and 255);b+=alpha.toLong()*(c and 255)
                }
                if(a>0L)output[y*dw+x]=Color.argb(((a+area/2)/area).toInt(),
                    ((r+a/2)/a).toInt(),((g+a/2)/a).toInt(),((b+a/2)/a).toInt())
            }
            return Bitmap.createBitmap(output,dw,dh,Bitmap.Config.ARGB_8888).apply {setHasMipMap(true)}
        }
        val xRatio=sw.toDouble()/dw
        val yRatio=sh.toDouble()/dh
        val area=xRatio*yRatio
        // Precompute the left/right source coverage for each output column.
        val xs=Array(dw) { x ->
            val left=x*xRatio; val right=(x+1)*xRatio
            val first=floor(left).toInt().coerceIn(0,sw-1)
            val last=(ceil(right).toInt()-1).coerceIn(first,sw-1)
            val weights=DoubleArray(last-first+1) { i ->
                (min(right,(first+i+1).toDouble())-max(left,(first+i).toDouble())).coerceAtLeast(0.0)
            }
            first to weights
        }
        for(y in 0 until dh) {
            val top=y*yRatio; val bottom=(y+1)*yRatio
            val firstY=floor(top).toInt().coerceIn(0,sh-1)
            val lastY=(ceil(bottom).toInt()-1).coerceIn(firstY,sh-1)
            for(x in 0 until dw) {
                val (firstX,weights)=xs[x]
                var alpha=0.0; var red=0.0; var green=0.0; var blue=0.0
                for(sy in firstY..lastY) {
                    val wy=(min(bottom,sy+1.0)-max(top,sy.toDouble())).coerceAtLeast(0.0)
                    for(k in weights.indices) {
                        val color=input[sy*sw+firstX+k]
                        val aw=weights[k]*wy*((color ushr 24) and 255)
                        alpha+=aw
                        red+=aw*((color ushr 16) and 255)
                        green+=aw*((color ushr 8) and 255)
                        blue+=aw*(color and 255)
                    }
                }
                if(alpha>0.0) {
                    val a=(alpha/area).roundToInt().coerceIn(0,255)
                    val r=(red/alpha).roundToInt().coerceIn(0,255)
                    val g=(green/alpha).roundToInt().coerceIn(0,255)
                    val b=(blue/alpha).roundToInt().coerceIn(0,255)
                    output[y*dw+x]=Color.argb(a,r,g,b)
                }
            }
        }
        return Bitmap.createBitmap(output,dw,dh,Bitmap.Config.ARGB_8888).apply {setHasMipMap(true)}
    }
}


/** Use an exact-size antialiased texture at rest, with a higher resolution
 * texture during the already-approved scale/color animation. */
internal class ResolutionAwareIcon(
    private val idle:Bitmap,private val animated:Bitmap,private val size:Int
):Drawable() {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private var filter:ColorFilter?=null
    private val dest=RectF()
    override fun getIntrinsicWidth()=size
    override fun getIntrinsicHeight()=size
    override fun draw(canvas:Canvas) {
        val b=if(filter===LogoArt.filters[0])idle else animated
        val scale=min(bounds.width().toFloat()/b.width,bounds.height().toFloat()/b.height)
        val w=b.width*scale;val h=b.height*scale
        val x=bounds.exactCenterX();val y=bounds.exactCenterY()
        dest.set(x-w/2,y-h/2,x+w/2,y+h/2)
        paint.colorFilter=filter
        canvas.drawBitmap(b,null,dest,paint)
    }
    override fun setAlpha(value:Int){paint.alpha=value;invalidateSelf()}
    override fun setColorFilter(value:ColorFilter?){filter=value;invalidateSelf()}
    @Deprecated("Deprecated in Java")
    override fun getOpacity()=PixelFormat.TRANSLUCENT
}
