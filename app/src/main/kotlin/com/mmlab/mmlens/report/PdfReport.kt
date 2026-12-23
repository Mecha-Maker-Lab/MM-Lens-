package com.mmlab.mmlens.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Analysis
import com.mmlab.mmlens.domain.Defect
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Labels
import com.mmlab.mmlens.domain.MeasureText
import com.mmlab.mmlens.domain.Pt
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Status
import com.mmlab.mmlens.domain.isolate
import com.mmlab.mmlens.ui.clock
import com.mmlab.mmlens.ui.dates
import com.mmlab.mmlens.ui.eventName
import com.mmlab.mmlens.ui.itemName
import com.mmlab.mmlens.ui.kindName
import com.mmlab.mmlens.ui.measureName
import com.mmlab.mmlens.ui.severityName
import com.mmlab.mmlens.ui.titleOf
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** صفحات يُرسم عليها التقرير: ملف PDF في التطبيق، وصور في الاختبار. */
interface Pages {
    fun begin(number: Int, w: Int, h: Int): Canvas
    fun end()
}

private class PdfPages(private val doc: PdfDocument) : Pages {
    private var page: PdfDocument.Page? = null
    override fun begin(number: Int, w: Int, h: Int): Canvas = doc.startPage(PdfDocument.PageInfo.Builder(w, h, number).create()).also { page = it }.canvas
    override fun end() = doc.finishPage(page)
}

