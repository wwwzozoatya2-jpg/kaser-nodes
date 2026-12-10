package rs.clash.android.nodes.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import rs.clash.android.data.FfiClashRepository
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/**
 * Measures a config through the running engine: latency from the engine's own delay probe,
 * throughput by pulling a test payload through the engine's mixed port while that config is
 * selected. Both numbers come from the node itself, not from the phone's direct connection.
 *
 * Pings run in parallel waves instead of one at a time, and the wave size shrinks when most of a
 * wave comes back dead, so a weak phone is not pushed harder than it can take.
 */
class NodeTester(
	private val repository: FfiClashRepository,
) {
	data class Measurement(
		val pingMs: Int? = null,
		val speedMbps: Double? = null,
		val error: String? = null,
	)

	private companion object {
		const val PING_URL = "http://cp.cloudflare.com/generate_204"
		const val SPEED_URL = "https://speed.cloudflare.com/__down?bytes=3000000"
		const val SPEED_TIMEOUT_MS = 6_000
		const val MIN_CONCURRENCY = 4
	}

	/**
	 * Delay probe per config name, in waves of [startConcurrency] up to [maxConcurrency].
	 * [onEach] fires as each config finishes, so the list fills in while the run is still going.
	 * Returns how many configs were probed.
	 */
	suspend fun pingAll(
		names: List<String>,
		startConcurrency: Int = 12,
		maxConcurrency: Int = 20,
		timeoutMs: Int = 2000,
		budgetMs: Long = 90_000,
		onEach: (name: String, measurement: Measurement) -> Unit,
	): Int {
		var concurrency = startConcurrency
		var index = 0
		val started = System.currentTimeMillis()
		while (index < names.size) {
			if (System.currentTimeMillis() - started > budgetMs) break
			val wave = names.subList(index, minOf(index + concurrency, names.size))
			index += wave.size
			val dead = AtomicInteger(0)
			coroutineScope {
				wave
					.map { name ->
						async(Dispatchers.IO) {
							val measurement =
								try {
									val delay = repository.getProxyDelay(name, PING_URL, timeoutMs)
									if (delay <= 0) Measurement(error = "no reply") else Measurement(pingMs = delay)
								} catch (e: Exception) {
									Measurement(error = e.message ?: "failed")
								}
							if (measurement.pingMs == null) dead.incrementAndGet()
							withContext(Dispatchers.Main) { onEach(name, measurement) }
						}
					}.awaitAll()
			}
			val failed = dead.get()
			concurrency =
				when {
					failed * 2 > wave.size && concurrency > MIN_CONCURRENCY -> (concurrency / 2).coerceAtLeast(MIN_CONCURRENCY)
					failed == 0 && concurrency < maxConcurrency -> concurrency + 4
					else -> concurrency
				}
		}
		return index
	}

	/** Throughput per config, one at a time because the engine has a single selection. */
	suspend fun speedTest(
		groupName: String,
		names: List<String>,
		mixedPort: Int,
		onEach: (name: String, measurement: Measurement) -> Unit,
	) {
		for (name in names) {
			val measurement = measureSpeed(groupName, name, mixedPort)
			withContext(Dispatchers.Main) { onEach(name, measurement) }
		}
	}

	private suspend fun measureSpeed(
		groupName: String,
		name: String,
		mixedPort: Int,
	): Measurement =
		withContext(Dispatchers.IO) {
			try {
				repository.selectProxy(groupName, name)
			} catch (e: Exception) {
				return@withContext Measurement(error = "select failed")
			}
			val started = System.currentTimeMillis()
			var bytes = 0L
			try {
				val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", mixedPort))
				val connection =
					(URL(SPEED_URL).openConnection(proxy) as HttpURLConnection).apply {
						connectTimeout = SPEED_TIMEOUT_MS
						readTimeout = SPEED_TIMEOUT_MS
						setRequestProperty("User-Agent", "KaserNodes/1.0")
						setRequestProperty("Cache-Control", "no-store")
					}
				try {
					if (connection.responseCode !in 200..299) return@withContext Measurement(error = "HTTP ${connection.responseCode}")
					connection.inputStream.use { stream ->
						val buffer = ByteArray(64 * 1024)
						while (true) {
							val read = stream.read(buffer)
							if (read <= 0) break
							bytes += read
							if (System.currentTimeMillis() - started > SPEED_TIMEOUT_MS) break
						}
					}
				} finally {
					connection.disconnect()
				}
			} catch (e: Exception) {
				return@withContext Measurement(error = e.message ?: "failed")
			}
			val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
			if (bytes <= 0) return@withContext Measurement(error = "no data")
			val mbps = bytes * 8.0 / 1_000_000.0 / (elapsed / 1000.0)
			Measurement(speedMbps = mbps)
		}
}
