package com.kaser.nodes.config

import java.io.ByteArrayOutputStream

/** Protocol families Kaser Nodes groups the catalogue by. */
enum class Protocol(
	val label: String,
	val order: Int,
) {
	VLESS("VLESS", 0),
	VMESS("VMess", 1),
	TROJAN("Trojan", 2),
	SHADOWSOCKS("Shadowsocks", 3),
	HYSTERIA2("Hysteria2", 4),
	TUIC("TUIC", 5),
	OTHER("Other", 6),
	;

	val connectable: Boolean get() = this != OTHER

	companion object {
		fun fromScheme(scheme: String): Protocol =
			when (scheme.lowercase()) {
				"vless" -> VLESS
				"vmess" -> VMESS
				"trojan" -> TROJAN
				"ss" -> SHADOWSOCKS
				"hysteria2", "hy2" -> HYSTERIA2
				"tuic" -> TUIC
				else -> OTHER
			}
	}
}

/**
 * One config line from a source feed.
 *
 * [uri] is the line exactly as the source published it, so copy and share hand over
 * what the operator wrote. [clash] is the engine entry for that line; it is empty for
 * protocols this build cannot run, which keeps them visible and copyable but out of
 * connect and test.
 */
data class ProxyNode(
	val protocol: Protocol,
	val name: String,
	val server: String,
	val port: Int,
	val uri: String,
	val clash: LinkedHashMap<String, Any> = LinkedHashMap(),
) {
	val connectable: Boolean get() = clash.isNotEmpty()

	val endpoint: String
		get() = if (server.contains(':')) "[$server]:$port" else "$server:$port"
}

data class ParseOutcome(
	val nodes: List<ProxyNode>,
	val skipped: Int,
	val duplicates: Int,
) {
	val counts: Map<Protocol, Int>
		get() = nodes.groupingBy { it.protocol }.eachCount()
}

object ProxyUriParser {
	private const val MAX_NAME = 120

