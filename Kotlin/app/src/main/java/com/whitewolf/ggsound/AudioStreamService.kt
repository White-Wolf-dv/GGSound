package com.whitewolf.ggsound

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class AudioStreamService : Service() {

    companion object {
        const val ACTION_START_RECEIVER = "com.whitewolf.ggsound.START_RECEIVER"
        const val ACTION_START_SENDER = "com.whitewolf.ggsound.START_SENDER"
        const val ACTION_STOP = "com.whitewolf.ggsound.STOP"

        const val EXTRA_PORT = "extra_port"
        const val EXTRA_TARGET_IP = "extra_target_ip"
        const val EXTRA_SOURCE = "extra_source"
        const val EXTRA_PROJECTION_CODE = "extra_proj_code"
        const val EXTRA_PROJECTION_DATA = "extra_proj_data"

        private const val CHANNEL_ID = "ggsound_stream_channel"
        private const val NOTIF_ID = 5005
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var streamJob: Job? = null

    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var audioTrack: AudioTrack? = null
    private var audioRecord: AudioRecord? = null
    private var mediaProjection: MediaProjection? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastVuTick = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RECEIVER -> {
                val port = intent.getIntExtra(EXTRA_PORT, 5005)
                stopCurrentStream(updateUi = false)
                promoteToForeground(
                    "گیرنده فعال است (پورت $port)",
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
                )
                acquireLocks()
                startReceiver(port)
            }
            ACTION_START_SENDER -> {
                val ip = intent.getStringExtra(EXTRA_TARGET_IP) ?: ""
                val port = intent.getIntExtra(EXTRA_PORT, 5005)
                val sourceName = intent.getStringExtra(EXTRA_SOURCE) ?: SenderAudioSource.MICROPHONE.name
                val source = SenderAudioSource.valueOf(sourceName)
                val projCode = intent.getIntExtra(EXTRA_PROJECTION_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val projData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                }

                stopCurrentStream(updateUi = false)
                val fgsType = when {
                    source == SenderAudioSource.INTERNAL_AUDIO && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    source == SenderAudioSource.MICROPHONE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    else -> 0
                }

                promoteToForeground("در حال ارسال صدا به $ip:$port", fgsType)
                acquireLocks()
                startSender(ip, port, source, projCode, projData)
            }
            ACTION_STOP -> {
                stopCurrentStream(updateUi = true)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteToForeground(contentText: String, serviceType: Int) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, AudioStreamService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("GGSound")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_stat_audio)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(0, "توقف", stopPending)
            .build()

        ServiceCompat.startForeground(this, NOTIF_ID, notification, serviceType)
    }

    private fun startReceiver(port: Int) {
        StreamState.update {
            it.copy(
                isRunning = true,
                mode = StreamMode.RECEIVER,
                statusText = "در انتظار اتصال TCP روی 0.0.0.0:$port...",
                formatInfo = "",
                vuLevel = 0f
            )
        }

        streamJob = serviceScope.launch {
            try {
                val server = ServerSocket()
                server.reuseAddress = true
                server.bind(InetSocketAddress("0.0.0.0", port), 1)
                serverSocket = server

                while (isActive) {
                    StreamState.update {
                        it.copy(
                            statusText = "در انتظار اتصال TCP روی 0.0.0.0:$port...",
                            formatInfo = "",
                            vuLevel = 0f
                        )
                    }

                    val client = server.accept()
                    client.tcpNoDelay = true
                    client.receiveBufferSize = 512 * 1024
                    clientSocket = client

                    try {
                        handleIncomingClient(client)
                    } catch (e: Exception) {
                        if (isActive) {
                            StreamState.update {
                                it.copy(statusText = "اتصال فرستنده قطع شد (${e.message ?: "قطع شبکه"})")
                            }
                            delay(500)
                        }
                    } finally {
                        try { client.close() } catch (_: Exception) {}
                        if (clientSocket === client) clientSocket = null
                        releaseAudioTrack()
                        StreamState.update { it.copy(vuLevel = 0f) }
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    StreamState.update {
                        it.copy(
                            isRunning = false,
                            statusText = "خطا در گیرنده: ${e.message}",
                            vuLevel = 0f
                        )
                    }
                    stopSelf()
                }
            }
        }
    }

    private fun handleIncomingClient(client: Socket) {
        val input = DataInputStream(BufferedInputStream(client.getInputStream(), 65536))
        val headerBytes = ByteArray(AudioProtocol.HEADER_SIZE)
        input.readFully(headerBytes)

        val header = AudioProtocol.parseHeader(headerBytes)
        val outChannels = if (header.channels == 1) 1 else 2
        val channelMask = if (outChannels == 1)
            AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO

        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(header.sampleRate)
            .setChannelMask(channelMask)
            .build()

        val minBuf = AudioTrack.getMinBufferSize(
            header.sampleRate, channelMask, AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(16384)

        val trackBuilder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }

        val track = trackBuilder.build()
        audioTrack = track

        val eq = FiveBandEqualizer(
            sampleRate = header.sampleRate,
            channels = outChannels,
            initialGainsDb = StreamState.eqGains,
            isEnabled = StreamState.eqEnabled
        )
        StreamState.activeEqualizer = eq

        val remoteIp = client.inetAddress.hostAddress ?: "کامپیوتر"
        StreamState.update {
            it.copy(
                statusText = "در حال پخش صدا از $remoteIp (TCP)",
                formatInfo = header.formatSummary()
            )
        }

        track.play()

        val lenBuf = ByteArray(4)
        var rawBuf = ByteArray(65536)
        var floatBuf = FloatArray(32768)
        var downmixBuf = FloatArray(32768)

        while (true) {
            input.readFully(lenBuf)
            val chunkLen = AudioProtocol.readIntLE(lenBuf)
            if (chunkLen <= 0 || chunkLen > AudioProtocol.MAX_CHUNK_SIZE) {
                throw IllegalStateException("اندازه بسته صوتی نامعتبر است.")
            }

            if (chunkLen > rawBuf.size) rawBuf = ByteArray(chunkLen)
            input.readFully(rawBuf, 0, chunkLen)

            val neededFloats = chunkLen / (header.bitsPerSample / 8)
            if (neededFloats > floatBuf.size) floatBuf = FloatArray(neededFloats)

            val sampleCount = AudioProtocol.decodeToFloat(
                rawBuf, chunkLen, header.bitsPerSample, header.isFloat, floatBuf
            )

            val playBuf: FloatArray
            val playCount: Int
            if (header.channels > 2) {
                val frames = sampleCount / header.channels
                playCount = frames * 2
                if (playCount > downmixBuf.size) downmixBuf = FloatArray(playCount)
                for (f in 0 until frames) {
                    val base = f * header.channels
                    downmixBuf[f * 2] = floatBuf[base]
                    downmixBuf[f * 2 + 1] = floatBuf[base + 1]
                }
                playBuf = downmixBuf
            } else {
                playBuf = floatBuf
                playCount = sampleCount
            }

            eq.processInPlace(playBuf, playCount)
            track.write(playBuf, 0, playCount, AudioTrack.WRITE_BLOCKING)

            val peak = AudioProtocol.calculatePeakFloat(playBuf, playCount)
            updateVuThrottled(peak)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSender(
        targetIp: String,
        port: Int,
        source: SenderAudioSource,
        projCode: Int,
        projData: Intent?
    ) {
        StreamState.update {
            it.copy(
                isRunning = true,
                mode = StreamMode.SENDER,
                statusText = "در حال اتصال TCP به $targetIp:$port...",
                formatInfo = "",
                vuLevel = 0f
            )
        }

        streamJob = serviceScope.launch {
            try {
                val socket = Socket()
                socket.tcpNoDelay = true
                socket.sendBufferSize = 512 * 1024
                socket.connect(InetSocketAddress(targetIp, port), 5000)
                clientSocket = socket

                val sampleRate = 48000
                val isInternal = source == SenderAudioSource.INTERNAL_AUDIO
                val channels = if (isInternal) 2 else 1
                val channelConfig = if (isInternal)
                    AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
                val encoding = AudioFormat.ENCODING_PCM_16BIT
                val bitsPerSample = 16

                val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
                    .coerceAtLeast(8192)
                val recordBufSize = minBuf * 2

                val recorder: AudioRecord = if (isInternal) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        throw IllegalStateException("ضبط صدای داخلی نیازمند اندروید ۱۰ به بالا است.")
                    }
                    if (projData == null || projCode != Activity.RESULT_OK) {
                        throw IllegalStateException("مجوز ضبط صدای داخلی تایید نشد.")
                    }
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = mpm.getMediaProjection(projCode, projData)
                        ?: throw IllegalStateException("خطا در شروع MediaProjection.")
                    mediaProjection = projection

                    val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()

                    val format = AudioFormat.Builder()
                        .setEncoding(encoding)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelConfig)
                        .build()

                    AudioRecord.Builder()
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(recordBufSize)
                        .setAudioPlaybackCaptureConfig(captureConfig)
                        .build()
                } else {
                    AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        channelConfig,
                        encoding,
                        recordBufSize
                    )
                }

                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    throw IllegalStateException("موتور ضبط صدا راه‌اندازی نشد.")
                }
                audioRecord = recorder

                val output = BufferedOutputStream(socket.getOutputStream(), 65536)
                val header = AudioProtocol.buildHeader(
                    sampleRate = sampleRate,
                    channels = channels,
                    bitsPerSample = bitsPerSample,
                    isFloat = false
                )
                output.write(header)
                output.flush()

                val sourceLabel = if (isInternal) "صدای داخلی" else "میکروفون"
                StreamState.update {
                    it.copy(
                        statusText = "متصل به $targetIp:$port ($sourceLabel)",
                        formatInfo = "48 kHz • 16-bit PCM • ${channels}ch"
                    )
                }

                recorder.startRecording()

                val chunkBytes = 3840 // ~20ms at 48kHz stereo 16-bit (or ~40ms mono)
                val frameBuf = ByteArray(4 + chunkBytes)

                while (isActive) {
                    val read = recorder.read(frameBuf, 4, chunkBytes)
                    if (read > 0) {
                        AudioProtocol.writeIntLE(frameBuf, 0, read)
                        output.write(frameBuf, 0, 4 + read)
                        output.flush()

                        val peak = calculatePeakOffset(frameBuf, 4, read)
                        updateVuThrottled(peak)
                    } else if (read < 0) {
                        throw IllegalStateException("خطا در خواندن صدا (کد $read)")
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    StreamState.update {
                        it.copy(
                            isRunning = false,
                            statusText = "خطا: ${e.message ?: "اتصال برقرار نشد"}",
                            formatInfo = "",
                            vuLevel = 0f
                        )
                    }
                    stopCurrentStream(updateUi = false)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun calculatePeakOffset(buf: ByteArray, offset: Int, length: Int): Float {
        var peak = 0f
        var i = offset
        val end = offset + length
        while (i + 1 < end) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            val a = kotlin.math.abs(sample / 32768f)
            if (a > peak) peak = a
            i += 2
        }
        return peak
    }

    private fun updateVuThrottled(peak: Float) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastVuTick < 33) return
        lastVuTick = now
        StreamState.update { it.copy(vuLevel = peak) }
    }

    private fun releaseAudioTrack() {
        StreamState.activeEqualizer = null
        try { audioTrack?.stop() } catch (_: Exception) {}
        try { audioTrack?.release() } catch (_: Exception) {}
        audioTrack = null
    }

    private fun stopCurrentStream(updateUi: Boolean) {
        streamJob?.cancel()
        streamJob = null

        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null

        try { clientSocket?.close() } catch (_: Exception) {}
        clientSocket = null

        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null

        try { mediaProjection?.stop() } catch (_: Exception) {}
        mediaProjection = null

        releaseAudioTrack()
        releaseLocks()

        if (updateUi) {
            StreamState.update {
                it.copy(
                    isRunning = false,
                    statusText = "متوقف شد",
                    formatInfo = "",
                    vuLevel = 0f
                )
            }
        }
    }

    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GGSound::StreamWakeLock")
                wakeLock?.acquire()
            }
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm.createWifiLock(mode, "GGSound::WifiLock")
                wifiLock?.acquire()
            }
        } catch (_: Exception) {}
    }

    private fun releaseLocks() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        wifiLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "انتقال صدای GGSound",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopCurrentStream(updateUi = true)
        serviceScope.cancel()
        super.onDestroy()
    }
}
