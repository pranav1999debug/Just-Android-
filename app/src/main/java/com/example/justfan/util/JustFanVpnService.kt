package com.example.justfan.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.justfan.MainActivity
import com.example.justfan.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Real system-level Android VpnService that creates a local TUN interface and tunnels all
 * device/WebView/Chrome DNS queries over encrypted RFC 8484 DNS-over-HTTPS (DoH) using
 * VpnService-protected sockets and direct bootstrap IPs (preventing routing/DNS loops).
 */
class JustFanVpnService : VpnService() {

    companion object {
        private const val TAG = "JustFanVpnService"
        const val ACTION_START = "com.example.justfan.vpn.START"
        const val ACTION_STOP = "com.example.justfan.vpn.STOP"
        const val ACTION_RELOAD_CONFIG = "com.example.justfan.vpn.RELOAD"

        private const val CHANNEL_ID = "justfan_vpn_tunnel"
        private const val NOTIFICATION_ID = 20201
        private const val TUN_ADDRESS = "10.77.0.2"
        private const val TUN_DNS_SERVER = "10.77.0.1"
        private const val MAX_CONCURRENT_DNS = 24

        fun start(context: Context) {
            val intent = Intent(context, JustFanVpnService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun reloadConfig(context: Context) {
            val intent = Intent(context, JustFanVpnService::class.java).apply {
                action = ACTION_RELOAD_CONFIG
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, JustFanVpnService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    private data class CachedDnsReply(
        val wireBytes: ByteArray,
        val expiresAtMs: Long
    )

    @Volatile
    private var isRunning = false
    private var tunInterface: ParcelFileDescriptor? = null
    private var readerThread: Thread? = null
    private var serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tunWriteLock = Any()
    private val dnsConcurrencyLimiter = Semaphore(MAX_CONCURRENT_DNS)
    private val dnsCache = ConcurrentHashMap<String, CachedDnsReply>()

    @Volatile
    private var protectedDohClient: OkHttpClient? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        OperaVpnAndChromeBridge.init(applicationContext)
        when (intent?.action) {
            ACTION_STOP -> {
                stopTunnel(disablePreference = true)
                return START_NOT_STICKY
            }
            ACTION_RELOAD_CONFIG -> {
                dnsCache.clear()
                protectedDohClient = buildProtectedDohClient()
                if (!isRunning) {
                    startTunnel()
                } else {
                    updateForegroundNotification()
                }
            }
            else -> {
                if (!isRunning) {
                    startTunnel()
                } else {
                    updateForegroundNotification()
                }
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        Log.w(TAG, "VPN permission revoked by system or user")
        stopTunnel(disablePreference = true)
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel(disablePreference = false)
        super.onDestroy()
    }

    private fun startTunnel() {
        if (prepare(applicationContext) != null) {
            Log.w(TAG, "Cannot start VPN: VpnService.prepare() consent not granted")
            OperaVpnAndChromeBridge.onTunnelError(
                applicationContext,
                "VPN permission needed — tap the switch to allow Android VPN access."
            )
            stopSelf()
            return
        }

        OperaVpnAndChromeBridge.onTunnelConnecting()
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        runCatching {
            val builder = Builder()
                .setSession("JustFan Encrypted DoH VPN")
                .setMtu(1500)
                .addAddress(TUN_ADDRESS, 32)
                .addDnsServer(TUN_DNS_SERVER)
                .addRoute(TUN_DNS_SERVER, 32)
                .allowFamily(OsConstants.AF_INET)
                .setBlocking(true)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            tunInterface?.close()
            val pfd = builder.establish()
                ?: throw IllegalStateException("Android refused to establish VPN TUN interface")

            tunInterface = pfd
            protectedDohClient = buildProtectedDohClient()
            isRunning = true
            serviceScope.cancel()
            serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            OperaVpnAndChromeBridge.onTunnelConnected(applicationContext)

            val thread = Thread({
                runPacketLoop(pfd)
            }, "JustFanVpnPacketLoop")
            thread.isDaemon = true
            readerThread = thread
            thread.start()
        }.onFailure { err ->
            Log.e(TAG, "Failed to establish VPN tunnel: ${err.message}", err)
            OperaVpnAndChromeBridge.onTunnelError(
                applicationContext,
                err.message ?: "Unable to establish Android VPN tunnel"
            )
            stopTunnel(disablePreference = false)
        }
    }

    private fun stopTunnel(disablePreference: Boolean) {
        isRunning = false
        runCatching { serviceScope.cancel() }
        runCatching { tunInterface?.close() }
        tunInterface = null
        runCatching { readerThread?.interrupt() }
        readerThread = null
        dnsCache.clear()

        if (disablePreference) {
            OperaVpnAndChromeBridge.onTunnelStopped(applicationContext, userDisabled = true)
        } else {
            OperaVpnAndChromeBridge.onTunnelStopped(applicationContext, userDisabled = false)
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    private fun runPacketLoop(pfd: ParcelFileDescriptor) {
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buffer = ByteArray(4096)

        while (isRunning) {
            val length = try {
                input.read(buffer)
            } catch (e: Exception) {
                if (isRunning) {
                    Log.w(TAG, "TUN read ended: ${e.message}")
                }
                break
            }

            if (length <= 0) {
                if (length < 0) break
                continue
            }

            if (length < 28) continue // Too short for IPv4 + UDP
            val version = (buffer[0].toInt() ushr 4) and 0x0F
            if (version != 4) continue

            val ihl = (buffer[0].toInt() and 0x0F) * 4
            if (ihl < 20 || length < ihl + 8) continue

            val protocol = buffer[9].toInt() and 0xFF
            if (protocol != 17) continue // UDP only (DNS port 53)

            val totalLength = ((buffer[2].toInt() and 0xFF) shl 8) or (buffer[3].toInt() and 0xFF)
            val effectiveLength = minOf(length, totalLength)
            if (effectiveLength < ihl + 8) continue

            val dstPort = ((buffer[ihl + 2].toInt() and 0xFF) shl 8) or (buffer[ihl + 3].toInt() and 0xFF)
            if (dstPort != 53) continue

            val udpLen = ((buffer[ihl + 4].toInt() and 0xFF) shl 8) or (buffer[ihl + 5].toInt() and 0xFF)
            val payloadEnd = minOf(effectiveLength, ihl + udpLen)
            val dnsStart = ihl + 8
            if (payloadEnd <= dnsStart) continue

            val srcIp = buffer.copyOfRange(12, 16)
            val dstIp = buffer.copyOfRange(16, 20)
            val srcPort = ((buffer[ihl].toInt() and 0xFF) shl 8) or (buffer[ihl + 1].toInt() and 0xFF)
            val dnsQuery = buffer.copyOfRange(dnsStart, payloadEnd)

            serviceScope.launch {
                dnsConcurrencyLimiter.withPermit {
                    handleDnsQueryPacket(
                        output = output,
                        clientIp = srcIp,
                        dnsServerIp = dstIp,
                        clientPort = srcPort,
                        dnsServerPort = dstPort,
                        dnsQuery = dnsQuery
                    )
                }
            }
        }
    }

    private fun handleDnsQueryPacket(
        output: FileOutputStream,
        clientIp: ByteArray,
        dnsServerIp: ByteArray,
        clientPort: Int,
        dnsServerPort: Int,
        dnsQuery: ByteArray
    ) {
        if (dnsQuery.size < 12 || !isRunning) return
        val qInfo = parseDnsQuestion(dnsQuery)
        val cacheKey = qInfo?.let { "${it.first.lowercase()}:${it.second}" }
        val now = System.currentTimeMillis()

        val cached = cacheKey?.let { dnsCache[it] }
        val dnsReply: ByteArray = if (cached != null && cached.expiresAtMs > now && cached.wireBytes.size >= 12) {
            cached.wireBytes.copyOf().also { copy ->
                copy[0] = dnsQuery[0]
                copy[1] = dnsQuery[1]
            }
        } else {
            val startedMs = System.currentTimeMillis()
            val upstream = resolveOverDoh(dnsQuery)
            val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
            if (upstream != null && upstream.size >= 12) {
                if (cacheKey != null) {
                    dnsCache[cacheKey] = CachedDnsReply(
                        wireBytes = upstream.copyOf(),
                        expiresAtMs = System.currentTimeMillis() + 60_000L
                    )
                    if (dnsCache.size > 512) {
                        dnsCache.clear()
                    }
                }
                if (qInfo != null) {
                    OperaVpnAndChromeBridge.recordTunDnsResolution(qInfo.first, elapsedMs)
                } else {
                    OperaVpnAndChromeBridge.recordProtectedNavigation()
                }
                upstream
            } else {
                buildServFailReply(dnsQuery)
            }
        }

        if (!isRunning) return
        val ipPacket = buildIpv4UdpPacket(
            srcIp = dnsServerIp,
            dstIp = clientIp,
            srcPort = dnsServerPort,
            dstPort = clientPort,
            payload = dnsReply
        )

        synchronized(tunWriteLock) {
            runCatching {
                output.write(ipPacket)
            }.onFailure { e ->
                if (isRunning) {
                    Log.w(TAG, "TUN write failed: ${e.message}")
                }
            }
        }
    }

    private fun resolveOverDoh(dnsQuery: ByteArray): ByteArray? {
        val provider = OperaVpnAndChromeBridge.selectedDohProvider.value
        val client = protectedDohClient ?: buildProtectedDohClient().also { protectedDohClient = it }
        val endpoints = listOf(provider.wireEndpointUrl) +
            DohProviderConfig.entries.filter { it != provider }.map { it.wireEndpointUrl }

        for (endpoint in endpoints) {
            val result = runCatching {
                val body = dnsQuery.toRequestBody("application/dns-message".toMediaType())
                val request = Request.Builder()
                    .url(endpoint)
                    .header("Accept", "application/dns-message")
                    .header("Content-Type", "application/dns-message")
                    .post(body)
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        response.body?.bytes()?.takeIf { it.size >= 12 }
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun buildProtectedDohClient(): OkHttpClient {
        val defaultFactory = SocketFactory.getDefault()
        val protectedFactory = object : SocketFactory() {
            private fun protectSocket(socket: Socket): Socket {
                protect(socket)
                return socket
            }

            override fun createSocket(): Socket = protectSocket(defaultFactory.createSocket())
            override fun createSocket(host: String?, port: Int): Socket =
                protectSocket(defaultFactory.createSocket(host, port))
            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
                protectSocket(defaultFactory.createSocket(host, port, localHost, localPort))
            override fun createSocket(host: InetAddress?, port: Int): Socket =
                protectSocket(defaultFactory.createSocket(host, port))
            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
                protectSocket(defaultFactory.createSocket(address, port, localAddress, localPort))
        }

        // Direct bootstrap IP resolution ensures DoH TLS connections never recurse back into TUN DNS.
        val bootstrapDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val cleanHost = hostname.trim().lowercase()
                val matchedProvider = DohProviderConfig.entries.find {
                    it.wireEndpointUrl.contains(cleanHost) || it.endpointUrl.contains(cleanHost)
                }
                if (matchedProvider != null) {
                    return matchedProvider.bootstrapIps.mapNotNull { ip ->
                        runCatching { InetAddress.getByName(ip) }.getOrNull()
                    }.ifEmpty { Dns.SYSTEM.lookup(hostname) }
                }
                return Dns.SYSTEM.lookup(hostname)
            }
        }

        return OkHttpClient.Builder()
            .socketFactory(protectedFactory)
            .dns(bootstrapDns)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private fun parseDnsQuestion(packet: ByteArray): Pair<String, Int>? {
        if (packet.size < 17) return null
        val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
        if (qdCount <= 0) return null

        val sb = StringBuilder()
        var idx = 12
        var guard = 0
        while (idx < packet.size && guard < 64) {
            guard++
            val labelLen = packet[idx].toInt() and 0xFF
            idx++
            if (labelLen == 0) break
            if ((labelLen and 0xC0) != 0) return null
            if (idx + labelLen > packet.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(packet, idx, labelLen, Charsets.UTF_8))
            idx += labelLen
        }
        if (idx + 2 > packet.size) return null
        val qType = ((packet[idx].toInt() and 0xFF) shl 8) or (packet[idx + 1].toInt() and 0xFF)
        return sb.toString() to qType
    }

    private fun buildServFailReply(query: ByteArray): ByteArray {
        val resp = query.copyOf()
        if (resp.size >= 4) {
            // QR=1, keep opcode/RD, RCODE=2 (SERVFAIL)
            resp[2] = ((resp[2].toInt() and 0x79) or 0x80).toByte()
            resp[3] = 0x82.toByte()
        }
        return resp
    }

    private fun buildIpv4UdpPacket(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val udpLength = 8 + payload.size
        val totalLength = 20 + udpLength
        val packet = ByteArray(totalLength)
        val bb = ByteBuffer.wrap(packet)

        // IPv4 Header (20 bytes)
        bb.put(0x45.toByte()) // Version 4, IHL 5
        bb.put(0x00.toByte()) // DSCP/ECN
        bb.putShort(totalLength.toShort())
        bb.putShort(0.toShort()) // Identification
        bb.putShort(0x4000.toShort()) // Don't fragment
        bb.put(64.toByte()) // TTL
        bb.put(17.toByte()) // UDP
        bb.putShort(0.toShort()) // IP checksum placeholder
        bb.put(srcIp, 0, 4)
        bb.put(dstIp, 0, 4)

        // UDP Header (8 bytes)
        bb.putShort(srcPort.toShort())
        bb.putShort(dstPort.toShort())
        bb.putShort(udpLength.toShort())
        bb.putShort(0.toShort()) // UDP checksum placeholder
        bb.put(payload)

        // Compute IPv4 header checksum
        val ipChecksum = onesComplementChecksum(packet, 0, 20)
        packet[10] = ((ipChecksum ushr 8) and 0xFF).toByte()
        packet[11] = (ipChecksum and 0xFF).toByte()

        // Compute UDP checksum with IPv4 pseudo-header
        val udpChecksum = computeUdpChecksum(srcIp, dstIp, packet, 20, udpLength)
        packet[26] = ((udpChecksum ushr 8) and 0xFF).toByte()
        packet[27] = (udpChecksum and 0xFF).toByte()

        return packet
    }

    private fun onesComplementChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val word = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += (data[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    private fun computeUdpChecksum(
        srcIp: ByteArray,
        dstIp: ByteArray,
        packet: ByteArray,
        udpOffset: Int,
        udpLength: Int
    ): Int {
        var sum = 0L
        // Pseudo-header: srcIp, dstIp, zero + protocol(17), udpLength
        sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
        sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
        sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
        sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
        sum += 17L
        sum += udpLength.toLong()

        var i = udpOffset
        val end = udpOffset + udpLength
        while (i + 1 < end) {
            val word = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            sum += word
            i += 2
        }
        if (i < end) {
            sum += (packet[i].toInt() and 0xFF) shl 8
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum ushr 16)
        }
        val result = (sum.inv() and 0xFFFF).toInt()
        return if (result == 0) 0xFFFF else result
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "JustFan VPN Shield",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows when encrypted DNS-over-HTTPS VPN protection is active"
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun updateForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val provider = OperaVpnAndChromeBridge.selectedDohProvider.value
        val region = OperaVpnAndChromeBridge.selectedRegion.value

        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, JustFanVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_art)
            .setContentTitle("JustFan VPN Shield Active")
            .setContentText("Encrypted ${provider.label} • ${region.flagEmoji} ${region.label}")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "Disconnect", stopIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
