package io.github.dnsguard.coexist

import android.content.Context
import android.content.pm.PackageManager

/**
 * Detects proxy apps and produces ready-to-paste configuration so DNSGuard and
 * the proxy do not fight over port 53 or the single Android VPN slot.
 */
object CoexistAdvisor {

    private val PROXY_PACKAGES = listOf(
        "com.github.kr328.clash" to "Clash for Android",
        "com.github.metacubex.clash.meta" to "Clash Meta for Android",
        "com.follow.clash" to "FlClash",
        "moe.nb4a" to "NekoBox",
        "com.v2ray.ang" to "v2rayNG",
        "io.nekohasekai.sagern" to "SagerNet",
    )

    data class Advice(
        val detected: List<String>,
        val notes: List<String>,
        val snippets: Map<String, String>,
    )

    fun analyze(context: Context, port: Int, lanServe: Boolean): Advice {
        val pm = context.packageManager
        val found = PROXY_PACKAGES.filter { (pkg, _) ->
            try {
                pm.getPackageInfo(pkg, 0)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
        }.map { it.second }

        val notes = buildList {
            if (found.isNotEmpty()) {
                add("检测到代理应用：${found.joinToString()}。Android 同时只允许一个 VPN，DNSGuard 的 VPN 模式会让位；请改用 ROOT 模式，或把代理的 DNS 指向 127.0.0.1:$port。")
            }
            add("务必关闭系统「私人 DNS」，否则 DoT 会绕过本地过滤。")
            add("浏览器内置的 DoH/安全 DNS 也会绕过；在浏览器设置里关闭，或在路由器上劫持 53 端口。")
            if (lanServe) {
                add("局域网模式：把路由器 DHCP 下发的 DNS 改成本机内网 IP，并在路由器上把 LAN 的 53 端口重定向到本机，防止设备手动填公共 DNS 绕过。")
            }
            add("与代理模块（box_for_magisk / akashaProxy）共存时，建议关闭 DNSGuard 的本机 53 重定向，只保留高位端口，由代理上游指过来。")
        }

        val snippets = linkedMapOf(
            "FlClash / mihomo DNS 覆写" to """
                dns:
                  enable: true
                  default-nameserver:
                    - 223.5.5.5
                  nameserver:
                    - 127.0.0.1:$port
            """.trimIndent(),
            "代理模块上游（box_for_magisk / akashaProxy）" to """
                nameserver:
                  - 127.0.0.1:$port
                default-nameserver:
                  - 223.5.5.5
            """.trimIndent(),
            "OpenWrt 路由器侧（把全屋 DNS 指向本机）" to """
                # 假设手机内网 IP 为 192.168.1.50
                uci set dhcp.@dnsmasq[0].noresolv='1'
                uci add_list dhcp.@dnsmasq[0].server='192.168.1.50'
                uci commit dhcp
                /etc/init.d/dnsmasq restart
            """.trimIndent(),
        )
        return Advice(found, notes, snippets)
    }
}
