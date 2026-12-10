package rs.clash.android.nodes.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/** Pulls the sources again in the background so the list is current when the app is opened. */
class RefreshWorker(
	context: Context,
	params: WorkerParameters,
) : Worker(context, params) {
	override fun doWork(): Result {
		val store = SourceStore(applicationContext)
		if (!store.autoRefresh) return Result.success()
		return try {
			val repository = NodeRepository(applicationContext, store)
			runBlocking { repository.refreshAll() }
			Result.success()
		} catch (_: Exception) {
			Result.retry()
		}
	}
}

object RefreshScheduler {
	private const val WORK_NAME = "kaser-nodes-refresh"

	fun schedule(
		context: Context,
		hours: Int,
	) {
		val request =
			PeriodicWorkRequestBuilder<RefreshWorker>(hours.coerceIn(1, 168).toLong(), TimeUnit.HOURS)
				.setConstraints(
					Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
				).build()
		WorkManager.getInstance(context).enqueueUniquePeriodicWork(
			WORK_NAME,
			ExistingPeriodicWorkPolicy.UPDATE,
			request,
		)
	}

	fun cancel(context: Context) {
		WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
	}
}
