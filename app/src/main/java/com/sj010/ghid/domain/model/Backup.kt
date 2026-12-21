package com.sj010.ghid.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Portable Settings > Backup & Restore snapshot. Secure payload values are never written. */
@Serializable
data class BackupFile(
    @SerialName("format") val format: String = "",
    @SerialName("version") val version: Int = 0,
    @SerialName("exported_at") val exportedAt: String = "",
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("combos") val combos: List<Combo> = emptyList(),
    @SerialName("payloads") val payloads: List<Payload> = emptyList(),
    @SerialName("settings") val settings: AppSettings? = null,
    @SerialName("pinned_favorites") val pinnedFavorites: List<PinnedFavorite> = emptyList(),
    @SerialName("quick_send_history") val quickSendHistory: List<QuickSendEntry> = emptyList()
) {
    companion object {
        const val FORMAT = "ghosthid-backup"
        const val VERSION = 1
        const val MAX_FILE_BYTES = 5 * 1024 * 1024
        const val MAX_ITEMS = 2000
    }
}
