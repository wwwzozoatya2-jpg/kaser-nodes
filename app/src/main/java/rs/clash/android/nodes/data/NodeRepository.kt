package rs.clash.android.nodes.data

import android.content.Context
import com.kaser.nodes.config.Protocol
import com.kaser.nodes.config.ProxyNode
import com.kaser.nodes.config.ProxyUriParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns the downloaded feeds: one text file per source plus a parsed-on-demand view of them.
 * Only the protocol of a line is read up front, so a 170k-line feed costs one pass of string
 * prefixes instead of 170k parsed proxies.
 */
class NodeRepository(
	context: Context,
	private val store: SourceStore,
) {
	private val dir = File(context.filesDir, "feeds").apply { mkdirs() }

	data class GroupSummary(
		val protocol: Protocol,
		val count: Int,
		/** The three biggest transport/security splits, as "WebSocket · REALITY 120 · ...". */
		val facets: String = "",
	)

	data class Catalog(
		val byProtocol: Map<Protocol, List<String>>,
		val fetchedAt: Long,
		val sources: Int,
	) {
		val total: Int get() = byProtocol.values.sumOf { it.size }

		fun count(protocol: Protocol): Int = byProtocol[protocol]?.size ?: 0

		fun groups(): List<GroupSummary> =
			Protocol.entries
				.map { GroupSummary(it, count(it), facetSummary(it)) }
				.filter { it.count > 0 }
				.sortedWith(compareBy({ it.protocol.order }))

		/**
		 * Transport and security as the feed spells them, counted without parsing every line: the
		 * labels are read straight out of the URI, so a 170k-line feed costs one scan of its text.
		 */
		fun facetSummary(protocol: Protocol, limit: Int = 3): String {
			val lines = byProtocol[protocol].orEmpty()
			if (lines.isEmpty()) return ""
			val counts = HashMap<String, Int>(8)
			for (line in lines) {
				val key = facetOf(line)
				counts[key] = (counts[key] ?: 0) + 1
			}
			if (counts.size <= 1) return counts.keys.firstOrNull().orEmpty()
			return counts.entries
				.sortedByDescending { it.value }
				.take(limit)
				.joinToString("  ·  ") { "${it.key} ${it.value}" }
		}

		private fun facetOf(line: String): String {
			val text = line.lowercase()
			val transport = when {
				text.contains("type=ws") || text.contains("\"net\":\"ws\"") -> "WebSocket"
				text.contains("type=grpc") || text.contains("\"net\":\"grpc\"") -> "gRPC"
				text.contains("type=http") || text.contains("type=h2") || text.contains("\"net\":\"h2\"") -> "HTTP"
				text.contains("type=kcp") -> "mKCP"
				text.contains("type=quic") -> "QUIC"
				text.contains("type=xhttp") -> "XHTTP"
				else -> "TCP"
			}
			val security = when {
				text.contains("security=reality") || text.contains("\"security\":\"reality\"") -> "REALITY"
				text.contains("security=tls") || text.contains("security=xtls") || text.contains("tls=1") ||
					text.contains("\"tls\":\"tls\"") -> "TLS"
				else -> "None"
			}
			return "$transport · $security"
		}

		fun lines(protocol: Protocol): List<String> = byProtocol[protocol].orEmpty()
	}

	data class RefreshOutcome(
		val sources: List<NodeSource>,
		val totalLines: Int,
		val failures: List<String>,
	)

	private fun cacheFile(id: String): File = File(dir, "$id.txt")

	suspend fun refresh(
		source: NodeSource,
		onProgress: (FeedFetcher.Progress) -> Unit = {},
	): NodeSource =
		withContext(Dispatchers.IO) {
			try {
				val result = FeedFetcher.fetch(source.url, source.expandParts, onProgress)
				val usable = result.lines.filter { it.contains("://") }
				cacheFile(source.id).writeText(usable.joinToString("\n"))
				source.copy(
					lastFetchedAt = result.fetchedAt,
					lastCount = usable.size,
					lastError = null,
				)
			} catch (e: Exception) {
				source.copy(lastError = e.message ?: e.javaClass.simpleName)
			}
		}

	/** Refreshes every enabled source and stores the result. Progress reports per source. */
	suspend fun refreshAll(
		onProgress: (index: Int, total: Int, label: String, progress: FeedFetcher.Progress) -> Unit = { _, _, _, _ -> },
	): RefreshOutcome {
		val sources = store.sources()
		val updated = ArrayList<NodeSource>(sources.size)
		val failures = ArrayList<String>()
		var index = 0
		for (source in sources) {
			index++
			if (!source.enabled) {
				updated.add(source)
				continue
			}
			val refreshed =
				refresh(source) { progress ->
					onProgress(index, sources.size, source.label, progress)
				}
			if (refreshed.lastError != null) failures.add("${source.label}: ${refreshed.lastError}")
			updated.add(refreshed)
		}
		store.saveSources(updated)
		val total = updated.sumOf { if (it.enabled) it.lastCount else 0 }
		store.lastRefreshAt = System.currentTimeMillis()
		store.lastRefreshCount = total
		return RefreshOutcome(updated, total, failures)
	}

	/** Reads the cached feeds and groups the raw lines by protocol. */
	suspend fun catalog(): Catalog =
		withContext(Dispatchers.IO) {
			val buckets = LinkedHashMap<Protocol, ArrayList<String>>()
			var fetchedAt = 0L
			var sources = 0
			for (source in store.sources()) {
				if (!source.enabled) continue
				val file = cacheFile(source.id)
				if (!file.isFile) continue
				sources++
				if (source.lastFetchedAt > fetchedAt) fetchedAt = source.lastFetchedAt
				file.useLines { lines ->
					for (line in lines) {
						val scheme = line.substringBefore("://", "").lowercase()
						if (scheme.isEmpty()) continue
						val protocol = Protocol.fromScheme(scheme)
						buckets.getOrPut(protocol) { ArrayList(1024) }.add(line)
					}
				}
			}
			Catalog(buckets, fetchedAt, sources)
		}

	/** Parses one page of a group. Unparseable lines are dropped, matching the engine's view. */
	suspend fun page(
		lines: List<String>,
		offset: Int,
		limit: Int,
	): List<ProxyNode> =
		withContext(Dispatchers.Default) {
			if (offset >= lines.size) return@withContext emptyList()
			val slice = lines.subList(offset, minOf(offset + limit, lines.size))
			val nodes = ArrayList<ProxyNode>(slice.size)
			for (line in slice) {
				ProxyUriParser.parseLine(line)?.let(nodes::add)
			}
			nodes
		}

	/** Parses every line of a group; used by the copy-all and share-all actions. */
	suspend fun all(
		lines: List<String>,
		onProgress: (parsed: Int, total: Int) -> Unit = { _, _ -> },
	): List<ProxyNode> =
		withContext(Dispatchers.Default) {
			val nodes = ArrayList<ProxyNode>(lines.size)
			var index = 0
			for (line in lines) {
				ProxyUriParser.parseLine(line)?.let(nodes::add)
				index++
				if (index % 500 == 0) onProgress(index, lines.size)
			}
			onProgress(lines.size, lines.size)
			nodes
		}

	fun clearCache() {
		dir.listFiles()?.forEach { it.delete() }
	}
}
