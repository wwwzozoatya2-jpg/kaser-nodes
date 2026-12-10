package rs.clash.android.nodes.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import rs.clash.android.data.FfiClashRepository
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/**
 * Measures a config through the running engine: latency from the engine's own delay probe,
 * throughput by pulling a test payload through the engine's mixed port while that config is
 * selected. Both numbers come from the node itself, not from the phone's direct connection.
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
		const val SPEED_URL = "https://speed.cloudflare.com/__down?bytes=4000000"
		const val SPEED_TIMEOUT_MS = 12_000
	}

	/** Delay probe per config name, at most [concurrency] in flight. */
	suspend fun pingAll(
		names: List<String>,
		concurrency: Int = 6,
		timeoutMs: Int = 5000,
		onEach: (name: String, measurement: Measurement) -> Unit,
	) {
		val gate = Semaphore(concurrency)
		coroutineScope {
			names
				.map { name ->
					async(Dispatchers.IO) {
						gate.withPermit {
							val measurement =
								try {
									val delay = repository.getProxyDelay(name, PING_URL, timeoutMs)
									Measurement(pingMs = delay)
								} catch (e: Exception) {
									Measurement(error = e.message ?: "failed")
								}
							withContext(Dispatchers.Main) { onEach(name, measurement) }
							name to measurement
						}
					}
				}.awaitAll()
		}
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
