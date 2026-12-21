package com.autotest.autoTest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/** Texts copied from the real screens (12 testers + Google Play, 2026-12-18). */
class ParserTest {
    @Test fun cardsToTest() {
        assertEquals(
            Parser.Card("LumiBook", "Lab IDSP", installed = false, canInstall = true, paused = false),
            Parser.card("LumiBook\nLab IDSP\nChưa cài\n0 hôm nay · 1 đã cài"),
        )
        assertEquals(
            Parser.Card("Tạo Dáng", "ho bao", installed = false, canInstall = true, paused = false),
            Parser.card("Tạo Dáng\n😊\nho bao\nChưa cài\n16 hôm nay · 16 đã cài\n+5\n30s"),
        )
        assertEquals(
            Parser.Card("AETRON AI", "Nguyen Hoang Hai", installed = true, canInstall = false, paused = false),
            Parser.card("AETRON AI\nNguyen Hoang Hai\nĐã cài · chưa nộp\n27 hôm nay · 136 đã cài\n+10\n3/30"),
        )
    }

    @Test fun downloadedCards() {
        fun installed(name: String, owner: String, paused: Boolean = false) =
            Parser.Card(name, owner, installed = true, canInstall = false, paused = paused)
        assertEquals(
            installed("Dò Số", "TRỌNG MẢNH QUẢNG"),
            Parser.card("Dò Số\n😊\nTRỌNG MẢNH QUẢNG\nChuỗi 1 ngày · nộp hôm nay\nCó trên máy\n10 hôm nay · 26 đã cài"),
        )
        assertEquals(
            installed("Prank Verse", "Đỗ Quý"),
            Parser.card("Prank Verse\nĐỗ Quý\nĐã đủ 35 người test hôm nay\nChuỗi 2 ngày · nộp hôm nay\nCó trên máy\n35 hôm nay · 203 đã cài\n+5\n30s"),
        )
        assertEquals(
            installed("Brolympus", "Snapcalo", paused = true),
            Parser.card("Brolympus\n😊\nSnapcalo\nĐang dừng\nCó trên máy\n0 hôm nay · 69 đã cài"),
        )
    }

    @Test fun header() {
        val names = "App cần test\nApp ưa thích\nApp đã tải\nProduction"
        val counts = "0/568 app\n0/8 app\n65 app\n21/199+ app"
        assertEquals(Parser.Header("App đã tải", 65), Parser.header("$names\nApp đã tải\n$counts\n65 app"))
        assertEquals(Parser.Header("App ưa thích", 65), Parser.header("$names\nApp ưa thích\n$counts"))
        assertNull(Parser.header("Nhiệm vụ đặc biệt\n0/5 nhiệm vụ"))
    }

    @Test fun otherNodesAreNotCards() {
        assertNull(Parser.card("Ratings 5⭐️Google & ss\nTest chéo 12 tester · Đánh giá app của tôi\n+90\n6/9 chỗ\ncòn 4 ngày"))
        assertNull(Parser.card("App cần test\nApp ưa thích\nApp đã tải\nProduction\nApp cần test\n0/568 app"))
    }

    @Test fun packageOnDetailPage() {
        val desc = "LumiBook\nvn.lmx.lumibook\nChủ app: Lab IDSP · 7.9K điểm\n2\nđã cài"
        assertEquals("vn.lmx.lumibook", Parser.detailPackage(desc, "LumiBook"))
        assertNull(Parser.detailPackage(desc, "Other"))
        assertEquals(
            "vn.txclabs.digicam",
            Parser.detailPackage("Hogicam\nvn.txclabs.digicam\n😊 Chủ app: TXCLabs · 18.1K điểm\n59\nđã cài", "Hogicam"),
        )
    }

    @Test fun googlePlayText() {
        assertEquals("Cài đặt", Parser.clean("Ca\u0300i \u0111a\u0323\u0306t"))
        assertEquals(9.6, Parser.sizeMb(Parser.clean("9,6\u00a0MB"))!!, 0.0)
    }

    @Test fun photoTimes() {
        assertEquals(LocalDateTime.of(2026, 12, 17, 17, 27, 50), Parser.photoTime("Ảnh được chụp vào 05:27:50 PM, 17 Th12, 2026"))
        assertEquals(LocalDateTime.of(2026, 1, 2, 0, 5, 0), Parser.photoTime("Ảnh được chụp vào 12:05:00 AM, 2 Th1, 2026"))
        assertNull(Parser.photoTime("Ảnh"))
    }

    @Test fun newVersions() {
        assertEquals("1.2.1", Parser.newVersion("Đã cập nhật bản mới 1.2.1\nKèm 1 ảnh hiện phiên bản mới."))
        assertNull(Parser.newVersion("Góp ý cho chủ app"))

        fun has(wanted: String, code: Long, name: String, newest: Boolean = false) = Parser.hasVersion(wanted, code, name, newest)
        assertEquals(true, has("1.2.1", 1011, "1.2.1"))
        assertEquals(true, has("1.2.1", 1012, "1.10.0"))
        assertEquals(false, has("1.2.1", 1010, "1.2.0", newest = true))
        assertEquals(true, has("9 (6.4)", 9, "6.4"))
        assertEquals(false, has("9 (6.4)", 8, "6.4"))
        assertEquals(true, has("6.4 (9)", 9, "6.4"))
        assertEquals(false, has("1.2.0+14", 13, "1.2.0"))
        assertEquals(true, has("1.0.0-rc40", 36, "1.0.0-rc40"))
        assertEquals(false, has("1.0.0-rc41", 36, "1.0.0-rc40"))
        assertEquals(true, has("mới nhất", 3, "1.0", newest = true))
        assertEquals(false, has("mới nhất", 3, "1.0"))
    }

    @Test fun numbers() {
        assertEquals(12.0, Parser.sizeMb("12 MB")!!, 0.0)
        assertEquals(1536.0, Parser.sizeMb("1,5 GB")!!, 0.0)
        assertNull(Parser.sizeMb("3 tuổi trở lên"))
    }
}
