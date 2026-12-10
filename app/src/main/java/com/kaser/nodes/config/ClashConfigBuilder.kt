package com.kaser.nodes.config

/** Builds the engine config file for the app from parsed nodes. Pure Kotlin, unit tested. */
object ClashConfigBuilder {
	const val DEFAULT_GROUP = "Kaser Nodes"
	const val MIXED_PORT = 7890

	data class Options(
		val mixedPort: Int = MIXED_PORT,
		val allowLan: Boolean = false,
		val ipv6: Boolean = false,
		val groupName: String = DEFAULT_GROUP,
		val logLevel: String = "warning",
		/**
		 * Leave name resolution to the phone. The test engine dials hundreds of configs at once and
		 * must not queue their server names behind a tunnel or behind a resolver the network blocks.
		 */
		val systemDns: Boolean = false,
	)

	/** Result carries the YAML plus the names the engine will know each node by. */
	data class Built(
		val yaml: String,
		val names: List<String>,
	)

	/**
	 * One config file for the whole list, in a single select group, so the test action can
	 * ask the engine for each node's delay by name and connect can switch between them.
	 */
	fun build(
		nodes: List<ProxyNode>,
		options: Options = Options(),
	): Built {
		val usable = nodes.filter { it.connectable }
		val names = uniqueNames(usable)
		val sb = StringBuilder(4096)
		sb.append("mixed-port: ").append(options.mixedPort).append('\n')
		sb.append("allow-lan: ").append(options.allowLan).append('\n')
		sb.append("mode: rule\n")
		sb.append("log-level: ").append(options.logLevel).append('\n')
		sb.append("ipv6: ").append(options.ipv6).append('\n')
		if (options.systemDns) {
			sb.append("dns:\n")
			sb.append("  enable: false\n")
		} else {
			sb.append("dns:\n")
			sb.append("  enable: true\n")
			sb.append("  ipv6: ").append(options.ipv6).append('\n')
			sb.append("  nameserver:\n    - 1.1.1.1\n    - 8.8.8.8\n")
		}
		sb.append("proxies:\n")
		if (usable.isEmpty()) {
			sb.append("  []\n")
		}
		usable.forEachIndexed { index, node ->
			val entry = LinkedHashMap(node.clash)
			entry["name"] = names[index]
			emitMap(entry, 2, sb, firstPrefix = "  - ")
		}
		sb.append("proxy-groups:\n")
		sb.append("  - name: ").append(quote(options.groupName)).append('\n')
		sb.append("    type: select\n")
		sb.append("    proxies:\n")
		for (name in names) {
			sb.append("      - ").append(quote(name)).append('\n')
		}
		sb.append("rules:\n")
		sb.append("  - MATCH,").append(options.groupName).append('\n')
		return Built(sb.toString(), names)
	}

	/** Config for one node: the tunnel carries that node and nothing else. */
	fun buildSingle(
		node: ProxyNode,
		options: Options = Options(),
	): Built = build(listOf(node), options)

	/** Engine-safe unique names; duplicates get a numeric suffix. */
	internal fun uniqueNames(nodes: List<ProxyNode>): List<String> {
		val seen = HashMap<String, Int>(nodes.size)
		return nodes.map { node ->
			val base = node.name.ifBlank { "${node.protocol.label} ${node.endpoint}" }
			val count = seen[base]
			if (count == null) {
				seen[base] = 1
				base
			} else {
				var next = count + 1
				var candidate = "$base ($next)"
				while (seen.containsKey(candidate)) {
					next++
					candidate = "$base ($next)"
				}
				seen[base] = next
				seen[candidate] = 1
				candidate
			}
		}
	}

	internal fun quote(value: String): String {
		val sb = StringBuilder(value.length + 2)
		sb.append('"')
		for (c in value) {
			when (c) {
				'"' -> sb.append("\\\"")
				'\\' -> sb.append("\\\\")
				'\n' -> sb.append("\\n")
				'\r' -> sb.append("\\r")
				'\t' -> sb.append("\\t")
				else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
			}
		}
		sb.append('"')
		return sb.toString()
	}

	@Suppress("UNCHECKED_CAST")
	internal fun emitMap(
		map: Map<String, Any>,
		indent: Int,
		sb: StringBuilder,
		firstPrefix: String? = null,
	) {
		val pad = "  ".repeat(indent)
		var first = true
		for ((key, value) in map) {
			val prefix = if (first && firstPrefix != null) firstPrefix else pad
			first = false
			when (value) {
				is Map<*, *> -> {
					val nested = value as Map<String, Any>
					if (nested.isEmpty()) {
						sb.append(prefix).append(key).append(": {}\n")
					} else {
						sb.append(prefix).append(key).append(":\n")
						emitMap(nested, indent + 1, sb)
					}
				}
				is List<*> -> {
					if (value.isEmpty()) {
						sb.append(prefix).append(key).append(": []\n")
					} else {
						sb.append(prefix).append(key).append(": [").append(value.joinToString(", ") { quote(it?.toString() ?: "") }).append("]\n")
					}
				}
				is Boolean, is Int, is Long -> sb.append(prefix).append(key).append(": ").append(value).append('\n')
				else -> sb.append(prefix).append(key).append(": ").append(quote(value.toString())).append('\n')
			}
		}
	}
}
