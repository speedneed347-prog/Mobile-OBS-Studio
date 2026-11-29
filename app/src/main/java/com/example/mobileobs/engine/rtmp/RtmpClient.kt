package com.example.mobileobs.engine.rtmp

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Real native RTMP 1.0 / RTMPS live publishing client.
 *
 * Implements:
 * - TCP and TLS (RTMPS with SNI) connections (compatible with Facebook Live, YouTube Live, Custom RTMP)
 * - RTMP C0/C1/C2 <-> S0/S1/S2 handshake
 * - RTMP chunk stream encoding (4096-byte chunks) and FMT 0/1/2/3 decoding
 * - Control messages (Set Chunk Size, Window Ack Size, Set Peer Bandwidth, Ping Request -> Ping Response)
 * - AMF0 command handshake: connect -> releaseStream -> FCPublish -> createStream -> publish -> @setDataFrame
 * - Congestion-safe bounded media send queue with non-keyframe drop protection
 */
class RtmpClient(
    private val listener: Listener
) {
    interface Listener {
        fun onConnected(safeUrl: String)
        fun onDisconnected(reason: String)
        fun onError(message: String)
        fun onStatsUpdated(bitrateKbps: Int, totalBytesSent: Long, droppedFrames: Long)
        fun onLog(message: String)
    }

    private data class OutgoingMediaPacket(
        val chunkStreamId: Int,
        val messageTypeId: Int,
        val timestampMs: Long,
        val payload: ByteArray,
        val isVideo: Boolean,
        val isKeyOrConfig: Boolean
    )

    private data class IncomingChunkState(
        var timestamp: Int = 0,
        var timestampDelta: Int = 0,
        var messageLength: Int = 0,
        var messageTypeId: Int = 0,
        var messageStreamId: Int = 0,
        var payloadBuffer: ByteArrayOutputStream = ByteArrayOutputStream()
    )

    private data class RtmpMessage(
        val chunkStreamId: Int,
        val timestamp: Int,
        val messageTypeId: Int,
        val messageStreamId: Int,
        val payload: ByteArray
    )

    companion object {
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val SOCKET_SO_TIMEOUT_MS = 15_000
        private const val HANDSHAKE_SIZE = 1536
        private const val DEFAULT_CHUNK_SIZE = 128
        private const val TARGET_OUT_CHUNK_SIZE = 4096

        private const val CSID_PROTOCOL = 2
        private const val CSID_COMMAND = 3
        private const val CSID_AUDIO = 4
        private const val CSID_VIDEO = 6

        private const val MSG_SET_CHUNK_SIZE = 1
        private const val MSG_ABORT = 2
        private const val MSG_ACK = 3
        private const val MSG_USER_CONTROL = 4
        private const val MSG_WINDOW_ACK_SIZE = 5
        private const val MSG_SET_PEER_BANDWIDTH = 6
        private const val MSG_AUDIO = 8
        private const val MSG_VIDEO = 9
        private const val MSG_DATA_AMF0 = 18
        private const val MSG_COMMAND_AMF0 = 20

        private const val MAX_QUEUE_CAPACITY = 160
        private const val DROP_NON_KEY_THRESHOLD = 95
    }

    private val running = AtomicBoolean(false)
    private val publishing = AtomicBoolean(false)
    private val totalBytesSent = AtomicLong(0L)
    private val droppedVideoFrames = AtomicLong(0L)

    private val packetQueue = LinkedBlockingQueue<OutgoingMediaPacket>(MAX_QUEUE_CAPACITY)
    private val writeLock = Any()

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var output: BufferedOutputStream? = null
    @Volatile
    private var input: DataInputStream? = null

    @Volatile
    private var endpoint: ParsedRtmpEndpoint? = null

    private var outChunkSize = DEFAULT_CHUNK_SIZE
    private var inChunkSize = DEFAULT_CHUNK_SIZE
    private var publishStreamId = 1
    private var bytesReceivedSinceAck = 0L
    private var totalBytesReceived = 0L
    private var windowAckSize = 2_500_000L

    private var writerThread: Thread? = null
    private var readerThread: Thread? = null

    private val incomingStates = HashMap<Int, IncomingChunkState>()

    @Volatile
    private var cachedAvcConfig: ByteArray? = null
    @Volatile
    private var cachedAacConfig: ByteArray? = null

    val isPublishing: Boolean
        get() = publishing.get() && running.get()

    fun connectAndPublish(
        parsedEndpoint: ParsedRtmpEndpoint,
        width: Int,
        height: Int,
        fps: Int,
        videoBitrateKbps: Int,
        audioBitrateKbps: Int,
        audioSampleRateHz: Int
    ): Result<Unit> = runCatching {
        disconnectInternal(notifyListener = false, reason = "Reset before connect")
        endpoint = parsedEndpoint
        running.set(true)
        publishing.set(false)
        outChunkSize = DEFAULT_CHUNK_SIZE
        inChunkSize = DEFAULT_CHUNK_SIZE
        totalBytesSent.set(0L)
        droppedVideoFrames.set(0L)
        incomingStates.clear()
        packetQueue.clear()

        listener.onLog("Opening ${if (parsedEndpoint.isSecure) "RTMPS (TLS)" else "RTMP"} socket to ${parsedEndpoint.host}:${parsedEndpoint.port}")

        val newSocket = createSocket(parsedEndpoint)
        socket = newSocket
        output = BufferedOutputStream(newSocket.getOutputStream(), 65536)
        input = DataInputStream(BufferedInputStream(newSocket.getInputStream(), 65536))

        performHandshake()
        listener.onLog("RTMP handshake complete")

        // Negotiate 4096-byte outgoing chunk size for efficient H.264/AAC transport
        sendSetChunkSize(TARGET_OUT_CHUNK_SIZE)
        outChunkSize = TARGET_OUT_CHUNK_SIZE
        sendWindowAckSize(2_500_000)

        // 1. connect
        val connectProps = linkedMapOf<String, Any?>(
            "app" to parsedEndpoint.app,
            "type" to "nonprivate",
            "flashVer" to "FMLE/3.0 (compatible; MobileOBSStudio/1.0)",
            "tcUrl" to parsedEndpoint.tcUrl,
            "fpad" to false,
            "capabilities" to 15.0,
            "audioCodecs" to 0x0400.toDouble(), // AAC
            "videoCodecs" to 0x0080.toDouble(), // H.264
            "videoFunction" to 1.0
        )
        sendCommand(1.0, "connect", connectProps)
        waitForConnectSuccess()
        listener.onLog("RTMP app '${parsedEndpoint.app}' connected")

        // 2. releaseStream & FCPublish (standard FMLE / OBS handshake expected by YouTube & Facebook)
        sendCommand(2.0, "releaseStream", null, parsedEndpoint.streamKey)
        sendCommand(3.0, "FCPublish", null, parsedEndpoint.streamKey)

        // 3. createStream
        sendCommand(4.0, "createStream", null)
        publishStreamId = waitForCreateStreamId()

        // 4. publish
        sendCommand(
            transactionId = 5.0,
            commandName = "publish",
            commandObject = null,
            parsedEndpoint.streamKey,
            "live",
            messageStreamId = publishStreamId
        )
        waitForPublishStart()

        // 5. @setDataFrame onMetaData
        sendOnMetaData(width, height, fps, videoBitrateKbps, audioBitrateKbps, audioSampleRateHz)

        publishing.set(true)
        listener.onLog("Ingest accepted publish stream (id=$publishStreamId)")
        listener.onConnected(parsedEndpoint.safeDisplayUrl)

        // Re-enqueue cached codec headers if encoders are already running
        cachedAvcConfig?.let { sendAvcSequenceHeader(it, 0L) }
        cachedAacConfig?.let { sendAacSequenceHeader(it, 0L) }

        startBackgroundIoThreads()
    }.onFailure { err ->
        val safeMsg = err.message ?: "RTMP connection failed"
        disconnectInternal(notifyListener = false, reason = safeMsg)
        listener.onError(safeMsg)
    }

    fun sendAvcSequenceHeader(flvAvcHeaderTag: ByteArray, timestampMs: Long) {
        cachedAvcConfig = flvAvcHeaderTag
        if (!isPublishing) return
        enqueueMediaPacket(
            OutgoingMediaPacket(
                chunkStreamId = CSID_VIDEO,
                messageTypeId = MSG_VIDEO,
                timestampMs = timestampMs,
                payload = flvAvcHeaderTag,
                isVideo = true,
                isKeyOrConfig = true
            )
        )
    }

    fun sendVideoTag(flvVideoTag: ByteArray, timestampMs: Long, isKeyFrame: Boolean) {
        if (!isPublishing) return
        enqueueMediaPacket(
            OutgoingMediaPacket(
                chunkStreamId = CSID_VIDEO,
                messageTypeId = MSG_VIDEO,
                timestampMs = timestampMs,
                payload = flvVideoTag,
                isVideo = true,
                isKeyOrConfig = isKeyFrame
            )
        )
    }

    fun sendAacSequenceHeader(flvAacHeaderTag: ByteArray, timestampMs: Long) {
        cachedAacConfig = flvAacHeaderTag
        if (!isPublishing) return
        enqueueMediaPacket(
            OutgoingMediaPacket(
                chunkStreamId = CSID_AUDIO,
                messageTypeId = MSG_AUDIO,
                timestampMs = timestampMs,
                payload = flvAacHeaderTag,
                isVideo = false,
                isKeyOrConfig = true
            )
        )
    }

    fun sendAudioTag(flvAudioTag: ByteArray, timestampMs: Long) {
        if (!isPublishing) return
        enqueueMediaPacket(
            OutgoingMediaPacket(
                chunkStreamId = CSID_AUDIO,
                messageTypeId = MSG_AUDIO,
                timestampMs = timestampMs,
                payload = flvAudioTag,
                isVideo = false,
                isKeyOrConfig = false
            )
        )
    }

    fun disconnect(reason: String = "Stream stopped by user") {
        disconnectInternal(notifyListener = true, reason = reason)
    }

    private fun enqueueMediaPacket(packet: OutgoingMediaPacket) {
        // Under heavy network backpressure, drop non-keyframe video frames first so audio & keyframes stay fresh
        if (packet.isVideo && !packet.isKeyOrConfig && packetQueue.size >= DROP_NON_KEY_THRESHOLD) {
            droppedVideoFrames.incrementAndGet()
            return
        }
        if (!packetQueue.offer(packet)) {
            if (packet.isKeyOrConfig) {
                // Evict oldest queued non-config packet to prioritize keyframe/sequence header
                packetQueue.poll()
                if (!packetQueue.offer(packet)) {
                    droppedVideoFrames.incrementAndGet()
                }
            } else {
                droppedVideoFrames.incrementAndGet()
            }
        }
    }

    private fun createSocket(ep: ParsedRtmpEndpoint): Socket {
        return if (ep.isSecure) {
            val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val raw = Socket()
            raw.connect(InetSocketAddress(ep.host, ep.port), CONNECT_TIMEOUT_MS)
            raw.soTimeout = SOCKET_SO_TIMEOUT_MS
            raw.tcpNoDelay = true
            raw.sendBufferSize = 256 * 1024
            val sslSocket = sslFactory.createSocket(raw, ep.host, ep.port, true) as SSLSocket
            val params: SSLParameters = sslSocket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            runCatching { params.serverNames = listOf(SNIHostName(ep.host)) }
            sslSocket.sslParameters = params
            sslSocket.startHandshake()
            sslSocket
        } else {
            Socket().apply {
                connect(InetSocketAddress(ep.host, ep.port), CONNECT_TIMEOUT_MS)
                soTimeout = SOCKET_SO_TIMEOUT_MS
                tcpNoDelay = true
                sendBufferSize = 256 * 1024
            }
        }
    }

    private fun performHandshake() {
        val out = output ?: throw IOException("Output stream closed")
        val inp = input ?: throw IOException("Input stream closed")

        val c1 = ByteArray(HANDSHAKE_SIZE)
        SecureRandom().nextBytes(c1)
        // Timestamp (0) + Zero (0) in first 8 bytes
        for (i in 0 until 8) c1[i] = 0

        synchronized(writeLock) {
            out.write(0x03) // C0: RTMP version 3
            out.write(c1)   // C1
            out.flush()
        }

        val s0 = inp.readUnsignedByte()
        if (s0 != 0x03) {
            throw IOException("Unsupported RTMP server version: $s0")
        }
        val s1 = ByteArray(HANDSHAKE_SIZE)
        inp.readFully(s1)
        val s2 = ByteArray(HANDSHAKE_SIZE)
        inp.readFully(s2)

        // C2 echoes S1
        synchronized(writeLock) {
            out.write(s1)
            out.flush()
        }
    }

    private fun waitForConnectSuccess() {
        val deadline = System.currentTimeMillis() + 12_000L
        while (running.get() && System.currentTimeMillis() < deadline) {
            val msg = readNextMessage() ?: continue
            if (msg.messageTypeId == MSG_COMMAND_AMF0) {
                val values = Amf0Codec.decodeAll(msg.payload)
                val cmd = values.getOrNull(0) as? String ?: continue
                val txId = (values.getOrNull(1) as? Number)?.toDouble() ?: 0.0
                if (cmd == "_result" && txId == 1.0) {
                    return
                } else if (cmd == "_error") {
                    val info = values.getOrNull(3) as? Map<*, *>
                    val desc = info?.get("description")?.toString() ?: "Server rejected RTMP connect"
                    throw IOException(desc)
                }
            }
        }
        throw IOException("Timed out waiting for RTMP connect response")
    }

    private fun waitForCreateStreamId(): Int {
        val deadline = System.currentTimeMillis() + 10_000L
        while (running.get() && System.currentTimeMillis() < deadline) {
            val msg = readNextMessage() ?: continue
            if (msg.messageTypeId == MSG_COMMAND_AMF0) {
                val values = Amf0Codec.decodeAll(msg.payload)
                val cmd = values.getOrNull(0) as? String ?: continue
                val txId = (values.getOrNull(1) as? Number)?.toDouble() ?: 0.0
                if (cmd == "_result" && txId == 4.0) {
                    val streamId = (values.getOrNull(3) as? Number)?.toInt() ?: 1
                    return streamId.coerceAtLeast(1)
                } else if (cmd == "_error" && txId == 4.0) {
                    throw IOException("RTMP server failed to allocate publish stream")
                }
            }
        }
        throw IOException("Timed out waiting for RTMP createStream response")
    }

    private fun waitForPublishStart() {
        val deadline = System.currentTimeMillis() + 12_000L
        while (running.get() && System.currentTimeMillis() < deadline) {
            val msg = readNextMessage() ?: continue
            if (msg.messageTypeId == MSG_COMMAND_AMF0) {
                val values = Amf0Codec.decodeAll(msg.payload)
                val cmd = values.getOrNull(0) as? String ?: continue
                if (cmd == "onStatus") {
                    val info = values.getOrNull(3) as? Map<*, *>
                    val code = info?.get("code")?.toString().orEmpty()
                    val level = info?.get("level")?.toString().orEmpty()
                    val desc = info?.get("description")?.toString().orEmpty()
                    if (code.contains("Publish.Start", ignoreCase = true)) {
                        return
                    }
                    if (level.equals("error", ignoreCase = true) || code.contains("BadName") || code.contains("Failed") || code.contains("Rejected")) {
                        throw IOException("Publish rejected ($code): ${desc.ifEmpty { "Check Stream Key and URL" }}")
                    }
                } else if (cmd == "_error") {
                    val info = values.getOrNull(3) as? Map<*, *>
                    val desc = info?.get("description")?.toString() ?: "Publish rejected by ingest server"
                    throw IOException(desc)
                }
            }
        }
        throw IOException("Timed out waiting for NetStream.Publish.Start")
    }

    private fun startBackgroundIoThreads() {
        writerThread = Thread({
            var lastStatsTime = System.currentTimeMillis()
            var lastBytes = totalBytesSent.get()
            try {
                while (running.get() && publishing.get()) {
                    val packet = packetQueue.poll(150, TimeUnit.MILLISECONDS)
                    if (packet != null) {
                        writeMessage(
                            chunkStreamId = packet.chunkStreamId,
                            timestamp = packet.timestampMs.toInt().coerceAtLeast(0),
                            messageTypeId = packet.messageTypeId,
                            messageStreamId = publishStreamId,
                            payload = packet.payload
                        )
                    }
                    val now = System.currentTimeMillis()
                    val elapsed = now - lastStatsTime
                    if (elapsed >= 1000L) {
                        val currentBytes = totalBytesSent.get()
                        val deltaBytes = (currentBytes - lastBytes).coerceAtLeast(0L)
                        val kbps = ((deltaBytes * 8L) / elapsed).toInt()
                        listener.onStatsUpdated(kbps, currentBytes, droppedVideoFrames.get())
                        lastBytes = currentBytes
                        lastStatsTime = now
                    }
                }
            } catch (e: IOException) {
                if (running.get()) {
                    handleConnectionFailure("Upload socket interrupted: ${e.message ?: "I/O error"}")
                }
            } catch (_: InterruptedException) {
                // Normal shutdown
            }
        }, "RtmpWriterThread").apply {
            isDaemon = true
            start()
        }

        readerThread = Thread({
            try {
                socket?.soTimeout = 0 // Long-lived control loop
                while (running.get() && publishing.get()) {
                    val msg = readNextMessage() ?: continue
                    if (msg.messageTypeId == MSG_COMMAND_AMF0) {
                        val values = Amf0Codec.decodeAll(msg.payload)
                        val cmd = values.getOrNull(0) as? String ?: continue
                        if (cmd == "onStatus") {
                            val info = values.getOrNull(3) as? Map<*, *>
                            val code = info?.get("code")?.toString().orEmpty()
                            if (code.contains("NetStream.Publish.BadName") || code.contains("Failed")) {
                                handleConnectionFailure("Server terminated stream: $code")
                                break
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                if (running.get()) {
                    handleConnectionFailure("Ingest connection closed: ${e.message ?: "EOF"}")
                }
            }
        }, "RtmpReaderThread").apply {
            isDaemon = true
            start()
        }
    }

    private fun handleConnectionFailure(reason: String) {
        if (!running.compareAndSet(true, false)) return
        publishing.set(false)
        closeSocketQuietly()
        listener.onError(reason)
    }

    private fun disconnectInternal(notifyListener: Boolean, reason: String) {
        val wasActive = running.getAndSet(false) || publishing.getAndSet(false)
        if (wasActive) {
            runCatching {
                endpoint?.let { ep ->
                    sendCommand(6.0, "FCUnpublish", null, ep.streamKey)
                    sendCommand(7.0, "deleteStream", null, publishStreamId.toDouble())
                }
            }
        }
        packetQueue.clear()
        writerThread?.interrupt()
        readerThread?.interrupt()
        closeSocketQuietly()
        writerThread = null
        readerThread = null
        if (notifyListener && wasActive) {
            listener.onDisconnected(reason)
        }
    }

    private fun closeSocketQuietly() {
        runCatching { output?.flush() }
        runCatching { socket?.close() }
        socket = null
        output = null
        input = null
    }

    private fun sendCommand(
        transactionId: Double,
        commandName: String,
        commandObject: Any?,
        vararg args: Any?,
        messageStreamId: Int = 0
    ) {
        val payload = Amf0Codec.encodeValues(commandName, transactionId, commandObject, *args)
        writeMessage(
            chunkStreamId = CSID_COMMAND,
            timestamp = 0,
            messageTypeId = MSG_COMMAND_AMF0,
            messageStreamId = messageStreamId,
            payload = payload
        )
    }

    private fun sendOnMetaData(
        width: Int,
        height: Int,
        fps: Int,
        videoBitrateKbps: Int,
        audioBitrateKbps: Int,
        audioSampleRateHz: Int
    ) {
        val meta = linkedMapOf<String, Any?>(
            "width" to width.toDouble(),
            "height" to height.toDouble(),
            "videodatarate" to videoBitrateKbps.toDouble(),
            "framerate" to fps.toDouble(),
            "videocodecid" to 7.0, // AVC / H.264
            "audiodatarate" to audioBitrateKbps.toDouble(),
            "audiosamplerate" to audioSampleRateHz.toDouble(),
            "audiosamplesize" to 16.0,
            "stereo" to true,
            "audiocodecid" to 10.0, // AAC
            "encoder" to "Mobile OBS Studio Android"
        )
        val payload = Amf0Codec.encodeValues("@setDataFrame", "onMetaData", Amf0Codec.EcmaMap(meta))
        writeMessage(
            chunkStreamId = CSID_COMMAND,
            timestamp = 0,
            messageTypeId = MSG_DATA_AMF0,
            messageStreamId = publishStreamId,
            payload = payload
        )
    }

    private fun sendSetChunkSize(chunkSize: Int) {
        val buf = byteArrayOf(
            ((chunkSize ushr 24) and 0x7F).toByte(),
            ((chunkSize ushr 16) and 0xFF).toByte(),
            ((chunkSize ushr 8) and 0xFF).toByte(),
            (chunkSize and 0xFF).toByte()
        )
        writeMessage(CSID_PROTOCOL, 0, MSG_SET_CHUNK_SIZE, 0, buf)
    }

    private fun sendWindowAckSize(size: Int) {
        val buf = byteArrayOf(
            ((size ushr 24) and 0xFF).toByte(),
            ((size ushr 16) and 0xFF).toByte(),
            ((size ushr 8) and 0xFF).toByte(),
            (size and 0xFF).toByte()
        )
        writeMessage(CSID_PROTOCOL, 0, MSG_WINDOW_ACK_SIZE, 0, buf)
    }

    private fun sendAck(sequenceBytes: Int) {
        val buf = byteArrayOf(
            ((sequenceBytes ushr 24) and 0xFF).toByte(),
            ((sequenceBytes ushr 16) and 0xFF).toByte(),
            ((sequenceBytes ushr 8) and 0xFF).toByte(),
            (sequenceBytes and 0xFF).toByte()
        )
        writeMessage(CSID_PROTOCOL, 0, MSG_ACK, 0, buf)
    }

    private fun sendPingResponse(pingTimestamp: Int) {
        val buf = byteArrayOf(
            0x00, 0x07, // Event Type 7 = Ping Response
            ((pingTimestamp ushr 24) and 0xFF).toByte(),
            ((pingTimestamp ushr 16) and 0xFF).toByte(),
            ((pingTimestamp ushr 8) and 0xFF).toByte(),
            (pingTimestamp and 0xFF).toByte()
        )
        writeMessage(CSID_PROTOCOL, 0, MSG_USER_CONTROL, 0, buf)
    }

    private fun writeMessage(
        chunkStreamId: Int,
        timestamp: Int,
        messageTypeId: Int,
        messageStreamId: Int,
        payload: ByteArray
    ) {
        val out = output ?: throw IOException("Socket output closed")
        val useExtendedTs = timestamp >= 0xFFFFFF
        val headerTs = if (useExtendedTs) 0xFFFFFF else (timestamp and 0xFFFFFF)
        var offset = 0
        var firstChunk = true

        synchronized(writeLock) {
            var bytesWrittenThisCall = 0L
            while (offset < payload.size || firstChunk) {
                val chunkLen = (payload.size - offset).coerceAtMost(outChunkSize)
                if (firstChunk) {
                    // FMT 0 (12-byte chunk header for CSID < 64)
                    out.write(chunkStreamId and 0x3F)
                    out.write((headerTs ushr 16) and 0xFF)
                    out.write((headerTs ushr 8) and 0xFF)
                    out.write(headerTs and 0xFF)
                    out.write((payload.size ushr 16) and 0xFF)
                    out.write((payload.size ushr 8) and 0xFF)
                    out.write(payload.size and 0xFF)
                    out.write(messageTypeId and 0xFF)
                    // Message Stream ID is little-endian per RTMP 1.0 spec
                    out.write(messageStreamId and 0xFF)
                    out.write((messageStreamId ushr 8) and 0xFF)
                    out.write((messageStreamId ushr 16) and 0xFF)
                    out.write((messageStreamId ushr 24) and 0xFF)
                    bytesWrittenThisCall += 12
                    if (useExtendedTs) {
                        writeIntBE(out, timestamp)
                        bytesWrittenThisCall += 4
                    }
                    firstChunk = false
                } else {
                    // FMT 3 continuation chunk
                    out.write(0xC0 or (chunkStreamId and 0x3F))
                    bytesWrittenThisCall += 1
                    if (useExtendedTs) {
                        writeIntBE(out, timestamp)
                        bytesWrittenThisCall += 4
                    }
                }
                if (chunkLen > 0) {
                    out.write(payload, offset, chunkLen)
                    offset += chunkLen
                    bytesWrittenThisCall += chunkLen
                }
                if (payload.isEmpty()) break
            }
            out.flush()
            totalBytesSent.addAndGet(bytesWrittenThisCall)
        }
    }

    private fun writeIntBE(out: BufferedOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun readNextMessage(): RtmpMessage? {
        val inp = input ?: throw EOFException("Input stream closed")
        while (running.get()) {
            val firstByte = inp.read()
            if (firstByte == -1) throw EOFException("Peer closed RTMP stream")
            bytesReceivedSinceAck += 1
            totalBytesReceived += 1

            val fmt = (firstByte ushr 6) and 0x03
            var csid = firstByte and 0x3F
            if (csid == 0) {
                csid = inp.readUnsignedByte() + 64
                bytesReceivedSinceAck += 1
                totalBytesReceived += 1
            } else if (csid == 1) {
                val b1 = inp.readUnsignedByte()
                val b2 = inp.readUnsignedByte()
                csid = b1 + (b2 * 256) + 64
                bytesReceivedSinceAck += 2
                totalBytesReceived += 2
            }

            val state = incomingStates.getOrPut(csid) { IncomingChunkState() }
            var hasExtendedTs = false

            when (fmt) {
                0 -> {
                    val ts = readUInt24(inp)
                    val len = readUInt24(inp)
                    val type = inp.readUnsignedByte()
                    val msid = readIntLE(inp)
                    bytesReceivedSinceAck += 11
                    totalBytesReceived += 11
                    hasExtendedTs = (ts == 0xFFFFFF)
                    state.timestamp = if (hasExtendedTs) inp.readInt().also {
                        bytesReceivedSinceAck += 4; totalBytesReceived += 4
                    } else ts
                    state.timestampDelta = 0
                    state.messageLength = len
                    state.messageTypeId = type
                    state.messageStreamId = msid
                    state.payloadBuffer.reset()
                }
                1 -> {
                    val delta = readUInt24(inp)
                    val len = readUInt24(inp)
                    val type = inp.readUnsignedByte()
                    bytesReceivedSinceAck += 7
                    totalBytesReceived += 7
                    hasExtendedTs = (delta == 0xFFFFFF)
                    val realDelta = if (hasExtendedTs) inp.readInt().also {
                        bytesReceivedSinceAck += 4; totalBytesReceived += 4
                    } else delta
                    state.timestampDelta = realDelta
                    state.timestamp += realDelta
                    state.messageLength = len
                    state.messageTypeId = type
                    state.payloadBuffer.reset()
                }
                2 -> {
                    val delta = readUInt24(inp)
                    bytesReceivedSinceAck += 3
                    totalBytesReceived += 3
                    hasExtendedTs = (delta == 0xFFFFFF)
                    val realDelta = if (hasExtendedTs) inp.readInt().also {
                        bytesReceivedSinceAck += 4; totalBytesReceived += 4
                    } else delta
                    state.timestampDelta = realDelta
                    state.timestamp += realDelta
                    state.payloadBuffer.reset()
                }
                3 -> {
                    if (state.payloadBuffer.size() == 0) {
                        state.timestamp += state.timestampDelta
                    }
                }
            }

            val remaining = (state.messageLength - state.payloadBuffer.size()).coerceAtLeast(0)
            val toRead = remaining.coerceAtMost(inChunkSize)
            if (toRead > 0) {
                val chunkBuf = ByteArray(toRead)
                inp.readFully(chunkBuf)
                state.payloadBuffer.write(chunkBuf)
                bytesReceivedSinceAck += toRead
                totalBytesReceived += toRead
            }

            if (bytesReceivedSinceAck >= windowAckSize && windowAckSize > 0) {
                bytesReceivedSinceAck = 0
                runCatching { sendAck(totalBytesReceived.toInt()) }
            }

            if (state.payloadBuffer.size() >= state.messageLength) {
                val completePayload = state.payloadBuffer.toByteArray()
                state.payloadBuffer.reset()
                val message = RtmpMessage(
                    chunkStreamId = csid,
                    timestamp = state.timestamp,
                    messageTypeId = state.messageTypeId,
                    messageStreamId = state.messageStreamId,
                    payload = completePayload
                )
                if (handleProtocolControl(message)) {
                    continue
                }
                return message
            }
        }
        return null
    }

    private fun handleProtocolControl(msg: RtmpMessage): Boolean {
        return when (msg.messageTypeId) {
            MSG_SET_CHUNK_SIZE -> {
                if (msg.payload.size >= 4) {
                    val size = ((msg.payload[0].toInt() and 0x7F) shl 24) or
                        ((msg.payload[1].toInt() and 0xFF) shl 16) or
                        ((msg.payload[2].toInt() and 0xFF) shl 8) or
                        (msg.payload[3].toInt() and 0xFF)
                    if (size in 1..16_777_215) {
                        inChunkSize = size
                    }
                }
                true
            }
            MSG_ABORT -> {
                if (msg.payload.size >= 4) {
                    val abortCsid = readIntBEFromArray(msg.payload, 0)
                    incomingStates.remove(abortCsid)
                }
                true
            }
            MSG_ACK -> true
            MSG_WINDOW_ACK_SIZE -> {
                if (msg.payload.size >= 4) {
                    windowAckSize = readIntBEFromArray(msg.payload, 0).toLong().coerceAtLeast(65_536L)
                }
                true
            }
            MSG_SET_PEER_BANDWIDTH -> {
                if (msg.payload.size >= 4) {
                    val peerWindow = readIntBEFromArray(msg.payload, 0).coerceAtLeast(65_536)
                    runCatching { sendWindowAckSize(peerWindow) }
                }
                true
            }
            MSG_USER_CONTROL -> {
                if (msg.payload.size >= 6) {
                    val eventType = ((msg.payload[0].toInt() and 0xFF) shl 8) or (msg.payload[1].toInt() and 0xFF)
                    if (eventType == 6) { // Ping Request -> send Ping Response immediately
                        val ts = readIntBEFromArray(msg.payload, 2)
                        runCatching { sendPingResponse(ts) }
                    }
                }
                true
            }
            else -> false
        }
    }

    private fun readUInt24(inp: DataInputStream): Int {
        val b0 = inp.readUnsignedByte()
        val b1 = inp.readUnsignedByte()
        val b2 = inp.readUnsignedByte()
        return (b0 shl 16) or (b1 shl 8) or b2
    }

    private fun readIntLE(inp: DataInputStream): Int {
        val b0 = inp.readUnsignedByte()
        val b1 = inp.readUnsignedByte()
        val b2 = inp.readUnsignedByte()
        val b3 = inp.readUnsignedByte()
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun readIntBEFromArray(arr: ByteArray, offset: Int): Int {
        return ((arr[offset].toInt() and 0xFF) shl 24) or
            ((arr[offset + 1].toInt() and 0xFF) shl 16) or
            ((arr[offset + 2].toInt() and 0xFF) shl 8) or
            (arr[offset + 3].toInt() and 0xFF)
    }
}
