package rs.clash.android.data

import android.content.Context
import java.io.File

/**
 * Proxy groups read from the active profile while the VPN is off.
 *
 * Kaser Lab's panel flow writes a Clash config with one select group holding the panel's
 * servers, so the proxy tab can list them without a running core. Switching servers and
 * delay tests still need the core, so they stay disabled until the VPN connects.
 */
internal object OfflineProxies {
	private const val PREFS = "file_prefs"
	private const val KEY_ACTIVE_PROFILE = "profile_path"

	fun load(context: Context): List<ProxyInfo> {
		val path = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACTIVE_PROFILE, null)
		if (path.isNullOrBlank()) return emptyList()
		val text = runCatching { File(path).takeIf { it.isFile }?.readText() }.getOrNull()
		return text?.let(::parse).orEmpty()
	}

	fun parse(text: String): List<ProxyInfo> {
		val groups = mutableListOf<ProxyInfo>()
		var name: String? = null
		var members = mutableListOf<String>()
		var inGroups = false
		var inMembers = false
		var memberIndent = 0

		fun flush() {
			val group = name
			if (group != null && members.isNotEmpty()) {
				groups += ProxyInfo(name = group, proxyType = "Selector", all = members.toList(), now = members.first())
			}
			name = null
			members = mutableListOf()
			inMembers = false
		}

		for (line in text.lineSequence()) {
			if (line.isBlank() || line.trimStart().startsWith("#")) continue
			val indent = line.length - line.trimStart().length
			val body = line.trim()
			if (indent == 0) {
				flush()
				inGroups = body.startsWith("proxy-groups:")
				continue
			}
			if (!inGroups) continue
			when {
				body.startsWith("- name:") -> {
					flush()
					name = unquote(body.removePrefix("- name:"))
				}
				body.startsWith("name:") -> if (name == null) name = unquote(body.removePrefix("name:"))
				body.startsWith("proxies:") -> {
					inMembers = true
					memberIndent = indent
					val inline = body.removePrefix("proxies:").trim()
					if (inline.startsWith("[")) {
						members += inline.removePrefix("[").removeSuffix("]").split(',').map(::unquote).filter { it.isNotEmpty() }
					}
				}
				inMembers && body.startsWith("- ") && indent > memberIndent -> {
					unquote(body.removePrefix("- ")).takeIf { it.isNotEmpty() }?.let { members += it }
				}
				inMembers && indent <= memberIndent -> inMembers = false
			}
		}
		flush()
		return groups
	}

	private fun unquote(value: String): String = value.trim().trim('"', '\'').trim()
}
