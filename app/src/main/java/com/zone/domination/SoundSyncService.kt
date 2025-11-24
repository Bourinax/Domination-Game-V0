package com.zone.domination

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.Executors

class SoundSyncService : Service() {

    private val executor = Executors.newCachedThreadPool()
    private val networkThread = HandlerThread("sound-sync")
    private lateinit var handler: Handler

    private var socket: DatagramSocket? = null
    private var speakerThread: Thread? = null
    private var ackThread: Thread? = null
    private val recentEvents = object : LinkedHashMap<String, Long>(100, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 100
    }
    private val receivedAcks = Collections.synchronizedSet(mutableSetOf<String>())
    private val soundPlayer by lazy { SoundPlayer(this) }
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    override fun onCreate() {
        super.onCreate()
        networkThread.start()
        handler = Handler(networkThread.looper)
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification(SyncRole.IDLE))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> updateNotification(currentRole)
            ACTION_SET_ROLE -> {
                val roleName = intent.getStringExtra(EXTRA_ROLE)
                val role = roleName?.let { runCatching { SyncRole.valueOf(it) }.getOrNull() } ?: SyncRole.IDLE
                updateRole(role)
            }
            ACTION_SEND_EVENT -> {
                val eventName = intent.getStringExtra(EXTRA_EVENT)
                val playLocal = intent.getBooleanExtra(EXTRA_PLAY_LOCAL, false)
                val event = eventName?.let { SoundEvent.fromWire(it) }
                if (event != null) {
                    sendEvent(event, playLocal)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopThreads()
        socket?.close()
        soundPlayer.stop()
        wifiLock?.release()
        networkThread.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateRole(role: SyncRole) {
        currentRole = role
        handler.post {
            stopThreads()
            receivedAcks.clear()
            when (role) {
                SyncRole.MASTER -> {
                    ensureSocket()
                    startAckListener()
                }
                SyncRole.SPEAKER -> {
                    ensureSocket()
                    startSpeakerListener()
                }
                SyncRole.IDLE -> {
                    socket?.close()
                    socket = null
                }
            }
            handleWifiResources(role != SyncRole.IDLE)
            updateNotification(role)
            logD("Role updated to $role")
        }
    }

    private fun startSpeakerListener() {
        stopSpeakerListener()
        val thread = Thread {
            val buffer = ByteArray(512)
            val localSocket = ensureSocket() ?: return@Thread
            logD("Speaker listener started on port $PORT")
            while (currentRole == SyncRole.SPEAKER && !Thread.interrupted()) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    localSocket.receive(packet)
                    val message = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val parsed = parseEventMessage(message) ?: continue
                    sendAck(packet.address, parsed.eventId)
                    if (isDuplicate(parsed.eventId)) continue
                    parsed.event?.let {
                        logD("Received event ${it.wireName} id=${parsed.eventId} from ${packet.address.hostAddress}")
                        soundPlayer.play(it.resIds)
                    }
                } catch (_: SocketTimeoutException) {
                    // loop again
                } catch (e: Exception) {
                    logW("Speaker listener error: ${e.message}")
                }
            }
        }
        speakerThread = thread
        thread.start()
    }

    private fun stopSpeakerListener() {
        speakerThread?.interrupt()
        speakerThread = null
    }

