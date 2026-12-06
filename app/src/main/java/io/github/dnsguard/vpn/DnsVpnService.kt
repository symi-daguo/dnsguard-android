package io.github.dnsguard.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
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
    private var enginePort = 5353

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTun()
            stopSelf()
            return START_NOT_STICKY
        }
        enginePort = intent?.getIntExtra(EXTRA_PORT, 5353) ?: 5353
        startTun()
        return START_STICKY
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
            Log.e(TAG, "establish() returned null; VPN permission missing?")
            return
        }
        tun = fd
        running = true
        worker = Thread({ loop(fd) }, "dnsguard-tun").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(32767)
        val upstream = DatagramSocket()
        if (!protect(upstream)) {
            Log.e(TAG, "protect() failed")
            upstream.close()
            return
        }
        upstream.soTimeout = 5000
        val engine = InetSocketAddress("127.0.0.1", enginePort)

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
                upstream.send(DatagramPacket(payload, payload.size, engine))
                val respBuf = ByteArray(4096)
                val resp = DatagramPacket(respBuf, respBuf.size)
                upstream.receive(resp)
                output.write(buildReply(header, ihl, respBuf, resp.length))
            } catch (e: Exception) {
                Log.d(TAG, "forward failed: ${e.message}")
            }
        }
        upstream.close()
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

    private fun stopTun() {
        running = false
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        worker = null
    }

    override fun onDestroy() {
        stopTun()
        super.onDestroy()
    }

    override fun onRevoke() {
        stopTun()
        stopSelf()
    }

    companion object {
        private const val TAG = "DnsVpnService"
        private const val VPN_ADDR = "10.111.0.1"
        private const val DNS_ADDR = "10.111.0.2"
        const val ACTION_START = "io.github.dnsguard.vpn.START"
        const val ACTION_STOP = "io.github.dnsguard.vpn.STOP"
        const val EXTRA_PORT = "port"

        fun start(context: Context, port: Int) {
            context.startService(
                Intent(context, DnsVpnService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_PORT, port),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, DnsVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}
