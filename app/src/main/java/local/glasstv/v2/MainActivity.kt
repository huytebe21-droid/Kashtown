package local.glasstv.v2

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("glass_settings", MODE_PRIVATE) }
    private val photo by lazy { File(filesDir,"wallpaper.jpg") }
    private val io=Executors.newSingleThreadExecutor()
    private val network=Executors.newSingleThreadExecutor()
    private lateinit var root:FrameLayout
    private lateinit var backdrop:ImageView
    private var nativeBackdrop:NativeWallpaper?=null
    private var nativeWidth=0
    private var stopped=false
    private var nativeImage: Bitmap? = null
    private var needsDetail = false
    private var wallpaperTask: java.util.concurrent.Future<*>? = null
    private val catalogWorker = Executors.newSingleThreadExecutor()
    private val iconLoader by lazy { IconLoader(applicationContext) }
    private var catalog = emptyList<HomeApp>()
    private var appsReady = false
    private var scanRunning = false
    private var scanNeeded = true
    private var graphicsChanged = false
    private var userNavigated = false
    private var picker: QuickLaunch? = null
    private val scanSoon = Runnable { if (!stopped) refreshApps() }
    private val packagesChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            iconLoader.nextGrid()
            iconLoader.invalidatePackage(intent.data?.schemeSpecificPart)
            graphicsChanged = true
            scanNeeded = true
            handler.removeCallbacks(scanSoon)
            if (!stopped) handler.postDelayed(scanSoon, 180)
        }
    }
    private lateinit var weatherCity:TextView
    private lateinit var weatherTemp:TextView
    private lateinit var weatherCondition:TextView
    private lateinit var weatherGlyph:View
    private lateinit var scroll:ScrollView
    private lateinit var grid:FrameLayout
    private var ring:FocusRing?=null
    private val glassViews=mutableListOf<View>()
    private val gridGlass=mutableListOf<View>()
    private val headerControls=mutableListOf<View>()
    private val tabs=mutableListOf<View>()
    private var chooseApps: View? = null
    private val tileViews=mutableListOf<Tile>()
    private val apps=mutableListOf<HomeApp>()
    private var allApps=false
    private var moving:String?=null
    private var focusFav:String?=null
    private var focusAll:String?=null
    private var unit=1f
    @Volatile private var wallpaperGeneration=0
    private var wallpaperArt:HorizonArt.Wallpaper?=null
    private var vpnIcon:View?=null
    private var vpnConnected=false
    private var weatherCode=3
    private var weatherRequest=0
    private var weatherCityLoaded=""
    private var weatherUpdated=0L
    private val handler=Handler(Looper.getMainLooper())
    private val favoritesKey="favorites_v1"
    private val defaultOrder=listOf("com.happproxy","top.rootu.lampa","com.vk.tv",
        "com.google.android.youtube.tv","com.google.android.youtube","ru.kinopoisk.tv",
        "ru.ivi.client","ru.rutube.app.tv","ru.rutube.app","ru.rt.video.app.tv","net.gtvbox.vimuhd")
    private data class Tile(val app:HomeApp,val view:FrameLayout,val box:FrameLayout,
                            val logo:ImageView,val title:TextView,val cx:Float,val cy:Float,
                            val side:Float,val corner:Float)
    private fun p(n:Number)=(n.toFloat()*unit).roundToInt()
    private fun pkg(a: HomeApp) = a.pkg
    private val columns get()=if(allApps) 8 else 6

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility=5894
        val dm=resources.displayMetrics
        unit=minOf(dm.widthPixels/1280f,dm.heightPixels/720f)
        focusFav=prefs.getString("last_fav_focus",null)
        focusAll=prefs.getString("last_all_focus",null)
        catalog = AppCatalog.read(prefs)
        appsReady = catalog.isNotEmpty()
        sortApps()
        buildHome()
        loadWallpaper()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packagesChanged, filter, Context.RECEIVER_EXPORTED)
        else registerReceiver(packagesChanged, filter)
    }

    private fun refreshApps() {
        if (scanRunning || !scanNeeded) return
        scanRunning = true
        scanNeeded = false
        catalogWorker.execute {
            val found = try { AppCatalog.discover(applicationContext) } catch (e: RuntimeException) { null }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                scanRunning = false
                if (found == null) {
                    scanNeeded = true
                    handler.removeCallbacks(scanSoon)
                    if (!stopped) handler.postDelayed(scanSoon, 2500)
                    return@runOnUiThread
                }
                val first = !appsReady
                val previous = apps.toList()
                catalog = found
                appsReady = true
                sortApps()
                if (first || graphicsChanged || previous != apps) {
                    val navigation = (tabs + headerControls).firstOrNull { it.hasFocus() }
                    val keep = (userNavigated || !first) && navigation != null
                    rebuildGrid(if (allApps) focusAll else focusFav, keep)
                    if (keep) navigation?.requestFocus()
                    picker?.update(apps)
                }
                graphicsChanged = false
                AppCatalog.write(prefs, found)
                if (scanNeeded && !stopped) refreshApps()
            }
        }
    }

    private fun sortApps() {
        val order = prefs.getString("order", "").orEmpty().split("|").withIndex().associate { it.value to it.index }
        if (catalog.isNotEmpty() && !prefs.contains(favoritesKey)) {
            val packages = catalog.map(::pkg).toSet()
            val initial = if (prefs.contains("hidden")) packages - prefs.getStringSet("hidden", emptySet()).orEmpty()
                else defaultOrder.filter { it in packages }.take(6).toSet()
            prefs.edit().putStringSet(favoritesKey, initial).apply()
        }
        val favorites = favorites()
        apps.clear()
        apps.addAll(catalog.sortedWith(compareBy<HomeApp> { if (it.pkg in favorites) 0 else 1 }
            .thenBy { app -> order[app.pkg] ?: defaultOrder.indexOf(app.pkg)
                .takeIf { app.pkg in favorites && it >= 0 }?.plus(10000) ?: Int.MAX_VALUE }
            .thenBy { it.label.lowercase() }))
    }
    private fun favorites()=prefs.getStringSet(favoritesKey,emptySet()).orEmpty()
    private fun putFavorites(value:Set<String>) {
        // Keep the previous schema in sync so an older build can read the same preferences.
        prefs.edit().putStringSet(favoritesKey,value)
            .putStringSet("hidden",apps.map(::pkg).filterNot { it in value }.toSet()).apply()
    }
    private fun place(parent:FrameLayout,v:View,x:Number,y:Number,w:Number,h:Number) {
        parent.addView(v,FrameLayout.LayoutParams(p(w),p(h)).apply {leftMargin=p(x);topMargin=p(y)})
    }
    private fun text(s:CharSequence,size:Number,weight:Boolean=false,center:Boolean=false):TextView =
        TextView(this).apply {
            text=s;setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_PX,p(size).toFloat())
            typeface=Typeface.create(if(weight) "sans-serif-medium" else "sans-serif",Typeface.NORMAL)
            includeFontPadding=false;gravity=if(center) Gravity.CENTER else Gravity.CENTER_VERTICAL
            maxLines=1;ellipsize=TextUtils.TruncateAt.END
            setShadowLayer(p(3).toFloat(),0f,p(1).toFloat(),0x700B1F16)
        }

    private fun surface(view:View,corner:Float,inGrid:Boolean=false):GlassSurface {
        val g=GlassSurface(view,root,{wallpaperArt?.glass},unit,corner)
        view.background=g
        if(inGrid)gridGlass.add(view) else glassViews.add(view)
        return g
    }

    private fun buildHome() {
        val outer=FrameLayout(this).apply {setBackgroundColor(0xFF101922.toInt()); clipChildren=true}
        root=FrameLayout(this).apply {setBackgroundColor(0xFF101922.toInt());clipChildren=true}
        outer.addView(root,FrameLayout.LayoutParams(p(1280),p(720),Gravity.CENTER))
        backdrop=ImageView(this).apply {scaleType=ImageView.ScaleType.FIT_XY;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        // Leave wm size and density completely untouched. The physical display
        // modes are only queried to size the separate wallpaper buffer.
        nativeWidth=try {
            windowManager.defaultDisplay.supportedModes
                .filter { it.physicalWidth>=1920 && kotlin.math.abs(it.physicalWidth/it.physicalHeight.toFloat()-16f/9f)<.05f }
                .maxOfOrNull {it.physicalWidth}?.coerceAtMost(3840) ?: p(1280)
        } catch(e:Exception) { p(1280) }
        if(nativeWidth>p(1280)) {
            nativeBackdrop=NativeWallpaper(this,nativeWidth) { shown ->
                backdrop.visibility = if (shown) View.INVISIBLE else View.VISIBLE
            }
            root.addView(nativeBackdrop,FrameLayout.LayoutParams(-1,-1))
        }
        root.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
        scroll=ScrollView(this).apply {
            isFillViewport=false;isVerticalScrollBarEnabled=false
            isVerticalFadingEdgeEnabled=true;setFadingEdgeLength(p(20))
            isFocusable=false;isFocusableInTouchMode=false;clipChildren=true;clipToPadding=true
            overScrollMode=View.OVER_SCROLL_NEVER
            descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        place(root,scroll,44,220,1192,475)
        val clock=TextClock(this).apply {
            format24Hour="HH:mm";format12Hour="HH:mm"
            setTextColor(Color.WHITE);setTextSize(TypedValue.COMPLEX_UNIT_PX,p(61).toFloat())
            typeface=Typeface.create("sans-serif-light",Typeface.NORMAL)
            includeFontPadding=false;gravity=Gravity.CENTER_VERTICAL
            letterSpacing=-.035f
        }
        place(root,clock,52,35,400,64)
        val date=TextClock(this).apply {
            format24Hour="EEEE, d MMMM";format12Hour="EEEE, d MMMM"
            setTextColor(Color.WHITE);setTextSize(TypedValue.COMPLEX_UNIT_PX,p(17).toFloat())
            includeFontPadding=false;gravity=Gravity.CENTER_VERTICAL
            setShadowLayer(p(3).toFloat(),0f,p(1).toFloat(),0x700B1F16)
        }
        place(root,date,54,101,440,25)
        weatherGlyph=object:View(this) {
            val pen=Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c:Canvas) {
                c.save();c.scale(width/36f,height/36f)
                pen.color=0xFFFFF1B3.toInt()
                if(weatherCode in 0..2)c.drawCircle(if(weatherCode==0)18f else 12f,if(weatherCode==0)18f else 12f,if(weatherCode==0)11f else 7f,pen)
                if(weatherCode!=0) {
                    pen.color=Color.WHITE
                    c.drawCircle(12f,21f,7f,pen);c.drawCircle(19f,18f,9f,pen);c.drawCircle(27f,22f,5f,pen)
                    c.drawRoundRect(6f,20f,32f,28f,4f,4f,pen)
                    if(weatherCode>=51) {
                        pen.color=0xFFC7F0FE.toInt();pen.strokeWidth=1.5f
                        for(i in 0..2)c.drawLine(12f+i*7,30f,10f+i*7,34f,pen)
                    }
                }
                c.restore()
            }
        }
        place(root,weatherGlyph,864,49,36,36)
        weatherTemp=text("—°",29,center=true);place(root,weatherTemp,897,51,43,42)
        weatherCity=text(prefs.getString("weather_city","Москва").orEmpty(),14)
        place(root,weatherCity,941,51,103,21)
        weatherCondition=text("Загрузка…",12).apply {alpha=.85f}
        place(root,weatherCondition,941,71,103,18)
        control("VPN",1049) {
            val app=apps.firstOrNull {pkg(it)=="com.happproxy"}
            if(app!=null)launch(app) else toast("Happ не найден")
        }
        control("Фон",1113) { wallpaperSettings() }
        control("Настройки",1177) { settings() }
        buildNavigation()
        setContentView(outer)
        rebuildGrid(focusFav,false)
    }

    private fun buildNavigation() {
        val sections = FrameLayout(this)
        place(root, sections, 52, 149, 128, 54)
        surface(sections, 21f)
        val favorites = SectionButton(this, "Избранное", R.drawable.nav_favorites, unit)
        val library = SectionButton(this, "Все приложения", R.drawable.nav_apps, unit)
        listOf(favorites, library).forEachIndexed { index, button ->
            place(sections, button, 4 + index * 61, 4, 59, 46)
            button.setOnFocusChangeListener { _, focused -> if (focused) ring?.conceal() }
            button.setOnClickListener { switchTab(index == 1) }
            tabs.add(button)
        }
        val search = text("Быстрый запуск", 15, weight = true, center = true).apply {
            id = View.generateViewId()
            isFocusable = true
            isClickable = true
            setPadding(p(16), 0, p(16), 0)
            minWidth = p(178)
            val icon = getDrawable(R.drawable.nav_search)?.mutate()
            icon?.setBounds(0, 0, p(20), p(20))
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = p(8)
        }
        root.addView(search, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, p(46)).apply {
            leftMargin = p(193)
            topMargin = p(153)
        })
        val glass = surface(search, 18f)
        search.setOnFocusChangeListener { _, focused ->
            glass.focused = focused
            if (focused) ring?.conceal()
        }
        search.setOnClickListener { openPicker() }
        tabs.add(search)
    }

    private fun switchTab(value:Boolean) {
        if(value!=allApps) {
            allApps=value;moving=null
            rebuildGrid(if(value)focusAll else focusFav)
        } else focusHomeView(sectionTarget() ?: tabs[if(value)1 else 0])
    }

    private fun rebuildGrid(preferred:String?=null,tabFocus:Boolean=false) {
        val previousIndex = tileViews.indexOfFirst { it.app.pkg == preferred }.coerceAtLeast(0)
        iconLoader.nextGrid()
        ring?.conceal();scroll.removeAllViews();tileViews.clear();gridGlass.clear()
        chooseApps = null
        scroll.scrollTo(0,0)
        val activeTab = if (allApps) 1 else 0
        tabs.forEachIndexed { i,t ->
            (t.background as? GlassSurface)?.selected = i == activeTab
            t.isSelected = i == activeTab
        }
        grid=FrameLayout(this).apply {clipChildren=false;clipToPadding=false;isFocusable=false}
        val favorites = favorites()
        val list=apps.filter {allApps || pkg(it) in favorites}
        val cols=columns
        val rows=(list.size+cols-1)/cols
        val side=if(allApps)112f else 145f
        val gap=if(allApps)17f else 26f
        val corner=if(allApps)26f else 34f
        val rowHeight=if(allApps)158 else 187
        val top=if(allApps)15 else maxOf(15,264-(rows-1)*rowHeight)
        val height=maxOf(475,top+rows*rowHeight+if(allApps)24 else 12)
        scroll.addView(grid,FrameLayout.LayoutParams(-1,p(height)))
        val cell=(1176f-gap*(cols-1))/cols
        list.forEachIndexed { index,app ->
            val cx=8f+cell/2+(index%cols)*(cell+gap)
            val y=top+(index/cols)*rowHeight
            val tile=FrameLayout(this).apply {
                id=View.generateViewId();isFocusable=true;isClickable=true;isLongClickable=true
                clipChildren=false;clipToPadding=false
                contentDescription=app.label
                descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
            place(grid,tile,cx-cell/2,y,cell,rowHeight-4)
            val box=FrameLayout(this).apply {clipChildren=false;clipToPadding=false}
            place(tile,box,(cell-side)/2,0,side,side)
            val bg=surface(box,corner,true)
            val logoSide=p(if(allApps)67 else 86)
            val logo=ImageView(this).apply {
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                scaleType=ImageView.ScaleType.FIT_CENTER
                iconLoader.bind(this, app, logoSide)
                colorFilter=LogoArt.filters[0]
            }
            box.addView(logo,FrameLayout.LayoutParams(logoSide,logoSide,Gravity.CENTER))
            if (allApps && app.pkg in favorites) {
                if (Build.VERSION.SDK_INT >= 30) tile.stateDescription = "В избранном"
                val badge = ImageView(this).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    setImageResource(R.drawable.nav_favorites)
                    setPadding(p(3), p(3), p(3), p(3))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xCF233D36.toInt())
                    }
                }
                place(box, badge, side - 28, 8, 20, 20)
            }
            val title=text(app.label,if(allApps)13 else 17,center=true).apply {alpha=.90f}
            place(tile,title,1,side+if(allApps)8 else 12,cell-2,if(allApps)26 else 30)
            val item=Tile(app,tile,box,logo,title,p(cx).toFloat(),p(y+side/2).toFloat(),p(side).toFloat(),p(corner).toFloat())
            tileViews.add(item)
            var colorAnimator:ValueAnimator?=null
            var saturation=0f
            tile.setOnFocusChangeListener { _,f ->
                bg.selected=f
                colorAnimator?.cancel()
                colorAnimator=ValueAnimator.ofFloat(saturation,if(f)1f else 0f).apply {
                    duration=230;interpolator=DecelerateInterpolator()
                    addUpdateListener {
                        saturation=it.animatedValue as Float
                        logo.colorFilter=LogoArt.filters[(saturation*20).roundToInt().coerceIn(0,20)]
                    }
                    start()
                }
                box.animate().cancel()
                box.animate().scaleX(if(f)1.08f else 1f).scaleY(if(f)1.08f else 1f)
                    .setInterpolator(OvershootInterpolator(.72f)).setDuration(380).start()
                title.alpha=if(f)1f else .90f
                title.typeface=Typeface.create(if(f)"sans-serif-medium" else "sans-serif",Typeface.NORMAL)
                tile.translationZ=if(f)p(2).toFloat() else 0f
                if(f) {
                    if(allApps)focusAll=pkg(app) else focusFav=pkg(app)
                    tabs.forEach { it.nextFocusDownId = tile.id }
                    ring?.move(item.cx,item.cy,item.side,item.corner)
                    reveal(item)
                }
                // Focus loss never hides the ring. The new tile receives its target
                // during the same D-pad event. Header and tabs conceal it explicitly.
            }
            tile.setOnLongClickListener { appMenu(app);true }
            tile.setOnClickListener {
                val source=moving
                if(source!=null) {
                    if(source!=pkg(app)) {
                        val order=apps.map(::pkg).toMutableList()
                        val target=order.indexOf(pkg(app))
                        order.remove(source);order.add(target.coerceIn(0,order.size),source)
                        prefs.edit().putString("order",order.joinToString("|")).apply()
                    }
                    moving=null;sortApps();rebuildGrid(source)
                } else launch(app)
            }
        }
        if(list.isEmpty()) {
            val canChoose = appsReady && !allApps && apps.isNotEmpty()
            val message = when {
                !appsReady -> "Загружаем приложения…"
                canChoose -> "Удерживайте OK на приложении, чтобы добавить его в избранное"
                else -> "Приложения не найдены"
            }
            val empty=text(message,17,center=true)
            place(grid,empty,8,if (canChoose) 260 else 330,1176,58)
            if (canChoose) {
                val button = text("Выбрать приложения", 16, weight = true, center = true).apply {
                    id = View.generateViewId()
                    isFocusable = true
                    isClickable = true
                }
                place(grid, button, 477, 322, 238, 46)
                val glass = surface(button, 19f, inGrid = true)
                button.setOnFocusChangeListener { _, focused -> glass.focused = focused }
                button.setOnClickListener { switchTab(true) }
                chooseApps = button
            }
        }
        ring=FocusRing(this,unit).apply {elevation=p(6).toFloat()}
        grid.addView(requireNotNull(ring),FrameLayout.LayoutParams(-1,-1))
        wireDirections()
        val destination=if(tabFocus)tabs[if(allApps)1 else 0] else
            tileViews.firstOrNull {pkg(it.app)==preferred}?.view
                ?: tileViews.getOrNull(minOf(previousIndex, tileViews.lastIndex))?.view
                ?: chooseApps ?: tabs[activeTab]
        focusHomeView(destination)
        tileViews.firstOrNull {it.view.hasFocus()}?.let { item ->
            ring?.move(item.cx,item.cy,item.side,item.corner);reveal(item)
        }
    }

    private fun reveal(item: Tile) {
        if (grid.isLaidOut) {
            scroll.post { scrollToTile(item, animate = true) }
        } else {
            grid.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
                                            oldL: Int, oldT: Int, oldR: Int, oldB: Int) {
                    v.removeOnLayoutChangeListener(this)
                    scrollToTile(item, animate = false)
                }
            })
        }
    }

    private fun scrollToTile(item: Tile, animate: Boolean) {
        if (!item.view.hasFocus() || item.view.parent !== grid) return
        val margin = p(15)
        val top = item.view.top - margin
        val bottom = item.view.bottom + margin
        val current = scroll.scrollY
        val limit = (grid.height - scroll.height).coerceAtLeast(0)
        val target = when {
            top < current -> top
            bottom > current + scroll.height -> bottom - scroll.height
            else -> current
        }.coerceIn(0, limit)
        if (target == current) return
        if (animate && ValueAnimator.areAnimatorsEnabled()) scroll.smoothScrollTo(0, target)
        else scroll.scrollTo(0, target)
    }

    private fun focusHomeView(view: View) {
        if (view.isInTouchMode) view.requestFocusFromTouch() else view.requestFocus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && tabs.isNotEmpty() && currentFocus == null && picker == null) {
            focusHomeView(sectionTarget() ?: tabs[if (allApps) 1 else 0])
        }
    }

    private fun sectionTarget():View? {
        val key=if(allApps)focusAll else focusFav
        return tileViews.firstOrNull {pkg(it.app)==key}?.view ?: tileViews.firstOrNull()?.view ?: chooseApps
    }

    private fun wireDirections() {
        val active=tabs[if(allApps)1 else 0]
        headerControls.forEachIndexed { i,v ->
            v.nextFocusLeftId=headerControls[(i-1).coerceAtLeast(0)].id
            v.nextFocusRightId=headerControls[(i+1).coerceAtMost(headerControls.lastIndex)].id
            v.nextFocusUpId=v.id;v.nextFocusDownId=active.id
        }
        tabs.forEachIndexed {i,v ->
            v.nextFocusLeftId=tabs[(i-1).coerceAtLeast(0)].id
            v.nextFocusRightId=tabs[(i+1).coerceAtMost(tabs.lastIndex)].id
            v.nextFocusUpId=headerControls.first().id
            v.nextFocusDownId=sectionTarget()?.id ?: v.id
        }
        chooseApps?.let { button ->
            button.nextFocusUpId = active.id
            button.nextFocusDownId = button.id
            button.nextFocusLeftId = button.id
            button.nextFocusRightId = button.id
        }
        tileViews.forEachIndexed {i,t ->
            val v=t.view; val cols=columns
            val rowStart = i - i % cols
            val rowEnd = minOf(rowStart + cols - 1, tileViews.lastIndex)
            v.nextFocusLeftId=tileViews[if(i > rowStart) i-1 else rowEnd].view.id
            v.nextFocusRightId=tileViews[if(i < rowEnd) i+1 else rowStart].view.id
            v.nextFocusUpId=if(i>=cols)tileViews[i-cols].view.id else active.id
            v.nextFocusDownId=tileViews[if(i+cols<tileViews.size)i+cols else if(i/cols<tileViews.lastIndex/cols)tileViews.lastIndex else i].view.id
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        userNavigated = true
        val from = currentFocus ?: return super.dispatchKeyEvent(event)
        // The same directional links drive the remote, native focus search and accessibility.
        val nextId = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> from.nextFocusUpId
            KeyEvent.KEYCODE_DPAD_DOWN -> from.nextFocusDownId
            KeyEvent.KEYCODE_DPAD_LEFT -> from.nextFocusLeftId
            KeyEvent.KEYCODE_DPAD_RIGHT -> from.nextFocusRightId
            else -> return super.dispatchKeyEvent(event)
        }
        if (nextId == View.NO_ID) return super.dispatchKeyEvent(event)
        if (nextId == from.id) return true
        val target = root.findViewById<View>(nextId) ?: return super.dispatchKeyEvent(event)
        val position = scroll.scrollY
        if (!target.requestFocus()) return super.dispatchKeyEvent(event)
        if (position != scroll.scrollY) {
            tileViews.firstOrNull { it.view === target }?.let { tile ->
                scroll.scrollTo(0, position)
                reveal(tile)
            }
        }
        return true
    }

    private fun control(name:String,x:Int,action:()->Unit) {
        val view=object:View(this) {
            private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
            private val path=Path()
            override fun onDraw(c:Canvas) {
                super.onDraw(c);c.save()
                c.translate(width/2f,height/2f);c.scale(width/48f,height/48f)
                pen.color=if(name=="VPN" && vpnConnected)0xFFB4F4D1.toInt() else Color.WHITE
                pen.style=Paint.Style.STROKE;pen.strokeWidth=1.8f
                pen.strokeCap=Paint.Cap.ROUND;pen.strokeJoin=Paint.Join.ROUND
                path.reset()
                when(name) {
                    "VPN" -> {
                        path.moveTo(0f,-12f);path.lineTo(10f,-8f);path.lineTo(9f,3f)
                        path.quadTo(7f,9f,0f,13f);path.quadTo(-7f,9f,-9f,3f);path.lineTo(-10f,-8f);path.close()
                        c.drawPath(path,pen)
                        if(vpnConnected) {
                            c.drawLine(-4f,0f,-1f,3f,pen);c.drawLine(-1f,3f,5f,-4f,pen)
                            pen.style=Paint.Style.FILL;c.drawCircle(15f,-17f,3f,pen)
                        } else c.drawLine(-4f,0f,4f,0f,pen)
                    }
                    "Фон" -> {
                        c.drawRoundRect(-12f,-10f,12f,10f,3f,3f,pen);c.drawCircle(-5f,-4f,2f,pen)
                        path.moveTo(-11f,6f);path.lineTo(-4f,-2f);path.lineTo(2f,5f);path.lineTo(6f,1f);path.lineTo(11f,7f);c.drawPath(path,pen)
                    }
                    else -> {
                        for(i in 0 until 32) {
                            val a=i*Math.PI/16
                            val r=if(i%4==0 || i%4==3)9.5 else 12.0
                            val xx=(kotlin.math.cos(a)*r).toFloat();val yy=(kotlin.math.sin(a)*r).toFloat()
                            if(i==0)path.moveTo(xx,yy) else path.lineTo(xx,yy)
                        }
                        path.close();c.drawPath(path,pen);c.drawCircle(0f,0f,4f,pen)
                    }
                }
                c.restore()
            }
        }.apply {id=View.generateViewId();isFocusable=true;isClickable=true;contentDescription=name}
        place(root,view,x,49,51,51)
        val glass=surface(view,17f)
        view.setOnFocusChangeListener {_,f->glass.focused=f;if(f)ring?.conceal()}
        view.setOnClickListener {action()};headerControls.add(view)
        if(name=="VPN")vpnIcon=view
    }

    private fun openPicker() {
        if (picker != null) return
        val view = QuickLaunch(this, { p(it) }, AppCatalog.recent(prefs), ::launch)
        picker = view
        view.show(apps) { picker = null }
    }

    private fun launch(app: HomeApp) {
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(app.category)
                .setClassName(app.pkg, app.activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            AppCatalog.record(prefs, app)
        } catch (e: RuntimeException) {
            scanNeeded = true
            refreshApps()
            toast("Не удалось открыть приложение")
        }
    }

    private fun appMenu(app:HomeApp) {
        val key=pkg(app);val favorite=key in favorites()
        val dialog=android.app.Dialog(this)
        val panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(p(17),p(15),p(17),p(15))
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xF02D4A3C.toInt(),0xF0142E26.toInt())).apply {
                cornerRadius=p(25).toFloat();setStroke(p(1),0x66FFFFFF)
            }
        }
        val title=text(app.label,20,true).apply {setPadding(p(13),0,p(13),0)}
        panel.addView(title,LinearLayout.LayoutParams(-1,p(44)))
        val actions=listOf("Открыть","Переместить",if(favorite)"Убрать из избранного" else "В избранное","О приложении","Удалить")
        actions.forEachIndexed {i,name->
            val item=text(name,16).apply {isFocusable=true;isClickable=true;setPadding(p(13),0,p(13),0)}
            val normal=GradientDrawable().apply {cornerRadius=p(11).toFloat();setColor(Color.TRANSPARENT)}
            val focused=GradientDrawable().apply {cornerRadius=p(11).toFloat();setColor(0x33FFFFFF);setStroke(p(1),0x55FFFFFF)}
            item.background=normal
            panel.addView(item,LinearLayout.LayoutParams(-1,p(43)).apply {topMargin=p(3)})
            item.setOnFocusChangeListener {_,f->item.background=if(f)focused else normal}
            item.setOnClickListener {
                dialog.dismiss()
                when(i) {
                    0->launch(app)
                    1->{moving=key;toast("Выберите новое место и нажмите OK")}
                    2->{
                        val set=favorites().toMutableSet()
                        if(favorite)set.remove(key) else set.add(key)
                        putFavorites(set);sortApps();rebuildGrid(key)
                    }
                    3->safeStart(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+key)))
                    4->safeStart(Intent(Intent.ACTION_DELETE,android.net.Uri.parse("package:"+key)))
                }
            }
        }
        dialog.setContentView(panel);dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show();dialog.window?.setLayout(p(355),-2)
        panel.getChildAt(1).requestFocus()
    }

    override fun onBackPressed() {
        if(moving!=null) {moving=null;toast("Перемещение отменено")}
        else if(allApps) {allApps=false;rebuildGrid(focusFav)}
        else focusHomeView(sectionTarget() ?: tabs[0])
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            moving = null
            picker?.dismiss()
            if (allApps) { allApps = false; rebuildGrid(focusFav) }
            else focusHomeView(sectionTarget() ?: tabs[0])
        }
    }

    private fun wallpaperSettings() {
        val enabled=prefs.getBoolean("wallpaper_native_uhd",true)
        val names=mutableListOf("Alpine Mirror — UHD", "Green Horizon — UHD", "Green Horizon — оригинал","Выбрать фотографию")
        val hasPhoto=photo.exists()
        if(hasPhoto)names.add("Моя фотография")
        if(nativeBackdrop!=null)names.add(if(enabled) "UHD-поверхность: включена" else "UHD-поверхность: выключена")
        AlertDialog.Builder(this).setTitle("Фон").setItems(names.toTypedArray()) {_,i->
            when {
                i in 0..2 -> {
                    prefs.edit().putBoolean("wallpaper_use_stock",true)
                        .putString("wallpaper_stock_variant",listOf("alpine","green","original")[i])
                        .putBoolean("wallpaper_stock_original",i==2).apply()
                    loadWallpaper()
                }
                i==3 -> pick()
                hasPhoto && i==4 -> {prefs.edit().putBoolean("wallpaper_use_stock",false).apply();loadWallpaper()}
                else -> {
                    prefs.edit().putBoolean("wallpaper_native_uhd",!enabled).apply()
                    loadWallpaper()
                }
            }
        }.show()
    }

    private fun settings() {
        AlertDialog.Builder(this).setTitle("GLASS TV 2.0").setItems(arrayOf(
            "Фон","Город для погоды","Настройки Android","Обновить приложения","Сбросить порядок","Добавить все в избранное"
        )) {_,i->
            when(i) {
                0->wallpaperSettings()
                1->weatherSettings()
                2->safeStart(Intent(android.provider.Settings.ACTION_SETTINGS))
                3->{scanNeeded = true; graphicsChanged = true; iconLoader.invalidatePackage(null); refreshApps()}
                4->{prefs.edit().remove("order").apply();sortApps();rebuildGrid(if(allApps)focusAll else focusFav)}
                5->{putFavorites(apps.map(::pkg).toSet());sortApps();rebuildGrid(focusFav)}
            }
        }.show()
    }

    private fun pick() {
        try {startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),101)}
        catch(e:Exception) {try {startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"),101)}catch(ex:Exception){toast("Нет приложения выбора фото")}}
    }

    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=101 || resultCode!=RESULT_OK)return
        val uri=data?.data ?: return
        io.execute {
            try {
                val bitmap=PhotoReader.read(contentResolver,uri,3840)
                val temp=File(filesDir,"wallpaper.pending")
                // Preserve the full selected photograph without another lossy JPEG pass.
                val format=if(android.os.Build.VERSION.SDK_INT>=30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.PNG
                try {
                    temp.outputStream().use {check(bitmap.compress(format,100,it))}
                    check(temp.renameTo(photo))
                } finally { bitmap.recycle(); temp.delete() }
                prefs.edit().putBoolean("wallpaper_use_stock",false).apply()
                runOnUiThread {if(!isDestroyed)loadWallpaper()}
            } catch(e:Exception) {runOnUiThread {if(!isDestroyed)toast("Ошибка загрузки фото")}}
            catch(e:OutOfMemoryError) {runOnUiThread {if(!isDestroyed)toast("Недостаточно памяти для фото")}}
        }
    }

    private fun loadWallpaper(keepFrame: Boolean = false) {
        val generation=++wallpaperGeneration
        val usePhoto=photo.exists() && !prefs.getBoolean("wallpaper_use_stock",false)
        val variant=prefs.getString("wallpaper_stock_variant",
            if(prefs.getBoolean("wallpaper_stock_original",false))"original" else "alpine") ?: "alpine"
        val original=variant=="original"
        val viewportWidth=p(1280)
        val wantNative=nativeBackdrop!=null && prefs.getBoolean("wallpaper_native_uhd",true) && (usePhoto || !original)
        val renderWidth=if(wantNative)nativeWidth else viewportWidth
        val photoThumb = if (usePhoto) WallpaperPreview.photoFile(this, photo) else null
        val cached = photoThumb?.let(WallpaperPreview::cachedPhoto)
        nativeBackdrop?.clear()
        nativeImage = null
        needsDetail = false
        val quick = cached ?: if (!usePhoto) WallpaperPreview.stock(this,variant) else null
        if (!keepFrame && (quick != null || wallpaperArt == null)) {
            backdrop.setImageDrawable(quick ?: GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF293841.toInt(), 0xFF101922.toInt())))
        }
        wallpaperTask?.cancel(false)
        wallpaperTask = io.submit {
            if (generation != wallpaperGeneration) return@submit
            if (photoThumb != null && cached == null) {
                try {
                    val tiny = PhotoReader.read(contentResolver,Uri.fromFile(photo),640)
                    if (generation == wallpaperGeneration) {
                        runOnUiThread {
                            if (!isDestroyed && generation == wallpaperGeneration) backdrop.setImageDrawable(WallpaperPreview(tiny))
                        }
                        try { WallpaperPreview.store(photoThumb,tiny) } catch (ignored: java.io.IOException) {}
                    }
                } catch (ignored: Exception) {} catch (ignored: OutOfMemoryError) {}
            }
            if (generation != wallpaperGeneration) return@submit
            fun stock(width:Int):Bitmap? {
                val stockId=when {
                    variant=="green" -> R.drawable.green_horizon_photo
                    !original -> R.drawable.alpine_mirror
                    width<=1920 -> R.drawable.green_horizon_fhd
                    else -> R.drawable.green_horizon
                }
                return BitmapFactory.decodeResource(resources,stockId,BitmapFactory.Options().apply {
                    inScaled=false;inMutable=true;inPreferredConfig=Bitmap.Config.ARGB_8888
                    inSampleSize=if(!original && width<=1920)2 else 1
                })
            }
            fun make(width:Int):Pair<HorizonArt.Wallpaper,Bitmap?>? {
                val source=try {if(usePhoto)PhotoReader.read(contentResolver,Uri.fromFile(photo),width) else stock(width)}
                    catch(e:Exception) {stock(width)} ?: return null
                val art=try { HorizonArt.compose(source,width) }
                    catch(e:Throwable) {source.recycle();throw e}
                if(art.image!==source)source.recycle()
                if(wantNative && art.image.width>viewportWidth) {
                    val preview=Bitmap.createScaledBitmap(art.image,viewportWidth,viewportWidth*9/16,true)
                    return HorizonArt.Wallpaper(preview,art.glass) to art.image
                }
                return art to null
            }
            val result=try {make(renderWidth)} catch(e:OutOfMemoryError) {
                try {make(minOf(1920,viewportWidth))} catch(ignored:Exception) {null} catch(ignored:OutOfMemoryError) {null}
            } catch(e:Exception) {null} ?: return@submit
            val (art,native)=result
            runOnUiThread {
                if(isDestroyed || generation!=wallpaperGeneration) {
                    art.image.recycle();art.glass.recycle();native?.recycle();return@runOnUiThread
                }
                wallpaperArt=art
                backdrop.setImageBitmap(art.image)
                (backdrop.drawable as? android.graphics.drawable.BitmapDrawable)?.apply {isFilterBitmap=true;setDither(true)}
                nativeImage = native
                if(!stopped && native != null) nativeBackdrop?.present(native) else nativeBackdrop?.clear()
                (glassViews+gridGlass).forEach{it.invalidate()}
            }
        }
    }

    private fun vpnActive():Boolean = try {
        val cm=getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        cm.allNetworks.any {cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)==true}
    } catch(e:Exception){false}
    private val periodicVpn=object:Runnable {
        override fun run() {
            val value=vpnActive()
            if(value!=vpnConnected){vpnConnected=value;vpnIcon?.invalidate()}
            handler.postDelayed(this,2000)
        }
    }
    private val periodicWeather=object:Runnable {
        override fun run(){refreshWeather();handler.postDelayed(this,900000)}
    }
    private fun refreshWeather(force:Boolean=false) {
        val city=prefs.getString("weather_city","Москва").orEmpty()
        val now=System.currentTimeMillis()
        if(!force && city==weatherCityLoaded && now-weatherUpdated<900000)return
        val request=++weatherRequest
        weatherCity.text=city
        if(city!=weatherCityLoaded) {weatherTemp.text="—°";weatherCondition.text="Загрузка…"}
        // Cache is only shown for the same configured city.
        if(prefs.getString("weather_cache_city",null)==city) {
            weatherTemp.text=prefs.getString("weather_cache_temp","—°")
            weatherCode=prefs.getInt("weather_cache_code",3)
            weatherCondition.text=condition(weatherCode);weatherGlyph.invalidate()
        }
        network.execute {
            fun json(url:String):org.json.JSONObject {
                val c=java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout=8000;c.readTimeout=8000
                try {return org.json.JSONObject(c.inputStream.bufferedReader().use{it.readText()})}finally{c.disconnect()}
            }
            try {
                val encoded=java.net.URLEncoder.encode(city,"UTF-8")
                val place=json("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=ru").getJSONArray("results").getJSONObject(0)
                val lat=place.getDouble("latitude");val lon=place.getDouble("longitude")
                val current=json("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code").getJSONObject("current")
                val code=current.getInt("weather_code");val temp=current.getDouble("temperature_2m").roundToInt().toString()+"°"
                runOnUiThread {
                    if(request!=weatherRequest || isDestroyed)return@runOnUiThread
                    weatherCityLoaded=city;weatherUpdated=System.currentTimeMillis();weatherCode=code
                    weatherTemp.text=temp;weatherCondition.text=condition(code);weatherGlyph.invalidate()
                    prefs.edit().putString("weather_cache_city",city).putString("weather_cache_temp",temp).putInt("weather_cache_code",code).apply()
                }
            } catch(e:Exception) {
                runOnUiThread {
                    if(request!=weatherRequest || isDestroyed)return@runOnUiThread
                    weatherCondition.text=if(prefs.getString("weather_cache_city",null)==city)"Устарело" else "Нет данных"
                }
            }
        }
    }
    private fun condition(code:Int)=when(code) {0->"Ясно";1,2,3->"Облачно";45,48->"Туман";in 71..77,85,86->"Снег";in 95..99->"Гроза";else->"Дождь"}

    private fun weatherSettings() {
        val field=EditText(this).apply {setSingleLine(true);setText(prefs.getString("weather_city","Москва"))}
        AlertDialog.Builder(this).setTitle("Город для погоды").setView(field).setPositiveButton("Сохранить") {_,_->
            val city=field.text.toString().trim()
            if(city.isNotEmpty()){prefs.edit().putString("weather_city",city).apply();refreshWeather(true)}
        }.setNegativeButton("Отмена",null).show()
    }

    override fun onStart() {
        super.onStart()
        stopped = false
        if (needsDetail) loadWallpaper(keepFrame = true) else nativeImage?.let { nativeBackdrop?.present(it) }
    }
    override fun onStop() {
        stopped = true
        nativeBackdrop?.clear()
        super.onStop()
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (stopped && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            if (nativeImage != null) {
                nativeImage = null
                needsDetail = true
            }
            iconLoader.invalidatePackage(null)
        }
    }
    override fun onResume() {
        super.onResume()
        refreshApps()
        handler.removeCallbacks(periodicVpn);handler.post(periodicVpn)
        handler.removeCallbacks(periodicWeather);handler.post(periodicWeather)
    }
    override fun onPause() {
        handler.removeCallbacks(periodicVpn);handler.removeCallbacks(periodicWeather)
        prefs.edit().putString("last_fav_focus",focusFav).putString("last_all_focus",focusAll).apply()
        super.onPause()
    }
    override fun onDestroy() {
        unregisterReceiver(packagesChanged)
        wallpaperGeneration++
        handler.removeCallbacksAndMessages(null);ring?.conceal()
        nativeBackdrop?.clear()
        picker?.dismiss()
        iconLoader.close()
        catalogWorker.shutdownNow()
        io.shutdownNow();network.shutdownNow()
        super.onDestroy()
    }
    private fun safeStart(intent:Intent) {try{startActivity(intent)}catch(e:Exception){toast("Недоступно")}}
    private fun toast(s:String){Toast.makeText(this,s,Toast.LENGTH_SHORT).show()}
}
