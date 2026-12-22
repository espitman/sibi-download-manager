package com.espitman.sdm.data

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import kotlinx.coroutines.flow.MutableStateFlow

internal data class LockOptions(
    val enabled: Boolean = false,
    val fingerprint: Boolean = false,
    val minutes: Int = 0,
    val hide: Boolean = false
) {
    fun requiresPin(left: Long?, now: Long) =
        enabled && (left == null || now < left || now - left >= minutes * 60_000L)
}

internal object AppLock {
    private const val KEY = "sdm.app.pin.v1"
    private const val STORE = "sdm_lock"
    val options = MutableStateFlow(LockOptions())
    val locked = MutableStateFlow(false)
    private var left: Long? = null
    @Volatile private var started = false
    fun canApprove() = !options.value.enabled || (started && !locked.value)
    private lateinit var prefs: android.content.SharedPreferences

    @Synchronized fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        options.value = LockOptions(prefs.contains("pin"), prefs.getBoolean("finger", false),
            prefs.getInt("minutes", 0), prefs.getBoolean("hide", false))
        locked.value = options.value.enabled
    }

    fun hidden(context: Context): Boolean {
        init(context)
        return options.value.run { enabled && hide }
    }

    fun enter() {
        if (!started && options.value.requiresPin(left, SystemClock.elapsedRealtime())) locked.value = true
        started = true
    }

    fun leave() {
        started = false
        left = SystemClock.elapsedRealtime()
        if (options.value.enabled) com.espitman.sdm.web.WebPanelRuntime.access.clearCode()
    }

    fun unlock() { if (started) locked.value = false }

    private fun tag(pin: String, create: Boolean): ByteArray {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(KEY, null) ?: run {
            check(create)
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN).build())
                generateKey()
            }
        }
        return Mac.getInstance("HmacSHA256").run { init(key); doFinal(pin.toByteArray()) }
    }

    @Synchronized fun verify(pin: String): Boolean {
        val now = System.currentTimeMillis()
        check(prefs.getLong("retry", 0) <= now) { "Too many attempts. Try again later." }
        val saved = java.util.Base64.getDecoder().decode(prefs.getString("pin", "")!!)
        val valid = MessageDigest.isEqual(saved, tag(pin, false))
        val failures = if (valid) 0 else prefs.getInt("failures", 0) + 1
        val retry = if (failures < 5) 0L else now + 30_000L * (1 shl (failures - 5).coerceAtMost(5))
        check(prefs.edit().putInt("failures", failures).putLong("retry", retry).commit())
        return valid
    }

    fun save(next: LockOptions, pin: String? = null) {
        check(!locked.value)
        val edit = prefs.edit()
        if (!next.enabled) edit.clear() else {
            if (pin != null) {
                require(pin.matches(Regex("[0-9]{6}")))
                edit.putString("pin", java.util.Base64.getEncoder().encodeToString(tag(pin, true)))
            } else check(options.value.enabled)
            edit.putInt("minutes", next.minutes).putBoolean("finger", next.fingerprint).putBoolean("hide", next.hide)
        }
        check(edit.commit())
        options.value = next
    }
}
