package com.sj010.ghid.data

import com.sj010.ghid.GhostHidApp
import com.sj010.ghid.domain.model.AppSettings
import com.sj010.ghid.domain.model.BackupFile
import com.sj010.ghid.domain.model.Combo
import com.sj010.ghid.domain.model.Payload
import com.sj010.ghid.domain.model.PinnedFavorite
import com.sj010.ghid.domain.model.QuickSendEntry
import com.sj010.ghid.domain.model.TargetOs
import com.sj010.ghid.domain.parser.ActionSequenceParser
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

class BackupException(message: String) : Exception(message)

data class ExportSummary(
    val json: String,
    val combos: Int,
    val payloads: Int,
    val securePayloads: Int,
    val pinnedFavorites: Int,
    val history: Int
)

data class ImportPlan(
    val sourceVersion: Int,
    val exportedAt: String,
    val combos: List<Combo>,
    val payloads: List<Payload>,
    val settings: AppSettings?,
    val pinnedFavorites: List<PinnedFavorite>,
    val quickSendHistory: List<QuickSendEntry>,
    val skipped: Int,
    val securePayloads: Int
)

data class ImportResult(
    val combos: Int,
    val payloads: Int,
    val skipped: Int
)

/**
 * Export/import for the Settings backup flow. Reads the live repositories and
 * writes back through repository restore methods so StateFlows and the CLI
 * mirror stay in sync. Secure payload values are scrubbed from exports and
 * existing Keystore values are preserved when a matching secure entry imports.
 */
class BackupManager(private val app: GhostHidApp) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun buildExport(): ExportSummary {
        val combos = app.comboRepository.combos.value
        val payloads = app.payloadRepository.payloads.value
        val settings = app.settingsRepository.settings.value
        val pins = app.pinnedFavoritesRepository.pins.value
        val history = app.quickSendHistoryRepository.entries.value
        val secureNames = payloads
            .filter { it.secure }
            .mapTo(mutableSetOf()) { it.name.trim().lowercase(Locale.ROOT) }

