package com.autotest.autoTest

import java.text.Normalizer
import java.time.LocalDateTime

/** Pure text parsing of the 12 testers and Google Play screens. */
object Parser {
    /** Google Play writes accents as separate characters and uses non-breaking spaces. */
    fun clean(text: CharSequence): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).replace('\u00a0', ' ').replace('\u202f', ' ')

    /**
     * An app in one of the lists of the "Hôm nay" tab.
     * [canInstall]: not on this phone and still needs testers today.
     * [paused]: its owner stopped the test ("Đang dừng").
     */
    data class Card(
        val name: String,
        val owner: String,
        val installed: Boolean,
        val canInstall: Boolean,
        val paused: Boolean,
    ) {
        val key get() = keyOf(name, owner)
    }

    fun keyOf(name: String, owner: String) = "$name|$owner"

    private fun lines(desc: String) = desc.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    private val statuses = listOf("Chưa cài", "Đã cài", "Chuỗi ", "Đã đủ ", "Đang dừng", "Có trên máy")
    private val counts = Regex("^\\S+ hôm nay · \\S+ đã cài$")

    /** "LumiBook\nLab IDSP\nChưa cài\n0 hôm nay · 1 đã cài"; an emoji line may precede the owner. */
    fun card(desc: String): Card? {
        val l = lines(desc)
        if (l.none { counts.matches(it) }) return null
        // The name and owner come first, so a status can't be before the third line.
        val status = (2 until l.size).firstOrNull { i -> statuses.any { l[i].startsWith(it) } } ?: return null
        val rest = l.drop(status)
        val paused = "Đang dừng" in rest
        val missing = "Chưa cài" in rest
        return Card(
            name = l[0],
            owner = l[status - 1],
            installed = !missing && rest.any { it == "Có trên máy" || it.startsWith("Đã cài") },
            canInstall = missing && !paused && rest.none { it.startsWith("Đã đủ ") },
            paused = paused,
        )
    }

    data class Header(val page: String, val downloaded: Int?)

    private val pages = listOf("App cần test", "App ưa thích", "App đã tải", "Production")

    /**
     * The list header names all four pages, then the one on screen, then the counts:
     * "App cần test\nApp ưa thích\nApp đã tải\nProduction\nApp đã tải\n0/568 app\n0/8 app\n65 app\n…"
     */
    fun header(desc: String): Header? {
        val l = lines(desc)
        if (l.size < 5 || l.subList(0, 4) != pages) return null
        return Header(l[4], l.getOrNull(7)?.let { Regex("^(\\d+) app$").find(it) }?.groupValues?.get(1)?.toInt())
    }

    private val packageName = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    /** Package shown under the app name on its 12 testers detail page. */
    fun detailPackage(desc: String, name: String): String? {
        val l = lines(desc)
        if (l.firstOrNull() != name || l.none { "Chủ app:" in it }) return null
        return l.drop(1).firstOrNull { packageName.matches(it) }
    }

    /** "12 MB" → 12.0, "1,2 GB" → 1228.8 */
    fun sizeMb(text: String): Double? {
        val m = Regex("^(\\d+(?:[.,]\\d+)?)\\s*(kB|KB|MB|GB)$").find(text.trim()) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDouble()
        return when (m.groupValues[2]) {
            "GB" -> n * 1024
            "MB" -> n
            else -> n / 1024
        }
    }

    private val newVersion = Regex("Đã cập nhật bản mới ([^\\n]+)")

    /** The version in the report page's "Đã cập nhật bản mới 1.2.1" checkbox. */
    fun newVersion(desc: String): String? = newVersion.find(desc)?.groupValues?.get(1)?.trim()

    /**
     * Whether the installed version ([code], [name]) is at least [wanted], which the app's
     * owner typed: "1.2.1", "9 (6.4)", "1.2.0+14"… Without any number in it, [newest]
     * (Google Play has nothing newer) decides.
     */
    fun hasVersion(wanted: String, code: Long, name: String, newest: Boolean): Boolean {
        if (wanted == name) return true
        Regex("^(\\d+)(?: \\(.+\\))?$").find(wanted)?.let { return code >= it.groupValues[1].toLong() }
        val (version, build) = wanted.substringBefore('(').split('+').let { it[0] to it.getOrNull(1)?.trim()?.toLongOrNull() }
        val want = numbers(version)
        if (want.isEmpty()) return newest
        val have = numbers(name.substringBefore('+'))
        for (i in 0 until maxOf(want.size, have.size)) {
            val diff = have.getOrElse(i) { 0 }.compareTo(want.getOrElse(i) { 0 })
            if (diff != 0) return diff > 0
        }
        return build == null || code >= build
    }

    private fun numbers(s: String) = Regex("\\d+").findAll(s).map { it.value.toLong() }.toList()

    private val photo = Regex("(\\d{1,2}):(\\d{2}):(\\d{2}) (AM|PM|SA|CH), (\\d{1,2}) Th(\\d{1,2}), (\\d{4})")

    /** "Ảnh được chụp vào 05:27:50 PM, 17 Th12, 2026" in the photo picker. */
    fun photoTime(desc: String): LocalDateTime? {
        val (h, min, s, half, d, mon, y) = photo.find(desc)?.destructured ?: return null
        val hour = h.toInt() % 12 + if (half == "PM" || half == "CH") 12 else 0
        return LocalDateTime.of(y.toInt(), mon.toInt(), d.toInt(), hour, min.toInt(), s.toInt())
    }
}
