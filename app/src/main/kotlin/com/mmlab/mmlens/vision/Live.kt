package com.mmlab.mmlens.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.ColorSig
import com.mmlab.mmlens.domain.DarkSwitch
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Gray
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.Tracker
import com.mmlab.mmlens.domain.textKind
import java.io.Closeable
import kotlin.math.max

/** الصورة قائمة كما يراها المستخدم. */
fun ImageProxy.upright(): Bitmap {
    val b = toBitmap()
    val deg = imageInfo.rotationDegrees
    if (deg == 0) return b
    return Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
}

fun Rect.toBox(w: Int, h: Int) = Box(left / w.toFloat(), top / h.toFloat(), right / w.toFloat(), bottom / h.toFloat()).normalized()

/** إطار حي بعد تحليله. [bitmap] الصورة نفسها، لمتابعة العنصر المثبت ولونه. */
class Frame(val all: List<Detection>, val bitmap: Bitmap, val dark: Boolean, val nowMs: Long)

/**
 * المحلل الحي، وكله على الجهاز. نعومة الصورة أولًا: الهاتف البطيء يحصل على راحة بين التحليلات
 * بقدر زمن تحليله، فتقل سرعة الوسوم ولا تتقطع المعاينة.
 */
class LiveAnalyzer(
    context: Context,
    private val onFrame: (Frame) -> Unit,
    private val onBroken: () -> Unit,
) : ImageAnalysis.Analyzer, Closeable {
    private val detector: ObjectDetector? = runCatching {
        ObjectDetector.createFromOptions(
            context,
            ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("detector.tflite").build())
                .setRunningMode(RunningMode.VIDEO).setScoreThreshold(0.42f).setMaxResults(60).build(),
        )
    }.onFailure { Log.w("MMLens", "detector", it); onBroken() }.getOrNull()
    private val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val codes = BarcodeScanning.getClient()
    private val objects = Tracker()
    private val texts = Tracker(minHits = 1, maxMisses = 1)
    private val darkness = DarkSwitch()
    @Volatile var lens = Lens.GENERAL
    /** عنصر مثبت يحتاج الكاشف حتى في عدسة النصوص. */
    @Volatile var needObjects = false
    /** أثناء التجميد لا حاجة لأي تحليل حي. */
    @Volatile var paused = false
    @Volatile private var textShown = emptyList<Detection>()
    @Volatile private var reading = false
    @Volatile private var last: Bitmap? = null
    private var textLens = Lens.GENERAL
    private var textAt = 0L
    private var nextAt = 0L
    private var stamp = 0L
    private var closed = false

    /** آخر إطار حي، بديلًا إن فشل التقاط الصورة الكبيرة. */
    fun snapshot(): Bitmap? = last

    @Synchronized
    override fun analyze(image: ImageProxy) {
        image.use {
            val now = SystemClock.elapsedRealtime()
            if (closed || paused || now < nextAt) return
            val frame = it.upright()
            last = frame
            val mode = lens
            if (mode != textLens) { textLens = mode; texts.clear(); textShown = emptyList() }
            val things = if (mode != Lens.TEXT || needObjects) objects.update(detect(frame)) else emptyList()
            if ((mode == Lens.GENERAL || mode == Lens.TEXT) && now - textAt > 450 && !reading) {
                textAt = now
                reading = true
                read(frame, mode == Lens.TEXT)
            }
            // معرّفات سالبة للنصوص حتى لا تتصادم مع معرّفات الأشياء
            onFrame(Frame(things + textShown.map { t -> t.copy(id = -t.id) }, frame, darkness.update(luma(frame)), now))
            nextAt = now + max(60L, ((SystemClock.elapsedRealtime() - now) * 1.6).toLong())
        }
    }

    /** الأشياء في صورة مجمّدة أو ملتقطة. */
    @Synchronized
    fun still(b: Bitmap): List<Detection> = if (closed) emptyList() else detect(b).mapIndexed { i, d -> d.copy(id = STILL + i) }

    private fun detect(b: Bitmap): List<Detection> = runCatching {
        stamp = max(stamp + 1, SystemClock.elapsedRealtime())
        detector?.detectForVideo(BitmapImageBuilder(b).build(), stamp)?.detections().orEmpty().mapNotNull { d ->
            val c = d.categories().firstOrNull() ?: return@mapNotNull null
            val r = Rect().also { d.boundingBox().round(it) }
            Detection(Kind.OBJECT, c.categoryName(), c.score(), r.toBox(b.width, b.height))
        }
    }.getOrDefault(emptyList())

    private fun read(b: Bitmap, paragraphs: Boolean) {
        val input = InputImage.fromBitmap(b, 0)
        val textTask = reader.process(input)
        val codeTask = codes.process(input)
        // قراءة واحدة فقط في كل وقت، فلا يتزاحم خيطان على texts
        Tasks.whenAllComplete(textTask, codeTask).addOnCompleteListener(Runnable::run) {
            textShown = texts.update(collect(b, textTask, codeTask, paragraphs))
            reading = false
        }
    }

    /** النصوص والرموز في صورة ثابتة. */
    fun readStill(b: Bitmap, paragraphs: Boolean): Task<List<Detection>> {
        val input = InputImage.fromBitmap(b, 0)
        val t = reader.process(input)
        val c = codes.process(input)
        return Tasks.whenAllComplete(t, c).continueWith(Runnable::run) { collect(b, t, c, paragraphs).mapIndexed { i, d -> d.copy(id = -STILL - i) } }
    }

    private fun collect(b: Bitmap, textTask: Task<Text>, codeTask: Task<List<Barcode>>, paragraphs: Boolean): List<Detection> {
        val blocks = textTask.takeIf { it.isSuccessful }?.result?.textBlocks.orEmpty()
        val found = if (paragraphs) blocks.mapNotNull { p ->
            val s = p.text.trim()
            val box = p.boundingBox?.toBox(b.width, b.height)
            if (s.length < 2 || box == null) null else Detection(textKind(s), s, .8f, box)
        } else blocks.flatMap { it.lines }.mapNotNull { l ->
            val s = l.text.trim()
            val box = l.boundingBox?.toBox(b.width, b.height)
            if (s.length < 2 || box == null || l.confidence < 0.4f) null else Detection(textKind(s), s, l.confidence * .9f, box)
        }
        val bars = codeTask.takeIf { it.isSuccessful }?.result.orEmpty().mapNotNull { c ->
            val s = c.displayValue ?: c.rawValue
            val box = c.boundingBox?.toBox(b.width, b.height)
            if (s.isNullOrBlank() || box == null) null else Detection(Kind.CODE, s, 1f, box)
        }
        return bars + found
    }

    @Synchronized
    override fun close() {
        closed = true
        last = null
        detector?.close()
        reader.close()
        codes.close()
    }

    private companion object {
        /** معرّفات الصورة الثابتة بعيدة عن معرّفات البث الحي. */
        const val STILL = 1_000_000

        /** متوسط السطوع من عينات قليلة موزعة. */
        fun luma(b: Bitmap): Int {
            var s = 0
            for (j in 0 until 12) for (i in 0 until 12) {
                val c = b.getPixel(b.width * (2 * i + 1) / 24, b.height * (2 * j + 1) / 24)
                s += ((c shr 16 and 0xFF) * 3 + (c shr 8 and 0xFF) * 6 + (c and 0xFF)) / 10
            }
            return s / 144
        }
    }
}

