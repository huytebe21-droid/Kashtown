package local.glasstv.v2

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import android.util.TypedValue
import android.text.TextUtils
import java.io.File

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("glass_settings", MODE_PRIVATE) }
    private val photo by lazy { File(filesDir,"wallpaper.jpg") }
    private lateinit var backdrop: ImageView
    private val apps = mutableListOf<ResolveInfo>()
    private val tiles = mutableListOf<View>()
    private val controls = mutableListOf<View>()
    private var scale = 1f
    private lateinit var focusFrame: View
    private var focusX=0f
    private var focusY=0f
    private var velocityX=0f
    private var velocityY=0f
    private var targetX=0f
    private var targetY=0f
    private var frameTime=0L
    private var tracking=false
    private var focusTarget: View?=null
    private var weatherLabel:TextView?=null
    private var weatherRequest=0
    private fun refreshWeather() {
        val request=++weatherRequest
        val city=prefs.getString("weather_city","Москва").orEmpty()
        weatherLabel?.text="$city · …"
        Thread {
            fun json(url:String):org.json.JSONObject {
                val c=java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout=8000; c.readTimeout=8000
                try { return org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() }) } finally { c.disconnect() }
            }
            val result=try {
                val encoded=java.net.URLEncoder.encode(city,"UTF-8")
                val place=json("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=ru").getJSONArray("results").getJSONObject(0)
                val lat=place.getDouble("latitude"); val lon=place.getDouble("longitude")
                val current=json("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code").getJSONObject("current")
                val code=current.getInt("weather_code")
                val symbol=when(code) { 0 -> "☀"; 1,2,3 -> "☁"; 45,48 -> "≋"; in 71..77,85,86 -> "❄"; in 95..99 -> "ϟ"; else -> "☂" }
                "$city  $symbol  "+kotlin.math.round(current.getDouble("temperature_2m")).toInt()+"°C"
            } catch(e:Exception) { "$city · нет данных" }
            runOnUiThread { if(request==weatherRequest && !isDestroyed) weatherLabel?.text=result }
        }.start()
    }
    private val weatherHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private val weatherRefresh=object:Runnable {
        override fun run() { refreshWeather(); weatherHandler.postDelayed(this,1800000) }
    }
    private fun weatherSettings() {
        val field=EditText(this).apply { setSingleLine(true); setText(prefs.getString("weather_city","Москва")) }
        AlertDialog.Builder(this).setTitle("Город для погоды").setView(field).setPositiveButton("Сохранить") { _,_ ->
            val city=field.text.toString().trim()
            if(city.isNotEmpty()) { prefs.edit().putString("weather_city",city).apply(); refreshWeather() }
        }.setNegativeButton("Отмена",null).show()
    }
    private val cols = 8
    private var vpnIcon:View?=null
    private val vpnHandler=android.os.Handler(android.os.Looper.getMainLooper())
    private fun vpnActive():Boolean = try {
        val cm=getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)==true }
    } catch(e:Exception) { false }
    private val vpnRefresh=object:Runnable {
        override fun run() { vpnIcon?.invalidate(); vpnHandler.postDelayed(this,2000) }
    }
    override fun onResume() { super.onResume(); vpnHandler.removeCallbacks(vpnRefresh); vpnHandler.post(vpnRefresh); weatherHandler.removeCallbacks(weatherRefresh); weatherHandler.post(weatherRefresh) }
    override fun onPause() { vpnHandler.removeCallbacks(vpnRefresh); weatherHandler.removeCallbacks(weatherRefresh); super.onPause() }
    private fun followFocus(box:View,root:FrameLayout) {
        focusTarget=box
        val a=IntArray(2); val b=IntArray(2)
        box.getLocationInWindow(a); root.getLocationInWindow(b)
        targetX=(a[0]-b[0]).toFloat(); targetY=(a[1]-b[1]).toFloat()
        if(focusFrame.visibility!=View.VISIBLE) {
            focusX=targetX; focusY=targetY; velocityX=0f; velocityY=0f
            focusFrame.visibility=View.VISIBLE
        }
        if(tracking) return
        tracking=true; frameTime=0L
        val frame=focusFrame
        val callback=object: Choreographer.FrameCallback {
            override fun doFrame(t:Long) {
                if(frame!==focusFrame) return
                if(frame.visibility!=View.VISIBLE) { tracking=false; return }
                val dt=if(frameTime==0L) .016f else ((t-frameTime)/1e9f).coerceIn(.001f,.032f)
                frameTime=t
                focusTarget?.getLocationInWindow(a); root.getLocationInWindow(b)
                targetX=(a[0]-b[0]).toFloat(); targetY=(a[1]-b[1]).toFloat()
                velocityX+=(targetX-focusX)*220f*dt; velocityY+=(targetY-focusY)*220f*dt
                val damping=kotlin.math.exp((-25f*dt).toDouble()).toFloat()
                velocityX*=damping; velocityY*=damping
                focusX+=velocityX*dt; focusY+=velocityY*dt
                frame.translationX=focusX; frame.translationY=focusY
                if(kotlin.math.abs(targetX-focusX)+kotlin.math.abs(targetY-focusY)+kotlin.math.abs(velocityX)+kotlin.math.abs(velocityY)<.5f) {
                    frame.translationX=targetX; frame.translationY=targetY; tracking=false
                } else Choreographer.getInstance().postFrameCallback(this)
            }
        }
        Choreographer.getInstance().postFrameCallback(callback)
    }
    private var allApps = false
    private var moving: String? = null
    private val visibleApps = mutableListOf<ResolveInfo>()
    private fun p(n:Int) = (n*scale).toInt().coerceAtLeast(1)
    private fun label(s:CharSequence, size:Int) = TextView(this).apply {
        text=s; setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_PX,p(size).toFloat())
        gravity=Gravity.CENTER
        maxLines=1; ellipsize=TextUtils.TruncateAt.END
    }
    private fun glass(f:Boolean) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if(f) intArrayOf(0x66FFFFFF,0x22FFFFFF) else intArrayOf(0x30FFFFFF,0x0CFFFFFF)
    ).apply {
        cornerRadius=p(30).toFloat()
        setStroke(p(if(f) 3 else 1),if(f) Color.WHITE else 0x44FFFFFF)
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility=5894
        home()
    }
    private fun loadApps() {
        val hidden=prefs.getStringSet("hidden",emptySet()).orEmpty()
        val order=prefs.getString("order","").orEmpty().split("|")
        apps.clear()
        apps.addAll(listOf(Intent.CATEGORY_LEANBACK_LAUNCHER,Intent.CATEGORY_LAUNCHER)
            .flatMap { packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it),0) }
            .filter { it.activityInfo.packageName !in setOf(packageName,"local.merak.home","local.glasstv.launcher","flar2.homebutton") }
            .distinctBy { it.activityInfo.packageName }
            .sortedWith(compareBy<ResolveInfo> { order.indexOf(it.activityInfo.packageName).let { n -> if(n<0) Int.MAX_VALUE else n } }.thenBy { it.loadLabel(packageManager).toString().lowercase() }))
    }
    private fun home(focus:String?=null) {
        val dm=resources.displayMetrics
        scale=minOf(dm.widthPixels/1920f,dm.heightPixels/1080f)
        loadApps(); tiles.clear(); controls.clear()
        visibleApps.clear()
        val hidden=prefs.getStringSet("hidden",emptySet()).orEmpty()
        visibleApps.addAll(apps.filter { allApps || it.activityInfo.packageName !in hidden })
        val root=FrameLayout(this).apply {
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xFF172E45.toInt(),0xFF303B57.toInt(),0xFF191426.toInt()))
        }
        backdrop=ImageView(this).apply { scaleType=ImageView.ScaleType.CENTER_CROP }
        root.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
        wallpaper()
        root.addView(View(this).apply { setBackgroundColor(0x33000000) },FrameLayout.LayoutParams(-1,-1))
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(p(64),p(42),p(64),p(42))
            clipChildren=true; clipToPadding=true
        }
        root.addView(body,FrameLayout.LayoutParams(-1,-1))
        val header=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        body.addView(header,LinearLayout.LayoutParams(-1,p(130)))
        val time=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        header.addView(time,LinearLayout.LayoutParams(0,-2,1f))
        time.addView(TextClock(this).apply {
            format24Hour="HH:mm"; format12Hour="HH:mm"
            setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_PX,p(62).toFloat())
            typeface=Typeface.create("sans-serif-light",0)
        })
        time.addView(TextClock(this).apply {
            format24Hour="EEEE, d MMMM"; format12Hour="EEEE, d MMMM"
            setTextColor(0xCCFFFFFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_PX,p(25).toFloat())
        })
        weatherLabel=label("Москва · …",25).apply { setPadding(p(12),0,p(24),0) }
        header.addView(weatherLabel,LinearLayout.LayoutParams(p(330),p(76)))
        refreshWeather()
        control(header,"VPN") { val a=apps.firstOrNull { it.activityInfo.packageName=="com.happproxy" }; if(a!=null) launch(a) else toast("Happ не найден") }
        control(header,"Фон") { pick() }
        control(header,"Настройки") { settings() }
        val tabs=LinearLayout(this)
        body.addView(tabs,LinearLayout.LayoutParams(-1,p(68)))
        listOf("Избранное","Все приложения").forEachIndexed { i,name ->
            val tab=label(name,25).apply { id=View.generateViewId(); isFocusable=true; isClickable=true; background=glass(allApps==(i==1)) }
            tabs.addView(tab,LinearLayout.LayoutParams(p(260),p(58)).apply { rightMargin=p(16) })
            tab.setOnFocusChangeListener { _,f -> tab.background=glass(f || allApps==(i==1)) }
            tab.setOnClickListener { allApps=i==1; home() }
            controls.add(tab)
        }
        val scroll=ScrollView(this).apply { isFocusable=false; isVerticalScrollBarEnabled=false; clipChildren=true; clipToPadding=true }
        body.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val grid=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; clipChildren=false; clipToPadding=false; setPadding(0,p(24),0,p(24)) }
        scroll.addView(grid)
        val side=p(154)
        tracking=false; focusTarget=null
        focusFrame=View(this).apply { visibility=View.INVISIBLE; isFocusable=false; isClickable=false; background=GradientDrawable().apply { cornerRadius=p(30).toFloat(); setColor(Color.TRANSPARENT); setStroke(p(3),Color.WHITE) } }
        root.addView(focusFrame,FrameLayout.LayoutParams(side,side))
        scroll.setOnScrollChangeListener { _,_,_,_,_ -> focusTarget?.let { followFocus(it,root) } }
        visibleApps.chunked(cols).forEach { group ->
            val row=LinearLayout(this).apply { clipChildren=false; clipToPadding=false }
            grid.addView(row,LinearLayout.LayoutParams(-1,p(218)))
            group.forEach { app ->
                val tile=LinearLayout(this).apply {
                    id=View.generateViewId(); orientation=LinearLayout.VERTICAL; gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    isFocusable=true; isClickable=true; clipChildren=false
                    contentDescription=app.loadLabel(packageManager).toString()
                }
                row.addView(tile,LinearLayout.LayoutParams(0,-1,1f))
                val box=FrameLayout(this).apply { background=glass(false) }
                tile.addView(box,LinearLayout.LayoutParams(side,side))
                box.addView(appSymbol(app),FrameLayout.LayoutParams(p(100),p(100),Gravity.CENTER))
                tile.addView(label(app.loadLabel(packageManager),23).apply { setPadding(p(6),p(12),p(6),0) },LinearLayout.LayoutParams(-1,-2))
                tile.setOnFocusChangeListener { v,f ->
                    box.background=glass(false)
                    if(f) box.post { if(v.hasFocus()) followFocus(box,root) } else if(focusTarget===box) { box.post { if(focusTarget===box && !v.hasFocus()) { focusTarget=null; focusFrame.visibility=View.INVISIBLE } } }
                    v.animate().scaleX(if(f) 1.025f else 1f).scaleY(if(f) 1.07f else 1f).setDuration(if(f) 350 else 400).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f)).start()
                    v.translationZ=if(f) p(8).toFloat() else 0f
                }
                tile.setOnClickListener {
                    val source=moving
                    if(source!=null) {
                        val order=apps.map { it.activityInfo.packageName }.toMutableList()
                        val target=order.indexOf(app.activityInfo.packageName)
                        order.remove(source); order.add(target.coerceIn(0,order.size),source)
                        prefs.edit().putString("order",order.joinToString("|")).apply()
                        moving=null; home(source)
                    } else launch(app)
                }
                tile.setOnLongClickListener { menu(app); true }
                tiles.add(tile)
            }
            repeat(cols-group.size) { row.addView(View(this),LinearLayout.LayoutParams(0,1,1f)) }
        }
        controls.forEachIndexed { i,v ->
            v.nextFocusLeftId=controls[(i-1).coerceAtLeast(0)].id
            v.nextFocusRightId=controls[(i+1).coerceAtMost(controls.lastIndex)].id
            v.nextFocusUpId=v.id
            v.nextFocusDownId=tiles.getOrNull((cols-controls.size+i).coerceAtMost(tiles.lastIndex))?.id ?: v.id
        }
        tiles.forEachIndexed { i,v ->
            v.nextFocusLeftId=tiles[if(i%cols>0) i-1 else i].id
            v.nextFocusRightId=tiles[if(i%cols<cols-1 && i+1<tiles.size) i+1 else i].id
            v.nextFocusUpId=if(i>=cols) tiles[i-cols].id else controls[(i-cols+controls.size).coerceIn(0,controls.lastIndex)].id
            v.nextFocusDownId=tiles[if(i+cols<tiles.size) i+cols else if(i/cols<tiles.lastIndex/cols) tiles.lastIndex else i].id
        }
        setContentView(root)
        val index=visibleApps.indexOfFirst { it.activityInfo.packageName==focus }
        (tiles.getOrNull(index) ?: tiles.firstOrNull() ?: controls.first()).requestFocus()
    }
    private fun appSymbol(app:ResolveInfo):View {
        val name=(app.activityInfo.packageName+" "+app.loadLabel(packageManager)).lowercase()
        val kind=when {
            "youtube" in name -> "youtube"
            "lampa" in name -> "lampa"
            "happ" in name -> "shield"
            "kinopoisk" in name || "кинопоиск" in name -> "kino"
            "vimu" in name -> "play"
            "rustore" in name || "appstore" in name -> "store"
            "vk видео" in name || "vkvideo" in name -> "vk"
            "ivi" in name || "иви" in name -> "ivi"
            else -> ""
        }
        if(kind.isEmpty()) return ImageView(this).apply {
            setImageDrawable(app.loadIcon(packageManager))
            colorFilter=android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
            scaleType=ImageView.ScaleType.FIT_CENTER
        }
        return object:View(this) {
            private val pen=android.graphics.Paint(3)
            override fun onDraw(c:android.graphics.Canvas) {
                super.onDraw(c); c.save(); c.scale(width/100f,height/100f)
                pen.color=0xFFEAF4FF.toInt(); pen.strokeWidth=5f
                pen.strokeCap=android.graphics.Paint.Cap.ROUND; pen.strokeJoin=android.graphics.Paint.Join.ROUND
                pen.style=android.graphics.Paint.Style.STROKE
                fun path(vararg xy:Float) {
                    val q=android.graphics.Path(); q.moveTo(xy[0],xy[1])
                    for(i in 2 until xy.size step 2) q.lineTo(xy[i],xy[i+1])
                    c.drawPath(q,pen)
                }
                when(kind) {
                    "youtube" -> { c.drawRoundRect(12f,25f,88f,75f,15f,15f,pen); path(43f,37f,63f,50f,43f,63f,43f,37f) }
                    "lampa" -> { c.drawCircle(50f,38f,22f,pen); path(34f,54f,40f,66f,60f,66f,66f,54f); c.drawLine(41f,76f,59f,76f,pen); c.drawLine(46f,84f,54f,84f,pen) }
                    "shield" -> { path(50f,12f,80f,24f,77f,58f,65f,76f,50f,86f,35f,76f,23f,58f,20f,24f,50f,12f); path(36f,48f,46f,59f,65f,38f) }
                    "kino" -> { c.drawLine(30f,20f,30f,80f,pen); path(68f,20f,31f,50f,72f,80f); c.drawLine(49f,18f,49f,32f,pen) }
                    "play" -> { c.drawCircle(50f,50f,34f,pen); path(42f,32f,68f,50f,42f,68f,42f,32f) }
                    "store" -> { c.drawRoundRect(23f,34f,77f,83f,8f,8f,pen); c.drawArc(37f,16f,63f,49f,180f,180f,false,pen) }
                    "vk" -> { path(15f,30f,31f,65f,43f,72f,43f,30f); path(43f,52f,65f,30f); path(43f,52f,75f,73f) }
                    "ivi" -> { c.drawLine(22f,36f,22f,72f,pen); c.drawCircle(22f,23f,2f,pen); path(36f,36f,50f,72f,64f,36f); c.drawLine(78f,36f,78f,72f,pen); c.drawCircle(78f,23f,2f,pen) }
                }
                c.restore()
            }
        }
    }
    private fun control(parent:LinearLayout,name:String,action:()->Unit) {
        val v=object: View(this) {
            private val pen=android.graphics.Paint(3)
            override fun onDraw(c:android.graphics.Canvas) {
                super.onDraw(c)
                c.save()
                c.translate(width/2f,height/2f)
                c.scale(width/48f,height/48f)
                pen.color=Color.WHITE
                pen.style=android.graphics.Paint.Style.STROKE
                pen.strokeWidth=1.8f
                pen.strokeCap=android.graphics.Paint.Cap.ROUND
                pen.strokeJoin=android.graphics.Paint.Join.ROUND
                val path=android.graphics.Path()
                when(name) {
                    "VPN" -> {
                        path.moveTo(0f,-12f); path.lineTo(10f,-8f); path.lineTo(9f,3f)
                        path.quadTo(7f,9f,0f,13f); path.quadTo(-7f,9f,-9f,3f)
                        path.lineTo(-10f,-8f); path.close(); c.drawPath(path,pen)
                        if(vpnActive()) { pen.color=0xFF75E5B1.toInt(); c.drawLine(-4f,0f,-1f,3f,pen); c.drawLine(-1f,3f,5f,-4f,pen) } else { pen.color=0xFFB0BBCB.toInt(); c.drawLine(-4f,0f,4f,0f,pen) }
                    }
                    "Фон" -> {
                        c.drawRoundRect(-12f,-10f,12f,10f,3f,3f,pen)
                        c.drawCircle(5f,-4f,2f,pen)
                        path.moveTo(-11f,6f); path.lineTo(-4f,-2f); path.lineTo(2f,5f)
                        path.lineTo(6f,1f); path.lineTo(11f,7f); c.drawPath(path,pen)
                    }
                    else -> {
                        for(i in 0 until 32) {
                            val a=i*Math.PI/16
                            val r=if(i%4==0 || i%4==3) 9.5 else 12.0
                            val x=(kotlin.math.cos(a)*r).toFloat()
                            val y=(kotlin.math.sin(a)*r).toFloat()
                            if(i==0) path.moveTo(x,y) else path.lineTo(x,y)
                        }
                        path.close(); c.drawPath(path,pen); c.drawCircle(0f,0f,4f,pen)
                    }
                }
                c.restore()
            }
        }.apply { id=View.generateViewId(); isFocusable=true; isClickable=true; contentDescription=name; background=glass(false) }
        parent.addView(v,LinearLayout.LayoutParams(p(76),p(76)).apply { leftMargin=p(16) })
        v.setOnFocusChangeListener { _,f -> v.background=glass(f) }
        v.setOnClickListener { action() }; controls.add(v)
        if(name=="VPN") vpnIcon=v
    }
    private fun launch(app:ResolveInfo) {
        try {
            val category=if(app.filter?.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)==true) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(category).setClassName(app.activityInfo.packageName,app.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch(e:Exception) { toast("Не удалось открыть приложение") }
    }
    private fun menu(app:ResolveInfo) {
        val pkg=app.activityInfo.packageName
        val hidden=prefs.getStringSet("hidden",emptySet()).orEmpty().toMutableSet()
        val dialog=android.app.Dialog(this)
        val panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(p(24),p(20),p(24),p(20))
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xFF35465D.toInt(),0xFF202737.toInt())).apply { cornerRadius=p(32).toFloat(); setStroke(p(1),0x66FFFFFF) }
        }
        panel.addView(label(app.loadLabel(packageManager),30),LinearLayout.LayoutParams(-1,p(64)))
        val actions=listOf("Открыть","Переместить",if(pkg in hidden) "В избранное" else "Убрать из избранного","О приложении","Удалить")
        actions.forEachIndexed { i,name ->
            val item=label(name,26).apply { isFocusable=true; isClickable=true; gravity=Gravity.CENTER_VERTICAL; setPadding(p(24),0,p(24),0); background=glass(false) }
            panel.addView(item,LinearLayout.LayoutParams(-1,p(66)).apply { topMargin=p(8) })
            item.setOnFocusChangeListener { _,f -> item.background=glass(f); item.animate().scaleX(if(f) 1.025f else 1f).setDuration(250).start() }
            item.setOnClickListener {
                dialog.dismiss()
                when(i) {
                    0 -> launch(app)
                    1 -> { moving=pkg; toast("Выберите новое место и нажмите OK") }
                    2 -> { if(pkg in hidden) hidden.remove(pkg) else hidden.add(pkg); prefs.edit().putStringSet("hidden",hidden).apply(); home(pkg) }
                    3 -> safeStart(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+pkg)))
                    4 -> safeStart(Intent(Intent.ACTION_DELETE,android.net.Uri.parse("package:"+pkg)))
                }
            }
        }
        dialog.setContentView(panel)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        dialog.window?.setLayout(p(460),-2)
        panel.alpha=0f; panel.scaleX=.94f; panel.scaleY=.94f
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(350).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        panel.getChildAt(1).requestFocus()
    }
    override fun onBackPressed() {
        if(moving!=null) { moving=null; toast("Перемещение отменено") }
        else if(allApps) { allApps=false; home() }
        else super.onBackPressed()
    }
    private fun settings() {
        AlertDialog.Builder(this).setTitle("GLASS TV 2.0").setItems(arrayOf("Выбрать фон","Сбросить фон","Показать скрытые","Сбросить порядок","Настройки Android","Обновить приложения","Город для погоды")) { _,i ->
            when(i) {
                0 -> pick()
                1 -> { photo.delete(); wallpaper() }
                2 -> { prefs.edit().remove("hidden").apply(); home() }
                3 -> { prefs.edit().remove("order").apply(); home() }
                4 -> safeStart(Intent(android.provider.Settings.ACTION_SETTINGS))
                5 -> home()
                6 -> weatherSettings()
            }
        }.show()
    }
    private fun safeStart(intent:Intent) { try { startActivity(intent) } catch(e:Exception) { toast("Недоступно") } }
    private fun pick() {
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),101) }
        catch(e:Exception) { try { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"),101) } catch(ex:Exception) { toast("Нет приложения выбора фото") } }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=101 || resultCode!=RESULT_OK) return
        val uri=data?.data ?: return
        try {
            val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)) { d,info,_ ->
                d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                val w=info.size.width; val h=info.size.height
                val s=minOf(1f,3840f/w,2160f/h)
                d.setTargetSize((w*s).toInt().coerceAtLeast(1),(h*s).toInt().coerceAtLeast(1))
            }
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG,92,it) }
            bitmap.recycle(); wallpaper()
        } catch(e:Exception) { toast("Ошибка загрузки фото") }
    }
    private fun wallpaper() {
        backdrop.setImageDrawable(null)
        if(photo.exists()) try { backdrop.setImageDrawable(ImageDecoder.decodeDrawable(ImageDecoder.createSource(photo))) } catch(e:Exception) { toast("Ошибка фона") }
    }
    private fun toast(s:String) { Toast.makeText(this,s,Toast.LENGTH_SHORT).show() }
}
