package local.glasstv.v2

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*

class MainActivity : Activity() {
    private fun dp(n:Int) = (n * resources.displayMetrics.density).toInt()
    private fun glass(focused:Boolean): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF34495E.toInt(),0xFF172334.toInt())
    ).apply { cornerRadius=dp(18).toFloat(); setStroke(dp(if(focused) 3 else 1), if(focused) Color.WHITE else 0x557F9EBB) }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(28),dp(18),dp(28),dp(18))
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xFF102333.toInt(),0xFF171322.toInt()))
        }
        val clock=TextClock(this).apply { format24Hour="HH:mm"; format12Hour="HH:mm"; textSize=30f; setTextColor(Color.WHITE) }
        root.addView(clock)
        val scroll=ScrollView(this).apply { isFillViewport=true }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val grid=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        scroll.addView(grid)
        val apps=packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),0)
            .filter { it.activityInfo.packageName !in setOf(packageName,"local.merak.home","local.glasstv.launcher","flar2.homebutton") }
            .distinctBy { it.activityInfo.packageName }.sortedBy { it.loadLabel(packageManager).toString().lowercase() }
        val tiles=mutableListOf<View>()
        val cols=5
        apps.chunked(cols).forEach { group ->
            val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; clipChildren=false; clipToPadding=false }
            grid.addView(row,LinearLayout.LayoutParams(-1,dp(112)))
            group.forEach { app ->
                val tile=LinearLayout(this).apply {
                    id=View.generateViewId(); orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER
                    isFocusable=true; isClickable=true; background=glass(false)
                    contentDescription=app.loadLabel(packageManager).toString()
                }
                val lp=LinearLayout.LayoutParams(0,-1,1f).apply { setMargins(dp(6),dp(6),dp(6),dp(6)) }
                row.addView(tile,lp)
                val icon=ImageView(this).apply { setImageDrawable(app.loadIcon(packageManager)); scaleType=ImageView.ScaleType.FIT_CENTER }
                tile.addView(icon,LinearLayout.LayoutParams(dp(48),dp(48)))
                tile.addView(TextView(this).apply { text=app.loadLabel(packageManager); textSize=12f; gravity=Gravity.CENTER; setTextColor(Color.WHITE); maxLines=1 })
                tile.setOnFocusChangeListener { v, focused ->
                    v.background=glass(focused)
                    v.animate().scaleX(if(focused) 1.06f else 1f).scaleY(if(focused) 1.06f else 1f).setDuration(120).start()
                }
                tile.setOnClickListener {
                    try { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setClassName(app.activityInfo.packageName,app.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    catch(e:Exception) { Toast.makeText(this,"Не удалось открыть приложение",Toast.LENGTH_SHORT).show() }
                }
                tiles.add(tile)
            }
            repeat(cols-group.size) { row.addView(View(this),LinearLayout.LayoutParams(0,1,1f)) }
        }
        tiles.forEachIndexed { i,v ->
            v.nextFocusLeftId=tiles[if(i%cols>0) i-1 else i].id
            v.nextFocusRightId=tiles[if(i%cols<cols-1 && i+1<tiles.size) i+1 else i].id
            v.nextFocusUpId=tiles[if(i>=cols) i-cols else i].id
            v.nextFocusDownId=tiles[if(i+cols<tiles.size) i+cols else i].id
        }
        setContentView(root)
        tiles.firstOrNull()?.requestFocus()
    }
}