	fun parseAll(
		lines: List<String>,
		dedupe: Boolean = true,
	): ParseOutcome {
		val nodes = ArrayList<ProxyNode>(lines.size)
		val seenUris = HashSet<String>(lines.size)
		var skipped = 0
		var duplicates = 0
		for (raw in lines) {
			val line = raw.trim()
			if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) {
				if (line.isEmpty()) continue
				skipped++
				continue
			}
			if (dedupe && !seenUris.add(line)) {
				duplicates++
				continue
			}
			val node = parseLine(line)
			if (node == null) {
				skipped++
			} else {
				nodes.add(node)
			}
		}
		return ParseOutcome(nodes, skipped, duplicates)
	}

	fun parseLine(raw: String): ProxyNode? {
		val line = raw.trim()
		val schemeEnd = line.indexOf("://")
		if (schemeEnd <= 0) return null
		val scheme = line.substring(0, schemeEnd).lowercase()
		val protocol = Protocol.fromScheme(scheme)
		val body = line.substring(schemeEnd + 3)
		return try {
			when (protocol) {
				Protocol.VMESS -> parseVmess(line, body)
				Protocol.SHADOWSOCKS -> parseShadowsocks(line, body)
				Protocol.OTHER -> parseOther(line, body)
				else -> parseStandard(protocol, line, body)
			}
		} catch (_: Exception) {
			null
		}
	}

	// ---------------------------------------------------------------- standard forms

	/** vless / trojan / hysteria2 / tuic: scheme://userinfo@host:port?query#name */
	private fun parseStandard(
		protocol: Protocol,
		line: String,
		body: String,
	): ProxyNode? {
		val split = splitUrl(body)
		val userinfo = split.userinfo ?: return null
		val host = split.host ?: return null
		val port = split.port ?: defaultPort(protocol) ?: return null
		if (host.isEmpty() || port !in 1..65535) return null
		val q = split.query
		val name = cleanName(split.fragment) ?: "${protocol.label} $host:$port"

		val clash = LinkedHashMap<String, Any>()
		when (protocol) {
			Protocol.VLESS -> {
				if (userinfo.isEmpty()) return null
				clash["name"] = name
				clash["type"] = "vless"
				clash["server"] = host
				clash["port"] = port
				clash["uuid"] = userinfo
				clash["udp"] = true
				q["flow"]?.takeIf { it.isNotEmpty() }?.let { clash["flow"] = it }
				val security = q["security"]?.lowercase().orEmpty()
				val tls = security == "tls" || security == "reality" || security == "xtls"
				val sni = firstNonEmpty(q["sni"], q["peer"], q["host"])
				if (tls) {
					clash["tls"] = true
					if (sni != null) clash["servername"] = sni
					if (isTruthy(q["allowInsecure"]) || isTruthy(q["insecure"])) clash["skip-cert-verify"] = true
					alpn(q)?.let { clash["alpn"] = it }
					firstNonEmpty(q["fp"], q["fingerprint"])?.let { clash["client-fingerprint"] = it }
				}
				if (security == "reality") {
					val pbk = q["pbk"] ?: q["public-key"]
					if (pbk.isNullOrEmpty()) return null
					val reality = LinkedHashMap<String, Any>()
					reality["public-key"] = pbk
					q["sid"]?.let { reality["short-id"] = it }
					clash["reality-opts"] = reality
				}
				applyTransport(clash, q)
			}
			Protocol.TROJAN -> {
				if (userinfo.isEmpty()) return null
				clash["name"] = name
				clash["type"] = "trojan"
				clash["server"] = host
				clash["port"] = port
				clash["password"] = userinfo
				clash["udp"] = true
				firstNonEmpty(q["sni"], q["peer"], q["host"])?.let { clash["sni"] = it }
				if (isTruthy(q["allowInsecure"]) || isTruthy(q["insecure"])) clash["skip-cert-verify"] = true
				alpn(q)?.let { clash["alpn"] = it }
				firstNonEmpty(q["fp"], q["fingerprint"])?.let { clash["client-fingerprint"] = it }
				applyTransport(clash, q)
			}
			Protocol.HYSTERIA2 -> {
				clash["name"] = name
				clash["type"] = "hysteria2"
				clash["server"] = host
				clash["port"] = port
				val password = split.password?.let { "$userinfo:$it" } ?: userinfo
				if (password.isEmpty()) return null
				clash["password"] = password
				firstNonEmpty(q["sni"], q["peer"])?.let { clash["sni"] = it }
				if (isTruthy(q["allowInsecure"]) || isTruthy(q["insecure"])) clash["skip-cert-verify"] = true
				alpn(q)?.let { clash["alpn"] = it }
				q["obfs"]?.takeIf { it.isNotEmpty() }?.let {
					clash["obfs"] = it
					clash["obfs-password"] = q["obfs-password"] ?: ""
				}
			}
			Protocol.TUIC -> {
				clash["name"] = name
				clash["type"] = "tuic"
				clash["server"] = host
				clash["port"] = port
				clash["uuid"] = userinfo
				clash["password"] = split.password.orEmpty()
				clash["udp"] = true
				firstNonEmpty(q["sni"], q["peer"])?.let { clash["sni"] = it }
				if (isTruthy(q["allowInsecure"]) || isTruthy(q["insecure"])) clash["skip-cert-verify"] = true
				alpn(q)?.let { clash["alpn"] = it }
				q["congestion_control"]?.takeIf { it.isNotEmpty() }?.let { clash["congestion-controller"] = it }
				q["udp_relay_mode"]?.takeIf { it.isNotEmpty() }?.let { clash["udp-relay-mode"] = it }
			}
			else -> return null
		}
		return ProxyNode(protocol, name, host, port, line, clash)
	}

	// ---------------------------------------------------------------------- shadowsocks

	/** ss:// SIP002: base64(method:password)@host:port?plugin=...#name, or the older whole-payload form. */
	private fun parseShadowsocks(
		line: String,
		body: String,
	): ProxyNode? {
		val split = splitUrl(body, keepUserinfoEncoded = true)
		var credentials: String? = null
		var host = split.host
		var port = split.port
		if (split.userinfo != null && host != null && port != null) {
			// SIP002 plain form carries the method and password in the URL itself, both
			// percent-encoded; the base64 form carries one opaque userinfo token.
			credentials =
				if (split.password != null) {
					percentDecode(split.userinfo) + ":" + percentDecode(split.password)
				} else {
					decodeUserinfo(split.userinfo)
				}
		} else {
			// Legacy: ss://base64(method:password@host:port)
			val decoded = base64ToString(body.substringBefore('#').substringBefore('?')) ?: return null
			val at = decoded.lastIndexOf('@')
			if (at <= 0) return null
			credentials = decoded.substring(0, at)
			val hostPort = decoded.substring(at + 1)
			val colon = hostPort.lastIndexOf(':')
			if (colon <= 0) return null
			host = hostPort.substring(0, colon).trim('[', ']')
			port = hostPort.substring(colon + 1).trimEnd('/').toIntOrNull()
		}
		if (credentials == null || host == null || port == null) return null
		if (host.isEmpty() || port !in 1..65535) return null
		val method = credentials.substringBefore(':').trim()
		val password = credentials.substringAfter(':', "")
		if (method.isEmpty() || password.isEmpty()) return null
		if (method.equals("null", true) || method.equals("nil", true)) return null
		val name = cleanName(split.fragment) ?: "Shadowsocks $host:$port"

		val clash = LinkedHashMap<String, Any>()
		clash["name"] = name
		clash["type"] = "ss"
		clash["server"] = host
		clash["port"] = port
		clash["cipher"] = method
		clash["password"] = password
		clash["udp"] = true
		val plugin = split.query["plugin"]
		if (!plugin.isNullOrEmpty()) {
			val parts = plugin.split(';')
			val opts =
				parts
					.drop(1)
					.filter { it.contains('=') }
					.associate { it.substringBefore('=') to it.substringAfter('=') }
			val head = parts.first().lowercase()
			if (head.contains("obfs")) {
				clash["plugin"] = "obfs"
				clash["plugin-opts"] =
					linkedMapOf<String, Any>(
						"mode" to (opts["obfs"] ?: "http"),
						"host" to (opts["obfs-host"] ?: ""),
					)
			} else if (head.contains("v2ray")) {
				clash["plugin"] = "v2ray-plugin"
				clash["plugin-opts"] =
					linkedMapOf<String, Any>(
						"mode" to "websocket",
						"tls" to parts.any { it.equals("tls", ignoreCase = true) },
						"host" to (opts["host"] ?: ""),
						"path" to (opts["path"] ?: "/"),
					)
			}
		}
		return ProxyNode(Protocol.SHADOWSOCKS, name, host, port, line, clash)
	}

	// ----------------------------------------------------------------------------- vmess

	/** vmess://base64(json). Payloads are per-config, not whole-file blobs. */
	private fun parseVmess(
		line: String,
		body: String,
	): ProxyNode? {
		val payload = base64ToString(body.trim()) ?: return null
		val json = MiniJson.parseObject(payload) ?: return null
		val host = json["add"]?.trim()
		val port = json["port"]?.trim()?.toIntOrNull()
		val uuid = json["id"]?.trim()
		if (host.isNullOrEmpty() || port == null || port !in 1..65535 || uuid.isNullOrEmpty()) return null
		val name = cleanName(json["ps"]) ?: "VMess $host:$port"
		val network = json["net"]?.lowercase().orEmpty().ifEmpty { "tcp" }
		val tlsMode = json["tls"]?.lowercase().orEmpty()
		val sni = firstNonEmpty(json["sni"], json["host"])

		val clash = LinkedHashMap<String, Any>()
		clash["name"] = name
		clash["type"] = "vmess"
		clash["server"] = host
		clash["port"] = port
		clash["uuid"] = uuid
		val alterId = json["aid"]?.trim()?.toIntOrNull() ?: json["alterId"]?.trim()?.toIntOrNull() ?: 0
		clash["alterId"] = alterId
		val cipher = json["scy"]?.trim().orEmpty().ifEmpty { json["security"]?.trim().orEmpty() }
		clash["cipher"] = if (cipher.isEmpty() || cipher.equals("auto", true)) "auto" else cipher
		clash["udp"] = true
		if (tlsMode == "tls" || tlsMode == "reality" || tlsMode == "xtls") {
			clash["tls"] = true
			if (sni != null) clash["servername"] = sni
			if (json["allowInsecure"] == "1" || json["allowInsecure"] == "true") clash["skip-cert-verify"] = true
			json["alpn"]?.takeIf { it.isNotBlank() }?.let { clash["alpn"] = it.split(',').map(String::trim).filter(String::isNotEmpty) }
			firstNonEmpty(json["fp"])?.let { clash["client-fingerprint"] = it }
		}
		when (network) {
			"ws" -> {
				clash["network"] = "ws"
				val path = json["path"]?.takeIf { it.isNotBlank() } ?: "/"
				val headerHost = json["host"]?.takeIf { it.isNotBlank() }
				clash["ws-opts"] =
					linkedMapOf<String, Any>(
						"path" to path,
						"headers" to (if (headerHost != null) linkedMapOf("Host" to headerHost) else linkedMapOf<String, Any>()),
					)
			}
			"grpc" -> {
				clash["network"] = "grpc"
				clash["grpc-opts"] = linkedMapOf<String, Any>("grpc-service-name" to (json["path"] ?: ""))
			}
			"h2", "http" -> {
				clash["network"] = "h2"
				clash["h2-opts"] =
					linkedMapOf<String, Any>(
						"host" to (json["host"]?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList<String>()),
						"path" to (json["path"]?.takeIf { it.isNotBlank() } ?: "/"),
					)
			}
			"tcp" -> Unit
			else -> Unit
		}
		return ProxyNode(Protocol.VMESS, name, host, port, line, clash)
	}

	// ---------------------------------------------------------------------------- others

	private fun parseOther(
		line: String,
		body: String,
	): ProxyNode? {
		val split = splitUrl(body)
		val host = split.host ?: return null
		val port = split.port ?: return null
		if (port !in 1..65535) return null
		val scheme = line.substringBefore("://").lowercase()
		val name = cleanName(split.fragment) ?: "${scheme.uppercase()} $host:$port"
		return ProxyNode(Protocol.OTHER, name, host, port, line)
	}

	// --------------------------------------------------------------------------- helpers

	private fun applyTransport(
		clash: LinkedHashMap<String, Any>,
		q: Map<String, String>,
	) {
		when (q["type"]?.lowercase()) {
			"ws" -> {
				clash["network"] = "ws"
				val headerHost = q["host"]?.takeIf { it.isNotEmpty() }
				clash["ws-opts"] =
					linkedMapOf<String, Any>(
						"path" to (q["path"]?.takeIf { it.isNotEmpty() } ?: "/"),
						"headers" to (if (headerHost != null) linkedMapOf("Host" to headerHost) else linkedMapOf<String, Any>()),
					)
			}
			"grpc" -> {
				clash["network"] = "grpc"
				clash["grpc-opts"] = linkedMapOf<String, Any>("grpc-service-name" to (q["serviceName"] ?: ""))
			}
			"h2", "http" -> {
				clash["network"] = "h2"
				clash["h2-opts"] =
					linkedMapOf<String, Any>(
						"host" to (q["host"]?.takeIf { it.isNotEmpty() }?.let { listOf(it) } ?: emptyList<String>()),
						"path" to (q["path"]?.takeIf { it.isNotEmpty() } ?: "/"),
					)
			}
			"httpupgrade" -> {
				clash["network"] = "ws"
				clash["ws-opts"] =
					linkedMapOf<String, Any>(
						"path" to (q["path"]?.takeIf { it.isNotEmpty() } ?: "/"),
						"headers" to (q["host"]?.takeIf { it.isNotEmpty() }?.let { linkedMapOf<String, Any>("Host" to it) } ?: linkedMapOf<String, Any>()),
					)
			}
			else -> Unit
		}
	}

	private fun defaultPort(protocol: Protocol): Int? =
		when (protocol) {
			Protocol.TROJAN, Protocol.VLESS, Protocol.HYSTERIA2, Protocol.TUIC -> 443
			else -> null
		}

	private fun alpn(q: Map<String, String>): List<String>? =
		q["alpn"]
			?.split(',')
			?.map(String::trim)
			?.filter(String::isNotEmpty)
			?.takeIf { it.isNotEmpty() }

	private fun isTruthy(value: String?): Boolean = value == "1" || value.equals("true", true)

	private fun firstNonEmpty(vararg values: String?): String? =
		values.firstOrNull { !it.isNullOrBlank() }?.trim()

	internal fun cleanName(raw: String?): String? {
		if (raw == null) return null
		val decoded = percentDecode(raw).replace(Regex("\\s+"), " ").trim()
		if (decoded.isEmpty()) return null
		return if (decoded.length > MAX_NAME) decoded.take(MAX_NAME).trim() else decoded
	}

	internal fun percentDecode(value: String): String {
		if (!value.contains('%') && !value.contains('+')) return value
		val out = ByteArrayOutputStream(value.length)
		var i = 0
		while (i < value.length) {
			val c = value[i]
			if (c == '%' && i + 2 < value.length) {
				val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
				if (hex != null) {
					out.write(hex)
					i += 3
					continue
				}
			}
			if (c == '+') {
				out.write(' '.code)
			} else {
				val bytes = c.toString().toByteArray(Charsets.UTF_8)
				out.write(bytes, 0, bytes.size)
			}
			i++
		}
		return String(out.toByteArray(), Charsets.UTF_8)
	}

	internal fun base64ToString(value: String): String? {
		val bytes = base64Decode(value) ?: return null
		val text = String(bytes, Charsets.UTF_8).trim()
		return text.ifEmpty { null }
	}

	internal fun base64Decode(value: String): ByteArray? {
		val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
		val cleaned = value.trim().replace('-', '+').replace('_', '/')
		val out = ByteArrayOutputStream(cleaned.length * 3 / 4)
		var buffer = 0
		var bits = 0
		var count = 0
		for (ch in cleaned) {
			if (ch == '=') break
			if (ch == '\n' || ch == '\r' || ch == ' ' || ch == '\t') continue
			val index = alphabet.indexOf(ch)
			if (index < 0) return null
			buffer = (buffer shl 6) or index
			bits += 6
			if (bits >= 8) {
				bits -= 8
				out.write((buffer shr bits) and 0xFF)
				count++
			}
		}
		if (count == 0) return null
		return out.toByteArray()
	}

	private fun decodeUserinfo(value: String): String? {
		val plain = percentDecode(value)
		if (plain.contains(':')) return plain
		return base64ToString(value) ?: plain
	}

	private class SplitUrl(
		val userinfo: String?,
		val password: String?,
		val host: String?,
		val port: Int?,
		val query: Map<String, String>,
		val fragment: String?,
	)

	/**
	 * Splits `userinfo@host:port?query#fragment` without trusting any of the parts.
	 * Tolerates the stray `/` and `/?` shapes several feeds publish.
	 */
	private fun splitUrl(
		body: String,
		keepUserinfoEncoded: Boolean = false,
	): SplitUrl {
		var rest = body
		var fragment: String? = null
		val hash = rest.indexOf('#')
		if (hash >= 0) {
			fragment = rest.substring(hash + 1)
			rest = rest.substring(0, hash)
		}
		var query = emptyMap<String, String>()
		val question = rest.indexOf('?')
		if (question >= 0) {
			query = parseQuery(rest.substring(question + 1))
			rest = rest.substring(0, question)
		}
		rest = rest.trimEnd('/')
		var userinfo: String? = null
		var password: String? = null
		val at = rest.lastIndexOf('@')
		if (at >= 0) {
			val ui = rest.substring(0, at)
			rest = rest.substring(at + 1)
			val colon = ui.indexOf(':')
			if (colon > 0) {
				userinfo = if (keepUserinfoEncoded) ui.substring(0, colon) else percentDecode(ui.substring(0, colon))
				password = if (keepUserinfoEncoded) ui.substring(colon + 1) else percentDecode(ui.substring(colon + 1))
			} else {
				userinfo = if (keepUserinfoEncoded) ui else percentDecode(ui)
			}
		}
		var host: String? = null
		var port: Int? = null
		if (rest.startsWith("[")) {
			val close = rest.indexOf(']')
			if (close > 0) {
				host = rest.substring(1, close)
				val after = rest.substring(close + 1)
				if (after.startsWith(":")) port = after.substring(1).toIntOrNull()
			}
		} else {
			val colon = rest.lastIndexOf(':')
			if (colon > 0) {
				host = rest.substring(0, colon)
				port = rest.substring(colon + 1).toIntOrNull()
			} else if (rest.isNotEmpty()) {
				host = rest
			}
		}
		host = host?.trim()?.trim('[', ']')?.takeIf { it.isNotEmpty() }
		return SplitUrl(userinfo, password, host, port, query, fragment)
	}

	private fun parseQuery(raw: String): Map<String, String> {
		val result = LinkedHashMap<String, String>()
		for (pair in raw.split('&')) {
			if (pair.isEmpty()) continue
			val key = percentDecode(pair.substringBefore('=')).trim()
			if (key.isEmpty()) continue
			val value = if (pair.contains('=')) percentDecode(pair.substringAfter('=')) else ""
			result.putIfAbsent(key, value)
		}
		return result
	}
}

