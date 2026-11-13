package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceSiteRulesTest {

    private val empty = emptySet<String>()

    @Test
    fun `合法的 maccms 接口地址通过校验`() {
        assertNull(SourceSiteRules.validate("新源", "https://xxx.com/api.php/provide/vod/", empty))
    }

    @Test
    fun `http 明文地址拒收：系统会拦，存下来也是个永远采不到的源`() {
        assertEquals(
            "接口地址要用 https:// 开头",
            SourceSiteRules.validate("新源", "http://xxx.com/api.php/provide/vod/", empty)
        )
    }

    @Test
    fun `名称为空时拒收`() {
        assertEquals(
            "接口名称不能为空",
            SourceSiteRules.validate("   ", "https://a.com/api.php", empty)
        )
    }

    @Test
    fun `地址为空时拒收`() {
        assertEquals(
            "接口地址不能为空",
            SourceSiteRules.validate("新源", "  ", empty)
        )
    }

    @Test
    fun `地址带空格时拒收`() {
        assertEquals(
            "接口地址不能有空格",
            SourceSiteRules.validate("新源", "https://a. com/api", empty)
        )
    }

    @Test
    fun `非 https 开头的地址拒收`() {
        assertEquals(
            "接口地址要用 https:// 开头",
            SourceSiteRules.validate("新源", "ftp://a.com/api", empty)
        )
        assertEquals(
            "接口地址要用 https:// 开头",
            SourceSiteRules.validate("新源", "a.com/api.php", empty)
        )
    }

    @Test
    fun `只有协议头或没有域名点时拒收`() {
        assertEquals(
            "接口地址不完整，请检查后重试",
            SourceSiteRules.validate("新源", "https://", empty)
        )
        // 只填了主机名一段（多半是粘贴被截断）
        assertEquals(
            "接口地址不完整，请检查后重试",
            SourceSiteRules.validate("新源", "https://localhost", empty)
        )
    }

    @Test
    fun `自己看着像地址但 okhttp 解析不了的串拒收`() {
        // 端口越界这类串前面几条规则都放得过，真发请求时才会当场抛异常——拦在存库前不用去日志里捞
        assertEquals(
            "接口地址格式不对，请检查后重试",
            SourceSiteRules.validate("新源", "https://a.com:99999/api.php", empty)
        )
        assertEquals(
            "接口地址格式不对，请检查后重试",
            SourceSiteRules.validate("新源", "https://a.com:0/api.php", empty)
        )
    }

    @Test
    fun `同一地址重复添加拒收且大小写也算重复`() {
        assertEquals(
            "这个地址已经添加过了",
            SourceSiteRules.validate("新源", "https://A.com/api", setOf("https://a.com/api"))
        )
    }

    @Test
    fun `校验用的是首尾去空后的地址`() {
        assertNull(SourceSiteRules.validate(" 新源 ", "  https://a.com/api  ", empty))
    }

    @Test
    fun `去重比较的也是去空后的地址`() {
        assertEquals(
            "这个地址已经添加过了",
            SourceSiteRules.validate("新源", " https://a.com/api ", setOf("https://a.com/api"))
        )
    }

    @Test
    fun `出厂内置的五个源都要过采集守卫`() {
        // 收口是为了拦新填的错地址，不是把自带源拦成"地址不合规"——这五行就是回归线
        listOf(
            "https://api.apibdzy.com/api.php/provide/vod/",
            "https://hhzyapi.com/api.php/provide/vod/",
            "https://cj.ffzyapi.com/api.php/provide/vod/",
            "https://caiji.dyttzyapi.com/api.php/provide/vod/",
            "https://cj.lziapi.com/api.php/provide/vod/"
        ).forEach { assertNull("内置源被采集守卫拦下了: $it", SourceSiteRules.addressRejectReason(it)) }
    }

    @Test
    fun `采集守卫也拒收库里遗留的 http 老地址`() {
        // 老版本允许存 http，这些行今天发请求只会被系统拦死；采集侧要认出来而不是白跑一轮
        assertEquals(
            "接口地址要用 https:// 开头",
            SourceSiteRules.addressRejectReason("http://legacy.example.com/api.php/provide/vod/")
        )
    }
}
