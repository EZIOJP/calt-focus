package com.calt.focus.system

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase vault for this phone. The passphrase is never stored.
 * A copy of the sealed data is useless without it.
 */
object PersonalVault {
    private const val PREF = "calt_vault"
    private const val CHECK_PLAIN = "calt-ok"
    private const val ITERATIONS = 120_000
    private const val IV_LEN = 12
    private const val TAG_BITS = 128

    private var key: SecretKeySpec? = null
    private var active: Boolean = false

    fun attach(context: Context) {
        active = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("enabled", false)
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("enabled", false)

    fun isActive(): Boolean = active

    fun isUnlocked(): Boolean = key != null

    fun enable(context: Context, passphrase: CharArray): Boolean {
        if (passphrase.size < 8) return false
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val derived = derive(passphrase, salt)
        val check = encrypt(derived, CHECK_PLAIN) ?: return false
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", true)
            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("check", check)
            .apply()
        key = derived
        active = true
        passphrase.fill('\u0000')
        return true
    }

    fun unlock(context: Context, passphrase: CharArray): Boolean {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("enabled", false)) return false
        val salt = prefs.getString("salt", null)?.let { Base64.decode(it, Base64.NO_WRAP) } ?: return false
        val check = prefs.getString("check", null) ?: return false
        val derived = derive(passphrase, salt)
        val plain = decrypt(derived, check)
        passphrase.fill('\u0000')
        if (plain != CHECK_PLAIN) return false
        key = derived
        active = true
        return true
    }

    fun lock() {
        key = null
    }

    fun disable(context: Context) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
        key = null
        active = false
    }

    fun seal(plain: String): String? {
        val current = key ?: return null
        return encrypt(current, plain)
    }

    fun open(envelope: String): String? {
        val current = key ?: return null
        if (envelope.isBlank()) return null
        return decrypt(current, envelope)
    }

    private fun derive(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(raw, "AES")
    }

    private fun encrypt(secret: SecretKeySpec, plain: String): String? = try {
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    } catch (_: Exception) {
        null
    }

    private fun decrypt(secret: SecretKeySpec, envelope: String): String? = try {
        val raw = Base64.decode(envelope, Base64.NO_WRAP)
        if (raw.size <= IV_LEN) return null
        val iv = raw.copyOfRange(0, IV_LEN)
        val ct = raw.copyOfRange(IV_LEN, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(TAG_BITS, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }
}
