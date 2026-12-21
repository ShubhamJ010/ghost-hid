package com.sj010.ghid.data

import android.content.Context
import com.sj010.ghid.domain.model.Payload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class PayloadRepository(
    private val context: Context,
    private val vault: AndroidKeystoreVault
) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    // App-private storage is the source of truth; secure values live only in
    // AndroidKeystoreVault. The external file is a scrubbed mirror for the CLI
    // cache and is never read back after migration.
    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    private val externalFile: File?
        get() = context.getExternalFilesDir(null)?.let { File(it, FILE_NAME) }

    private val _payloads = MutableStateFlow<List<Payload>>(emptyList())
    val payloads: StateFlow<List<Payload>> = _payloads.asStateFlow()

    /** Deprecated alias for smooth UI migration */
    val snippets: StateFlow<List<Payload>> get() = payloads

    init {
        load()
    }

    private fun isoNow(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    fun load(): List<Payload> {
        val f = file
        if (!f.exists() || f.length() == 0L) {
            // One-time migration from the old external file.
            val legacy = externalFile
            if (legacy != null && legacy.exists() && legacy.length() > 0L) {
                try {
                    f.parentFile?.mkdirs()
                    f.writeText(legacy.readText())
                } catch (_: Exception) {}
            }
        }
        if (!f.exists() || f.length() == 0L) {
            _payloads.value = emptyList()
            return emptyList()
        }
        return try {
            val content = f.readText()
            val list = json.decodeFromString<List<Payload>>(content)
            // Populate secure payloads from Android Keystore. If a legacy file
            // still holds a plaintext secret, move it into the Keystore and
            // rewrite the store so the plaintext copy is scrubbed.
            var migrated = false
            val populated = list.map { p ->
                if (p.secure) {
                    val stored = p.value.orEmpty()
                    val secret = vault.get(p.name)
                    if (secret.isNullOrEmpty() && stored.isNotEmpty()) {
                        vault.set(p.name, stored)
                        migrated = true
                    }
                    if (stored.isNotEmpty()) migrated = true
                    p.copy(value = secret ?: stored)
                } else p
            }
            _payloads.value = populated
            if (migrated) save(populated)
            populated
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(list: List<Payload>) {
        _payloads.value = list
        try {
            // Strip secret values before writing internal storage or the CLI mirror.
            val toSave = list.map { p ->
                if (p.secure) p.copy(value = "") else p
            }
            val content = json.encodeToString(toSave)
            file.parentFile?.mkdirs()
            file.writeText(content)
            externalFile?.writeText(content)
        } catch (ignored: Exception) {}
    }

    fun ensureDefaults(): List<Payload> {
        val current = load()
        val hasUser = current.any { it.name.equals("username", ignoreCase = true) }
        val hasPass = current.any { it.name.equals("password", ignoreCase = true) }
        val hasEmail = current.any { it.name.equals("email", ignoreCase = true) }
        val hasSleep = current.any { it.name.equals("WIN_SLEEP", ignoreCase = true) || it.name.equals("sleep_windows", ignoreCase = true) || it.name.equals("sleep", ignoreCase = true) }
        val hasPlayPause = current.any { it.name.equals("PLAY_PAUSE", ignoreCase = true) || it.name.equals("play_pause", ignoreCase = true) || it.name.equals("playpause", ignoreCase = true) }

        if (!hasUser || !hasPass || !hasEmail || !hasSleep || !hasPlayPause) {
            val list = current.toMutableList()
            val now = isoNow()
            if (!hasUser) {
                list.add(Payload(name = "username", type = "type", value = "", secure = false, createdAt = now, updatedAt = now))
            }
            if (!hasPass) {
                list.add(Payload(name = "password", type = "type", value = vault.get("password") ?: "", secure = true, createdAt = now, updatedAt = now))
            }
            if (!hasEmail) {
                list.add(Payload(name = "email", type = "type", value = vault.get("email") ?: "", secure = true, createdAt = now, updatedAt = now))
            }
            if (!hasSleep) {
                list.add(Payload(name = "WIN_SLEEP", type = "raw", value = "02", secure = false, createdAt = now, updatedAt = now))
            }
            if (!hasPlayPause) {
                list.add(Payload(name = "PLAY_PAUSE", type = "raw", value = "cd00", secure = false, createdAt = now, updatedAt = now))
            }
            save(list)
            return list
        }
        return current
    }

    fun set(name: String, value: String, secure: Boolean, type: String = "type") {
        val cleanName = name.trim()
        val now = isoNow()
        val pType = if (type.equals("raw", ignoreCase = true)) "raw" else "type"
        if (secure) {
            if (value.isEmpty()) vault.delete(cleanName) else vault.set(cleanName, value)
        } else {
            vault.delete(cleanName)
        }

        val list = _payloads.value.toMutableList()
        val idx = list.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
        if (idx >= 0) {
            val existing = list[idx]
            list[idx] = existing.copy(
                type = pType,
                value = value,
                secure = secure,
                updatedAt = now
            )
        } else {
            list.add(Payload(
                name = cleanName,
                type = pType,
                value = value,
                secure = secure,
                createdAt = now,
                updatedAt = now
            ))
        }
        save(list)
    }

    /**
     * Merge backup payloads into the live library. Backup secure values are
     * always empty; existing Keystore secrets (and plaintext values promoted to
     * secure) are preserved, never demoted or deleted by an import.
     */
    fun restoreMerge(incoming: List<Payload>) {
        if (incoming.isEmpty()) return
        val list = _payloads.value.toMutableList()
        for (payload in incoming) {
            val cleanName = payload.name.trim()
            val pType = if (payload.isRaw) "raw" else "type"
            val idx = list.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
            val existing = if (idx >= 0) list[idx] else null
            val vaultName = existing?.name ?: cleanName
            val now = isoNow()
            val secure = payload.secure || existing?.secure == true
            val value = when {
                existing?.secure == true -> vault.get(vaultName) ?: existing.value.orEmpty()
                secure -> existing?.value?.takeIf { it.isNotEmpty() }
                    ?: vault.get(vaultName).orEmpty()
                else -> payload.value.orEmpty()
            }
            if (secure && value.isNotEmpty()) vault.set(vaultName, value)
            val restored = if (existing != null) {
                existing.copy(
                    type = pType,
                    value = value,
                    secure = secure,
                    updatedAt = payload.updatedAt.ifEmpty { now }
                )
            } else {
                Payload(
                    name = cleanName,
                    type = pType,
                    value = value,
                    secure = secure,
                    createdAt = payload.createdAt.ifEmpty { now },
                    updatedAt = payload.updatedAt.ifEmpty { now }
                )
            }
            if (idx >= 0) {
                list[idx] = restored
            } else {
                list.add(restored)
            }
        }
        save(list)
    }

    fun delete(name: String) {
        vault.delete(name)
        val list = _payloads.value.filterNot { it.name.equals(name, ignoreCase = true) }
        save(list)
    }

    fun resolve(name: String): String? {
        val p = _payloads.value.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: (if (name.equals("sleep", ignoreCase = true) || name.equals("sleep_windows", ignoreCase = true)) {
                _payloads.value.firstOrNull { it.name.equals("WIN_SLEEP", ignoreCase = true) || it.name.equals("sleep_windows", ignoreCase = true) }
            } else if (name.equals("playpause", ignoreCase = true) || name.equals("play_pause", ignoreCase = true)) {
                _payloads.value.firstOrNull { it.name.equals("PLAY_PAUSE", ignoreCase = true) || it.name.equals("play_pause", ignoreCase = true) }
            } else null)
            ?: return null

        return if (p.secure) {
            vault.get(p.name) ?: p.value
        } else {
            p.value
        }
    }

    fun get(name: String): Payload? {
        return _payloads.value.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: (if (name.equals("sleep", ignoreCase = true) || name.equals("sleep_windows", ignoreCase = true)) {
                _payloads.value.firstOrNull { it.name.equals("WIN_SLEEP", ignoreCase = true) || it.name.equals("sleep_windows", ignoreCase = true) }
            } else if (name.equals("playpause", ignoreCase = true) || name.equals("play_pause", ignoreCase = true)) {
                _payloads.value.firstOrNull { it.name.equals("PLAY_PAUSE", ignoreCase = true) || it.name.equals("play_pause", ignoreCase = true) }
            } else null)
    }

    /**
     * Uppercase payload names that a sequence may reference, including the legacy
     * aliases handled by [resolve]. Used by the sequence preview to keep unknown
     * `{VARIABLE}` chips red until the payload exists.
     */
    fun knownNames(): Set<String> {
        val current = _payloads.value
        val names = current.mapTo(mutableSetOf()) { it.name.uppercase(Locale.ROOT) }
        if (current.any { it.name.equals("WIN_SLEEP", ignoreCase = true) || it.name.equals("sleep_windows", ignoreCase = true) }) {
            names += "SLEEP"
            names += "SLEEP_WINDOWS"
        }
        if (current.any { it.name.equals("PLAY_PAUSE", ignoreCase = true) || it.name.equals("play_pause", ignoreCase = true) }) {
            names += "PLAYPAUSE"
            names += "PLAY_PAUSE"
        }
        return names
    }


    companion object {
        private const val FILE_NAME = "payloads.json"
    }
}

/** Migration typealias */
typealias SnippetRepository = PayloadRepository
