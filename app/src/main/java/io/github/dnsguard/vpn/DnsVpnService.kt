package io.github.dnsguard.vpn

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.dnsguard.DnsGuardApp
import io.github.dnsguard.R
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress

/**
 * DNS-only VPN: the TUN interface routes just the virtual DNS address, so
 * ordinary traffic never enters the tunnel. Queries are intercepted, handed to
 * the local engine over a protected socket, and the answers are written back.
 *
 * This mode needs no root but only protects this device.
 */
class DnsVpnService : VpnService() {

    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var vpnEstablished = false
    private var enginePort = 5353

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTun()
            stopSelf()
            return START_NOT_STICKY
        }
        // Must be foreground within 5 s of startForegroundService(), otherwise the system
        // throws ANR. The tunnel itself is started right after.
        promoteToForeground()
        enginePort = intent?.getIntExtra(EXTRA_PORT, 5353) ?: 5353
        startTun()
        return START_STICKY
    }

    private fun promoteToForeground() {
        val notification = androidx.core.app.NotificationCompat
            .Builder(this, io.github.dnsguard.DnsGuardApp.CHANNEL_ID)
            .setContentTitle(getString(io.github.dnsguard.R.string.app_name))
            .setContentText("DNS 过滤运行中")
            .setSmallIcon(io.github.dnsguard.R.drawable.ic_launcher)
            .setOngoing(true)
            .build()
        val type = if (android.os.Build.VERSION.SDK_INT >= 34) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else 0
        androidx.core.app.ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    private fun startTun() {
        if (running) return
        val fd = Builder()
            .setSession("DNSGuard")
            .addAddress(VPN_ADDR, 32)
            // 用一个独立的虚拟地址作为 DNS server：如果与 TUN 自身地址相同，
            // 内核 local 表会优先匹配，DNS 包在协议栈内部被本地投递，不进 TUN fd。
            .addDnsServer(DNS_ADDR)
            .addRoute(DNS_ADDR, 32)
            .setBlocking(true)
            .establish()
        if (fd == null) {
            // Permission was revoked (common after force-stop on MIUI/EMUI).
            // Do not pretend the tunnel is up: mark stopped and ask the user to re-grant.
            Log.e(TAG, "establish() returned null; VPN permission missing, requesting re-grant")
            aliveFlag = false
            vpnEstablished = false
            notifyNeedsPermission()
            return
        }
        tun = fd
        running = true
        vpnEstablished = true
        aliveFlag = true
        worker = Thread({ loop(fd) }, "dnsguard-tun").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        // The tunnel only routes the DNS vaddr, so the engine's own upstream lookups
        // already bypass it; no UID exemption is needed.
        val engine = InetSocketAddress("127.0.0.1", enginePort)
        Log.i(TAG, "loop start: engine=$engine (tcp)")
        // Safety valve: if the engine is gone, leaving the tunnel up blackholes every DNS
        // query on the device (observed: engine stopped, tunnel alive -> no resolution at
        // all). Tear the tunnel down so the system falls back to the physical resolver.
        var consecutiveFailures = 0

        while (running) {
            val n = try {
                input.read(buf)
            } catch (e: Exception) {
                break
            }
            if (n < 28) continue
            val ihl = (buf[0].toInt() and 0x0F) * 4
            if ((buf[0].toInt() shr 4) != 4) continue
            if ((buf[9].toInt() and 0xFF) != 17) continue
            if (n < ihl + 8) continue
            val dstPort = ((buf[ihl + 2].toInt() and 0xFF) shl 8) or (buf[ihl + 3].toInt() and 0xFF)
            if (dstPort != 53) continue
            val udpLen = ((buf[ihl + 4].toInt() and 0xFF) shl 8) or (buf[ihl + 5].toInt() and 0xFF)
            val payloadLen = udpLen - 8
            if (payloadLen <= 0 || ihl + 8 + payloadLen > n) continue

            val payload = buf.copyOfRange(ihl + 8, ihl + 8 + payloadLen)
            // buildReply 要读 UDP 源端口（位于 ihl..ihl+7），只传 IP 头会越界
            val header = buf.copyOf(ihl + 8)
            try {
                // UDP over loopback is unreliable on some Android 9 TV ROMs; the engine
                // also listens on TCP/5353, so use DNS-over-TCP (2-byte length prefix).
                val sock = java.net.Socket()
                sock.connect(engine, 3000)
                sock.soTimeout = 5000
                val out = sock.getOutputStream()
                out.write(byteArrayOf((payload.size shr 8).toByte(), (payload.size and 0xFF).toByte()))
                out.write(payload)
                out.flush()
                val inp = sock.getInputStream()
                val lenHi = inp.read(); val lenLo = inp.read()
                if (lenHi < 0 || lenLo < 0) { sock.close(); continue }
                val rlen = (lenHi shl 8) or lenLo
                val respBuf = ByteArray(rlen)
                var off = 0
                while (off < rlen) {
                    val r = inp.read(respBuf, off, rlen - off)
                    if (r < 0) break
                    off += r
                }
                sock.close()
                if (off == rlen) output.write(buildReply(header, ihl, respBuf, rlen))
                consecutiveFailures = 0
            } catch (e: Exception) {
                Log.d(TAG, "forward failed: ${e.javaClass.simpleName}: ${e.message} (engine=$engine)")
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    Log.w(TAG, "engine unreachable $consecutiveFailures times, tearing down tunnel")
                    running = false
                    break
                }
            }
        }
        try { input.close() } catch (_: Exception) {}
        try { output.close() } catch (_: Exception) {}
    }

    private fun buildReply(orig: ByteArray, ihl: Int, payload: ByteArray, len: Int): ByteArray {
        val srcPort = ((orig[ihl].toInt() and 0xFF) shl 8) or (orig[ihl + 1].toInt() and 0xFF)
        val totalLen = 20 + 8 + len
        val out = ByteArray(totalLen)
        out[0] = 0x45
        out[2] = (totalLen shr 8).toByte()
        out[3] = (totalLen and 0xFF).toByte()
        out[8] = 64
        out[9] = 17
        // new source = address the app queried (original destination)
        System.arraycopy(orig, 16, out, 12, 4)
        // new destination = original source
        System.arraycopy(orig, 12, out, 16, 4)
        out[20] = 0
        out[21] = 53
        out[22] = (srcPort shr 8).toByte()
        out[23] = (srcPort and 0xFF).toByte()
        val udpLen = 8 + len
        out[24] = (udpLen shr 8).toByte()
        out[25] = (udpLen and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 28, len)
        val sum = ipChecksum(out)
        out[10] = (sum shr 8).toByte()
        out[11] = (sum and 0xFF).toByte()
        return out
    }

    private fun ipChecksum(header: ByteArray): Int {
        var sum = 0L
        var i = 0
        while (i < 20) {
            sum += ((header[i].toInt() and 0xFF) shl 8) or (header[i + 1].toInt() and 0xFF)
            i += 2
        }
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    /** The tunnel could not be established (permission revoked). Ask the user to re-grant. */
    private fun notifyNeedsPermission() {
        runCatching {
            val open = Intent(this, io.github.dnsguard.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(
                this, 0, open,
                if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                else PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(this, DnsGuardApp.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("DNSGuard 需要 VPN 授权")
                .setContentText("点此返回 App 重新允许 VPN，否则去广告不会生效")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(this).notify(NOTIF_PERM, n)
        }.onFailure { Log.e(TAG, "notify needs permission failed", it) }
    }

    private fun stopTun() {
        running = false
        vpnEstablished = false
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        worker = null
    }

    override fun onDestroy() {
        stopTun()
        super.onDestroy()
    }

    override fun onRevoke() {
        // Revoked by the system or by another VPN taking over. Do NOT silently die:
        // EngineService's watchdog re-establishes the tunnel while autostart is on.
        Log.w(TAG, "vpn revoked by system")
        stopTun()
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away must not drop filtering; keep the tunnel alive.
        Log.w(TAG, "task removed, keeping vpn")
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        private const val TAG = "DnsVpnService"
        private const val NOTIF_PERM = 1001
        private const val VPN_ADDR = "10.111.0.1"
        private const val DNS_ADDR = "10.111.0.2"
        const val ACTION_START = "io.github.dnsguard.vpn.START"
        const val ACTION_STOP = "io.github.dnsguard.vpn.STOP"
        const val EXTRA_PORT = "port"

        @Volatile
        private var aliveFlag = false

        fun isAlive(): Boolean = aliveFlag

        /**
         * Started with startForegroundService: the watchdog may restart the tunnel while the
         * app is in the background, and plain startService() throws
         * BackgroundServiceStartNotAllowedException on Android 8+ (this was the crash).
         */
        fun start(context: Context, port: Int) {
            androidx.core.content.ContextCompat.startForegroundService(
                context,
                Intent(context, DnsVpnService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_PORT, port),
            )
        }

        fun stop(context: Context) {
            aliveFlag = false
            // stopService needs no start, so it is safe from any lifecycle state.
            context.stopService(Intent(context, DnsVpnService::class.java))
        }

        private const val NOTIF_ID = 2

        fun markStopped() { aliveFlag = false }
        /** ~10 s of unanswered queries before we give up and restore connectivity. */
        private const val MAX_CONSECUTIVE_FAILURES = 10
    }
}
