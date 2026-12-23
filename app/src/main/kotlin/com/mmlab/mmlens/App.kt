package com.mmlab.mmlens

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import com.mmlab.mmlens.ads.Ads
import com.mmlab.mmlens.cloud.Cloud
import com.mmlab.mmlens.cloud.GoogleAuth
import com.mmlab.mmlens.data.KeyVault
import com.mmlab.mmlens.data.Places
import com.mmlab.mmlens.data.Prefs
import com.mmlab.mmlens.data.SessionStore
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.vision.CardReader
import com.mmlab.mmlens.vision.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** يجمع أجزاء التطبيق في مكان واحد (حقن يدوي بسيط بدل مكتبة). */
class App : Application() {
    /** لعمل يجب أن يكتمل ولو غادر المستخدم الشاشة، مثل حفظ نتيجة تحليل. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val io = Dispatchers.IO

    /** عناصر تُحلَّل الآن، حتى لا يُرسل العنصر نفسه من مكانين. */
    val inFlight: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val prefs by lazy { Prefs(this) }
    val keys by lazy { KeyVault(this) }
    val google by lazy { GoogleAuth(prefs) }
    val store by lazy { SessionStore(File(filesDir, "sessions")) }
    val cloud by lazy { Cloud(prefs, keys, google, io) }
    val ads by lazy { Ads(this) }
    val places by lazy { Places(this, prefs) }
    val reader by lazy { CardReader(this) }
    val motion by lazy { Motion(this) }

    /** فُتحت قائمة مشاركة التقرير؛ عند العودة يظهر إعلان واحد. */
    var shared = false

    /** المتبقي اليوم إن كان المستخدم على التحليلات المجانية من خادمنا. */
    fun freeLeft() = if (prefs.provider == Provider.MMLENS) prefs.left else null

    /** العربية هي اللغة عند أول تشغيل، ثم يُحترم اختيار المستخدم. */
    fun firstRunLanguage() {
        val p = getSharedPreferences("settings", MODE_PRIVATE)
        if (p.getBoolean("lang_set", false)) return
        p.edit { putBoolean("lang_set", true) }
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("ar"))
    }
}
