package xyz.her3.enco.device.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class SharedPageReaderTest {
    @Test
    fun extractsArticleWithoutNavigationOrHiddenContent() {
        val article =
            extractSharedArticle(
                """
                <html><head><title>社团 &amp; 活动</title></head>
                <body><nav>登录</nav><article><h1>分享交流</h1><p>周五19点开始。<p>带上学生证。
                <script>隐藏脚本</script><div hidden>隐藏文字</div>
                </article><footer>广告</footer></body>
                """.trimIndent(),
            )

        assertEquals("社团 & 活动", article.title)
        assertEquals("分享交流 周五19点开始。 带上学生证。", article.body)
    }

    @Test
    fun rejectsNonpublicAddressesForSharedLinks() {
        for (address in listOf("127.0.0.1", "10.0.0.3", "100.64.0.1", "169.254.0.1", "192.168.0.1", "::1", "fc00::1", "fe80::1")) {
            assertFalse(address, isPublicShareAddress(InetAddress.getByName(address)))
        }
        assertTrue(isPublicShareAddress(InetAddress.getByName("1.1.1.1")))
        assertTrue(isPublicShareAddress(InetAddress.getByName("2606:4700::1111")))
    }
}
