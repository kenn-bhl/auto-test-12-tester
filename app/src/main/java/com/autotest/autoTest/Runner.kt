package com.autotest.autoTest

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

const val TESTERS = "com.dmtrinc.testcheo12"
private const val PLAY = "com.android.vending"
private const val SETTINGS = "com.android.settings"
private const val PICKER = "com.google.android.providers.media.module"

sealed interface Job {
    /**
     * Compare the phone with the community's lists to find apps that left, then open every
     * app whose current version is not checked yet to see whether it starts. Installs nothing. Meant to run overnight.
     */
    data object Scan : Job

    /** Go down "App cần test" handing new apps to Google Play, without waiting for them. */
    data object Install : Job

    /** Open every test app's Google Play page and press Update where there is one. */
    data object Update : Job

    /** Uninstall apps chosen by the user. */
    data class Remove(val apps: List<AppRecord>) : Job

    /** Hand in the report of the app the user just tested, with the screenshot they took. */
    class Submit(val pkg: String, val screenshot: Screenshot) : Job
}

class Screenshot(val bitmap: Bitmap, val takenAt: Long)

/**
 * Does one [Job], started by the user.
 *
 * It never touches anything inside a tested app: testing is the user's. A report is only
 * sent by [Job.Submit], after the user tested the app and took the screenshot.
 */
