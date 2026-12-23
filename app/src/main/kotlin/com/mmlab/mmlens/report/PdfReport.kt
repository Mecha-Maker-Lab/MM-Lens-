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
import com.mmlab.mmlens.data.SessionStore
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.isolate
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

fun kindName(k: Kind) = when (k) {
    Kind.OBJECT -> R.string.focus_object
    Kind.TEXT -> R.string.focus_text
    Kind.CODE -> R.string.focus_code
    Kind.DIAGRAM -> R.string.focus_diagram
}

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

/** يكتب تقرير الجلسة في ملف PDF بمقاس A4، ويتبع اتجاه لغة التقرير. */
class PdfReport(base: Context, private val store: SessionStore, private val s: Session) {
    // نصوص التقرير بلغة الجلسة حتى لو تغيّرت لغة الواجهة بعدها
    private val ctx: Context = base.createConfigurationContext(
        android.content.res.Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(s.lang)) },
    )
    private val locale = Locale.forLanguageTag(s.lang)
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
        val t = ctx.getString(R.string.pdf_page, number)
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
            canvas.clipRect(0f, y, W, y + h)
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

    private fun picture(file: File) {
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
        y += h + 8
        b.recycle()
    }

    private fun row(cells: List<String>, bold: Boolean = false) {
        val widths = listOf(.62f, .24f, .14f).map { it * (W - 2 * M) }
        val p = paint(10.5f, INK, bold)
        val ls = cells.mapIndexed { i, c -> layout(c, p, widths[i] - 12) }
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

    fun draw(on: Pages) {
        pages = on
        number = 0
        val body = paint(11.5f)
        val soft = paint(10f, SOFT)
        val date = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT, locale)
        val time = DateFormat.getTimeInstance(DateFormat.MEDIUM, locale)
        newPage()
        text(s.title, paint(21f, INK, true), 2f)
        text(date.format(Date(s.startMs)), soft, 10f)
        if (s.summary.isNotBlank()) { heading(R.string.summary); text(s.summary, body) }
        if (s.shots.isNotEmpty()) heading(R.string.pictures)
        for (shot in s.shots) {
            picture(store.image(s.id, shot.image))
            text(time.format(Date(shot.timeMs)), soft, 3f)
            val a = shot.result
            if (a == null) { text(ctx.getString(if (shot.status == com.mmlab.mmlens.domain.ShotStatus.PENDING) R.string.pending else R.string.shot_failed), body, 14f); continue }
            text(a.title, paint(13f, INK, true), 3f)
            text(a.summary, body)
            if (a.details != a.summary) text(a.details, body)
            a.items.forEach { text("• ${isolate(it.name)}" + if (it.value.isBlank()) "" else ": ${isolate(it.value)}", body, 2f) }
            a.texts.forEach { text("${it.original}\n${it.translation}", body, 4f) }
            if (a.caution.isNotBlank()) text("${ctx.getString(R.string.caution)}: ${a.caution}", paint(11.5f, INK, true))
            a.confidence?.let { text(ctx.getString(if (it < 60) R.string.confidence_low else R.string.confidence, it), soft) }
            y += 10
        }
        if (s.seen.isNotEmpty()) {
            heading(R.string.data)
            row(listOf(ctx.getString(R.string.col_name), ctx.getString(R.string.col_kind), ctx.getString(R.string.col_count)), true)
            s.seen.forEach { row(listOf(it.text, ctx.getString(kindName(it.kind)), String.format(locale, "%d", it.count))) }
        }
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
