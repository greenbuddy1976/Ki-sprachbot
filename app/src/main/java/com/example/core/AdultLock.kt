package com.example.core

import android.content.Context
import android.util.Base64
import com.example.BuildConfig
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Keeps everything uncensored behind a secret code. The app starts locked; whoever sets the code
 * first owns it, so parents have to do that before they hand over the phone, or use the junior app,
 * which comes with a [Preset] code and closes itself again.
 */
class AdultLock(
    context: Context,
    private val preset: Preset? = Preset.ofThisApp(),
    private val now: () -> Long = System::currentTimeMillis
) {
    enum class Result { UNLOCKED, WRONG, TOO_SHORT, WAIT }

    /** A code that was chosen when the app was built; both values are Base64. */
    data class Preset(val salt: String, val hash: String) {
        companion object {
            fun ofThisApp(): Preset? = Preset(BuildConfig.PRESET_CODE_SALT, BuildConfig.PRESET_CODE_HASH)
                .takeIf { it.hash.isNotEmpty() }
        }
    }

    /** On a child's phone the area must not stay open after a parent used it. */
    val closesItself: Boolean get() = preset != null

    private val prefs = context.applicationContext.getSharedPreferences("adult_lock", Context.MODE_PRIVATE)

    val hasCode: Boolean get() = preset != null || prefs.contains(KEY_HASH)
    val isUnlocked: Boolean get() = hasCode && prefs.getBoolean(KEY_UNLOCKED, false)

    /** Sets the code if there is none yet, otherwise checks it. */
    fun unlock(input: String): Result {
        // Keyboards like to add capital letters and spaces.
        val code = input.filterNot(Char::isWhitespace).lowercase()
        if (!hasCode) {
            if (code.length < MIN_LENGTH) return Result.TOO_SHORT
            val salt = ByteArray(16).also(SecureRandom()::nextBytes)
            prefs.edit().putString(KEY_SALT, encode(salt)).putString(KEY_HASH, encode(hash(code, salt)))
                .putBoolean(KEY_UNLOCKED, true).commit()
            return Result.UNLOCKED
        }
        // A clock that was set back must not lock the owner out for longer than the normal pause.
        if (prefs.getLong(KEY_WAIT_UNTIL, 0) - now() in 1..WAIT_MILLIS) return Result.WAIT
        val salt = Base64.decode(preset?.salt ?: prefs.getString(KEY_SALT, ""), Base64.NO_WRAP)
        val expected = Base64.decode(preset?.hash ?: prefs.getString(KEY_HASH, ""), Base64.NO_WRAP)
        if (MessageDigest.isEqual(hash(code, salt), expected)) {
            prefs.edit().putBoolean(KEY_UNLOCKED, true).remove(KEY_FAILURES).remove(KEY_WAIT_UNTIL).commit()
            return Result.UNLOCKED
        }
        val failures = prefs.getInt(KEY_FAILURES, 0) + 1
        prefs.edit().putInt(KEY_FAILURES, failures)
            .apply { if (failures % MAX_FAILURES == 0) putLong(KEY_WAIT_UNTIL, now() + WAIT_MILLIS) }
            .commit()
        return Result.WRONG
    }

    fun lock() {
        prefs.edit().putBoolean(KEY_UNLOCKED, false).commit()
    }

    private fun hash(code: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec(code.toCharArray(), salt, 20_000, 160)).encoded

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    companion object {
        const val MIN_LENGTH = 4
        private const val MAX_FAILURES = 5
        private const val WAIT_MILLIS = 5 * 60_000L
        private const val KEY_HASH = "hash"
        private const val KEY_SALT = "salt"
        private const val KEY_UNLOCKED = "unlocked"
        private const val KEY_FAILURES = "failures"
        private const val KEY_WAIT_UNTIL = "wait_until"
    }
}
