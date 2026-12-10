package rs.clash.android.nodes.data

import android.content.Context

/**
 * Keeps the last ping and speed per config, with the moment it was measured, so reopening a list
 * shows what was already measured and how old it is instead of measuring everything again.
 */
class ResultStore(context: Context) {
	data class Cached(val pingMs: Int?, val speedMbps: Double?, val at: Long)

	private val prefs = context.applicationContext.getSharedPreferences("node_results", Context.MODE_PRIVATE)

	fun get(uri: String): Cached? {
		val raw = prefs.getString(key(uri), null) ?: return null
		val parts = raw.split('|')
		if (parts.size < 3) return null
		val ping = parts[0].toIntOrNull()?.takeIf { it > 0 }
		val speed = parts[1].toDoubleOrNull()?.takeIf { it > 0.0 }
		val at = parts[2].toLongOrNull() ?: 0L
		// An entry with no numbers is a config that was tried and did not answer; it is still a
		// result, so the row says "no reply" instead of "not tested".
		return Cached(ping, speed, at)
	}

	/**
	 * Stores a fresh number, keeping the other one from the previous run when this run had none.
	 * A [pingMs] of -1 records that the config was tried and did not answer.
	 */
	fun put(
		uri: String,
		pingMs: Int? = null,
		speedMbps: Double? = null,
		at: Long = System.currentTimeMillis(),
	) {
		val old = get(uri)
		val ping = pingMs ?: old?.pingMs
		val speed = speedMbps ?: old?.speedMbps
		if (ping == null && speed == null && pingMs == null) return
		prefs.edit().putString(key(uri), "${ping ?: -1}|${speed ?: -1.0}|$at").apply()
	}

	/** The quickest configs measured in the last couple of hours, fastest first. */
	fun fastest(count: Int, withinMs: Long = 2 * 60 * 60 * 1000L): List<String> {
		val now = System.currentTimeMillis()
		return prefs.all.entries
			.mapNotNull { (k, v) ->
				val parts = (v as? String)?.split('|') ?: return@mapNotNull null
				val ping = parts.getOrNull(0)?.toIntOrNull() ?: -1
				val at = parts.getOrNull(2)?.toLongOrNull() ?: 0L
				if (ping <= 0 || now - at > withinMs) return@mapNotNull null
				val uri = k.removePrefix("u:")
				uri to ping
			}.sortedBy { it.second }
			.take(count)
			.map { it.first }
	}

	private fun key(uri: String) = "u:$uri"

	/** Drops the oldest measurements once the store grows past [keep]. */
	fun prune(keep: Int = 6000) {
		val all = prefs.all
		if (all.size <= keep) return
		val aged =
			all.entries
				.map { (k, v) -> k to ((v as? String)?.split('|')?.getOrNull(2)?.toLongOrNull() ?: 0L) }
				.sortedBy { it.second }
		val editor = prefs.edit()
		aged.take(all.size - keep).forEach { editor.remove(it.first) }
		editor.apply()
	}
}
