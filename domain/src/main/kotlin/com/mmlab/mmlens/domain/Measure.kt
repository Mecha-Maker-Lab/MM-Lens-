package com.mmlab.mmlens.domain

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

@Serializable enum class MeasureKind { LENGTH, DISTANCE, ANGLE }

/** قياس تقديري: [value] بالمتر أو بالدرجة، و[margin] هامش الخطأ بالوحدة نفسها. */
@Serializable data class Measure(val kind: MeasureKind, val value: Double, val margin: Double)

data class P3(val x: Double, val y: Double, val z: Double) {
    operator fun minus(o: P3) = P3(x - o.x, y - o.y, z - o.z)
    val length get() = sqrt(x * x + y * y + z * z)
}

/** حساب القياسات من نقاط الواقع المعزز أو من صورة فيها مرجع معروف. */
object Ruler {
    /** خطأ النقطة الواحدة يكبر مع بُعدها عن الكاميرا؛ [jitter] اهتزازها المقاس فعلًا. */
    private fun pointError(cameraDistance: Double, jitter: Double) = .004 + .01 * cameraDistance + jitter

    fun length(a: P3, b: P3, cameraDistance: Double, jitter: Double = 0.0): Measure {
        val d = (a - b).length
        return Measure(MeasureKind.LENGTH, d, .01 * d + pointError(cameraDistance, jitter))
    }

    fun distance(cameraDistance: Double, jitter: Double = 0.0) =
        Measure(MeasureKind.DISTANCE, cameraDistance, .01 * cameraDistance + pointError(cameraDistance, jitter))

    /** الزاوية عند [corner]؛ null إن تطابقت نقطتان. */
    fun angle(a: P3, corner: P3, b: P3, cameraDistance: Double, jitter: Double = 0.0): Measure? {
        val u = a - corner
        val v = b - corner
        if (u.length < 1e-4 || v.length < 1e-4) return null
        val c = (u.x * v.x + u.y * v.y + u.z * v.z) / (u.length * v.length)
        val e = Math.toDegrees(pointError(cameraDistance, jitter) / min(u.length, v.length) * 1.4)
        return Measure(MeasureKind.ANGLE, Math.toDegrees(acos(c.coerceIn(-1.0, 1.0))), e.coerceIn(1.0, 45.0))
    }

    /** مراجع معروفة الطول بالمتر: الحافة الطويلة لبطاقة بنكية ولورقة A4. */
    const val CARD = .0856
    const val A4 = .297

    /**
     * طول شيء في صورة ثابتة من مرجع في المستوى نفسه. النقاط بالبكسل.
     * null إن كان المرجع أقصر من أن يُعتمد عليه.
     */
    fun fromReference(refMeters: Double, r1: Pt, r2: Pt, a: Pt, b: Pt, imageSide: Float): Measure? {
        val ref = hypot(r1.x - r2.x, r1.y - r2.y)
        val len = hypot(a.x - b.x, a.y - b.y)
        if (ref < imageSide * .03f || len < 1f) return null
        val v = refMeters * len / ref
        val touch = imageSide * .006
        return Measure(MeasureKind.LENGTH, v, v * (.02 + touch / ref + touch / len))
    }
}

/** نص القياس بالمتري والبوصة معًا مع هامشه، مثل: 24 سم ± 1 (9.4 بوصة ± 0.4). */
object MeasureText {
    fun of(m: Measure, lang: String): String {
        val ar = lang == "ar"
        if (m.kind == MeasureKind.ANGLE) return "${num(m.value, 0)}° ± ${num(m.margin.coerceAtLeast(1.0), 0)}"
        val metric = if (m.value < 1) pair(m.value * 100, m.margin * 100, if (ar) "سم" else "cm")
        else "${num(m.value, 2)} ${if (ar) "م" else "m"} ± ${num(m.margin.coerceAtLeast(.01), 2)}"
        return "$metric (${pair(m.value / .0254, m.margin / .0254, if (ar) "بوصة" else "in")})"
    }

    /** هامش وحدة كاملة أو أكثر يعني أن الكسور بلا معنى. */
    private fun pair(v: Double, e: Double, unit: String): String {
        val digits = if (e >= 1) 0 else 1
        return "${num(v, digits)} $unit ± ${num(e.coerceAtLeast(.1), digits)}"
    }

    private fun num(v: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", v).let { if (digits == 1) it.removeSuffix(".0") else it }
}
