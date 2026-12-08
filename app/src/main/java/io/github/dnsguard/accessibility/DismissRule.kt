package io.github.dnsguard.accessibility

/**
 * Decides whether a UI label is safe to tap. Pure logic so it can be unit tested:
 * tapping the wrong node could start a subscription or a payment, which is the one
 * mistake this feature must never make.
 */
object DismissRule {
    /** Unambiguous dismiss labels. Kept short so body text never matches. */
    private val SAFE = listOf(
        "跳过", "跳過", "skip",
        "关闭", "關閉", "close",
        "以后再说", "下次再说", "暂不", "暂不需要",
        "知道了", "我知道了", "忽略", "不看了",
    )

    /** Anything that might spend money or start a subscription. Wins over [SAFE]. */
    private val RISKY = listOf(
        "开通", "购买", "支付", "续费", "充值", "领取", "订购",
        "buy", "pay", "subscribe", "upgrade",
    )

    const val MAX_LABEL_LEN = 10

    fun isRisky(label: String): Boolean = RISKY.any { label.contains(it) }

    fun isSafe(label: String?): Boolean {
        val text = label?.trim()?.lowercase().orEmpty()
        if (text.isEmpty() || text.length > MAX_LABEL_LEN) return false
        if (isRisky(text)) return false
        return SAFE.any { text.contains(it) }
    }

    /** View ids that are unambiguous by convention, checked before the label rules. */
    fun isSafeById(viewId: String?): Boolean {
        val id = viewId?.lowercase().orEmpty()
        if (id.isEmpty()) return false
        return id.contains("splash_skip") || id.endsWith("skip_btn") ||
            id.contains("tv_skip") || id.contains("dialog_close") || id.contains("btn_close")
    }
}
