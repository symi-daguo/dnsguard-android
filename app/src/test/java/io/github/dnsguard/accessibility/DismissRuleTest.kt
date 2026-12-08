package io.github.dnsguard.accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tap decision is money-adjacent: a wrong match subscribes the user to a VIP plan.
 * These cases fail if the guard is ever weakened.
 */
class DismissRuleTest {

    @Test
    fun `plain dismiss labels are safe`() {
        listOf("跳过", "关闭", "以后再说", "知道了", "暂不需要", "Skip", "CLOSE")
            .forEach { assertTrue("expected safe: $it", DismissRule.isSafe(it)) }
    }

    @Test
    fun `purchase wording is never safe even if it also says close`() {
        listOf(
            "开通VIP关闭广告",
            "立即开通",
            "购买会员后关闭",
            "续费关闭广告",
            "充值跳过",
            "领取后关闭",
            "订购",
            "Subscribe and close",
        ).forEach { assertFalse("must not tap: $it", DismissRule.isSafe(it)) }
    }

    @Test
    fun `body text and empty labels are rejected`() {
        assertFalse(DismissRule.isSafe(null))
        assertFalse(DismissRule.isSafe(""))
        assertFalse(DismissRule.isSafe("   "))
        // Longer than MAX_LABEL_LEN: almost certainly a paragraph, not a button.
        assertFalse(DismissRule.isSafe("关闭广告不仅可以跳过还可以开通会员享受更多权益"))
    }

    @Test
    fun `view ids are recognised`() {
        assertTrue(DismissRule.isSafeById("id/splash_skip"))
        assertTrue(DismissRule.isSafeById("id/btn_close"))
        assertTrue(DismissRule.isSafeById("id/tv_skip_btn"))
        assertFalse(DismissRule.isSafeById("id/buy_now"))
        assertFalse(DismissRule.isSafeById(null))
    }
}