/** بصمة لون منتصف العنصر. */
fun Bitmap.color(b: Box): ColorSig? {
    if (b.w < .01f || b.h < .01f) return null
    val out = IntArray(14 * 14)
    for (j in 0 until 14) for (i in 0 until 14) {
        val x = ((b.l + b.w * (.2f + .6f * i / 13)) * width).toInt().coerceIn(0, width - 1)
        val y = ((b.t + b.h * (.2f + .6f * j / 13)) * height).toInt().coerceIn(0, height - 1)
        out[j * 14 + i] = getPixel(x, y)
    }
    return ColorSig.of(out)
}

/** نسخة رمادية صغيرة لمتابعة الرقعة. */
fun Bitmap.gray(side: Int = 200): Gray {
    val k = side.toFloat() / max(width, height)
    val s = Bitmap.createScaledBitmap(this, max(1, (width * k).toInt()), max(1, (height * k).toInt()), true)
    val px = IntArray(s.width * s.height)
    s.getPixels(px, 0, s.width, 0, 0, s.width, s.height)
    return Gray(s.width, s.height, ByteArray(px.size) { val c = px[it]; (((c shr 16 and 0xFF) * 3 + (c shr 8 and 0xFF) * 6 + (c and 0xFF)) / 10).toByte() })
}
