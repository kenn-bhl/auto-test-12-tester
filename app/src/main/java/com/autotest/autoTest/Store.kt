package com.autotest.autoTest

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * NEW: not opened yet. INSTALLING: handed to Google Play, since [AppRecord.updatedAt].
 * KEEP: the user's own app, never suggested for removal.
 */
enum class AppState { NEW, INSTALLING, OK, FAILED, LEFT, BLACKLIST, KEEP }

data class AppRecord(
    val key: String,
    val name: String,
    val owner: String,
    val pkg: String? = null,
    val state: AppState = AppState.NEW,
    val reason: String = "",
    val installFails: Int = 0,
    /** Version code that passed the launch check, 0 when none did. */
    val checkedVersion: Long = 0,
    val updatedAt: Long = System.currentTimeMillis(),
)

/** Every app seen so far, in one JSON file. */
class Store private constructor(context: Context) {
    private val file = File(context.filesDir, "apps.json")
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val versions = context.getSharedPreferences("versions", Context.MODE_PRIVATE)
    private val map = LinkedHashMap<String, AppRecord>()

    var target by IntPref("target", 12)
    var maxSizeMb by IntPref("maxSizeMb", 200)
    var maxRamMb by IntPref("maxRamMb", 800)
    var lastRun: String
        get() = prefs.getString("lastRun", "")!!
        set(v) = prefs.edit().putString("lastRun", v).apply()

    private inner class IntPref(val key: String, val default: Int) {
        operator fun getValue(owner: Any?, p: kotlin.reflect.KProperty<*>) = prefs.getInt(key, default)
        operator fun setValue(owner: Any?, p: kotlin.reflect.KProperty<*>, v: Int) =
            prefs.edit().putInt(key, v).apply()
    }

    init {
        if (file.exists()) {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val r = AppRecord(
                    key = o.getString("key"),
                    name = o.getString("name"),
                    owner = o.getString("owner"),
                    pkg = o.optString("pkg").ifEmpty { null },
                    state = AppState.valueOf(o.getString("state")),
                    reason = o.optString("reason"),
                    installFails = o.optInt("installFails"),
                    checkedVersion = o.optLong("checkedVersion"),
                    updatedAt = o.optLong("updatedAt"),
                )
                map[r.key] = r
            }
        }
    }

    @Synchronized fun all(): List<AppRecord> = map.values.sortedByDescending { it.updatedAt }

    @Synchronized fun get(key: String): AppRecord? = map[key]

    @Synchronized fun byPackage(pkg: String): AppRecord? = map.values.find { it.pkg == pkg }

    /** Saves [r], replacing [oldKey] when the app was known under another key. */
    @Synchronized fun put(r: AppRecord, oldKey: String = r.key) {
        if (oldKey != r.key) map.remove(oldKey)
        map[r.key] = r.copy(updatedAt = System.currentTimeMillis())
        val a = JSONArray()
        for (x in map.values) {
            a.put(
                JSONObject().put("key", x.key).put("name", x.name).put("owner", x.owner)
                    .put("pkg", x.pkg ?: "").put("state", x.state.name).put("reason", x.reason)
                    .put("installFails", x.installFails)
                    .put("checkedVersion", x.checkedVersion).put("updatedAt", x.updatedAt),
            )
        }
        // Write aside then swap, so a kill mid-write can't lose the list.
        val tmp = File(file.path + ".tmp")
        tmp.writeText(a.toString())
        check(tmp.renameTo(file)) { "Không lưu được danh sách app" }
    }

    /** Google Play was just asked: [version] or higher is the newest one of [pkg]. */
    fun setNewest(pkg: String, version: Long) =
        versions.edit().putString(pkg, "$version ${System.currentTimeMillis()}").apply()

    /** True when Google Play confirmed [installed] as the newest version in the last day. */
    fun isNewest(pkg: String, installed: Long): Boolean {
        val (version, at) = versions.getString(pkg, null)?.split(' ')?.map { it.toLong() } ?: return false
        return installed >= version && System.currentTimeMillis() - at < 24 * 3600_000L
    }

    companion object {
        @Volatile private var instance: Store? = null
        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext).also { instance = it }
        }
    }
}
