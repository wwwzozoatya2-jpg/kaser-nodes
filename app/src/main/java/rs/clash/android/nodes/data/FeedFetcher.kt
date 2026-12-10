package rs.clash.android.nodes.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Downloads a source feed. Accepts a raw feed URL, a GitHub file page, or a GitHub repository
 * page; the last one is resolved to a published feed under the usual `outputs`/`sub` layout.
 */
object FeedFetcher {
	data class Progress(
		val bytes: Long = 0L,
		val lines: Int = 0,
		val part: Int = 1,
		val note: String? = null,
	)

	data class Result(
		val lines: List<String>,
		val bytes: Long,
		val resolvedUrl: String,
		val fetchedAt: Long,
		val parts: Int,
	)

	private const val MAX_BYTES = 160L * 1024 * 1024
	private const val TIMEOUT_MS = 30_000
	private const val USER_AGENT = "KaserNodes/1.0 (Android)"

	suspend fun fetch(
		url: String,
		expandParts: Boolean,
		onProgress: (Progress) -> Unit = {},
	): Result =
		withContext(Dispatchers.IO) {
			val resolved = resolve(url.trim(), onProgress)
			val first = download(resolved, onProgress)
			val all = ArrayList<String>(first.lines.size * 2)
			all.addAll(first.lines)
			var bytes = first.bytes
			var parts = 1
			if (expandParts && isChunkable(resolved)) {
				var part = 2
				while (part <= 400 && bytes < MAX_BYTES) {
					coroutineContext.ensureActive()
					val nextUrl = partUrl(resolved, part)
					val next =
						try {
							download(nextUrl, onProgress, part)
						} catch (_: Exception) {
							break
						}
					if (next.lines.isEmpty()) break
					all.addAll(next.lines)
					bytes += next.bytes
					parts = part
					part++
					onProgress(Progress(bytes, all.size, parts))
				}
			}
			Result(all, bytes, resolved, System.currentTimeMillis(), parts)
		}

	private fun isChunkable(url: String): Boolean {
		val path = url.substringBefore('?')
		return path.endsWith(".txt", ignoreCase = true) && !path.contains("_part")
	}

	private fun partUrl(
		url: String,
		part: Int,
	): String {
		val query = if (url.contains('?')) url.substringAfter('?') else ""
		val path = url.substringBefore('?')
		val stem = path.removeSuffix(".txt")
		val rebuilt = "${stem}_part$part.txt"
		return if (query.isEmpty()) rebuilt else "$rebuilt?$query"
	}

	/** Turns a repo or file page into a raw feed URL, verified by a ranged probe. */
	private suspend fun resolve(
		url: String,
		onProgress: (Progress) -> Unit,
	): String {
		val candidates = candidateUrls(url)
		if (candidates.size == 1) return candidates.first()
		for (candidate in candidates) {
			coroutineContext.ensureActive()
			onProgress(Progress(note = "Checking $candidate"))
			val looksLikeFeed =
				try {
					probe(candidate)
				} catch (_: Exception) {
					false
				}
			if (looksLikeFeed) return candidate
		}
		return candidates.first()
	}

	internal fun candidateUrls(url: String): List<String> {
		val trimmed = url.trim()
		if (!trimmed.startsWith("http", ignoreCase = true)) return listOf(trimmed)
		if (trimmed.contains("raw.githubusercontent.com")) return listOf(trimmed)
		if (!trimmed.contains("github.com/")) return listOf(trimmed)
		val withoutScheme = trimmed.removePrefix("https://").removePrefix("http://").removeSuffix("/")
		val parts = withoutScheme.substringAfter("github.com/").split('/').filter { it.isNotBlank() }
		if (parts.size < 2) return listOf(trimmed)
		val owner = parts[0]
		val repo = parts[1]
		val rest = parts.drop(2)
		val base = "https://raw.githubusercontent.com/$owner/$repo"
		if (rest.firstOrNull() == "blob" && rest.size >= 3) {
			val ref = rest[1]
			val path = rest.drop(2).joinToString("/")
			return listOf("$base/$ref/$path")
		}
		if (rest.firstOrNull() == "raw" && rest.size >= 3) {
			val ref = rest[1]
			val path = rest.drop(2).joinToString("/")
			return listOf("$base/$ref/$path")
		}
		val file = rest.lastOrNull()
		if (file != null && file.contains('.')) {
			val path = rest.joinToString("/")
			return listOf("$base/main/$path", "$base/master/$path", "$base/outputs/$path")
		}
		return listOf(
			"$base/outputs/sub/top.txt",
			"$base/main/sub/top.txt",
			"$base/main/top.txt",
			"$base/master/top.txt",
			"$base/main/configs.txt",
		)
	}

	private fun probe(url: String): Boolean {
		val connection = open(url)
		connection.setRequestProperty("Range", "bytes=0-4095")
		return try {
			val code = connection.responseCode
			if (code !in 200..299) return false
			val text = connection.inputStream.buffered().use { it.readBytes().toString(Charsets.UTF_8) }
			text.contains("://")
		} finally {
			connection.disconnect()
		}
	}

	private fun open(url: String): HttpURLConnection =
		(URL(url).openConnection() as HttpURLConnection).apply {
			connectTimeout = TIMEOUT_MS
			readTimeout = TIMEOUT_MS
			instanceFollowRedirects = true
			setRequestProperty("User-Agent", USER_AGENT)
			setRequestProperty("Accept", "text/plain,*/*")
		}

	private fun download(
		url: String,
		onProgress: (Progress) -> Unit,
		part: Int = 1,
	): Result {
		val connection = open(url)
		try {
			val code = connection.responseCode
			if (code !in 200..299) throw IllegalStateException("HTTP $code")
			val total = connection.contentLengthLong
			val lines = ArrayList<String>(1024)
			val builder = StringBuilder(256)
			var bytes = 0L
			var lastReport = 0L
			BufferedInputStream(connection.inputStream, 64 * 1024).use { stream ->
				val buffer = ByteArray(32 * 1024)
				while (true) {
					val read = stream.read(buffer)
					if (read <= 0) break
					bytes += read
					if (bytes > MAX_BYTES) throw IllegalStateException("Feed is too large")
					var start = 0
					for (index in 0 until read) {
						if (buffer[index] == '\n'.code.toByte()) {
							builder.append(String(buffer, start, index - start, Charsets.UTF_8))
							val line = builder.toString().trim().removePrefix("\uFEFF")
							if (line.isNotEmpty()) lines.add(line)
							builder.setLength(0)
							start = index + 1
						}
					}
					if (start < read) builder.append(String(buffer, start, read - start, Charsets.UTF_8))
					val now = System.currentTimeMillis()
					if (now - lastReport > 400L) {
						lastReport = now
						onProgress(Progress(bytes, lines.size, part))
					}
				}
			}
			if (builder.isNotEmpty()) {
				val tail = builder.toString().trim()
				if (tail.isNotEmpty()) lines.add(tail)
			}
			onProgress(Progress(bytes, lines.size, part))
			return Result(lines, if (total > 0) bytes else bytes, url, System.currentTimeMillis(), part)
		} finally {
			connection.disconnect()
		}
	}
}