/** يكتب تقرير جلسة أو عناصر مختارة في ملف PDF بمقاس A4، ويتبع اتجاه لغة التقرير. [image] ملف صورة العنصر باسمها. */
class PdfReport(base: Context, private val s: Session, private val image: (Finding, String) -> File) {
    // نصوص التقرير بلغة الجلسة حتى لو تغيّرت لغة الواجهة بعدها
    private val ctx: Context = base.createConfigurationContext(
        android.content.res.Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(s.lang)) },
    )
    private val locale = dates(s.lang)
    private val rtl = s.lang == "ar"
    private lateinit var pages: Pages
    private lateinit var canvas: Canvas
    private var number = 0
    private var y = 0f

    private fun paint(size: Float, color: Int = INK, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun layout(t: CharSequence, p: TextPaint, w: Float) = StaticLayout.Builder.obtain(t, 0, t.length, p, w.toInt().coerceAtLeast(1))
        .setTextDirection(if (rtl) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
        // ارتفاع السطر من الخط العربي نفسه، وإلا قُصّت نقاط الياء ونحوها
        .setUseLineSpacingFromFallbacks(true)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(2f, 1f).build()

    private fun newPage() {
        if (number > 0) finishPage()
        number++
        canvas = pages.begin(number, W.toInt(), H.toInt())
        y = M
        // الشعار والاسم في رأس كل صفحة
        val logo = BitmapFactory.decodeResource(ctx.resources, R.drawable.logo)
        val side = 26f
        val x = if (rtl) W - M - side else M
        canvas.drawBitmap(logo, null, RectF(x, y, x + side, y + side), Paint(Paint.FILTER_BITMAP_FLAG))
        val p = paint(14f, INK, true)
        val name = ctx.getString(R.string.app_name)
        canvas.drawText(name, if (rtl) x - 8 - p.measureText(name) else x + side + 8, y + 18, p)
        y += side + 8
        canvas.drawRect(M, y, W - M, y + 1.5f, Paint().apply { color = PURPLE })
        y += 16
    }

    private fun finishPage() {
        val foot = paint(9f, SOFT)
        val t = ctx.getString(R.string.pdf_page, "$number")
        canvas.drawText(t, (W - foot.measureText(t)) / 2, H - 22, foot)
        pages.end()
    }

    private fun need(h: Float) { if (y + h > H - 46) newPage() }

    /** نص قد يطول أكثر من صفحة: يُقسم على الأسطر. */
    private fun text(t: String, p: TextPaint, gap: Float = 6f) {
        if (t.isBlank()) return
        val l = layout(t, p, W - 2 * M)
        var line = 0
        while (line < l.lineCount) {
            need((l.getLineBottom(line) - l.getLineTop(line)).toFloat())
            val top = l.getLineTop(line)
            var last = line
            while (last + 1 < l.lineCount && y + l.getLineBottom(last + 1) - top <= H - 46) last++
            val h = l.getLineBottom(last) - top
            canvas.save()
            // القص لنص مقسوم على صفحتين فقط
            if (h < l.height) canvas.clipRect(0f, y, W, y + h)
            canvas.translate(M, y - top)
            l.draw(canvas)
            canvas.restore()
            y += h
            line = last + 1
        }
        y += gap
    }

    private fun heading(id: Int) {
        need(60f)
        y += 6
        text(ctx.getString(id), paint(15f, PURPLE, true), 5f)
    }

    private fun picture(file: File, defects: List<Defect> = emptyList(), points: List<Pt> = emptyList()) {
        // نقرأ الصورة مصغّرة حتى لا تمتلئ الذاكرة في الجلسات الطويلة
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return
        o.inJustDecodeBounds = false
        while (o.outWidth / (o.inSampleSize.coerceAtLeast(1) * 2) > 700) o.inSampleSize = o.inSampleSize.coerceAtLeast(1) * 2
        val b: Bitmap = BitmapFactory.decodeFile(file.path, o) ?: return
        val k = minOf((W - 2 * M) / b.width, 230f / b.height)
        val w = b.width * k
        val h = b.height * k
        need(h + 40)
        val x = if (rtl) W - M - w else M
        canvas.drawBitmap(b, Rect(0, 0, b.width, b.height), RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PURPLE; style = Paint.Style.STROKE; strokeWidth = 1.8f }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PURPLE }
        for (d in defects) {
            val box = d.box ?: continue
            val r = RectF(x + box.l * w, y + box.t * h, x + box.r * w, y + box.b * h)
            canvas.drawRect(r, line)
            val p = paint(8.5f, Color.WHITE, true)
            val name = ctx.getString(severityName(d.severity))
            val top = if (r.top - 12 > y) r.top - 12 else r.top
            canvas.drawRect(r.left, top, r.left + p.measureText(name) + 6, top + 12, fill)
            canvas.drawText(name, r.left + 3, top + 9, p)
        }
        points.forEach { canvas.drawCircle(x + it.x * w, y + it.y * h, 2.6f, fill) }
        y += h + 8
        b.recycle()
    }

    /** صف جدول. [parts] نصيب كل عمود من العرض. */
    private fun row(cells: List<String>, parts: List<Float>, bold: Boolean = false) {
        val widths = parts.map { it / parts.sum() * (W - 2 * M) }
        val p = paint(10.5f, INK, bold)
        // كل عمود يبدأ من جهة لغة التقرير ولو كانت القيمة لاتينية
        val ls = cells.mapIndexed { i, c -> layout("\u2068$c\u2069", p, widths[i] - 12) }
        val h = ls.maxOf { it.height } + 10f
        need(h)
        var x = if (rtl) W - M else M
        ls.forEachIndexed { i, l ->
            if (rtl) x -= widths[i]
            canvas.save()
            canvas.translate(x + 6, y + 5)
            l.draw(canvas)
            canvas.restore()
            if (!rtl) x += widths[i]
        }
        canvas.drawRect(M, y + h - .7f, W - M, y + h, Paint().apply { color = LINE })
        y += h
    }

    fun write(): File {
        val doc = PdfDocument()
        try {
            draw(PdfPages(doc))
            val out = File(ctx.cacheDir, "shared").apply { mkdirs() }.resolve("MM-Lens-${s.id.take(8)}.pdf")
            out.outputStream().use { doc.writeTo(it) }
            return out
        } finally {
            doc.close()
        }
    }

    private fun analysis(a: Analysis) {
        val body = paint(11.5f)
        text(a.summary, body)
        if (a.details != a.summary) text(a.details, body)
        a.defects.forEach { text("• ${it.name} (${ctx.getString(severityName(it.severity))})" + if (it.advice.isBlank()) "" else ": ${it.advice}", body, 2f) }
        a.items.forEach { text("• ${isolate(it.name)}" + if (it.value.isBlank()) "" else ": ${isolate(it.value)}", body, 2f) }
        a.table?.let { t ->
            val parts = List(t.columns.size) { 1f }
            y += 4
            row(t.columns, parts, true)
            t.rows.forEach { row(it, parts) }
            y += 6
        }
        a.texts.forEach { text("${it.original}\n${it.translation}", body, 4f) }
        if (a.caution.isNotBlank()) text("${ctx.getString(R.string.caution)}: ${a.caution}", paint(11.5f, INK, true))
        a.confidence?.let { text(ctx.getString(if (it < 60) R.string.confidence_low else R.string.confidence, isolate("$it%")), paint(10f, SOFT)) }
    }

    /** أهم قيمة للعنصر في جدول الملخص. */
    private fun value(f: Finding): String = when {
        f.total != null -> "${f.total}"
        f.measures.isNotEmpty() -> isolate(MeasureText.of(f.measures.last(), s.lang))
        !f.check?.defects.isNullOrEmpty() -> ctx.getString(severityName(f.check!!.defects.maxOf { it.severity }))
        f.kind == Kind.CODE -> isolate(f.key)
        else -> f.result?.items?.firstOrNull { it.value.isNotBlank() }?.let { isolate(it.value) }.orEmpty()
    }

    private fun item(f: Finding, time: DateFormat) {
        val body = paint(11.5f)
        val soft = paint(10f, SOFT)
        val sub = paint(11.5f, INK, true)
        need(120f)
        text(itemName(ctx.resources, f), paint(14f, INK, true), 2f)
        text(listOf(time.format(Date(f.timeMs)), f.place).filter { it.isNotBlank() }.joinToString(" · "), soft, 5f)
        if (f.image.isNotEmpty()) picture(image(f, f.image), f.check?.defects.orEmpty(), f.points)
        f.total?.let { text("${ctx.getString(R.string.lens_count)}: $it", sub) }
        f.result?.let(::analysis)
        f.check?.let { text(ctx.getString(R.string.defects), sub, 3f); if (it.defects.isEmpty()) text(ctx.getString(R.string.defects_none), body); analysis(it) }
        f.compare?.let { text(ctx.getString(R.string.compare_title), sub, 3f); analysis(it) }
        if (f.measures.isNotEmpty()) {
            text(ctx.getString(R.string.measures), sub, 3f)
            f.measures.forEach { text("• ${ctx.getString(measureName(it.kind))}: ${isolate(MeasureText.of(it, s.lang))}", body, 2f) }
            text(ctx.getString(R.string.measure_note), soft)
            if (f.measureImage.isNotEmpty()) picture(image(f, f.measureImage))
        }
        if (f.text.isNotBlank()) { text(ctx.getString(R.string.edit_text), sub, 3f); text(f.text, body) }
        if (f.translation.isNotBlank()) { text(ctx.getString(R.string.translation), sub, 3f); text(f.translation, body) }
        if (f.codes.isNotEmpty()) { text(ctx.getString(R.string.codes), sub, 3f); f.codes.forEach { text(it, body, 2f) } }
        f.track?.let { t ->
            text("${ctx.getString(R.string.track)}: ${ctx.getString(R.string.track_time, isolate(clock(t.visibleMs)))}", sub, 3f)
            t.notes.forEach { n -> text("${time.format(Date(n.atMs))}  ${ctx.getString(eventName(n.event), isolate(itemName(ctx.resources, f)), isolate(Labels.name(n.name, s.lang)))}", soft, 2f) }
        }
        if (f.note.isNotBlank()) { text(ctx.getString(R.string.note), sub, 3f); text(f.note, body) }
        if (f.status == Status.PENDING) text(ctx.getString(R.string.pending), soft)
        y += 12
    }

    fun draw(on: Pages) {
        pages = on
        number = 0
        val body = paint(11.5f)
        val date = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT, locale)
        // عناصر مختارة من أيام مختلفة: التاريخ مع كل عنصر
        val oneDay = s.items.map { it.timeMs / 86_400_000 }.distinct().size <= 1
        val time = if (oneDay) DateFormat.getTimeInstance(DateFormat.SHORT, locale) else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
        newPage()
        text(titleOf(ctx.resources, s), paint(21f, INK, true), 2f)
        text(date.format(Date(s.startMs)), paint(10f, SOFT), 10f)
        if (s.summary.isNotBlank()) { heading(R.string.summary); text(s.summary, body) }
        if (s.items.size > 1) {
            val parts = listOf(.5f, .2f, .3f)
            y += 4
            row(listOf(R.string.col_name, R.string.col_kind, R.string.col_value).map { ctx.getString(it) }, parts, true)
            s.items.forEach { row(listOf(itemName(ctx.resources, it), ctx.getString(kindName(it.kind)), value(it)), parts) }
            y += 16
        }
        s.items.forEach { item(it, time) }
        val notes = s.allNotes()
        if (notes.isNotEmpty()) { heading(R.string.notes); notes.forEach { text("• $it", body, 3f) } }
        finishPage()
    }

    private companion object {
        const val W = 595f
        const val H = 842f
        const val M = 42f
        val INK = Color.rgb(20, 20, 26)
        val SOFT = Color.rgb(95, 99, 112)
        val LINE = Color.rgb(205, 208, 216)
        val PURPLE = Color.rgb(94, 32, 190)
    }
}
