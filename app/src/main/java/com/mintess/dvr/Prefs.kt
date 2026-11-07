package com.mintess.dvr

import android.content.Context
import android.content.SharedPreferences
import java.security.SecureRandom
import java.util.Locale

class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("dvr_share", Context.MODE_PRIVATE)

    var port: Int
        get() = sp.getInt("port", 8080)
        set(value) = sp.edit().putInt("port", value).apply()

    var pinRequired: Boolean
        get() = sp.getBoolean("pin_required", true)
        set(value) = sp.edit().putBoolean("pin_required", value).apply()

    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(value) = sp.edit().putBoolean("auto_start", value).apply()

    var startOnBoot: Boolean
        get() = sp.getBoolean("start_on_boot", false)
        set(value) = sp.edit().putBoolean("start_on_boot", value).apply()

    var includeInternal: Boolean
        get() = sp.getBoolean("include_internal", false)
        set(value) = sp.edit().putBoolean("include_internal", value).apply()

    var customFolders: List<String>
        get() = (sp.getString("folders", "") ?: "")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        set(value) = sp.edit().putString("folders", value.joinToString("\n")).apply()

    val pin: String
        get() {
            val existing = sp.getString("pin", null)
            if (existing != null) return existing
            val created = newPin()
            sp.edit().putString("pin", created).apply()
            return created
        }

    fun regeneratePin(): String {
        val created = newPin()
        sp.edit().putString("pin", created).apply()
        return created
    }

    private fun newPin(): String =
        String.format(Locale.US, "%06d", SecureRandom().nextInt(1_000_000))
}