class Runner(
    private val service: AutoService,
    private val store: Store,
    private val job: Job,
    private val onFinish: () -> Unit,
) : Thread("auto-test") {
    private class Stopped : Exception()
    private class Enough : Exception()
    private class Problem(message: String) : Exception(message)

    @Volatile private var stopping = false
    private val pm = service.packageManager
    private var added = 0
    private var removed = 0
    private var progress = ""
    private var checked = 0
    private var broken = 0
    private var updated = 0

    /** Most RAM the phone lost while the last opened app was on screen. */
    private var ramUsedMb = 0

    fun requestStop() {
        stopping = true
    }

    override fun run() {
        val result = try {
            when (job) {
                Job.Scan -> scan()
                Job.Install -> installNewApps()
                Job.Update -> updateApps()
                is Job.Remove -> uninstall(job.apps)
                is Job.Submit -> submit(job)
            }
        } catch (_: Stopped) {
            "Đã dừng"
        } catch (e: Problem) {
            "Dừng vì: ${e.message}"
        } catch (e: Exception) {
            "Lỗi: $e"
        }
        store.lastRun = when (job) {
            Job.Scan -> "Scan: $result. Đã mở thử $checked app, $broken app lỗi hoặc quá nặng."
            Job.Install -> "Cài đặt: $result. Google Play đang cài $added/${store.target} app."
            Job.Update -> "Scan update: $result. Đã kiểm tra $checked app, $updated app đang cập nhật."
            is Job.Remove -> "Gỡ: $result. Đã gỡ $removed/${job.apps.size} app."
            is Job.Submit -> "Nộp báo cáo: $result."
        }
        onFinish()
        if (job is Job.Submit) {
            // Stay in 12 testers, so the user can go on or finish by hand.
            service.toast(result)
            return
        }
        service.startActivity(
            Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    // ---- helpers ----

    private fun pause(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (true) {
            if (stopping) throw Stopped()
            val left = end - System.currentTimeMillis()
            if (left <= 0) return
            sleep(minOf(left, 200))
        }
    }

    private fun nodes(pkg: String): List<AccessibilityNodeInfo> =
        service.roots().filter { it.packageName == pkg }.flatMap { it.walk().toList() }

    private fun <T : Any> waitFor(timeoutMs: Long, probe: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (true) {
            probe()?.let { return it }
            if (System.currentTimeMillis() >= end) return null
            pause(400)
        }
    }

    private fun installed(pkg: String) =
        try {
            pm.getPackageInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    private fun back() {
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        pause(1200)
    }

    // ---- 12 testers ----

    private fun todayTab() = nodes(TESTERS).find { it.label.startsWith("Hôm nay\nTab") }

    /** Brings 12 testers to its "Hôm nay" tab, keeping the list position. */
    private fun openTesters() {
        val intent = pm.getLaunchIntentForPackage(TESTERS) ?: throw Problem("chưa cài app 12 testers")
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor(20_000) { nodes(TESTERS).find { it.label.isNotEmpty() } }
            ?: throw Problem("không mở được 12 testers")
        repeat(4) {
            val tab = waitFor(3_000) { todayTab() }
            if (tab != null) {
                if (!tab.isSelected) tab.click()
                pause(1000)
                return
            }
            // Only a page with a back button or a dialog ("Bỏ qua" is the area around it),
            // so Back can't leave the app.
            if (nodes(TESTERS).any { it.label == "Quay lại" || it.label == "Bỏ qua" }) back()
        }
        throw Problem("không về được tab Hôm nay của 12 testers")
    }

    private fun scroll(action: Int): Boolean {
        val view = nodes(TESTERS).find { it.className?.endsWith("ScrollView") == true && it.isScrollable }
        val moved = view?.performAction(action) == true
        pause(900)
        return moved
    }

    private fun scrollToTop() {
        var guard = 0
        while (scroll(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) && guard++ < 200) Unit
    }

    /** Shows one of the lists (tapping the header goes to the next one), from its top. */
    private fun selectPage(page: String): Parser.Header {
        scrollToTop()
        repeat(12) {
            val found = waitFor(2_000) {
                nodes(TESTERS).firstNotNullOfOrNull { n -> Parser.header(n.label)?.let { n to it } }
            }
            when {
                // Special missions can push the header below the screen.
                found == null -> scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                found.second.page == page -> return found.second
                else -> {
                    found.first.click()
                    pause(1500)
                }
            }
        }
        throw Problem("không chuyển được tới mục $page")
    }

    /** Calls [onCard] once for each card from here to the end of the list. */
    private fun eachCard(onCard: (AccessibilityNodeInfo, Parser.Card) -> Unit): Set<String> {
        val seen = LinkedHashSet<String>()
        var emptyScrolls = 0
        while (true) {
            val next = nodes(TESTERS).firstNotNullOfOrNull { n ->
                Parser.card(n.label)?.takeIf { it.key !in seen }?.let { n to it }
            }
            if (next != null) {
                emptyScrolls = 0
                seen += next.second.key
                onCard(next.first, next.second)
            } else if (!scroll(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) || ++emptyScrolls > 3) {
                return seen
            }
        }
    }

    /**
     * "App đã tải" = community apps that are on this phone. Any other app installed from
     * Google Play has left the community, or is the user's own (they mark it "Giữ lại").
     * Suggestions only: nothing is uninstalled here. Returns the result line.
     */
    private fun findLeftApps(): String {
        service.status("Đọc mục App đã tải…")
        val expected = selectPage("App đã tải").downloaded
        val listed = HashSet<String>()
        var unknown = 0
        val seen = eachCard { node, card ->
            service.status("App đã tải: ${card.name}")
            val known = store.get(card.key)
            val pkg = known?.pkg ?: packageByLabel(card.name) ?: readPackage(node, card)
            if (pkg == null) {
                unknown++
                return@eachCard
            }
            listed += pkg
            val old = known ?: store.byPackage(pkg)
            val record = (old ?: AppRecord(card.key, card.name, card.owner))
                .copy(key = card.key, name = card.name, owner = card.owner, pkg = pkg)
            store.put(
                when {
                    old?.state == AppState.BLACKLIST || old?.state == AppState.KEEP -> record
                    card.paused -> record.copy(state = AppState.LEFT, reason = "Chủ app đang dừng test")
                    old?.state == AppState.OK -> record
                    old?.state == AppState.INSTALLING && !installed(pkg) -> record
                    else -> record.copy(state = AppState.NEW, reason = "")
                },
                oldKey = old?.key ?: card.key,
            )
        }
        // A partial list would report apps that are still there as gone.
        if (expected == null || seen.size < expected || unknown > 0) {
            return "Chưa tìm được app rời danh sách vì chỉ đọc được ${seen.size - unknown}/${expected ?: "?"} app đã tải"
        }

        val missing = playApps().filter { (pkg, _) ->
            // One already reported comes back through "App đã tải" if it returns.
            pkg !in listed && store.byPackage(pkg)?.state !in setOf(AppState.KEEP, AppState.BLACKLIST, AppState.LEFT)
        }
        if (missing.isEmpty()) return "Xong, không có thêm app rời danh sách"

        // An app not confirmed yet in 12 testers may only be in "App cần test".
        service.status("Đối chiếu với App cần test…")
        selectPage("App cần test")
        var left = 0
        val names = HashSet<String>()
        val keys = eachCard { _, card -> names += card.name.lowercase() }
        for ((pkg, label) in missing) {
            val old = store.byPackage(pkg)
            if (old?.key in keys || label.lowercase() in names) continue
            left++
            store.put(
                (old ?: AppRecord("pkg:$pkg", label, "", pkg)).copy(
                    state = AppState.LEFT, reason = "Không còn trong danh sách test",
                ),
            )
        }
        return "Xong, thêm $left app rời danh sách"
    }

    /** Package → label of the apps installed from Google Play that can be opened. */
    private fun playApps(): Map<String, String> =
        playAppInfos().associate { it.packageName to Parser.clean(it.loadLabel(pm)).trim() }

    private fun playAppInfos(): List<ApplicationInfo> =
        pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
        ).map { it.activityInfo.applicationInfo }
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
            .filter { a -> a.packageName != TESTERS && NOT_TEST_APPS.none { a.packageName.startsWith(it) } }
            .filter { pm.getInstallSourceInfo(it.packageName).installingPackageName == PLAY }

    /**
     * Closes the test apps from the recent-apps screen, like swiping their cards away:
     * Android ignores killBackgroundProcesses from ordinary apps. 12 testers, the user's own
     * and system apps stay. Leaves the recent-apps screen open; never fails a job.
     */
    private fun closeTestApps() {
        // Label → whether every app with that label may be closed.
        val closable = HashMap<String, Boolean>()
        for (info in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            val pkg = info.activityInfo.packageName
            val ok = maybeTestApp(pkg) && store.byPackage(pkg)?.state != AppState.KEEP
            for (label in listOf(info.loadLabel(pm), info.activityInfo.applicationInfo.loadLabel(pm))) {
                closable.merge(Parser.clean(label).trim(), ok, Boolean::and)
            }
        }
        // A card reads "label" or "label title-set-by-the-app". The longest label wins, so a
        // test app called "Test" can't be mistaken for "Test chéo 12 tester".
        fun isTestApp(card: String): Boolean {
            val label = closable.keys.filter { it.isNotEmpty() && (card == it || card.startsWith("$it ")) }
                .maxByOrNull { it.length }
            return closable[label] == true
        }
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        if (waitFor(4_000) { recentCards().firstOrNull() } == null) return
        pause(500)
        var closed = 0
        while (closed < MAX_CARDS) {
            val card = recentCards().find { isTestApp(it.label.trim()) } ?: break
            val before = recentCards().size
            val name = card.label
            if (!dismiss(card)) break
            waitFor(2_000) { true.takeIf { recentCards().none { it.label == name } || recentCards().size < before } } ?: break
            pause(300)
            closed++
        }
        Log.i("AutoTest", "Closed $closed apps")
    }

    /** Only the cards: the same screen also suggests apps with the same names. */
    private fun recentCards(): List<AccessibilityNodeInfo> {
        val panel = service.roots().flatMap { it.walk() }
            .find { it.viewIdResourceName?.endsWith(":id/overview_panel") == true } ?: return emptyList()
        return (0 until panel.childCount).mapNotNull { panel.getChild(it) }.filter { it.label.isNotEmpty() }
    }

    private fun dismiss(card: AccessibilityNodeInfo): Boolean {
        val action = card.actionList.find {
            it.id == AccessibilityNodeInfo.ACTION_DISMISS || it.label?.let(Parser::clean) in setOf("Đóng", "Close")
        }
        if (action != null && card.performAction(action.id)) return true
        // No such action on this launcher: swipe the card up.
        val box = Rect().also(card::getBoundsInScreen)
        val path = Path().apply {
            moveTo(box.exactCenterX(), box.exactCenterY())
            lineTo(box.exactCenterX(), 50f)
        }
        return service.dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 150)).build(), null, null,
        )
    }

    /** Package of the only installed app with exactly this name. */
    private fun packageByLabel(name: String): String? =
        pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
        ).filter { Parser.clean(it.loadLabel(pm)).trim().equals(name, ignoreCase = true) }
            .map { it.activityInfo.packageName }.distinct().singleOrNull()

    private fun installNewApps(): String {
        openTesters()
        service.status("Đọc danh sách App cần test…")
        selectPage("App cần test")

        try {
            eachCard { node, card ->
                if (added >= store.target) throw Enough()
                handle(node, card)
            }
        } catch (_: Enough) {
            return "Đã đủ số app"
        }
        return "Đã xem hết danh sách"
    }

    private fun handle(node: AccessibilityNodeInfo, card: Parser.Card) {
        if (!card.canInstall) return
        val old = store.get(card.key)
        if (old?.state == AppState.BLACKLIST) return
        // Back in the list after its owner had stopped it.
        if (old?.state == AppState.LEFT) store.put(old.copy(state = AppState.NEW, reason = ""))
        if (old?.state == AppState.INSTALLING && !expired(old)) return
        if (old?.pkg != null && installed(old.pkg)) return

        service.status("[$added/${store.target}] ${card.name}: lấy thông tin")
        val pkg = old?.pkg ?: readPackage(node, card) ?: return
        // Blacklisted while testing, before any list showed which card it belongs to.
        store.byPackage(pkg)?.takeIf { it.state == AppState.BLACKLIST }?.let {
            store.put(it.copy(key = card.key, name = card.name, owner = card.owner), oldKey = it.key)
            return
        }
        val record = (old ?: AppRecord(card.key, card.name, card.owner)).copy(pkg = pkg)
        if (installed(pkg)) {
            store.put(record.copy(state = AppState.NEW, reason = ""))
            return
        }
        if (startInstall(record)) added++
        openTesters()
    }

    private fun expired(r: AppRecord) = System.currentTimeMillis() - r.updatedAt > INSTALL_TIMEOUT_MS

    private fun readPackage(node: AccessibilityNodeInfo, card: Parser.Card): String? {
        if (!node.click()) return null
        var confirmed = false
        val pkg = waitFor(10_000) {
            val screen = nodes(TESTERS)
            // Asked before the details of an app with enough testers today; only opens the page.
            if (!confirmed && screen.any { it.label == "App đã đủ người test" }) {
                confirmed = screen.find { it.label == "Vẫn test" }?.click() == true
            }
            screen.firstNotNullOfOrNull { Parser.detailPackage(it.label, card.name) }
        }
        openTesters()
        return pkg
    }

    // ---- Google Play ----

    /** Presses Install and leaves as soon as Google Play takes the app; it goes on in the background. */
    private fun startInstall(r: AppRecord): Boolean {
        service.status("[$added/${store.target}] ${r.name}: mở Google Play")
        openPlay(r.pkg!!)

        val button = waitFor(20_000) {
            installButton()
        }
        if (button == null) {
            Log.w("AutoTest", "No install button for ${r.pkg}: " + nodes(PLAY).map { it.label }.filter { it.isNotEmpty() })
            return installFailed(r, "Google Play không cho cài (chưa vào nhóm test, app đã gỡ hoặc máy không hỗ trợ)")
        }

        val size = nodes(PLAY).firstNotNullOfOrNull { Parser.sizeMb(it.label) }
        if (size != null && size > store.maxSizeMb) {
            blacklist(r, "App quá nặng: tải ${size.toInt()} MB")
            return false
        }
        if (!button.click()) return installFailed(r, "Không bấm được nút Cài đặt")

        // Accepted once the button turns into "Huỷ" / "Đang chờ…".
        if (waitFor(8_000) { true.takeIf { installButton() == null } } == null) {
            return installFailed(r, "Google Play không bắt đầu cài (có thể đang hỏi gì đó)")
        }
        store.put(r.copy(state = AppState.INSTALLING, reason = "Đang chờ Google Play cài"))
        return true
    }

    /**
     * The page's own Install button. Advertised apps on the same page have one too, so only
     * take a button wider than half the screen that comes before anything sponsored.
     */
    private fun installButton(): AccessibilityNodeInfo? {
        val half = service.resources.displayMetrics.widthPixels / 2
        return nodes(PLAY)
            .takeWhile { !it.isSponsored() }
            .filter { it.label == "Cài đặt" || it.label == "Install" }
            .mapNotNull { it.clickable() }
            .find { Rect().also(it::getBoundsInScreen).width() > half }
    }

    private fun openPlay(pkg: String) {
        service.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
                .setPackage(PLAY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        pause(1500)
    }

    // ---- updates ----

    private fun updateApps(): String {
        val apps = store.all().filter {
            it.pkg != null && it.state !in setOf(AppState.LEFT, AppState.BLACKLIST, AppState.KEEP) && installed(it.pkg)
        }
        val failed = ArrayList<String>()
        var failedInARow = 0
        var lastTitle = emptyList<String>()
        for ((i, r) in apps.withIndex()) {
            service.status("[${i + 1}/${apps.size}] Kiểm tra bản mới: ${r.name}")
            openPlay(r.pkg!!)
            // The previous app's page may still be there for a moment.
            val title = waitFor(15_000) {
                ownPage().takeIf { p -> p.any { it in UNINSTALL } }
                    ?.filter { it !in UNINSTALL && it !in UPDATE && it !in OPEN }
                    ?.takeIf { it != lastTitle }
            }
            if (title != null) lastTitle = title
            if (title != null && update(r.pkg)) {
                checked++
                failedInARow = 0
            } else {
                failed += r.name
                if (++failedInARow >= 4) throw Problem("Google Play không phản hồi (kiểm tra mạng)")
            }
        }
        return if (failed.isEmpty()) "Xong" else "Xong, không kiểm tra được: ${failed.joinToString()}"
    }

    /** On the page of an installed app. True when it is the newest version or is being updated. */
    private fun update(pkg: String): Boolean {
        // The page can first show "Mở" from its cache, then "Cập nhật".
        pause(800)
        val version = version(pkg)
        val button = nodes(PLAY).takeWhile { !it.isSponsored() }.find { it.label in UPDATE }
        if (button == null) {
            if (ownPage().none { it in OPEN }) return false
            store.setNewest(pkg, version)
            return true
        }
        if (button.clickable()?.click() != true) return false
        // Accepted once the button turns into "Huỷ" / "Đang chờ…".
        waitFor(8_000) { true.takeIf { ownPage().none { it in UPDATE } } } ?: return false
        store.setNewest(pkg, version + 1)
        updated++
        return true
    }

    private fun version(pkg: String) = pm.getPackageInfo(pkg, 0).longVersionCode

    /** Texts of the page's own app, without the advertised ones below it. */
    private fun ownPage() = nodes(PLAY).takeWhile { !it.isSponsored() }.map { it.label }.filter { it.isNotEmpty() }

    private fun AccessibilityNodeInfo.isSponsored() = "Được tài trợ" in label || "Sponsored" in label

    private fun installFailed(r: AppRecord, why: String): Boolean {
        val fails = r.installFails + 1
        if (fails >= MAX_INSTALL_FAILS) {
            blacklist(r.copy(installFails = fails), "$why ($fails lần)")
        } else {
            store.put(r.copy(state = AppState.FAILED, reason = why, installFails = fails))
        }
        return false
    }

    private fun blacklist(r: AppRecord, why: String) =
        store.put(r.copy(state = AppState.BLACKLIST, reason = why))

    // ---- report ----

    private fun submit(job: Job.Submit): String {
        service.status("Lưu ảnh…")
        savePicture(job.screenshot)
        service.status("Đóng app vừa test…")
        closeTestApps()
        openReport()

        val pictures = arrayListOf(job.screenshot)
        val asked = versionBox()?.let { Parser.newVersion(it.label) }
        var newVersion = asked
        if (asked != null) {
            val info = pm.getPackageInfo(job.pkg, 0)
            val name = info.versionName.orEmpty()
            if (Parser.hasVersion(asked, info.longVersionCode, name, store.isNewest(job.pkg, info.longVersionCode))) {
                // 12 testers asks for a picture of the new version.
                pictures += pictureOfVersion(job.pkg, name).also(::savePicture)
            } else {
                // Google Play decides. With nothing newer there, the test counts, but the box
                // names a version that isn't on this phone: send the report without it.
                updateNow(job.pkg)
                newVersion = null
            }
            openReport()
        }

        service.status("Chọn ảnh vừa chụp…")
        val upload = waitFor(20_000) {
            val screen = nodes(TESTERS)
            // Locked until 12 testers has seen the app used long enough.
            if (screen.any { it.label == "Bấm Test App trước" || "Đợi " in it.label }) null
            else screen.find { it.label == "Chọn ảnh chụp màn hình" }
        } ?: throw Problem("12 testers chưa cho thêm ảnh")
        upload.click()
        pictures.forEach(::pick)
        val add = waitFor(8_000) {
            nodes(PICKER).find { it.viewIdResourceName?.endsWith(":id/button_add") == true && "(${pictures.size})" in it.label }
        }
        if (add?.click() != true) throw Problem("không bấm được nút Thêm ảnh")

        service.status("Chờ ảnh tải lên…")
        if (newVersion != null) {
            val box = waitFor(10_000) { versionBox() } ?: throw Problem("không thấy ô Đã cập nhật bản mới")
            if (!box.isChecked) box.click()
            waitFor(3_000) { versionBox()?.takeIf { it.isChecked } } ?: throw Problem("không tích được ô Đã cập nhật bản mới")
        }
        pause(UPLOAD_WAIT_MS)
        // "Gửi báo cáo" is disabled until the picture is there.
        waitFor(30_000) { nodes(TESTERS).find { it.label == "Gửi báo cáo" && it.isEnabled } }
            ?: throw Problem("ảnh chưa tải lên xong")
        val send = nodes(TESTERS).find { it.label == "Gửi & test app kế tiếp" }
        if (send?.click() != true) throw Problem("không bấm được nút gửi")
        return when {
            asked == null -> "Đã gửi báo cáo"
            newVersion != null -> "Đã gửi báo cáo, xác nhận bản mới $newVersion"
            else -> "Đã gửi báo cáo, không tích ô bản mới $asked vì Google Play chưa có bản đó"
        }
    }

    /** Returns when Google Play has nothing newer; otherwise starts the update and stops. */
    private fun updateNow(pkg: String) {
        service.status("Kiểm tra bản mới trên Google Play…")
        openPlay(pkg)
        waitFor(15_000) { true.takeIf { ownPage().any { it in UNINSTALL } } }
            ?: throw Problem("không kiểm tra được bản mới trên Google Play")
        if (!update(pkg)) throw Problem("không kiểm tra được bản mới trên Google Play")
        if (updated > 0) {
            openReport()
            throw Problem("app có bản mới, Google Play đang cập nhật. Chờ xong rồi test lại")
        }
    }

    /** Back to the report page 12 testers was left on. */
    private fun openReport() {
        val intent = pm.getLaunchIntentForPackage(TESTERS) ?: throw Problem("chưa cài app 12 testers")
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor(15_000) { nodes(TESTERS).find { it.label.startsWith("Báo cáo:") } }
            ?: throw Problem("12 testers không ở trang Báo cáo")
        pause(500)
    }

    private fun versionBox() = nodes(TESTERS).find { it.isCheckable && Parser.newVersion(it.label) != null }

    /** Android's own page about the app, scrolled down to its version. */
    private fun pictureOfVersion(pkg: String, version: String): Screenshot {
        service.status("Chụp phiên bản của app…")
        service.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        fun shown() = nodes(SETTINGS).any {
            it.isVisibleToUser && version in it.label && (it.label.startsWith("Phiên bản") || it.label.startsWith("Version"))
        }
        waitFor(8_000) { nodes(SETTINGS).find { it.isScrollable } }
        repeat(8) {
            if (shown()) return@repeat
            nodes(SETTINGS).find { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            pause(600)
        }
        if (!shown()) throw Problem("không thấy phiên bản trong Thông tin ứng dụng")
        // To the very bottom, so the buttons there don't cover the version.
        nodes(SETTINGS).find { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        pause(800)
        return service.screenshot() ?: throw Problem("không chụp được phiên bản của app")
    }

    /** Pick by time, never just the first one: it must be the picture taken a moment ago. */
    private fun pick(picture: Screenshot) {
        val taken = LocalDateTime.ofInstant(Instant.ofEpochMilli(picture.takenAt), ZoneId.systemDefault())
        val photo = waitFor(15_000) {
            nodes(PICKER).mapNotNull { n -> Parser.photoTime(n.label)?.let { n to Duration.between(it, taken).abs().toMillis() } }
                .minByOrNull { it.second }?.takeIf { it.second <= 2_000 }?.first
        } ?: throw Problem("không thấy ảnh vừa chụp trong thư viện")
        photo.click()
        pause(400)
    }

    /** Into Pictures/Auto Test, where the photo picker finds it. */
    private fun savePicture(picture: Screenshot) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "AutoTest_${picture.takenAt}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Auto Test")
            put(MediaStore.Images.Media.DATE_TAKEN, picture.takenAt)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = service.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw Problem("không lưu được ảnh")
        val saved = resolver.openOutputStream(uri)?.use { picture.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (saved != true) {
            resolver.delete(uri, null, null)
            throw Problem("không lưu được ảnh")
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    }

    // ---- uninstall ----

    private fun uninstall(apps: List<AppRecord>): String {
        val failed = ArrayList<String>()
        for ((i, r) in apps.withIndex()) {
            service.status("[${i + 1}/${apps.size}] Gỡ ${r.name}")
            if (uninstall(r.pkg ?: continue)) removed++ else failed += r.name
        }
        return if (failed.isEmpty()) "Xong" else "Không gỡ được: ${failed.joinToString()}"
    }

    private fun uninstall(pkg: String): Boolean {
        if (!installed(pkg)) return true
        val label = Parser.clean(pm.getApplicationInfo(pkg, 0).loadLabel(pm)).trim()
        service.startActivity(
            Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        // Android's own dialog: press OK only when its title is the app being removed.
        val ok = waitFor(8_000) {
            val dialog = service.roots()
                .filter { it.packageName?.endsWith(".packageinstaller") == true }
                .flatMap { it.walk().toList() }
            val title = dialog.find { it.viewIdResourceName == "android:id/alertTitle" }?.label?.trim()
            if (title == label) dialog.find { it.viewIdResourceName == "android:id/button1" } else null
        }
        if (ok == null || !ok.click()) {
            if (service.roots().any { it.packageName?.endsWith(".packageinstaller") == true }) back()
            return false
        }
        val gone = waitFor(30_000) { true.takeIf { !installed(pkg) } } != null
        pause(300)
        return gone
    }

    // ---- launch check ----

    private fun scan(): String {
        // A problem in 12 testers must not cost the night's launch checks.
        val lists = try {
            closeTestApps()
            openTesters()
            findLeftApps()
        } catch (e: Problem) {
            "Chưa tìm được app rời danh sách: ${e.message}"
        }
        checkNewApps()
        return lists
    }

    /** Opens every app whose current version is unchecked, waiting for those Google Play is still installing. */
    private fun checkNewApps() {
        while (true) {
            val todo = store.all().filter {
                it.pkg != null && (it.state == AppState.NEW || it.state == AppState.INSTALLING)
            }
            // An install reported as failed may have finished later.
            val ready = todo.filter { installed(it.pkg!!) } +
                store.all().filter { it.state == AppState.FAILED && it.pkg != null && installed(it.pkg) } +
                store.all().filter {
                    it.state == AppState.OK && it.pkg != null && installed(it.pkg) &&
                        version(it.pkg) != it.checkedVersion
                }
            val next = ready.firstOrNull()
            if (next != null) {
                progress = "Còn ${ready.size} app"
                checked++
                if (!checkLaunch(next)) broken++
                continue
            }
            val (late, waiting) = todo.filter { it.state == AppState.INSTALLING }.partition { expired(it) }
            late.forEach { installFailed(it, "Google Play cài quá 30 phút chưa xong") }
            if (waiting.isEmpty()) return
            service.status("Chờ Google Play cài ${waiting.size} app…")
            pause(5000)
        }
    }

    /** Opens the app (twice if it fails) and records the result. */
    private fun checkLaunch(r: AppRecord): Boolean {
        val pkg = r.pkg!!
        // Read first: if Google Play updates the app meanwhile, the new version is checked next.
        val info = pm.getPackageInfo(pkg, 0)
        var problem: String? = null
        for (attempt in 1..2) {
            service.status("$progress · ${r.name}: mở thử lần $attempt")
            problem = launchProblem(pkg)
            if (problem == null) break
        }
        if (problem != null) {
            blacklist(r, problem)
            return false
        }
        closeApp()
        var ram = ramUsedMb
        if (ram > store.maxRamMb) {
            // The measure is for the whole phone: something else may have grown meanwhile.
            service.status("$progress · ${r.name}: đo lại RAM")
            pause(3000)
            if (launchProblem(pkg) == null) closeApp()
            ram = minOf(ram, ramUsedMb)
        }
        if (ram > store.maxRamMb) {
            blacklist(r, "App quá nặng: dùng khoảng $ram MB RAM")
            return false
        }
        store.put(
            r.copy(
                state = AppState.OK,
                reason = "RAM khoảng $ram MB · đã thử bản ${info.versionName ?: info.longVersionCode}",
                installFails = 0,
                checkedVersion = info.longVersionCode,
            ),
        )
        return true
    }

    /** Null when the app is still fine after [WATCH_MS]. On a problem the app is closed. */
    private fun launchProblem(pkg: String): String? {
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return "App không có màn hình để mở"
        val freeBefore = freeRamMb()
        ramUsedMb = 0
        val startedAt = System.currentTimeMillis()
        service.startActivity(
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        var shown = false
        var problem: String? = null
        while (problem == null && System.currentTimeMillis() - startedAt < WATCH_MS) {
            pause(700)
            if (service.windows.any { it.root?.packageName == pkg }) shown = true
            problem = crashDialog() ?: crashHistory(pkg, startedAt)
            ramUsedMb = maxOf(ramUsedMb, freeBefore - freeRamMb())
        }
        if (problem == null && !shown) problem = "Không mở được app"
        if (problem != null) closeApp()
        return problem
    }

    private fun crashDialog(): String? {
        val text = nodes("android").joinToString("\n") { it.label }.lowercase()
        return when {
            "không phản hồi" in text || "isn't responding" in text -> "App bị treo khi mở"
            "đã dừng" in text || "tiếp tục dừng" in text || "liên tục dừng" in text ||
                "has stopped" in text || "keeps stopping" in text -> "App crash khi mở"
            else -> null
        }
    }

    private fun granted(permission: String) =
        service.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun crashHistory(pkg: String, since: Long): String? {
        if (!granted(Manifest.permission.DUMP)) return null
        val exits = service.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(pkg, 0, 5)
        return exits.filter { it.timestamp >= since }.firstNotNullOfOrNull {
            when (it.reason) {
                ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
                -> "App crash khi mở"
                ApplicationExitInfo.REASON_ANR -> "App bị treo khi mở"
                else -> null
            }
        }
    }

    /** Android hides other apps' memory from us, so compare the phone's free RAM instead. */
    private fun freeRamMb(): Int {
        val info = ActivityManager.MemoryInfo()
        service.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return (info.availMem shr 20).toInt()
    }

    private fun closeApp() {
        closeTestApps()
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        pause(1200)
    }

    companion object {
        /** False for the launcher, Google Play, system screens and the user's own apps. */
        fun maybeTestApp(pkg: String) =
            pkg != TESTERS && pkg != "com.autotest.autoTest" && NOT_TEST_APPS.none { pkg.startsWith(it) }

        private val UNINSTALL = setOf("Gỡ cài đặt", "Uninstall")
        private val UPDATE = setOf("Cập nhật", "Update")
        private val OPEN = setOf("Mở", "Chơi", "Open", "Play")

        private const val MAX_CARDS = 20
        private const val UPLOAD_WAIT_MS = 5_000L
        private const val WATCH_MS = 15_000L
        private const val INSTALL_TIMEOUT_MS = 30 * 60_000L
        private const val MAX_INSTALL_FAILS = 3

        /** Never suggested for removal: system vendors, Messenger and the user's own apps. */
        private val NOT_TEST_APPS = listOf(
            "com.google.", "com.android.", "com.sec.", "com.samsung.", "com.facebook.",
            "com.jin.", "com.jkid", "com.fairspin.", "com.laysomega.", "com.korealotto.", "com.usalottery.",
        )
    }
}
