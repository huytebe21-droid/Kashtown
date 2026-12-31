package local.glasstv.v2

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.text.Editable
import android.text.TextWatcher

/** An explicit, local app picker. The D-pad can launch a recent app without opening the keyboard. */
internal class QuickLaunch(
    private val host: Activity, private val scale: (Int) -> Int,
    private val recent: List<String>, private val open: (HomeApp) -> Unit
) {
    private val panel = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(scale(24), scale(6), scale(24), scale(12))
    }
    private val field = EditText(host).apply {
        hint = "Название приложения"
        setSingleLine()
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        id = View.generateViewId()
    }
    private val section = TextView(host).apply {
        setPadding(0, scale(11), 0, scale(5))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }
    private val list = ListView(host).apply {
        id = View.generateViewId()
        isFocusableInTouchMode = true
    }
    private val adapter = ArrayAdapter<String>(host, android.R.layout.simple_list_item_1)
    private lateinit var dialog: AlertDialog
    private var catalog = emptyList<HomeApp>()
    private var results = emptyList<HomeApp>()

    fun show(items: List<HomeApp>, onClosed: () -> Unit) {
        panel.addView(field)
        panel.addView(section)
        panel.addView(list, LinearLayout.LayoutParams(-1, scale(238)))
        list.adapter = adapter
        field.nextFocusDownId = list.id
        list.nextFocusUpId = field.id
        list.setOnItemClickListener { _, _, position, _ ->
            val app = results.getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            open(app)
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refresh() }
            override fun afterTextChanged(s: Editable?) {}
        })
        field.setOnEditorActionListener { _, action, event ->
            if (action != EditorInfo.IME_ACTION_SEARCH && event?.keyCode != KeyEvent.KEYCODE_ENTER) false
            else {
                (host.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(field.windowToken, 0)
                if (results.isNotEmpty()) { list.requestFocus(); list.setSelection(0) }
                true
            }
        }
        dialog = AlertDialog.Builder(host).setTitle("Быстрый запуск").setView(panel).create()
        dialog.setOnDismissListener { onClosed() }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        update(items)
        dialog.show()
        dialog.window?.setLayout(scale(500), WindowManager.LayoutParams.WRAP_CONTENT)
        if (results.isNotEmpty()) { list.requestFocus(); list.setSelection(0) } else field.requestFocus()
    }

    fun dismiss() { if (::dialog.isInitialized) dialog.dismiss() }

    fun update(items: List<HomeApp>) {
        catalog = items.sortedBy { it.label.lowercase() }
        refresh()
    }

    private fun refresh() {
        val needle = field.text.toString().trim()
        val byPackage = catalog.associateBy { it.pkg }
        val latest = recent.mapNotNull { byPackage[it] }
        results = when {
            needle.isNotEmpty() -> catalog.filter { AppCatalog.matches(it, needle) }
            latest.isNotEmpty() -> latest
            else -> catalog
        }
        section.text = when {
            results.isEmpty() && needle.isNotEmpty() -> "Совпадений нет"
            results.isEmpty() -> "Список приложений пуст"
            needle.isNotEmpty() -> "Найдено: " + results.size
            latest.isNotEmpty() -> "Недавно открытые"
            else -> "Все приложения"
        }
        adapter.setNotifyOnChange(false)
        adapter.clear()
        adapter.addAll(results.map { it.label })
        adapter.notifyDataSetChanged()
    }
}
