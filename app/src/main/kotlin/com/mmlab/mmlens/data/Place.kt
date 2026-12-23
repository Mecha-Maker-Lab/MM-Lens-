package com.mmlab.mmlens.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/** اسم الحي والمدينة فقط، إن فعّله المستخدم. الإحداثيات لا تُحفظ. */
class Places(private val context: Context, private val prefs: Prefs) {
    private var last = ""
    private var at = 0L

    val allowed get() = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** نص فارغ إن كان المكان مغلقًا أو لم يُعرف خلال ثوانٍ. الاسم نفسه يُستخدم خمس دقائق. */
    suspend fun now(lang: String): String {
        if (!prefs.place || !allowed) return ""
        if (last.isNotEmpty() && SystemClock.elapsedRealtime() - at < 5 * 60_000) return last
        val name = withTimeoutOrNull(12_000) { where()?.let { name(it, lang) } }.orEmpty()
        if (name.isNotEmpty()) { last = name; at = SystemClock.elapsedRealtime() }
        return name
    }

    @SuppressLint("MissingPermission") // يُفحص في now
    private suspend fun where(): Location? {
        val m = context.getSystemService(LocationManager::class.java) ?: return null
        val source = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { runCatching { m.isProviderEnabled(it) }.getOrDefault(false) } ?: return null
        return suspendCancellableCoroutine { c ->
            try {
                LocationManagerCompat.getCurrentLocation(m, source, null as android.os.CancellationSignal?, Runnable::run) { if (c.isActive) c.resume(it) }
            } catch (_: SecurityException) {
                // موقع تقريبي فقط مع مصدر يحتاج الدقيق
                if (c.isActive) c.resume(null)
            }
        }
    }

    private suspend fun name(l: Location, lang: String): String? {
        if (!Geocoder.isPresent()) return null
        val g = Geocoder(context, Locale.forLanguageTag(lang))
        val a: Address? = if (Build.VERSION.SDK_INT >= 33) suspendCancellableCoroutine { c ->
            g.getFromLocation(l.latitude, l.longitude, 1, object : Geocoder.GeocodeListener {
                override fun onGeocode(found: MutableList<Address>) { if (c.isActive) c.resume(found.firstOrNull()) }
                override fun onError(message: String?) { if (c.isActive) c.resume(null) }
            })
        } else withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION")
            runCatching { g.getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull() }.getOrNull()
        }
        return a?.let { listOfNotNull(it.subLocality, it.locality ?: it.subAdminArea).distinct().joinToString(if (lang == "ar") "، " else ", ") }
    }
}
