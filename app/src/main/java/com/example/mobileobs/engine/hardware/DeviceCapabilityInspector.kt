package com.example.mobileobs.engine.hardware

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.example.mobileobs.data.model.DeviceCapabilities
import com.example.mobileobs.data.model.EncoderOption
import com.example.mobileobs.data.model.VideoResolutionPreset

/**
 * Inspects actual device MediaCodec hardware encoders, supported resolutions/frame rates,
 * available memory, thermal state, battery temperature, and network uplink capacity.
 */
class DeviceCapabilityInspector(private val context: Context) {

    private val candidateFps = listOf(24, 25, 30, 50, 60)

    fun inspect(): DeviceCapabilities {
        val encoders = discoverAvcEncoders()
        val bestEncoder = encoders.firstOrNull { it.isHardwareAccelerated } ?: encoders.firstOrNull()

        val supportedHeights = encoders
            .flatMap { it.supportedHeights }
            .distinct()
            .sorted()
            .ifEmpty { listOf(360, 480, 720) }

        val supportedResolutions = VideoResolutionPreset.ALL.filter { it.height in supportedHeights }
            .ifEmpty { listOf(VideoResolutionPreset.forHeight(720)) }

        val supportedFps = encoders
            .flatMap { it.supportedFps }
            .distinct()
            .sorted()
            .ifEmpty { listOf(24, 25, 30) }

        val (availMemMb, totalMemMb) = queryMemoryMb()
        val (thermalLabel, thermalSeverity) = queryThermalStatus()
        val batteryTempC = queryBatteryTemperatureC()
        val (netConnected, netLabel, uplinkKbps) = queryNetworkInfo()

        val (recHeight, recFps, recBitrate) = selectSafeAutoQuality(
            bestEncoder = bestEncoder,
            supportedHeights = supportedHeights,
            supportedFps = supportedFps,
            availMemMb = availMemMb,
            thermalSeverity = thermalSeverity,
            estimatedUplinkKbps = uplinkKbps
        )

        return DeviceCapabilities(
            encoders = encoders,
            supportedResolutions = supportedResolutions,
            supportedFps = supportedFps,
            recommendedEncoderName = bestEncoder?.name.orEmpty(),
            recommendedResolutionHeight = recHeight,
            recommendedFps = recFps,
            recommendedBitrateKbps = recBitrate,
            availableMemoryMb = availMemMb,
            totalMemoryMb = totalMemMb,
            thermalStatusLabel = thermalLabel,
            thermalSeverity = thermalSeverity,
            batteryTempC = batteryTempC,
            networkTypeLabel = netLabel,
            isNetworkConnected = netConnected,
            estimatedUplinkKbps = uplinkKbps
        )
    }

    private fun discoverAvcEncoders(): List<EncoderOption> {
        val list = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        }.getOrElse { emptyArray() }

        val options = mutableListOf<EncoderOption>()
        for (info in list) {
            if (!info.isEncoder) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) {
                continue
            }
            val caps = runCatching {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }.getOrNull() ?: continue
            val videoCaps = caps.videoCapabilities ?: continue

            val isHardware = isHardwareCodec(info)
            val supportedHeights = VideoResolutionPreset.ALL
                .filter { preset ->
                    runCatching { videoCaps.isSizeSupported(preset.width, preset.height) }
                        .getOrDefault(false)
                }
                .map { it.height }
                .ifEmpty { listOf(360, 480) }

            val highestPreset = VideoResolutionPreset.forHeight(supportedHeights.maxOrNull() ?: 720)
            val supportedFps = candidateFps.filter { fps ->
                runCatching {
                    videoCaps.areSizeAndRateSupported(
                        highestPreset.width,
                        highestPreset.height,
                        fps.toDouble()
                    ) || videoCaps.areSizeAndRateSupported(1280, 720, fps.toDouble())
                }.getOrDefault(fps <= 30)
            }.ifEmpty { listOf(24, 25, 30) }

            val maxBitrateKbps = (videoCaps.bitrateRange.upper / 1000).coerceIn(1000, 25_000)

