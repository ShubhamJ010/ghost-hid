package com.sj010.ghid.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Base64
import android.util.Log
import com.sj010.ghid.GhostHidApp
import com.sj010.ghid.domain.model.Combo
import com.sj010.ghid.domain.model.TargetOs
import com.sj010.ghid.domain.parser.ActionSequenceParser

class HidCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action !in ALLOWED_ACTIONS) return

        if (action == Intent.ACTION_BOOT_COMPLETED) {
            startService(context, intent)
            return
        }

        val cmd = intent.getStringExtra("cmd")?.lowercase()
        if (cmd != null && cmd in LIBRARY_COMMANDS) {
            handleLibraryCommand(context, cmd, intent)
            return
        }

        val active = HidService.instance
        if (active != null) {
            active.handleIntent(intent)
            return
        }
        startService(context, intent)
    }

    private fun startService(context: Context, intent: Intent) {
        val serviceIntent = Intent(context, HidService::class.java).apply {
            action = intent.action
            putExtras(intent)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (e: Exception) {
            try {
                context.startService(serviceIntent)
            } catch (e2: Exception) {
                Log.e(TAG, "Failed to dispatch intent to HidService", e2)
            }
        }
    }

    /**
     * Library mutations run synchronously in the receiver so `am broadcast`
     * completes only after the app-private store and the CLI mirror are written.
     */
    private fun handleLibraryCommand(context: Context, cmd: String, intent: Intent) {
        val app = context.applicationContext as? GhostHidApp ?: return
        try {
            when (cmd) {
                "combo_save" -> saveCombo(app, intent)
                "combo_delete" -> {
                    val name = intent.getStringExtra("name")?.trim().orEmpty()
                    if (name.isNotEmpty()) app.comboRepository.delete(name)
                }
                "combo_fav" -> {
                    val name = intent.getStringExtra("name")?.trim().orEmpty()
                    if (name.isNotEmpty() && app.comboRepository.find(name) != null) {
                        if (intent.hasExtra("favorite")) {
                            app.comboRepository.setFavorite(name, intent.getBooleanExtra("favorite", true))
                        } else {
                            app.comboRepository.toggleFavorite(name)
                        }
                    }
                }
                "payload_save" -> savePayload(app, intent)
                "payload_delete" -> {
                    val name = intent.getStringExtra("name")?.trim().orEmpty()
                    if (isValidPayloadName(name)) app.payloadRepository.delete(name)
                }
                "state_export" -> {
                    app.comboRepository.save(app.comboRepository.combos.value)
                    app.payloadRepository.save(app.payloadRepository.payloads.value)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Library command $cmd failed", e)
        }
    }

    private fun saveCombo(app: GhostHidApp, intent: Intent) {
        val name = intent.getStringExtra("name")?.trim().orEmpty()
        val sequence = intent.getStringExtra("sequence")?.trim().orEmpty()
        if (name.isEmpty() || name.length > 40 || sequence.isEmpty()) return

        val existing = app.comboRepository.find(name)
        val os = when {
            intent.hasExtra("os") -> TargetOs.fromComboTag(intent.getStringExtra("os")).token
            existing != null -> existing.os
            else -> TargetOs.WINDOWS.token
        }
        if (ActionSequenceParser.validate(sequence, TargetOs.fromComboTag(os)).isFailure) return

        val emoji = when {
            !intent.hasExtra("emoji") -> existing?.emoji
            else -> intent.getStringExtra("emoji")?.trim()?.ifEmpty { null }?.also {
                if (!isValidEmoji(it)) return
            }
        }
        val description = when {
            !intent.hasExtra("description") -> existing?.description
            else -> intent.getStringExtra("description")?.trim()?.ifEmpty { null }
        }
        val favorite = if (intent.hasExtra("favorite")) {
            intent.getBooleanExtra("favorite", false)
        } else existing?.favorite ?: false

        app.comboRepository.addOrUpdate(
            Combo(
                name = name,
                sequence = sequence,
                os = os,
                emoji = emoji,
                description = description,
                favorite = favorite,
                payloads = existing?.payloads,
                createdAt = existing?.createdAt ?: ""
            )
        )
    }

    private fun savePayload(app: GhostHidApp, intent: Intent) {
        val name = intent.getStringExtra("name")?.trim().orEmpty()
        if (!isValidPayloadName(name)) return
        val type = if (intent.getStringExtra("type").equals("raw", ignoreCase = true)) "raw" else "type"
        val secure = intent.getBooleanExtra("secure", false)
        val encoded = intent.getStringExtra("value_b64") ?: ""
        val value = try {
            String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: Exception) {
            return
        }
        if (type == "raw" && value.isNotEmpty() && !isValidRawHex(value)) return
        app.payloadRepository.set(name, value, secure, type)
    }

    private fun isValidPayloadName(name: String): Boolean {
        if (name.isEmpty() || name.length > 40) return false
        return name.all { it.isLetterOrDigit() || it == '_' || it == '-' }
    }

    private fun isValidRawHex(value: String): Boolean {
        val clean = value.trim().removePrefix("raw:").removePrefix("RAW:").replace(" ", "")
        return clean.length in listOf(2, 4, 8, 16) && clean.all { it in "0123456789abcdefABCDEF" }
    }

    private fun isValidEmoji(emoji: String): Boolean {
        if (emoji.codePointCount(0, emoji.length) > 12) return false
        return emoji.none { it.isWhitespace() || (it.code < 0x80 && it.isLetterOrDigit()) }
    }

    companion object {
        private const val TAG = "GHOST_HID"
        private val ALLOWED_ACTIONS = setOf(
            HidService.ACTION_CMD,
            HidService.ACTION_LOCK,
            HidService.ACTION_TYPE,
            Intent.ACTION_BOOT_COMPLETED
        )
        private val LIBRARY_COMMANDS = setOf(
            "combo_save",
            "combo_delete",
            "combo_fav",
            "payload_save",
            "payload_delete",
            "state_export"
        )
    }
}
