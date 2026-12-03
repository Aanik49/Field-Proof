package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class ProjectRole(val label: String) {
    ADMIN("Admin"),
    CREW("Field Crew"),
    INSPECTOR("Inspector");

    companion object {
        fun fromRaw(raw: String?): ProjectRole =
            entries.firstOrNull { it.name == raw } ?: INSPECTOR
    }
}

enum class ProjectStatus(val label: String) {
    ACTIVE("Active"),
    COMPLETED("Completed"),
    ARCHIVED("Archived");

    companion object {
        fun fromRaw(raw: String?): ProjectStatus =
            entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

enum class WorkPhase(val label: String, val shortCode: String) {
    ARRIVAL("Arrival", "ARR"),
    BEFORE("Before", "BEF"),
    PROGRESS("Progress", "PRG"),
    AFTER("After", "AFT"),
    DEPARTURE("Departure", "DEP"),
    ASSET("Asset Tag", "AST");

    companion object {
        fun fromRaw(raw: String?): WorkPhase =
            entries.firstOrNull { it.name == raw } ?: PROGRESS
    }
}

enum class AssetType(val label: String, val kmlColorHex: String) {
    GENERAL("General Site", "ff0b9ef5"),
    HANDHOLE("Handhole", "ff10b981"),
    VAULT("Utility Vault", "ff06b6d4"),
    SPLICE_POINT("Splice Point", "ff24bbfb"),
    POLE("Utility Pole", "ffa855f7"),
    PANEL("Control Panel", "ffef4444");

    companion object {
        fun fromRaw(raw: String?): AssetType =
            entries.firstOrNull { it.name == raw } ?: GENERAL
    }
}

enum class TimeSource(val label: String) {
    NTP_VERIFIED("NTP Verified"),
    MONOTONIC_ANCHORED("Anchored Offline"),
    DEVICE_OFFLINE("Device Clock");

    companion object {
        fun fromRaw(raw: String?): TimeSource =
            entries.firstOrNull { it.name == raw } ?: DEVICE_OFFLINE
    }
}

enum class WhiteBalancePreset(val label: String, val kelvin: Int) {
    AUTO("AWB", 5500),
    TUNGSTEN("3200K", 3200),
    FLUORESCENT("4200K", 4200),
    DAYLIGHT("5600K", 5600),
    CLOUDY("6500K", 6500),
    SHADE("7500K", 7500),
    CUSTOM("Manual", 5200)
}

enum class HistogramMode(val label: String) {
    RGB("RGB"),
    LUMA("LUMA"),
    OFF("OFF")
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val defaultRoleLabel: String = "Field Specialist",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TeamProject(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val name: String = "",
    val clientName: String = "",
    val siteLocation: String = "",
    val inviteCode: String = "",
    val shareToken: String = "",
    val status: String = ProjectStatus.ACTIVE.name,
    val memberUids: List<String> = emptyList(),
    val memberRoles: Map<String, String> = emptyMap(),
    val photoCount: Long = 0L,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun roleFor(uid: String): ProjectRole {
        if (uid == ownerId) return ProjectRole.ADMIN
        return ProjectRole.fromRaw(memberRoles[uid])
    }

    fun statusEnum(): ProjectStatus = ProjectStatus.fromRaw(status)

    fun liveInspectionUrl(): String =
        "https://fieldproof.app/inspect/$id?token=$shareToken"
}

@Keep
@IgnoreExtraProperties
data class ProjectInvite(
    @DocumentId val id: String = "",
    val projectId: String = "",
    val ownerId: String = "",
    val projectName: String = "",
    val clientName: String = "",
    val defaultRole: String = ProjectRole.CREW.name,
    val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class EvidencePhoto(
    @DocumentId val id: String = "",
    val photoCode: String = "",
    val userId: String = "",
    val photographerName: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val clientName: String = "",
    val memberUids: List<String> = emptyList(),
    val phase: String = WorkPhase.PROGRESS.name,
    val assetType: String = AssetType.GENERAL.name,
    val notes: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitudeMeters: Double = 0.0,
    val gpsAccuracyMeters: Double = 0.0,
    val streetAddress: String = "",
    val verifiedUtcMillis: Long = 0L,
    val timeSource: String = TimeSource.DEVICE_OFFLINE.name,
    val deviceClockDriftMs: Long = 0L,
    val isoValue: Int = 100,
    val shutterNanos: Long = 8_333_333L,
    val evCompensation: Int = 0,
    val whiteBalanceKelvin: Int = 5500,
    val rawCaptured: Boolean = false,
    val rawFilePath: String = "",
    val localFilePath: String = "",
    val sha256Hash: String = "",
    val thumbnailBase64: String = "",
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun phaseEnum(): WorkPhase = WorkPhase.fromRaw(phase)
    fun assetEnum(): AssetType = AssetType.fromRaw(assetType)
    fun timeSourceEnum(): TimeSource = TimeSource.fromRaw(timeSource)

    fun formattedShutter(): String {
        if (shutterNanos <= 0L) return "AUTO"
        val seconds = shutterNanos / 1_000_000_000.0
        return if (seconds >= 1.0) {
            String.format("%.1fs", seconds)
        } else {
            val denom = (1.0 / seconds).toInt().coerceAtLeast(1)
            "1/${denom}s"
        }
    }
}

data class SyncedEvidenceItem(
    val photo: EvidencePhoto,
    val pendingCloudSync: Boolean
)

data class CameraManualSettings(
    val manualExposureEnabled: Boolean = false,
    val iso: Int = 200,
    val minIso: Int = 50,
    val maxIso: Int = 3200,
    val shutterNanos: Long = 8_000_000L, // 1/125s
    val minShutterNanos: Long = 125_000L, // 1/8000s
    val maxShutterNanos: Long = 500_000_000L, // 1/2s
    val evIndex: Int = 0,
    val minEvIndex: Int = -12,
    val maxEvIndex: Int = 12,
    val evStep: Float = 0.33f,
    val whiteBalancePreset: WhiteBalancePreset = WhiteBalancePreset.AUTO,
    val whiteBalanceKelvin: Int = 5500,
    val rawEnabled: Boolean = true,
    val rawSupportedByHardware: Boolean = false,
    val manualSensorSupported: Boolean = false,
    val histogramMode: HistogramMode = HistogramMode.RGB,
    val gridOverlayEnabled: Boolean = true,
    val burnEvidenceStamp: Boolean = true
) {
    fun formattedShutter(): String {
        val seconds = shutterNanos / 1_000_000_000.0
        return if (seconds >= 1.0) {
            String.format("%.1fs", seconds)
        } else {
            val denom = (1.0 / seconds).toInt().coerceAtLeast(1)
            "1/${denom}s"
        }
    }

    fun formattedEv(): String {
        val evVal = evIndex * evStep
        return if (evIndex > 0) String.format("+%.1f", evVal) else String.format("%.1f", evVal)
    }
}

data class HistogramData(
    val red: FloatArray = FloatArray(48),
    val green: FloatArray = FloatArray(48),
    val blue: FloatArray = FloatArray(48),
    val luma: FloatArray = FloatArray(48),
    val clippedHighlightsPct: Float = 0f,
    val crushedShadowsPct: Float = 0f,
    val meanLuma: Float = 0.5f
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HistogramData) return false
        return clippedHighlightsPct == other.clippedHighlightsPct &&
            crushedShadowsPct == other.crushedShadowsPct &&
            meanLuma == other.meanLuma &&
            luma.contentEquals(other.luma)
    }

    override fun hashCode(): Int = luma.contentHashCode()
}

data class GpsTelemetry(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitudeMeters: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val streetAddress: String = "Acquiring GPS fix...",
    val hasFix: Boolean = false
)

data class VerifiedTimeSnapshot(
    val utcMillis: Long = System.currentTimeMillis(),
    val source: TimeSource = TimeSource.DEVICE_OFFLINE,
    val deviceClockDriftMs: Long = 0L,
    val ntpServer: String = "Offline"
) {
    val clockTamperWarning: Boolean
        get() = source != TimeSource.DEVICE_OFFLINE && kotlin.math.abs(deviceClockDriftMs) > 5_000L
}