/**
 * Minimal flat JSON reader for VMess payloads: string, number, boolean values only.
 * Keeps the parser free of Android types so it runs as a plain JVM unit test.
 */
internal object MiniJson {
	fun parseObject(text: String): Map<String, String>? {
		val map = LinkedHashMap<String, String>()
		var i = skipSpace(text, 0)
		if (i >= text.length || text[i] != '{') return null
		i++
		while (i < text.length) {
			i = skipSpace(text, i)
			if (i >= text.length) return null
			if (text[i] == '}') return map
			if (text[i] == ',') {
				i++
				continue
			}
			val keyResult = readString(text, i) ?: return null
			val key = keyResult.first
			i = skipSpace(text, keyResult.second)
			if (i >= text.length || text[i] != ':') return null
			i = skipSpace(text, i + 1)
			if (i >= text.length) return null
			when (text[i]) {
				'"' -> {
					val valueResult = readString(text, i) ?: return null
					map[key] = valueResult.first
					i = valueResult.second
				}
				'{', '[' -> {
					i = skipNested(text, i) ?: return null
				}
				else -> {
					val start = i
					while (i < text.length && text[i] != ',' && text[i] != '}') i++
					map[key] = text.substring(start, i).trim()
				}
			}
		}
		return map
	}

	private fun skipSpace(
		text: String,
		from: Int,
	): Int {
		var i = from
		while (i < text.length && text[i].isWhitespace()) i++
		return i
	}

