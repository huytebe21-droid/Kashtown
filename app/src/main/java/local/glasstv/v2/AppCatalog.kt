package local.glasstv.v2

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import org.json.JSONArray
import java.util.Locale

internal data class HomeApp(val pkg: String, val activity: String, val category: String, val label: String)

internal object AppCatalog {
    private const val CACHE = "app_catalog_v1"
    private const val RECENT = "quick_launch_recent"
    private val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
    private val excluded = setOf("local.merak.home", "local.glasstv.launcher", "flar2.homebutton")

    fun discover(context: Context): List<HomeApp> {
        val pm = context.packageManager
        val entries = LinkedHashMap<String, HomeApp>()
        for (category in categories) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
            for (match in pm.queryIntentActivities(intent, 0)) {
                val activity = match.activityInfo ?: continue
                val pkg = activity.packageName
                if (pkg == context.packageName || pkg in excluded || pkg in entries) continue
                val label = runCatching { match.loadLabel(pm).toString() }.getOrDefault(pkg)
                entries[pkg] = HomeApp(pkg, activity.name, category, label)
            }
        }
        return entries.values.toList()
    }

    fun read(prefs: SharedPreferences): List<HomeApp> = try {
        val data = JSONArray(prefs.getString(CACHE, "[]"))
        (0 until data.length()).map { i ->
            val row = data.getJSONArray(i)
            HomeApp(row.getString(0), row.getString(1), row.getString(2), row.getString(3))
        }.filter { it.category in categories }
    } catch (e: Exception) { emptyList() }

    fun write(prefs: SharedPreferences, apps: List<HomeApp>) {
        val rows = JSONArray()
        for (a in apps) rows.put(JSONArray(listOf(a.pkg, a.activity, a.category, a.label)))
        val snapshot = rows.toString()
        if (prefs.getString(CACHE, null) != snapshot) prefs.edit().putString(CACHE, snapshot).apply()
    }

    fun recent(prefs: SharedPreferences): List<String> =
        prefs.getString(RECENT, "").orEmpty().split('|').filter { it.isNotEmpty() }

    fun record(prefs: SharedPreferences, app: HomeApp) {
        val latest = (listOf(app.pkg) + recent(prefs)).distinct().take(5)
        prefs.edit().putString(RECENT, latest.joinToString("|")).apply()
    }

    private val aliases = mapOf(
        "top.rootu.lampa" to "лампа lampa", "com.happproxy" to "хапп хап happ vpn впн",
        "net.gtvbox.vimuhd" to "виму vimu", "ru.kinopoisk.tv" to "кинопоиск kinopoisk",
        "ru.rutube.app.tv" to "рутуб rutube", "ru.rutube.app" to "рутуб rutube",
        "ru.ivi.client" to "иви ivi", "com.vk.tv" to "вк видео vk",
        "ru.rt.video.app.tv" to "винк wink", "com.google.android.youtube.tv" to "ютуб ютьюб youtube"
    )

    fun matches(app: HomeApp, query: String): Boolean {
        val needle = query.trim().lowercase(Locale.ROOT)
        val haystack = (app.label + " " + app.pkg + " " + aliases[app.pkg].orEmpty()).lowercase(Locale.ROOT)
        return needle.split(' ').all { it in haystack }
    }
}
