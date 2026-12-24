package com.example.myapplication

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyInfo
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

@Suppress("DEPRECATION") // The app uses Keystore-backed EncryptedSharedPreferences for the existing preferences API.
internal object SecurePreferences {
    private const val MASTER_KEY_ALIAS = "arrivesafe_preferences_key"
    private var preferences: SharedPreferences? = null

    @Synchronized
    fun get(context: Context): SharedPreferences {
        preferences?.let { return it }
        val app = context.applicationContext
        val master = MasterKey.Builder(app, MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keyStore.getKey(MASTER_KEY_ALIAS, null) as SecretKey
        val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore")
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo
        check(info.isInsideSecureHardware) { "Hardware-backed storage is unavailable" }

        val encrypted = EncryptedSharedPreferences.create(
            app, "ArriveSafeSecurePrefs", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        migrate(app, encrypted)
        preferences = encrypted
        return encrypted
    }

    private fun migrate(context: Context, encrypted: SharedPreferences) {
        val old = context.getSharedPreferences("ArriveSafePrefs", Context.MODE_PRIVATE)
        val entries = old.all
        if (entries.isEmpty()) return
        val editor = encrypted.edit()
        for ((name, value) in entries) {
            if (name == "gemini_api_key" || name == "gemini_live_model" || encrypted.contains(name)) continue
            when (value) {
                is String -> editor.putString(name, value)
                is Boolean -> editor.putBoolean(name, value)
                is Int -> editor.putInt(name, value)
                is Long -> editor.putLong(name, value)
                is Float -> editor.putFloat(name, value)
                is Set<*> -> editor.putStringSet(name, value.filterIsInstance<String>().toSet())
            }
        }
        check(editor.commit()) { "Could not save encrypted settings" }
        check(old.edit().clear().commit()) { "Could not clear legacy settings" }
    }
}
