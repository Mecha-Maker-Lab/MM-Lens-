package com.mmlab.mmlens.cloud

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mmlab.mmlens.App
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Ask
import com.mmlab.mmlens.domain.Deep
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Prompts
import com.mmlab.mmlens.domain.ReplyParser
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Status
import com.mmlab.mmlens.domain.Wrap
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** يحلل العناصر المؤجلة عند عودة الإنترنت. */
class PendingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        return if (runPending(app)) Result.success() else Result.retry()
    }

    companion object {
        /** [now] لطلب المستخدم: يلغي مهلة الانتظار الطويلة بعد فشل سابق. */
        fun schedule(context: Context, now: Boolean = false) {
            val work = OneTimeWorkRequestBuilder<PendingWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork("pending", if (now) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }
    }
}

/** يضع رد النموذج في مكانه من العنصر. يرمي [AnalysisException] إن لم يُفهم الرد. */
fun Finding.answered(ask: Ask, reply: String): Finding = when (ask.deep) {
    Deep.EXPLAIN -> ReplyParser.analysis(reply).let { a -> copy(result = a, name = if (renamed || a.title.isBlank()) name else a.title) }
    Deep.INSPECT -> ReplyParser.analysis(reply).let { a -> copy(check = a, name = if (renamed || a.title.isBlank() || result != null) name else a.title) }
    Deep.COUNT -> ReplyParser.counted(reply).let { c -> copy(count = c.count, points = c.points, name = if (renamed || c.name.isBlank() || key.isNotBlank()) name else c.name) }
}.copy(status = Status.DONE, ask = null)

/** false يعني أن الشبكة انقطعت مجددًا ويجب إعادة المحاولة. */
suspend fun runPending(app: App): Boolean {
    // تغيّر المزود قبل موافقة المستخدم عليه: لا نرسل له شيئًا حتى يوافق
    if (!app.prefs.agreed(app.prefs.provider)) return true
    for (s in app.store.all.value) for (f in s.items) {
        val ask = f.ask
        if (f.status != Status.PENDING || ask == null || !app.inFlight.add(f.id)) continue
        try {
            val reply = app.cloud.ask(app, ask.prompt, app.store.image(s.id, f.image).readBytes())
            app.store.change(s.id, f.id) { it.answered(ask, reply) }
        } catch (e: AnalysisException) {
            // ازدحام أو انقطاع مؤقت: يبقى العنصر منتظرًا
            if (e.failure == Failure.NO_NETWORK || e.failure == Failure.BUSY) return false
            app.store.change(s.id, f.id) { it.copy(status = Status.FAILED, ask = null) }
        } catch (_: java.io.IOException) {
            app.store.change(s.id, f.id) { it.copy(status = Status.FAILED, ask = null) }
        } finally {
            app.inFlight -= f.id
        }
    }
    return true
}

/**
 * ملخص للتقرير عند التصدير فقط. إن تأخر أو تعذر يخرج التقرير دونه، فالعناصر كلها فيه.
 * لا يُطلب إن لم تُرسل أي صورة من قبل: لا جديد يضيفه النموذج.
 */
suspend fun summaryFor(app: App, s: Session): Wrap? {
    if (s.summary.isNotBlank()) return Wrap(s.summary, s.notes)
    if (!app.prefs.agreed(app.prefs.provider) || s.items.none { it.result != null || it.check != null }) return null
    val job = app.scope.async {
        try { ReplyParser.wrap(app.cloud.ask(app, Prompts.wrap(s.lang, s.items), null)) } catch (_: AnalysisException) { null }
    }
    return withTimeoutOrNull(25_000) { job.await() }
}