    private fun startAckListener() {
        stopAckListener()
        val thread = Thread {
            val buffer = ByteArray(256)
            val localSocket = ensureSocket() ?: return@Thread
            localSocket.soTimeout = 200
            logD("ACK listener started on port $PORT")
            while (currentRole == SyncRole.MASTER && !Thread.interrupted()) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    localSocket.receive(packet)
                    val msg = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val ackId = parseAckMessage(msg) ?: continue
                    receivedAcks.add(ackId)
                } catch (_: SocketTimeoutException) {
                    // continue
                } catch (e: Exception) {
                    logW("ACK listener error: ${e.message}")
                }
            }
        }
        ackThread = thread
        thread.start()
    }

    private fun stopAckListener() {
        ackThread?.interrupt()
        ackThread = null
    }

    private fun stopThreads() {
        stopSpeakerListener()
        stopAckListener()
    }

    private fun ensureSocket(): DatagramSocket? {
        val existing = socket
        if (existing != null && !existing.isClosed) {
            return existing
        }
        return runCatching {
            DatagramSocket(PORT).apply {
                broadcast = true
                reuseAddress = true
                soTimeout = 0
            }
        }.getOrNull()?.also {
            socket = it
            logD("Socket bound on port $PORT")
        }
    }

    private fun sendAck(address: InetAddress, eventId: String) {
        val ackMessage = buildAckMessage(eventId).toByteArray(Charsets.UTF_8)
        val packet = DatagramPacket(ackMessage, ackMessage.size, address, PORT)
        executor.execute {
            runCatching { socket?.send(packet) }
        }
    }

    private fun sendEvent(event: SoundEvent, playLocal: Boolean) {
        if (currentRole != SyncRole.MASTER) return
        executor.execute {
            val socket = ensureSocket() ?: return@execute
            val targets = broadcastTargets()
            val eventId = UUID.randomUUID().toString()
            val payload = buildEventMessage(event.wireName, eventId)
            val data = payload.toByteArray(Charsets.UTF_8)
            val startTime = System.currentTimeMillis()
            var bursts = 0
            logD("Sending event ${event.wireName} id=$eventId to ${targets.size} targets")
            if (playLocal) {
                soundPlayer.play(event.resIds)
            }
            while (true) {
                repeat(MIN_BURST) {
                    targets.forEach { target ->
                        val packet = DatagramPacket(data, data.size, target, PORT)
                        runCatching { socket.send(packet) }.onFailure {
                            logW("Send failed to ${target.hostAddress}: ${it.message}")
                        }
                    }
                    if (BURST_SPACING_MS > 0) {
                        Thread.sleep(BURST_SPACING_MS.toLong())
                    }
                }
                if (receivedAcks.remove(eventId)) break
                bursts++
                val elapsed = System.currentTimeMillis() - startTime
                if (bursts >= MAX_BURSTS || elapsed >= OVERALL_EVENT_TIMEOUT_MS) break
                Thread.sleep(ACK_TIMEOUT_MS.toLong())
                if (receivedAcks.remove(eventId)) break
            }
            logD("Send loop finished for id=$eventId (bursts=$bursts)")
        }
    }

    private fun isDuplicate(eventId: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(recentEvents) {
            val existing = recentEvents[eventId]
            recentEvents[eventId] = now
            return existing != null && now - existing < DUP_CACHE_WINDOW_MS
        }
    }

    private fun buildNotification(role: SyncRole): Notification {
        val title = when (role) {
            SyncRole.MASTER -> getString(R.string.notification_title_master)
            SyncRole.SPEAKER -> getString(R.string.notification_title_speaker)
            SyncRole.IDLE -> getString(R.string.notification_title_idle)
        }
        val body = when (role) {
            SyncRole.MASTER -> getString(R.string.notification_body_master)
            SyncRole.SPEAKER -> getString(R.string.notification_body_speaker)
            SyncRole.IDLE -> getString(R.string.notification_body_idle)
        }
        val intent = Intent(this, StartActivity::class.java)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val pendingIntent = PendingIntent.getActivity(this, 0, intent, flags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateNotification(role: SyncRole) {
        val notification = buildNotification(role)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, notification)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = getString(R.string.notification_channel_desc)
            manager.createNotificationChannel(channel)
        }
    }

    private fun handleWifiResources(enable: Boolean) {
        if (!enable) {
            wifiLock?.release()
            wifiLock = null
            multicastLock?.release()
            multicastLock = null
            return
        }
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        if (wifiLock == null) {
            wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "DominationGameLock")
        }
        if (wifiLock?.isHeld == false) {
            wifiLock?.acquire()
        }
        if (multicastLock == null) {
            multicastLock = wifiManager.createMulticastLock("DominationGameMulticast").apply {
                setReferenceCounted(false)
            }
        }
        if (multicastLock?.isHeld == false) {
            multicastLock?.acquire()
        }
    }

    private fun parseEventMessage(message: String): ParsedEvent? {
        val parts = message.split("|")
        if (parts.size < 5) return null
        if (parts[0] != "DG" || parts[1] != "v1" || parts[2] != "event") return null
        val type = parts[3]
        val eventId = parts[4]
        val event = SoundEvent.fromWire(type)
        return ParsedEvent(eventId, event)
    }

    private fun parseAckMessage(message: String): String? {
        val parts = message.split("|")
        if (parts.size < 4) return null
        if (parts[0] != "DG" || parts[1] != "v1" || parts[2] != "ack") return null
        return parts[3]
    }

    private fun buildEventMessage(eventType: String, eventId: String): String =
        "DG|v1|event|$eventType|$eventId|${System.currentTimeMillis()}"

    private fun buildAckMessage(eventId: String): String = "DG|v1|ack|$eventId"

    private fun broadcastTargets(): List<InetAddress> {
        val targets = mutableSetOf<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val dhcp = wifiManager?.dhcpInfo
        if (dhcp != null) {
            val ip = Integer.reverseBytes(dhcp.ipAddress)
            val mask = Integer.reverseBytes(dhcp.netmask)
            if (ip != 0 && mask != 0) {
                val broadcastInt = ip and mask or mask.inv()
                val bytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(broadcastInt).array()
                runCatching { targets.add(InetAddress.getByAddress(bytes)) }
            }
        }
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .forEach { nif ->
                    nif.interfaceAddresses.forEach { ia ->
                        ia.broadcast?.let { targets.add(it) }
                    }
                }
        }
        return targets.toList()
    }

    private fun logD(msg: String) = Log.d(LOG_TAG, msg)
    private fun logW(msg: String) = Log.w(LOG_TAG, msg)

    data class ParsedEvent(val eventId: String, val event: SoundEvent?)

    companion object {
        private const val CHANNEL_ID = "domination_sync"
        private const val NOTIFICATION_ID = 42
        private const val LOG_TAG = "SoundSyncService"
        private const val PORT = 42069
        private const val BROADCAST_IP = "255.255.255.255"

        private const val MIN_BURST = 10
        private const val BURST_SPACING_MS = 5
        private const val MAX_BURSTS = 5
        private const val ACK_TIMEOUT_MS = 75
        private const val OVERALL_EVENT_TIMEOUT_MS = 400
        private const val DUP_CACHE_WINDOW_MS = 2000

        private const val ACTION_START = "com.zone.domination.ACTION_START"
        private const val ACTION_SET_ROLE = "com.zone.domination.ACTION_SET_ROLE"
        private const val ACTION_SEND_EVENT = "com.zone.domination.ACTION_SEND_EVENT"
        private const val EXTRA_ROLE = "extra_role"
        private const val EXTRA_EVENT = "extra_event"
        private const val EXTRA_PLAY_LOCAL = "extra_play_local"

        @Volatile
        var currentRole: SyncRole = SyncRole.IDLE

        fun ensureRunning(context: Context) {
            val intent = Intent(context, SoundSyncService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun updateRole(context: Context, role: SyncRole) {
            currentRole = role
            val intent = Intent(context, SoundSyncService::class.java).apply {
                action = ACTION_SET_ROLE
                putExtra(EXTRA_ROLE, role.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendEvent(context: Context, event: SoundEvent, playLocal: Boolean = false) {
            val intent = Intent(context, SoundSyncService::class.java).apply {
                action = ACTION_SEND_EVENT
                putExtra(EXTRA_EVENT, event.wireName)
                putExtra(EXTRA_PLAY_LOCAL, playLocal)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun openBatteryOptimization(context: Context) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            val packageName = context.packageName
            val ignoring = pm.isIgnoringBatteryOptimizations(packageName)
            val intent = when {
                !ignoring && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = android.net.Uri.parse("package:$packageName")
                    }
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                }
                else -> {
                    Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
                }
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        fun openAppInfo(context: Context) {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }
}
