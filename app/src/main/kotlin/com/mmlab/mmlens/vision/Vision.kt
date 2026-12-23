package com.mmlab.mmlens.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.os.SystemClock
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
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Tracker
import com.mmlab.mmlens.domain.textKind
import kotlinx.coroutines.tasks.await
import java.io.Closeable
import kotlin.math.max

/** الصورة قائمة كما يراها المستخدم. */
fun ImageProxy.upright(): Bitmap {
    val b = toBitmap()
    val deg = imageInfo.rotationDegrees
    if (deg == 0) return b
    return Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
}

private fun Rect.toBox(w: Int, h: Int) = Box(left / w.toFloat(), top / h.toFloat(), right / w.toFloat(), bottom / h.toFloat()).normalized()

/**
 * المحلل الحي: يكشف الأشياء حتى 15 مرة في الثانية، ويقرأ النص والرموز مرتين في الثانية تقريبًا لأنها أبطأ.
 * القراءة تجري بالتوازي حتى لا تتجمد الوسوم أثناءها. كل شيء على الجهاز.
 */
class LiveAnalyzer(
    context: Context,
    private val onResult: (List<Detection>, imgW: Int, imgH: Int) -> Unit,
    private val onBroken: () -> Unit,
) : ImageAnalysis.Analyzer, Closeable {
    private val detector: ObjectDetector? = runCatching {
        ObjectDetector.createFromOptions(
            context,
            ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("detector.tflite").build())
                .setRunningMode(RunningMode.VIDEO).setScoreThreshold(0.45f).setMaxResults(12).build(),
        )
    }.onFailure { onBroken() }.getOrNull()
    private val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val codes = BarcodeScanning.getClient()
    private val objects = Tracker()
    private val texts = Tracker(minHits = 1, maxMisses = 1)
    @Volatile private var textShown = emptyList<Detection>()
    @Volatile private var reading = false
    private var textAt = 0L
    private var frameAt = 0L
    private var closed = false

    @Synchronized
    override fun analyze(image: ImageProxy) {
        image.use {
            if (closed) return
            val now = SystemClock.elapsedRealtime()
            // سقف للسرعة يحفظ البطارية ولا تلاحظه العين
            if (now - frameAt < 60) return
            frameAt = now
            val frame = it.upright()
            val things = objects.update(detect(frame, now))
            if (now - textAt > 450 && !reading) {
                textAt = now
                reading = true
                read(frame)
            }
            // معرّفات سالبة للنصوص حتى لا تتصادم مع معرّفات الأشياء
            onResult(things + textShown.map { t -> t.copy(id = -t.id) }, frame.width, frame.height)
        }
    }

    private fun detect(b: Bitmap, ms: Long): List<Detection> = runCatching {
        detector?.detectForVideo(BitmapImageBuilder(b).build(), ms)?.detections().orEmpty().mapNotNull { d ->
            val c = d.categories().firstOrNull() ?: return@mapNotNull null
            val r = Rect().also { d.boundingBox().round(it) }
            Detection(Kind.OBJECT, c.categoryName(), c.score(), r.toBox(b.width, b.height))
        }
    }.getOrDefault(emptyList())

    private fun read(b: Bitmap) {
        val input = InputImage.fromBitmap(b, 0)
        val textTask = reader.process(input)
        val codeTask = codes.process(input)
        // قراءة واحدة فقط في كل وقت، فلا يتزاحم خيطان على texts
        Tasks.whenAllComplete(textTask, codeTask).addOnCompleteListener(Runnable::run) {
            textShown = texts.update(collect(b, textTask, codeTask))
            reading = false
        }
    }

    private fun collect(b: Bitmap, textTask: Task<Text>, codeTask: Task<List<Barcode>>): List<Detection> {
        val found = textTask.takeIf { it.isSuccessful }?.result?.textBlocks.orEmpty().flatMap { it.lines }.mapNotNull { l ->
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
        detector?.close()
        reader.close()
        codes.close()
    }
}

/** يجهّز ما يُرسل للسحابة: الجزء المحدد فقط، بحجم مناسب، والوجوه مموّهة. */
object Prepare {
    private const val MAX_SIDE = 1600

    fun crop(b: Bitmap, region: Box?): Bitmap {
        val r = region ?: Box(0f, 0f, 1f, 1f)
        val x = (r.l * b.width).toInt().coerceIn(0, b.width - 1)
        val y = (r.t * b.height).toInt().coerceIn(0, b.height - 1)
        val w = (r.w * b.width).toInt().coerceIn(1, b.width - x)
        val h = (r.h * b.height).toInt().coerceIn(1, b.height - y)
        val part = Bitmap.createBitmap(b, x, y, w, h)
        val k = MAX_SIDE / max(w, h).toFloat()
        return if (k >= 1f) part else Bitmap.createScaledBitmap(part, max(1, (w * k).toInt()), max(1, (h * k).toInt()), true)
    }

    /** نكشف الوجوه في الصورة الكاملة قبل القص حتى لا يفلت وجه مقصوص. أي فشل يمنع الإرسال. */
    suspend fun blurFaces(b: Bitmap): Bitmap {
        val finder = FaceDetection.getClient(
            FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(0.03f).build(),
        )
        val faces = try {
            finder.process(InputImage.fromBitmap(b, 0)).await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // مهما كان نوع الخطأ: لا فحص يعني لا إرسال
            throw AnalysisException(Failure.FACE_CHECK).apply { initCause(e) }
        } finally {
            finder.close()
        }
        return hide(b, faces.map { it.boundingBox })
    }

    /** تمويه لا يمكن عكسه: يُختزل الوجه إلى مربعات قليلة جدًا. */
    fun hide(b: Bitmap, faces: List<Rect>): Bitmap {
        if (faces.isEmpty()) return b
        val out = b.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        for (f in faces) {
            val r = Rect(f).apply { inset(-f.width() / 6, -f.height() / 5) }
            if (!r.intersect(0, 0, b.width, b.height)) continue
            val tiny = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, r.left, r.top, r.width(), r.height()), 6, 6, true)
            canvas.drawBitmap(tiny, null, r, null)
        }
        return out
    }
}
