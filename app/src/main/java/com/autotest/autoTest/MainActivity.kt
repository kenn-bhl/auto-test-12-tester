package com.autotest.autoTest

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

private enum class Tab(val title: String) {
    USING("Đang dùng"), REMOVE("Nên gỡ"), BLACKLIST("Blacklist"), FAILED("Lỗi cài")
}

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var info: TextView
    private lateinit var list: ListView
    private lateinit var removeAll: Button
    private val tabs = HashMap<Tab, Button>()
    private var tab = Tab.USING

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store.get(this)
        info = TextView(this).apply { setPadding(32, 16, 32, 16) }
        list = ListView(this)
        removeAll = button("") { confirmRemoveAll() }
        val actions = row(
            button("Scan") { run(Job.Scan) },
            button("Scan update") { run(Job.Update) },
            button("Cài đặt") { installOptions() },
            button("Trợ năng") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        )
        val tabRow = row(
            *Tab.entries.map { t ->
                button(t.title) {
                    tab = t
                    refresh()
                }.also { tabs[t] = it }
            }.toTypedArray(),
        )
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(actions)
            addView(info)
            addView(tabRow)
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(removeAll, LinearLayout.LayoutParams(-1, -2))
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // Right after an update or a restart, Android connects the service a moment later.
        if (AutoService.instance == null) list.postDelayed({ refresh() }, 2000)
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 12f
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun installed(r: AppRecord) = r.pkg != null && try {
        packageManager.getPackageInfo(r.pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun items(t: Tab, all: List<Pair<AppRecord, Boolean>>) = all.filter { (r, installed) ->
        when (t) {
            Tab.USING -> r.state == AppState.INSTALLING || installed && (r.state == AppState.OK || r.state == AppState.NEW)
            Tab.REMOVE -> installed && (r.state == AppState.LEFT || r.state == AppState.BLACKLIST)
            Tab.BLACKLIST -> r.state == AppState.BLACKLIST
            Tab.FAILED -> r.state == AppState.FAILED
        }
    }

    private fun refresh() {
        val all = store.all().map { it to installed(it) }
        for ((t, b) in tabs) {
            b.text = "${t.title} (${items(t, all).size})"
            b.alpha = if (t == tab) 1f else 0.5f
        }
        val measured = checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED
        info.text = listOfNotNull(
            "Trợ năng: " + if (AutoService.instance != null) "đã bật" else "CHƯA BẬT",
            if (measured) null else "Chưa cấp quyền đọc lịch sử crash qua adb (xem README)",
            store.lastRun.ifEmpty { null }?.let { "Lần chạy gần nhất: $it" },
        ).joinToString("\n")

        val shown = items(tab, all).map { it.first }
        val canRemove = all.filter { it.second }.map { it.first.key }.toSet()
        removeAll.text = "Gỡ toàn bộ ${shown.size} app"
        removeAll.visibility = if (tab == Tab.REMOVE && shown.isNotEmpty()) View.VISIBLE else View.GONE
        val position = list.firstVisiblePosition
        val sameTab = list.tag == tab
        list.adapter = object : ArrayAdapter<AppRecord>(this, android.R.layout.simple_list_item_2, android.R.id.text1, shown) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val recycled = (convertView as? LinearLayout)?.getChildAt(0)
                val v = super.getView(position, recycled, parent)
                val r = shown[position]
                v.findViewById<TextView>(android.R.id.text1).text = r.name
                v.findViewById<TextView>(android.R.id.text2).text =
                    listOf(r.owner, if (r.state == AppState.NEW) "Chưa mở thử" else r.reason).filter { it.isNotEmpty() }.joinToString(" · ")
                val row = convertView as? LinearLayout ?: LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(v, LinearLayout.LayoutParams(0, -2, 1f))
                    // Not focusable, or the row itself could no longer be tapped.
                    addView(button("Gỡ") {}.apply { isFocusable = false }, LinearLayout.LayoutParams(-2, -2))
                }
                row.getChildAt(1).apply {
                    visibility = if (r.key in canRemove) View.VISIBLE else View.GONE
                    setOnClickListener { removeOne(r) }
                }
                return row
            }
        }
        if (sameTab) list.setSelection(position)
        list.tag = tab
        list.setOnItemClickListener { _, _, i, _ -> menu(shown[i]) }
    }

    private fun menu(r: AppRecord) {
        val actions = ArrayList<Pair<String, () -> Unit>>()
        if (installed(r)) {
            actions += "Mở app" to {
                packageManager.getLaunchIntentForPackage(r.pkg!!)?.let { startActivity(it) }
                Unit
            }
        }
        if (r.state == AppState.LEFT) {
            actions += "Giữ lại (không phải app test)" to { save(r.copy(state = AppState.KEEP, reason = "")) }
        }
        if (r.state == AppState.BLACKLIST) {
            actions += "Bỏ khỏi blacklist" to { save(r.copy(state = AppState.NEW, reason = "", installFails = 0)) }
        } else {
            for (why in listOf("Quá nhiều quảng cáo", "App lỗi", "Không muốn test")) {
                actions += "Blacklist: $why" to { save(r.copy(state = AppState.BLACKLIST, reason = why)) }
            }
        }
        AlertDialog.Builder(this)
            .setTitle(r.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    private fun save(r: AppRecord) {
        store.put(r)
        refresh()
    }

    /** Apps in "Nên gỡ" go at once; one still in use asks first, in case of a wrong tap. */
    private fun removeOne(r: AppRecord) {
        if (r.state == AppState.LEFT || r.state == AppState.BLACKLIST) return run(Job.Remove(listOf(r)))
        confirm("Gỡ ${r.name}?", "App này vẫn đang trong danh sách test.") { run(Job.Remove(listOf(r))) }
    }

    private fun confirmRemoveAll() {
        val apps = items(Tab.REMOVE, store.all().map { it to installed(it) }).map { it.first }
        confirm(
            "Gỡ ${apps.size} app?",
            "Tất cả app trong mục Nên gỡ sẽ bị gỡ tự động, dữ liệu trong app cũng mất. " +
                "App muốn giữ thì bấm Huỷ rồi chọn Giữ lại trước.",
        ) { run(Job.Remove(apps)) }
    }

    private fun confirm(title: String, message: String, onYes: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("Huỷ", null)
            .setPositiveButton("Gỡ") { _, _ -> onYes() }
            .show()
    }

    private fun run(job: Job) {
        val service = AutoService.instance
        when {
            service == null -> toast("Hãy bật Auto Test trong Trợ năng trước")
            service.running -> toast("Đang chạy")
            else -> service.start(job)
        }
    }

    /** Asks what to install, then installs. */
    private fun installOptions() {
        fun number(value: Int) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(value.toString())
        }
        val target = number(store.target)
        val size = number(store.maxSizeMb)
        val ram = number(store.maxRamMb)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            for ((label, field) in listOf(
                "Số app mới cần cài" to target,
                "Dung lượng tải tối đa (MB)" to size,
                "RAM tối đa khi Scan mở thử (MB)" to ram,
            )) {
                addView(TextView(context).apply { text = label })
                addView(field)
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Cài app mới")
            .setView(form)
            .setNegativeButton("Huỷ", null)
            .setPositiveButton("Cài đặt") { _, _ ->
                target.text.toString().toIntOrNull()?.let { store.target = it }
                size.text.toString().toIntOrNull()?.let { store.maxSizeMb = it }
                ram.text.toString().toIntOrNull()?.let { store.maxRamMb = it }
                run(Job.Install)
            }
            .show()
    }
}
