package rs.clash.android.nodes.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One feed the user pasted. [expandParts] follows `name_part2.txt`, `name_part3.txt`... for chunked feeds. */
data class NodeSource(
	val id: String = UUID.randomUUID().toString(),
	val label: String,
	val url: String,
	val expandParts: Boolean = false,
	val enabled: Boolean = true,
	val lastFetchedAt: Long = 0L,
	val lastCount: Int = 0,
	val lastError: String? = null,
) {
	fun toJson(): JSONObject =
		JSONObject()
			.put("id", id)
			.put("label", label)
			.put("url", url)
			.put("expandParts", expandParts)
			.put("enabled", enabled)
			.put("lastFetchedAt", lastFetchedAt)
			.put("lastCount", lastCount)
			.put("lastError", lastError ?: JSONObject.NULL)

	companion object {
		fun fromJson(json: JSONObject): NodeSource? {
			val url = json.optString("url").takeIf { it.isNotBlank() } ?: return null
			return NodeSource(
				id = json.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
				label = json.optString("label").takeIf { it.isNotBlank() } ?: url,
				url = url,
				expandParts = json.optBoolean("expandParts", false),
				enabled = json.optBoolean("enabled", true),
				lastFetchedAt = json.optLong("lastFetchedAt", 0L),
				lastCount = json.optInt("lastCount", 0),
				lastError = json.optString("lastError").takeIf { it.isNotBlank() && it != "null" },
			)
		}
	}
}

/**
 * Sources plus the handful of settings the app exposes. Stored in one preferences file so a
 * refresh worker and the UI always read the same values.
 */
class SourceStore(
	context: Context,
) {
	private val prefs = context.getSharedPreferences("kaser_nodes", Context.MODE_PRIVATE)

	fun sources(): List<NodeSource> {
		val raw = prefs.getString(KEY_SOURCES, null) ?: return defaultSources()
		val array = runCatching { JSONArray(raw) }.getOrNull() ?: return defaultSources()
		val list = ArrayList<NodeSource>(array.length())
		for (index in 0 until array.length()) {
			val item = array.optJSONObject(index) ?: continue
			NodeSource.fromJson(item)?.let(list::add)
		}
		return list
	}

	fun saveSources(sources: List<NodeSource>) {
		val array = JSONArray()
		sources.forEach { array.put(it.toJson()) }
		prefs.edit().putString(KEY_SOURCES, array.toString()).apply()
	}

	fun upsert(source: NodeSource) {
		val list = sources().toMutableList()
		val index = list.indexOfFirst { it.id == source.id }
		if (index >= 0) list[index] = source else list.add(source)
		saveSources(list)
	}

	fun remove(id: String) {
		saveSources(sources().filterNot { it.id == id })
	}

	var autoRefresh: Boolean
		get() = prefs.getBoolean(KEY_AUTO_REFRESH, true)
		set(value) = prefs.edit().putBoolean(KEY_AUTO_REFRESH, value).apply()

	var refreshHours: Int
		get() = prefs.getInt(KEY_REFRESH_HOURS, 24)
		set(value) = prefs.edit().putInt(KEY_REFRESH_HOURS, value.coerceIn(1, 168)).apply()

	/** True once the user has seen the third-party node notice, so it is shown only once. */
	var nodeNoticeSeen: Boolean
		get() = prefs.getBoolean(KEY_NODE_NOTICE, false)
		set(value) = prefs.edit().putBoolean(KEY_NODE_NOTICE, value).apply()

	var allowLan: Boolean
		get() = prefs.getBoolean(KEY_ALLOW_LAN, false)
		set(value) = prefs.edit().putBoolean(KEY_ALLOW_LAN, value).apply()

	var ipv6: Boolean
		get() = prefs.getBoolean(KEY_IPV6, false)
		set(value) = prefs.edit().putBoolean(KEY_IPV6, value).apply()

	/** How many configs are probed at the same time. */
	var testConcurrency: Int
		get() = prefs.getInt(KEY_TEST_CONCURRENCY, 200)
		set(value) = prefs.edit().putInt(KEY_TEST_CONCURRENCY, value.coerceIn(1, 2000)).apply()

	/** True once the user has been warned that a very high number can be rough. */
	var testConcurrencyWarned: Boolean
		get() = prefs.getBoolean(KEY_TEST_CONCURRENCY_WARNED, false)
		set(value) = prefs.edit().putBoolean(KEY_TEST_CONCURRENCY_WARNED, value).apply()

	var lastRefreshAt: Long
		get() = prefs.getLong(KEY_LAST_REFRESH, 0L)
		set(value) = prefs.edit().putLong(KEY_LAST_REFRESH, value).apply()

	var lastRefreshCount: Int
		get() = prefs.getInt(KEY_LAST_COUNT, 0)
		set(value) = prefs.edit().putInt(KEY_LAST_COUNT, value).apply()

	fun needsRefresh(now: Long = System.currentTimeMillis()): Boolean {
		if (!autoRefresh) return false
		val last = lastRefreshAt
		if (last <= 0L) return true
		return now - last >= refreshHours * 60L * 60L * 1000L
	}

	private fun defaultSources(): List<NodeSource> =
		listOf(
			NodeSource(
				id = DEFAULT_ID,
				label = "FastNodes top",
				url = "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/top.txt",
			),
		)

	companion object {
		const val DEFAULT_ID = "default-fastnodes-top"
		private const val KEY_SOURCES = "sources"
		private const val KEY_AUTO_REFRESH = "auto_refresh"
		private const val KEY_REFRESH_HOURS = "refresh_hours"
		private const val KEY_ALLOW_LAN = "allow_lan"
		private const val KEY_NODE_NOTICE = "node_notice_seen"
		private const val KEY_IPV6 = "ipv6"
		private const val KEY_TEST_CONCURRENCY = "test_concurrency"
		private const val KEY_TEST_CONCURRENCY_WARNED = "test_concurrency_warned"
		private const val KEY_LAST_REFRESH = "last_refresh"
		private const val KEY_LAST_COUNT = "last_count"
	}
}
