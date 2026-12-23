package com.mmlab.mmlens.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.mmlab.mmlens.BuildConfig
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.ProviderApi
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** الإعدادات البسيطة: المزود والنموذج والموافقات. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** الخادم المجاني هو الأساس إن كان مُعدًّا، وإلا OpenRouter لأن فيه نماذج مجانية. */
    var provider: Provider
        get() = Provider.entries.firstOrNull { it.name == p.getString("provider", null) }
            ?: if (BuildConfig.SERVER_URL.isNotBlank()) Provider.MMLENS else Provider.OPENROUTER
        set(v) = p.edit { putString("provider", v.name) }

    fun model(of: Provider): String = p.getString("model_${of.name}", null) ?: ProviderApi.defaultModel(of)
    fun setModel(of: Provider, id: String) = p.edit { putString("model_${of.name}", id) }

    fun agreed(of: Provider) = p.getBoolean("agreed_${of.name}", false)
    fun agree(of: Provider) = p.edit { putBoolean("agreed_${of.name}", true) }

    /** الوضع الحر: قراءة وتعرف فقط دون سجل. */
    var free: Boolean
        get() = p.getBoolean("free", false)
        set(v) = p.edit { putBoolean("free", v) }

    /** عرف المستخدم أن اللمس يفتح البطاقة، فلا يظهر الإرشاد مجددًا. */
    var guided: Boolean
        get() = p.getBoolean("guided", false)
        set(v) = p.edit { putBoolean("guided", v) }

    var place: Boolean
        get() = p.getBoolean("place", false)
        set(v) = p.edit { putBoolean("place", v) }

    /** قفل السجل بالبصمة أو قفل الشاشة. */
    var lock: Boolean
        get() = p.getBoolean("lock", false)
        set(v) = p.edit { putBoolean("lock", v) }

    /** التحليلات المجانية المتبقية اليوم كما أخبرنا الخادم، وnull إن لم تُعرف بعد. اليوم بتوقيت UTC مثل الخادم. */
    var left: Int?
        get() = if (p.getString("left_day", null) == today()) p.getInt("left", 0) else null
        set(v) = p.edit { if (v == null) remove("left_day") else { putString("left_day", today()); putInt("left", v) } }

    private fun today() = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()

    var signedIn: Boolean
        get() = p.getBoolean("signed_in", false)
        set(v) = p.edit { putBoolean("signed_in", v) }
}

/** يحفظ مفاتيح المستخدم مشفّرة بمفتاح داخل Android Keystore لا يمكن استخراجه. */
class KeyVault(context: Context) {
    private val p = context.getSharedPreferences("keys", Context.MODE_PRIVATE)

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
            generateKey()
        }
    }

    fun has(of: Provider) = p.contains(of.name)

    /** null إن لم يوجد مفتاح أو لم يعد فكّه ممكنًا (مثل استعادة على جهاز آخر). */
    fun get(of: Provider): String? = p.getString(of.name, null)?.let { saved ->
        runCatching {
            val raw = Base64.decode(saved, Base64.NO_WRAP)
            val c = Cipher.getInstance(ALGO)
            c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, raw, 0, 12))
            c.doFinal(raw, 12, raw.size - 12).decodeToString()
        }.getOrNull()
    }

    fun put(of: Provider, key: String) {
        val c = Cipher.getInstance(ALGO).apply { init(Cipher.ENCRYPT_MODE, secret()) }
        val raw = c.iv + c.doFinal(key.trim().toByteArray())
        p.edit { putString(of.name, Base64.encodeToString(raw, Base64.NO_WRAP)) }
    }

    fun remove(of: Provider) = p.edit { remove(of.name) }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "mmlens_keys"
        const val ALGO = "AES/GCM/NoPadding"
    }
}
