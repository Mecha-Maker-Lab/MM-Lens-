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
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Prompts
import com.mmlab.mmlens.domain.ReplyParser
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.ShotStatus

/** يحلل اللقطات المؤجلة عند عودة الإنترنت، ثم يكتب ملخص الجلسات المنتهية. */
class PendingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        return if (runPending(app)) Result.success() else Result.retry()
    }

    companion object {
        fun schedule(context: Context) {
            val work = OneTimeWorkRequestBuilder<PendingWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork("pending", ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }
    }
}

/** false يعني أن الشبكة انقطعت مجددًا ويجب إعادة المحاولة. */
suspend fun runPending(app: App): Boolean {
    // تغيّر المزود قبل موافقة المستخدم عليه: لا نرسل له شيئًا حتى يوافق
    if (!app.prefs.agreed(app.prefs.provider)) return true
    for (s in app.store.all.value) {
        for (shot in s.shots.filter { it.status == ShotStatus.PENDING }) {
            val file = app.store.image(s.id, shot.image)
            val done = try {
                val a = ReplyParser.analysis(app.cloud.ask(app, shot.prompt, file.readBytes()))
                shot.copy(status = ShotStatus.DONE, result = a)
            } catch (e: AnalysisException) {
                // ازدحام أو انقطاع مؤقت: تبقى اللقطة منتظرة
                if (e.failure == Failure.NO_NETWORK || e.failure == Failure.BUSY) return false
                shot.copy(status = ShotStatus.FAILED)
            } catch (_: java.io.IOException) {
                shot.copy(status = ShotStatus.FAILED)
            }
            app.store.update(s.id) { now -> now.copy(shots = now.shots.map { if (it.id == shot.id) done else it }) }
        }
        app.store.get(s.id)?.let { summarize(app, it) }
    }
    return true
}

/** يكتب ملخص الجلسة المنتهية مرة واحدة. فشله لا يعطل التقرير، فاللقطات والجدول موجودة. */
suspend fun summarize(app: App, s: Session) {
    if (!app.prefs.agreed(app.prefs.provider) || s.endMs == null || s.pending || s.summary.isNotBlank() || s.shots.none { it.result != null }) return
    try {
        val w = ReplyParser.wrap(app.cloud.ask(app, Prompts.wrap(s.lang, s), null))
        app.store.update(s.id) { it.copy(summary = w.summary, notes = w.notes) }
    } catch (_: AnalysisException) {
        // يعرض التقرير ملخصات اللقطات بدلًا منه
    }
}