	private fun skipNested(
		text: String,
		from: Int,
	): Int? {
		var depth = 0
		var i = from
		var inString = false
		while (i < text.length) {
			val c = text[i]
			when {
				inString && c == '\\' -> i++
				c == '"' -> inString = !inString
				!inString && (c == '{' || c == '[') -> depth++
				!inString && (c == '}' || c == ']') -> {
					depth--
					if (depth == 0) return i + 1
				}
			}
			i++
		}
		return null
	}

	private fun readString(
		text: String,
		from: Int,
	): Pair<String, Int>? {
		if (from >= text.length || text[from] != '"') return null
		val sb = StringBuilder()
		var i = from + 1
		while (i < text.length) {
			val c = text[i]
			when {
				c == '\\' && i + 1 < text.length -> {
					when (val esc = text[i + 1]) {
						'u' -> {
							if (i + 5 < text.length) {
								val hex = text.substring(i + 2, i + 6).toIntOrNull(16)
								if (hex != null) sb.append(hex.toChar())
								i += 6
								continue
							}
							return null
						}
						'n' -> sb.append('\n')
						'r' -> sb.append('\r')
						't' -> sb.append('\t')
						'b' -> sb.append('\b')
						'f' -> sb.append('\u000C')
						else -> sb.append(esc)
					}
					i += 2
				}
				c == '"' -> return sb.toString() to i + 1
				else -> {
					sb.append(c)
					i++
				}
			}
		}
		return null
	}
}
