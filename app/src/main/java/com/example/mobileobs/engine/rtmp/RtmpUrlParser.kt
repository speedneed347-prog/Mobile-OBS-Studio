package com.example.mobileobs.engine.rtmp

import java.net.URI

data class ParsedRtmpEndpoint(
    val isSecure: Boolean,
    val host: String,
    val port: Int,
    val app: String,
    val tcUrl: String,
    val streamKey: String
) {
    /**
     * Safe URL representation for logs and telemetry — never contains the stream key.
     */
    val safeDisplayUrl: String
        get() = tcUrl
}

object RtmpUrlParser {

    fun parse(serverUrl: String, rawStreamKey: String): Result<ParsedRtmpEndpoint> = runCatching {
        val trimmedUrl = serverUrl.trim()
        val trimmedKey = rawStreamKey.trim()

        require(trimmedUrl.isNotEmpty()) { "RTMP server URL cannot be empty" }
        require(trimmedKey.isNotEmpty()) { "Stream key cannot be empty" }

        val lower = trimmedUrl.lowercase()
        val isSecure = when {
            lower.startsWith("rtmps://") -> true
            lower.startsWith("rtmp://") -> false
            else -> throw IllegalArgumentException("Server URL must start with rtmp:// or rtmps://")
        }

        // Normalize scheme temporarily so java.net.URI parses host/port/path cleanly
        val normalizedForUri = if (isSecure) {
            "https://" + trimmedUrl.substring("rtmps://".length)
        } else {
            "http://" + trimmedUrl.substring("rtmp://".length)
        }

        val uri = URI(normalizedForUri)
        val host = uri.host?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Invalid RTMP hostname in URL")

        val defaultPort = if (isSecure) 443 else 1935
        val port = if (uri.port > 0) uri.port else defaultPort

        val rawPath = uri.rawPath.orEmpty().trim('/')
        val querySuffix = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
        val app = (rawPath.ifEmpty { "live" }) + querySuffix

        val scheme = if (isSecure) "rtmps" else "rtmp"
        val portPart = if (port == defaultPort) "" else ":$port"
        val tcUrl = "$scheme://$host$portPart/$app"

        ParsedRtmpEndpoint(
            isSecure = isSecure,
            host = host,
            port = port,
            app = app,
            tcUrl = tcUrl,
            streamKey = trimmedKey
        )
    }
}
