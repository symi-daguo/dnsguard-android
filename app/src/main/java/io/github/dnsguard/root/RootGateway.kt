package io.github.dnsguard.root

import android.os.Process
import com.topjohnwu.superuser.Shell

/**
 * Root is used ONLY to install firewall redirects. The DNS engine itself runs
 * inside the app process on a high port, so no root-owned binary is needed and
 * Android 10+ W^X restrictions do not apply.
 *
 * Traffic from the app's own UID is exempted in the output chain, otherwise the
 * engine's own upstream queries (destination port 53) would loop back into it.
 */
object RootGateway {

    private const val TABLE = "dnsguard"

    fun isRootAvailable(): Boolean = Shell.isAppGrantedRoot() == true

    fun applyRedirect(port: Int, serveLan: Boolean, redirectLocal: Boolean): Result<Unit> = runCatching {
        check(isRootAvailable()) { "root not available" }
        val uid = Process.myUid()
        val cmds = mutableListOf("nft delete table inet $TABLE 2>/dev/null || true")
        cmds += "nft add table inet $TABLE"
        if (serveLan) {
            cmds += "nft add chain inet $TABLE prerouting '{ type nat hook prerouting priority -100; policy accept; }'"
            cmds += "nft add rule inet $TABLE prerouting meta nfproto { ipv4, ipv6 } udp dport 53 redirect to :$port"
            cmds += "nft add rule inet $TABLE prerouting meta nfproto { ipv4, ipv6 } tcp dport 53 redirect to :$port"
        }
        if (redirectLocal) {
            cmds += "nft add chain inet $TABLE output '{ type nat hook output priority -100; policy accept; }'"
            cmds += "nft add rule inet $TABLE output meta skuid $uid accept"
            cmds += "nft add rule inet $TABLE output meta nfproto { ipv4, ipv6 } udp dport 53 redirect to :$port"
            cmds += "nft add rule inet $TABLE output meta nfproto { ipv4, ipv6 } tcp dport 53 redirect to :$port"
        }
        val result = Shell.cmd(*cmds.toTypedArray()).exec()
        check(result.isSuccess) { "nft failed: ${result.err.joinToString()}" }
    }

    fun clearRedirect(): Result<Unit> = runCatching {
        if (isRootAvailable()) {
            Shell.cmd("nft delete table inet $TABLE 2>/dev/null || true").exec()
        }
    }

    fun dumpRules(): String {
        if (!isRootAvailable()) return "root unavailable"
        val res = Shell.cmd("nft list table inet $TABLE 2>/dev/null || echo '(no rules)'").exec()
        return res.out.joinToString("\n")
    }
}
