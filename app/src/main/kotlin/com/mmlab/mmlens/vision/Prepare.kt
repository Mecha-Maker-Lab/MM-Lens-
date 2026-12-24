package com.mmlab.mmlens.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.imageclassifier.ImageClassifier
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Failure
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.sqrt

/** اسم قدّره الجهاز بالإنجليزية (ثابت) وبلغة التطبيق. */
data class Guess(val key: String, val name: String, val score: Float)

/** ما قرأه الجهاز من صورة عنصر واحد. */
class CardInfo(val text: String = "", val codes: List<String> = emptyList(), val guess: Guess? = null, val print: FloatArray? = null)

/** يقرأ صورة العنصر عند فتح بطاقته: النص والرموز والاسم وبصمة الشكل. نماذجه لا تُحمَّل قبل أول بطاقة. */
class CardReader(private val context: Context) {
    private val text by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val codes by lazy { BarcodeScanning.getClient() }
    private val classifier by lazy {
        runCatching {
            ImageClassifier.createFromOptions(context, ImageClassifier.ImageClassifierOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("classifier.tflite").build()).setMaxResults(1).build())
        }.onFailure { Log.w("MMLens", "classifier", it) }.getOrNull()
    }
    private val embedder by lazy {
        runCatching {
            ImageEmbedder.createFromOptions(context, ImageEmbedder.ImageEmbedderOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("embedder.tflite").build()).build())
        }.onFailure { Log.w("MMLens", "embedder", it) }.getOrNull()
    }
    private val en by lazy { names("names_en.txt") }
    private val ar by lazy { names("names_ar.txt") }

    private fun names(file: String) = context.assets.open(file).bufferedReader().readLines()

    /** فشل أي جزء لا يمنع البقية. [naming] للأشياء التي لم يسمّها الكاشف الحي. */
    suspend fun read(b: Bitmap, lang: String, naming: Boolean): CardInfo {
        val input = InputImage.fromBitmap(b, 0)
        val t = text.process(input)
        val c = codes.process(input)
        val lines = attempt { t.await().textBlocks.joinToString("\n") { it.text } }.orEmpty()
        val bars = attempt { c.await().mapNotNull { it.displayValue ?: it.rawValue }.filter { it.isNotBlank() }.distinct() }.orEmpty()
        val image = BitmapImageBuilder(b).build()
        val guess = if (!naming) null else attempt {
            synchronized(this) { classifier?.classify(image) }?.classificationResult()?.classifications()?.firstOrNull()?.categories()?.firstOrNull()?.let {
                // الترتيب نفسه في ملفي الأسماء وفي النموذج
                Guess(en[it.index()], if (lang == "ar") ar[it.index()] else en[it.index()].replaceFirstChar(Char::uppercase), it.score())
            }
        }
        val print = attempt { synchronized(this) { embedder?.embed(image) }?.embeddingResult()?.embeddings()?.firstOrNull()?.floatEmbedding() }
        return CardInfo(lines.trim(), bars, guess, print)
    }

    private inline fun <T> attempt(f: () -> T): T? = try { f() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}

/** تشابه بصمتين من 0 إلى 1. */
fun similarity(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size) return 0f
    var ab = 0f; var aa = 0f; var bb = 0f
    for (i in a.indices) { ab += a[i] * b[i]; aa += a[i] * a[i]; bb += b[i] * b[i] }
    return if (aa == 0f || bb == 0f) 0f else (ab / sqrt(aa * bb)).coerceIn(0f, 1f)
}

/** يجهّز ما يُحفظ وما يُرسل للسحابة: الجزء المحدد فقط، بحجم مناسب، والوجوه مموّهة. */
object Prepare {
    private const val MAX_SIDE = 1600

    fun crop(b: Bitmap, region: Box?, maxSide: Int = MAX_SIDE): Bitmap {
        val r = region ?: Box(0f, 0f, 1f, 1f)
        val x = (r.l * b.width).toInt().coerceIn(0, b.width - 1)
        val y = (r.t * b.height).toInt().coerceIn(0, b.height - 1)
        val w = (r.w * b.width).toInt().coerceIn(1, b.width - x)
        val h = (r.h * b.height).toInt().coerceIn(1, b.height - y)
        val part = Bitmap.createBitmap(b, x, y, w, h)
        val k = maxSide / max(w, h).toFloat()
        return if (k >= 1f) part else Bitmap.createScaledBitmap(part, max(1, (w * k).toInt()), max(1, (h * k).toInt()), true)
    }

    /** صورة واحدة للمقارنة: المرجع يسارًا والحالي يمينًا بارتفاع واحد. */
    fun beside(ref: Bitmap, now: Bitmap): Bitmap {
        val h = 900
        fun fit(b: Bitmap) = Bitmap.createScaledBitmap(b, (b.width * h / b.height.toFloat()).toInt().coerceIn(1, 1200), h, true)
        val a = fit(ref)
        val c = fit(now)
        return Bitmap.createBitmap(a.width + c.width + 24, h, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).apply { drawColor(Color.WHITE); drawBitmap(a, 0f, 0f, null); drawBitmap(c, a.width + 24f, 0f, null) }
        }
    }

    /** نكشف الوجوه في الصورة الكاملة قبل القص حتى لا يفلت وجه مقصوص. أي فشل يمنع الحفظ والإرسال. */
    suspend fun blurFaces(b: Bitmap): Bitmap {
        val finder = FaceDetection.getClient(
            FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(0.03f).build(),
        )
        val faces = try {
            finder.process(InputImage.fromBitmap(b, 0)).await()
        } catch (e: CancellationException) {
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
