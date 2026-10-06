package com.redtv.tv.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceSiteRulesTest {

    private val empty = emptySet<String>()

    @Test
    fun `合法的 maccms 接口地址通过校验`() {
        assertNull(SourceSiteRules.validate("新源", "http://xxx.com/api.php/provide/vod/", empty))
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
    fun `非 http 开头的地址拒收`() {
        assertEquals(
            "接口地址要以 http:// 或 https:// 开头",
            SourceSiteRules.validate("新源", "ftp://a.com/api", empty)
        )
        assertEquals(
            "接口地址要以 http:// 或 https:// 开头",
            SourceSiteRules.validate("新源", "a.com/api.php", empty)
        )
    }

    @Test
    fun `只有协议头没有主机名时拒收`() {
        assertEquals(
            "接口地址不完整，请检查后重试",
            SourceSiteRules.validate("新源", "https://", empty)
        )
        assertEquals(
            "接口地址不完整，请检查后重试",
            SourceSiteRules.validate("新源", "http://localhost", empty)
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
}