            options.add(
                EncoderOption(
                    name = info.name,
                    isHardwareAccelerated = isHardware,
                    supportedHeights = supportedHeights,
                    supportedFps = supportedFps,
                    maxBitrateKbps = maxBitrateKbps
                )
            )
        }

        // Prefer hardware encoders first, then higher max resolution
        return options.sortedWith(
            compareByDescending<EncoderOption> { it.isHardwareAccelerated }
                .thenByDescending { it.supportedHeights.maxOrNull() ?: 0 }
                .thenBy { it.name }
        )
    }

    private fun isHardwareCodec(info: MediaCodecInfo): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            val lower = info.name.lowercase()
            !(lower.startsWith("omx.google.") || lower.startsWith("c2.android.") || lower.contains("sw"))
        }
    }

    private fun queryMemoryMb(): Pair<Long, Long> {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            val avail = memInfo.availMem / (1024L * 1024L)
            val total = memInfo.totalMem / (1024L * 1024L)
            avail to total
        }.getOrDefault(0L to 0L)
    }

    private fun queryThermalStatus(): Pair<String, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val status = runCatching { pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE }
                .getOrDefault(PowerManager.THERMAL_STATUS_NONE)
            return when (status) {
                PowerManager.THERMAL_STATUS_NONE -> "Nominal" to 0
                PowerManager.THERMAL_STATUS_LIGHT -> "Light" to 1
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate" to 2
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe" to 3
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical" to 4
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Emergency" to 5
                else -> "Nominal" to 0
            }
        }
        return "Nominal" to 0
    }

    private fun queryBatteryTemperatureC(): Float {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            tenths / 10f
        }.getOrDefault(0f)
    }

    private fun queryNetworkInfo(): Triple<Boolean, String, Int> {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val activeNetwork = cm.activeNetwork ?: return Triple(false, "Offline", 0)
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return Triple(false, "Offline", 0)
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val label = when {
                !hasInternet -> "No Internet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                else -> "Connected"
            }
            val uplinkKbps = caps.linkUpstreamBandwidthKbps.coerceAtLeast(0)
            Triple(hasInternet, label, uplinkKbps)
        }.getOrDefault(Triple(false, "Unknown", 0))
    }

    private fun selectSafeAutoQuality(
        bestEncoder: EncoderOption?,
        supportedHeights: List<Int>,
        supportedFps: List<Int>,
        availMemMb: Long,
        thermalSeverity: Int,
        estimatedUplinkKbps: Int
    ): Triple<Int, Int, Int> {
        val encoderHeights = bestEncoder?.supportedHeights ?: supportedHeights
        val encoderFps = bestEncoder?.supportedFps ?: supportedFps
        val isHardware = bestEncoder?.isHardwareAccelerated ?: false

        // Thermal protection: downgrade smoothly if device is already hot
        var targetHeight = when {
            thermalSeverity >= 3 -> 480
            thermalSeverity == 2 -> 720
            isHardware && 1080 in encoderHeights && availMemMb >= 1400 && (estimatedUplinkKbps == 0 || estimatedUplinkKbps >= 8000) -> 1080
            720 in encoderHeights && availMemMb >= 600 -> 720
            480 in encoderHeights -> 480
            else -> 360
        }

        if (targetHeight !in encoderHeights) {
            targetHeight = encoderHeights.filter { it <= targetHeight }.maxOrNull()
                ?: encoderHeights.minOrNull() ?: 720
        }

        var targetFps = if (30 in encoderFps) 30 else (encoderFps.firstOrNull { it >= 24 } ?: 30)
        if (thermalSeverity >= 3 && 24 in encoderFps) {
            targetFps = 24
        }

        val preset = VideoResolutionPreset.forHeight(targetHeight)
        var targetBitrate = preset.recommendedBitrateKbps
        if (estimatedUplinkKbps in 500..10_000) {
            // Keep video bitrate under 65% of reported link uplink headroom
            val safeNetCap = (estimatedUplinkKbps * 0.65f).toInt().coerceAtLeast(600)
            targetBitrate = targetBitrate.coerceAtMost(safeNetCap)
        }
        if (thermalSeverity >= 3) {
            targetBitrate = (targetBitrate * 0.7f).toInt().coerceAtLeast(700)
        }
        val maxCodecBitrate = bestEncoder?.maxBitrateKbps ?: 8000
        targetBitrate = targetBitrate.coerceIn(600, maxCodecBitrate)

        return Triple(targetHeight, targetFps, targetBitrate)
    }
}