        val scrubbedCombos = combos.map { combo ->
            combo.copy(
                payloads = combo.payloads?.mapValues { (key, payload) ->
                    val secure = payload.secure ||
                        secureNames.contains(payload.name.trim().lowercase(Locale.ROOT)) ||
                        secureNames.contains(key.trim().lowercase(Locale.ROOT))
                    if (secure) payload.copy(secure = true, value = "") else payload
                }
            )
        }
        val scrubbedPayloads = payloads.map { payload ->
            if (payload.secure) payload.copy(value = "") else payload
        }
        val file = BackupFile(
            format = BackupFile.FORMAT,
            version = BackupFile.VERSION,
            exportedAt = isoNow(),
            appVersion = appVersion(),
            combos = scrubbedCombos,
            payloads = scrubbedPayloads,
            settings = settings,
            pinnedFavorites = pins.entries
                .sortedBy { it.key }
                .map { (slot, name) -> PinnedFavorite(slotId = slot, comboName = name) },
            quickSendHistory = history
        )
        return ExportSummary(
            json = json.encodeToString(file),
            combos = combos.size,
            payloads = payloads.size,
            securePayloads = payloads.count { it.secure },
            pinnedFavorites = pins.size,
            history = history.size
        )
    }

    fun prepareImport(raw: String): ImportPlan {
        val text = raw.trim().removePrefix("\uFEFF")
        if (text.isEmpty()) throw BackupException("Backup file is empty")
        if (text.toByteArray(Charsets.UTF_8).size > BackupFile.MAX_FILE_BYTES) {
            throw BackupException("Backup file is too large (max 5 MB)")
        }
        val file = try {
            json.decodeFromString<BackupFile>(text)
        } catch (_: Exception) {
            throw BackupException("This file is not a valid GhostHID backup")
        }
        if (file.format != BackupFile.FORMAT) {
            throw BackupException("This file is not a GhostHID backup")
        }
        if (file.version <= 0) {
            throw BackupException("Backup version is missing")
        }
        if (file.version > BackupFile.VERSION) {
            throw BackupException("Backup version ${file.version} is newer than this app supports")
        }
        if (file.combos.size > BackupFile.MAX_ITEMS ||
            file.payloads.size > BackupFile.MAX_ITEMS ||
            file.pinnedFavorites.size > BackupFile.MAX_ITEMS ||
            file.quickSendHistory.size > BackupFile.MAX_ITEMS
        ) {
            throw BackupException("Backup contains too many entries")
        }

        var skipped = 0

        // Treat any payload marked secure anywhere in the file as secret: its
        // value is never imported, even if another copy says secure=false.
        val secureNames = mutableSetOf<String>()
        file.payloads.forEach { payload ->
            if (payload.secure) secureNames += payload.name.trim().lowercase(Locale.ROOT)
        }
        file.combos.forEach { combo ->
            combo.payloads.orEmpty().forEach { (key, payload) ->
                if (payload.secure) {
                    secureNames += payload.name.trim().lowercase(Locale.ROOT)
                    secureNames += key.trim().lowercase(Locale.ROOT)
                }
            }
        }

        val combosByName = LinkedHashMap<String, Combo>()
        file.combos.forEach { combo ->
            val name = combo.name.trim()
            val sequence = combo.effectiveSequence.trim()
            val os = TargetOs.fromComboTag(combo.os)
            val validName = name.isNotEmpty() && name.length <= 40
            val validSequence = sequence.isNotEmpty() &&
                ActionSequenceParser.validate(sequence, os).isSuccess
            if (!validName || !validSequence) {
                skipped++
                return@forEach
            }
            val emoji = combo.emoji
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.takeIf { isValidEmoji(it) }
            val description = combo.description?.trim()?.takeIf { it.isNotEmpty() }
            val nestedPayloads = sanitizeNestedPayloads(combo.payloads, secureNames)
            val clean = combo.copy(
                name = name,
                sequence = sequence,
                os = os.token,
                emoji = emoji,
                description = description,
                payloads = nestedPayloads
            )
            combosByName[name.lowercase(Locale.ROOT)] = clean
        }

        val payloadsByName = LinkedHashMap<String, Payload>()
        file.payloads.forEach { payload ->
            val name = payload.name.trim()
            if (!isValidPayloadName(name)) {
                skipped++
                return@forEach
            }
            val secure = payload.secure || secureNames.contains(name.lowercase(Locale.ROOT))
            val type = if (payload.isRaw) "raw" else "type"
            val value = if (secure) {
                ""
            } else if (type == "raw") {
                val normalized = normalizeRawValue(payload.value.orEmpty())
                if (normalized == null) {
                    skipped++
                    return@forEach
                }
                normalized
            } else {
                payload.value.orEmpty()
            }
            val clean = payload.copy(name = name, type = type, value = value, secure = secure)
            payloadsByName[name.lowercase(Locale.ROOT)] = clean
        }

        val pinsBySlot = LinkedHashMap<Int, String>()
        file.pinnedFavorites.sortedBy { it.slotId }.forEach { pin ->
            val name = pin.comboName.trim()
            if (pin.slotId < 0 || name.isEmpty() || name.length > 40) {
                skipped++
                return@forEach
            }
            pinsBySlot[pin.slotId] = name
        }
        val pinnedNames = mutableSetOf<String>()
        val pinnedFavorites = pinsBySlot.entries
            .sortedBy { it.key }
            .mapNotNull { (slot, name) ->
                if (pinnedNames.add(name.lowercase(Locale.ROOT))) {
                    PinnedFavorite(slotId = slot, comboName = name)
                } else {
                    null
                }
            }

        val historySchemes = mutableSetOf<String>()
        val history = mutableListOf<QuickSendEntry>()
        file.quickSendHistory.forEach { entry ->
            val scheme = entry.scheme.trim()
            if (scheme.isEmpty() || scheme.length > 2000) {
                skipped++
                return@forEach
            }
            if (historySchemes.add(scheme)) {
                history.add(entry.copy(scheme = scheme, createdAt = entry.createdAt.ifEmpty { isoNow() }))
            }
        }

        val settings = file.settings?.let(::sanitizeSettings)
        val combos = combosByName.values.toList()
        val payloads = payloadsByName.values.toList()

        if (combos.isEmpty() && payloads.isEmpty() && settings == null && pinnedFavorites.isEmpty() && history.isEmpty()) {
            throw BackupException("Backup contains no restorable data")
        }

        return ImportPlan(
            sourceVersion = file.version,
            exportedAt = file.exportedAt,
            combos = combos,
            payloads = payloads,
            settings = settings,
            pinnedFavorites = pinnedFavorites,
            quickSendHistory = history,
            skipped = skipped,
            securePayloads = payloads.count { it.secure }
        )
    }

    fun applyImport(plan: ImportPlan): ImportResult {
        // Payload metadata lands first so combo auto-provisioning keeps the
        // scrubbed secure entries instead of creating plaintext shadows.
        app.payloadRepository.restoreMerge(plan.payloads)
        app.comboRepository.restoreMerge(plan.combos)
        plan.settings?.let { app.settingsRepository.replace(it) }
        app.pinnedFavoritesRepository.replaceAll(plan.pinnedFavorites)
        app.quickSendHistoryRepository.replaceAll(plan.quickSendHistory)
        return ImportResult(
            combos = plan.combos.size,
            payloads = plan.payloads.size,
            skipped = plan.skipped
        )
    }

    private fun sanitizeNestedPayloads(
        raw: Map<String, Payload>?,
        secureNames: Set<String>
    ): Map<String, Payload>? {
        if (raw.isNullOrEmpty()) return null
        val result = LinkedHashMap<String, Payload>()
        raw.entries.take(BackupFile.MAX_ITEMS).forEach { (rawKey, payload) ->
            val key = rawKey.trim()
            val name = payload.name.trim().ifEmpty { key }
            if (key.isEmpty() || !isValidPayloadName(name)) return@forEach
            val secure = payload.secure ||
                secureNames.contains(name.lowercase(Locale.ROOT)) ||
                secureNames.contains(key.lowercase(Locale.ROOT))
            val type = if (payload.isRaw) "raw" else "type"
            val value = if (secure) {
                ""
            } else if (type == "raw") {
                normalizeRawValue(payload.value.orEmpty()) ?: return@forEach
            } else {
                payload.value.orEmpty()
            }
            result[key] = payload.copy(name = name, type = type, value = value, secure = secure)
        }
        return result.ifEmpty { null }
    }

    private fun sanitizeSettings(settings: AppSettings): AppSettings {
        val limits = listOf(10, 25, 50, 100)
        val historyLimit = limits.minByOrNull { abs(it - settings.quickSendHistoryLimit) } ?: 25
        val mapperKeys = settings.interactiveMapperKeys
            .map { it.trim() }
            .take(AppSettings.MAPPER_SLOTS)
            .let { keys ->
                if (keys.size < AppSettings.MAPPER_SLOTS) {
                    keys + List(AppSettings.MAPPER_SLOTS - keys.size) { "" }
                } else {
                    keys
                }
            }
        return settings.copy(
            trackpadPointerSensitivity = clampFloat(settings.trackpadPointerSensitivity, 0.5f, 3.5f, 1.5f),
            trackpadScrollStepDp = clampFloat(settings.trackpadScrollStepDp, 10f, 60f, 30f),
            trackpadScrollStepNotches = settings.trackpadScrollStepNotches.coerceIn(1, 10),
            trackpadTapMaxDurationMs = settings.trackpadTapMaxDurationMs.coerceIn(150L, 500L),
            trackpadDragStartDp = clampFloat(settings.trackpadDragStartDp, 1f, 20f, 4f),
            typingDelayMs = settings.typingDelayMs.coerceIn(10L, 80L),
            keyHoldDurationMs = settings.keyHoldDurationMs.coerceIn(20L, 150L),
            rawHoldDurationMs = settings.rawHoldDurationMs.coerceIn(30L, 200L),
            actionStepGapMs = settings.actionStepGapMs.coerceIn(10L, 100L),
            ledHandshakeWindowMs = settings.ledHandshakeWindowMs.coerceIn(200L, 1500L),
            quickSendHistoryLimit = historyLimit,
            interactiveMapperKeys = mapperKeys.map { it.take(40) }
        )
    }

    private fun clampFloat(value: Float, min: Float, max: Float, fallback: Float): Float {
        return if (value.isFinite()) value.coerceIn(min, max) else fallback
    }

    private fun isValidPayloadName(name: String): Boolean {
        if (name.isEmpty() || name.length > 40) return false
        return name.all { it.isLetterOrDigit() || it == '_' || it == '-' }
    }

    private fun isValidEmoji(emoji: String): Boolean {
        if (emoji.codePointCount(0, emoji.length) > 12) return false
        return emoji.none { it.isWhitespace() || (it.code < 0x80 && it.isLetterOrDigit()) }
    }

    private fun normalizeRawValue(value: String): String? {
        if (value.isEmpty()) return ""
        val clean = value.trim()
            .removePrefix("raw:")
            .removePrefix("RAW:")
            .replace(" ", "")
        val valid = clean.length in listOf(2, 4, 8, 16) && clean.all { it in "0123456789abcdefABCDEF" }
        return if (valid) clean else null
    }

    private fun appVersion(): String {
        return try {
            val pm = app.packageManager
            @Suppress("DEPRECATION")
            pm.getPackageInfo(app.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun isoNow(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }
}
