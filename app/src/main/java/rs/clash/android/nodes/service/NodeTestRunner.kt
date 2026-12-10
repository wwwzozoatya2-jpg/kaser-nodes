package rs.clash.android.nodes.service

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Live state of a test run, shared between the testing service and whatever screen is open.
 * The service keeps writing here while the app is in the background, and the screen picks it up
 * again when it comes back.
 */
object NodeTestRunner {
	data class Status(
		val running: Boolean = false,
		val title: String = "",
		val phase: String = "",
		val done: Int = 0,
		val total: Int = 0,
		val bestPing: Int? = null,
		val bestName: String = "",
		/** How many probes are actually running at once, and whether the core limited it. */
		val concurrency: Int = 0,
		val concurrencyNote: String = "",
		/** Configs finished per second, so the screen shows whether the run is really moving. */
		val perSecond: Int = 0,
		val error: String? = null,
	)

	data class Result(val uri: String, val pingMs: Int?, val at: Long)

	val status = MutableStateFlow(Status())

	val results =
		MutableSharedFlow<Result>(
			extraBufferCapacity = 512,
			onBufferOverflow = BufferOverflow.DROP_OLDEST,
		)
}
