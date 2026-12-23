package com.mmlab.mmlens.vision

import android.content.Context
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.PatchTracker
import com.mmlab.mmlens.domain.PinTracker
import com.mmlab.mmlens.domain.TrackNote
import com.mmlab.mmlens.domain.Trail
import kotlin.math.sqrt

/** ما يظهر على الصورة من العنصر المثبت. [box] null حين يكون خارج الصورة. */
data class PinView(val name: String, val box: Box?, val visibleMs: Long, val path: List<Trail>, val nowMs: Long)

/**
 * يصل قواعد التتبع بصور الكاميرا. [from] الصورة التي حُدّد فيها العنصر إن كانت مجمّدة،
 * وإلا يبدأ من أول إطار حي.
 */
class Pinner(val name: String, private val kind: Kind, private val key: String, private val start: Box, private val id: Int, private val from: Bitmap?) {
    private val byPatch = kind != Kind.OBJECT || id <= 0
    val byDetector get() = !byPatch
    private var tracker: PinTracker? = null
    private var patch: PatchTracker? = null
    val ended get() = tracker?.ended == true

    fun step(f: Frame, cameraMoving: Boolean): Pair<PinView, List<TrackNote>> {
        val t = tracker ?: run {
            val b = from ?: f.bitmap
            // المكان في الصورة المجمّدة قديم؛ الكاشف يعيد ربطه بأقرب عنصر من نوعه
            if (byPatch) patch = PatchTracker(b.gray(), start)
            PinTracker(kind, key, start, id, b.color(start), byPatch).also { tracker = it }
        }
        val notes = t.update(f.all, patch?.update(f.bitmap.gray()), f.nowMs, cameraMoving) { f.bitmap.color(it) }
        return PinView(name, t.box, t.visibleMs, t.path.toList(), f.nowMs) to notes
    }

    /** ملخص التتبع للسجل بأوقات التقويم، أو null إن لم يبدأ. */
    fun log() = tracker?.log()?.let { l ->
        val shift = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        l.copy(notes = l.notes.map { it.copy(atMs = it.atMs + shift) })
    }
}

/** يعرف هل الهاتف نفسه يدور الآن، فلا تُحسب حركته حركةً للعنصر. */
class Motion(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    @Volatile private var at = 0L
    val moving get() = SystemClock.elapsedRealtime() - at < 500

    fun start() { gyro?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) } }
    fun stop() { sensors?.unregisterListener(this) }

    override fun onSensorChanged(e: SensorEvent) {
        if (sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) > .45f) at = SystemClock.elapsedRealtime()
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
}
