package com.nativefinds.app.id

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nativefinds.app.AppContainer
import com.nativefinds.app.NativeFindsApp
import com.nativefinds.app.audio.isAudioPath
import com.nativefinds.app.data.Find
import com.nativefinds.app.data.IdRun
import com.nativefinds.app.ui.common.formatDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Works through finds waiting for the PC AI. Runs when the phone has a connection; if the PC is still
 * unreachable it tries again later. The PC's answer is added to the find's notes, and becomes the
 * species only if the find was saved unidentified.
 */
class PcQueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as NativeFindsApp).container
        val s = c.settings.current()
        if (!s.pcAiConfigured || s.offlineMode) return Result.success()
        for (f in c.db.finds().pendingPc()) {
            val photos = c.db.finds().photos(f.id).filterNot { isAudioPath(it.path) }
                .map { Identifier.Photo(it.path, categoryOf(it.category)) }
                .ifEmpty { listOfNotNull(Identifier.Photo(f.photoPath, categoryOf(f.category)).takeUnless { isAudioPath(f.photoPath) }) }
            if (photos.isEmpty()) {
                c.db.finds().update(f.copy(pendingPc = false, notes = appendNote(f.notes, "PC AI needs a photo; this find only has a sound recording.")))
                continue
            }
            val opinion = try {
                c.identifier.secondOpinion(photos, s.forRegion(f.regionPlaceId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PcUnreachableException) {
                return Result.retry()
            } catch (e: Exception) {
                updateIfPending(c, f.id) {
                    it.copy(pendingPc = false, notes = appendNote(it.notes, "PC AI couldn't check this find: ${e.message}"))
                }
                continue
            }
            val top = opinion.candidates.firstOrNull()
            val summary = buildString {
                append("PC AI (").append(formatDate(System.currentTimeMillis())).append("): ")
                if (top == null) {
                    append("no confident identification")
                } else {
                    append(top.commonName ?: top.scientificName)
                    if (top.commonName != null) append(" (").append(top.scientificName).append(")")
                    append(", ").append((top.score * 100).toInt()).append("%")
                }
                opinion.notes?.let { append(". ").append(it) }
            }
            val run = IdHistory.run(
                f.id, System.currentTimeMillis(), IdHistory.PC, "Your PC checked it later",
                "Your PC's AI model (${s.pcAiModel}) looked at all ${photos.size} photo${if (photos.size == 1) "" else "s"} together. " +
                    "Its % is the model's own estimate of how sure it is, not a calculated probability." +
                    (opinion.notes?.let { " It said: $it" } ?: ""),
                opinion.candidates,
            )
            updateIfPending(c, f.id, run) { now ->
                if (now.scientificName == null && top != null) now.copy(
                    scientificName = top.scientificName,
                    commonName = top.commonName,
                    confidence = top.score,
                    idSource = IdSource.PC_AI.label,
                    establishment = top.establishment,
                    pendingPc = false,
                    notes = appendNote(now.notes, summary),
                )
                else now.copy(pendingPc = false, notes = appendNote(now.notes, summary))
            }
        }
        return Result.success()
    }

    /**
     * The PC can take minutes, and the find may have been edited or deleted meanwhile, so change the
     * find as it is now rather than writing back the copy we started from.
     */
    private suspend fun updateIfPending(c: AppContainer, id: Long, run: IdRun? = null, change: (Find) -> Find) {
        c.db.withTransaction {
            val now = c.db.finds().get(id)
            if (now != null && now.pendingPc) {
                c.db.finds().update(change(now))
                if (run != null) c.db.idRuns().insert(listOf(run))
            }
        }
    }

    private fun categoryOf(name: String) = runCatching { Category.valueOf(name) }.getOrDefault(Category.OTHER)

    private fun appendNote(notes: String, add: String) = if (notes.isBlank()) add else "$notes\n\n$add"

    companion object {
        private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Hourly background check, so queued finds get answered once the PC is back. */
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "pc-queue-periodic",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PcQueueWorker>(1, TimeUnit.HOURS).setConstraints(constraints).build(),
            )
        }

        /** Try right away (e.g. just after queueing a find). */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "pc-queue-now",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<PcQueueWorker>()
                    .setConstraints(constraints)
                    .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
                    .build(),
            )
        }
    }
}
