package app.geckobrowser.core

import java.security.MessageDigest

enum class CompressionProfile(val label: String, val width: Int, val quality: Int, val maxHeight: Int) {
    MAXIMUM("Maximum compression", 320, 55, 560),
    BALANCED("Balanced", 480, 75, 800),
    HIGH("High quality", 720, 88, 1200),
    ORIGINAL("Original quality", 0, 100, 0),
}

/** Target size for a thumbnail, never upscaling, keeping aspect ratio, cropping height to the preview limit. */
data class TargetSize(val width: Int, val height: Int, val cropHeight: Int)

object ImagePlan {
    fun target(srcW: Int, srcH: Int, profile: CompressionProfile, lowStorage: Boolean = false): TargetSize {
        if (srcW <= 0 || srcH <= 0) return TargetSize(0, 0, 0)
        if (profile == CompressionProfile.ORIGINAL && !lowStorage) return TargetSize(srcW, srcH, srcH)
        var w = if (profile.width == 0) srcW else minOf(srcW, profile.width)
        if (lowStorage) w = minOf(w, CompressionProfile.MAXIMUM.width)
        val scale = w.toDouble() / srcW
        val h = maxOf(1, (srcH * scale).toInt())
        val maxH = if (profile.maxHeight == 0) h else profile.maxHeight
        return TargetSize(w, h, minOf(h, maxH))
    }

    fun quality(profile: CompressionProfile, lowStorage: Boolean): Int =
        if (lowStorage) minOf(profile.quality, CompressionProfile.MAXIMUM.quality) else profile.quality

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** One stored file, for quota planning. */
data class StoredItem(val id: String, val category: String, val bytes: Long, val lastUsedAt: Long, val protected: Boolean)

object StoragePlanner {
    /**
     * Pick the least recently used, unprotected items to delete until the category fits its quota.
     * Returns ids to delete. Protected (pinned tabs, bookmarked snapshots) are never chosen.
     */
    fun evict(items: List<StoredItem>, quotaBytes: Long): List<String> {
        var total = items.sumOf { it.bytes }
        if (quotaBytes <= 0 || total <= quotaBytes) return emptyList()
        val out = mutableListOf<String>()
        for (it in items.filter { !it.protected }.sortedBy { it.lastUsedAt }) {
            if (total <= quotaBytes) break
            out += it.id
            total -= it.bytes
        }
        return out
    }

    fun human(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
        else -> "$bytes B"
    }
}
