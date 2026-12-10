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
	private val favPrefs = context.getSharedPreferences("favourites", Context.MODE_PRIVATE)

	/**
	 * One card on the Nodes screen: a protocol plus the transport and security its lines declare,
	 * and how many configs are in it. Tapping the card opens exactly those configs.
	 */
	data class GroupSummary(
		val protocol: Protocol,
		val transport: String,
		val security: String,
		val count: Int,
	) {
		val facet: String get() = "$transport · $security"
	}

	data class CountryCount(
		val country: String,
		val count: Int,
	)

	/**
	 * The downloaded feeds as lines per protocol, with the transport, security and country of every
	 * line read once and cached, so grouping, filtering and searching never re-parse a URI.
	 */
	data class Catalog(
		val byProtocol: Map<Protocol, List<String>>,
		val fetchedAt: Long,
		val sources: Int,
	) {
		private val facetCache = HashMap<Protocol, List<String>>()
		private val countryCache = HashMap<Protocol, List<String>>()

		val total: Int get() = byProtocol.values.sumOf { it.size }

		fun count(protocol: Protocol): Int = byProtocol[protocol]?.size ?: 0

		private fun facetsOf(protocol: Protocol): List<String> =
			facetCache.getOrPut(protocol) { byProtocol[protocol].orEmpty().map { facetOf(it) } }

		private fun countriesOf(protocol: Protocol): List<String> =
			countryCache.getOrPut(protocol) { byProtocol[protocol].orEmpty().map { countryOf(it) } }

		/** One card per protocol plus transport and security, optionally inside one country. */
		fun groups(country: String? = null): List<GroupSummary> {
			val out = ArrayList<GroupSummary>(24)
			for (protocol in Protocol.entries) {
				val facets = facetsOf(protocol)
				if (facets.isEmpty()) continue
				val countries = if (country == null) null else countriesOf(protocol)
				val counts = HashMap<String, Int>(8)
				for (i in facets.indices) {
					if (countries != null && countries[i] != country) continue
					counts[facets[i]] = (counts[facets[i]] ?: 0) + 1
				}
				for ((key, n) in counts) {
					val parts = key.split(" · ")
					out.add(GroupSummary(protocol, parts.firstOrNull() ?: "TCP", parts.getOrNull(1) ?: "None", n))
				}
			}
			return out.sortedWith(compareBy({ it.protocol.order }, { -it.count }))
		}

		/** How many configs each country has, biggest first, Unknown last. */
		fun countryCounts(
			protocol: Protocol? = null,
			transport: String? = null,
			security: String? = null,
		): List<CountryCount> {
			val counts = HashMap<String, Int>(32)
			val protocols = if (protocol == null) Protocol.entries.toList() else listOf(protocol)
			val wanted = if (transport != null && security != null) "$transport · $security" else null
			for (p in protocols) {
				val countries = countriesOf(p)
				if (countries.isEmpty()) continue
				val facets = if (wanted != null) facetsOf(p) else null
				for (i in countries.indices) {
					if (facets != null && facets[i] != wanted) continue
					val c = countries[i]
					counts[c] = (counts[c] ?: 0) + 1
				}
			}
			return counts.entries
				.map { CountryCount(it.key, it.value) }
				.sortedWith(compareBy({ it.country == CountryNames.UNKNOWN }, { -it.count }))
		}

		/** The lines of one card: a protocol with exactly this transport, security and country. */
		fun lines(
			protocol: Protocol,
			transport: String,
			security: String,
			country: String? = null,
		): List<String> {
			val all = byProtocol[protocol].orEmpty()
			if (all.isEmpty()) return emptyList()
			val facets = facetsOf(protocol)
			val countries = if (country == null) null else countriesOf(protocol)
			val wanted = "$transport · $security"
			val out = ArrayList<String>(256)
			for (i in all.indices) {
				if (facets[i] != wanted) continue
				if (countries != null && countries[i] != country) continue
				out.add(all[i])
			}
			return out
		}

		/** Lines whose text matches [query], across every protocol, in catalogue order. */
		fun search(
			query: String,
			country: String? = null,
			offset: Int = 0,
			limit: Int = 200,
		): List<String> {
			val needle = query.trim().lowercase()
			if (needle.isEmpty()) return emptyList()
			val out = ArrayList<String>(limit)
			var skipped = 0
			for (protocol in Protocol.entries) {
				val lines = byProtocol[protocol].orEmpty()
				val countries = if (country == null) null else countriesOf(protocol)
				for (i in lines.indices) {
					if (countries != null && countries[i] != country) continue
					if (!lines[i].lowercase().contains(needle)) continue
					if (skipped < offset) {
						skipped++
						continue
					}
					out.add(lines[i])
					if (out.size >= limit) return out
				}
			}
			return out
		}

		/**
		 * Transport and security as the feed spells them, read straight out of the URI text so a
		 * 170k-line feed costs one scan of its text instead of 170k parsed proxies.
		 */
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

		/** The country a line names: its flag emoji first, then an English name or alias. */
		private fun countryOf(line: String): String {
			val hash = line.indexOf('#')
			val fragment = if (hash >= 0 && hash < line.length - 1) line.substring(hash + 1).replace("%20", " ") else ""
			val text = fragment.ifEmpty { line }
			CountryNames.flagIn(text)?.let { code -> CountryNames.byIso(code)?.let { return it } }
			CountryNames.inText(text)?.let { return it }
			if (text !== line) CountryNames.inText(line)?.let { return it }
			return CountryNames.UNKNOWN
		}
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

	/** The shortlist, newest first, as the config URIs the user starred. */
	fun favourites(): List<String> =
		favPrefs.getString("uris", "").orEmpty().split('\n').filter { it.isNotBlank() }

	fun isFavourite(uri: String): Boolean = favourites().contains(uri)

	/** Stars or unstars a config; returns true when it is now a favourite. */
	fun toggleFavourite(uri: String): Boolean {
		val current = favourites().toMutableList()
		val added =
			if (current.remove(uri)) {
				false
			} else {
				current.add(0, uri)
				true
			}
		favPrefs.edit().putString("uris", current.joinToString("\n")).apply()
		return added
	}

	fun clearCache() {
		dir.listFiles()?.forEach { it.delete() }
	}
}

/** Country names for the flag and the name a feed puts in a config's fragment. */
internal object CountryNames {
	const val UNKNOWN = "Unknown"

	private val ISO: Map<String, String> =
		(
			"AD Andorra|AE United Arab Emirates|AF Afghanistan|AG Antigua and Barbuda|AL Albania|AM Armenia|" +
				"AO Angola|AR Argentina|AT Austria|AU Australia|AZ Azerbaijan|BA Bosnia and Herzegovina|BB Barbados|" +
				"BD Bangladesh|BE Belgium|BF Burkina Faso|BG Bulgaria|BH Bahrain|BI Burundi|BJ Benin|BN Brunei|" +
				"BO Bolivia|BR Brazil|BS Bahamas|BT Bhutan|BW Botswana|BY Belarus|BZ Belize|CA Canada|CD DR Congo|" +
				"CH Switzerland|CI Cote d'Ivoire|CL Chile|CM Cameroon|CN China|CO Colombia|CR Costa Rica|CU Cuba|" +
				"CV Cabo Verde|CW Curacao|CY Cyprus|CZ Czechia|DE Germany|DJ Djibouti|DK Denmark|DO Dominican Republic|" +
				"DZ Algeria|EC Ecuador|EE Estonia|EG Egypt|ER Eritrea|ES Spain|ET Ethiopia|FI Finland|FJ Fiji|" +
				"FM Micronesia|FO Faroe Islands|FR France|GA Gabon|GB United Kingdom|GD Grenada|GE Georgia|GH Ghana|" +
				"GI Gibraltar|GL Greenland|GM Gambia|GN Guinea|GQ Equatorial Guinea|GR Greece|GT Guatemala|GU Guam|" +
				"GY Guyana|HK Hong Kong|HN Honduras|HR Croatia|HT Haiti|HU Hungary|ID Indonesia|IE Ireland|IL Israel|" +
				"IM Isle of Man|IN India|IQ Iraq|IR Iran|IS Iceland|IT Italy|JM Jamaica|JO Jordan|JP Japan|KE Kenya|" +
				"KG Kyrgyzstan|KH Cambodia|KI Kiribati|KM Comoros|KN Saint Kitts and Nevis|KP North Korea|" +
				"KR South Korea|KW Kuwait|KY Cayman Islands|KZ Kazakhstan|LA Laos|LB Lebanon|LC Saint Lucia|" +
				"LI Liechtenstein|LK Sri Lanka|LR Liberia|LS Lesotho|LT Lithuania|LU Luxembourg|LV Latvia|LY Libya|" +
				"MA Morocco|MC Monaco|MD Moldova|ME Montenegro|MG Madagascar|MK North Macedonia|ML Mali|MM Myanmar|" +
				"MN Mongolia|MO Macau|MR Mauritania|MT Malta|MU Mauritius|MV Maldives|MW Malawi|MX Mexico|MY Malaysia|" +
				"MZ Mozambique|NA Namibia|NE Niger|NG Nigeria|NI Nicaragua|NL Netherlands|NO Norway|NP Nepal|" +
				"NZ New Zealand|OM Oman|PA Panama|PE Peru|PF French Polynesia|PG Papua New Guinea|PH Philippines|" +
				"PK Pakistan|PL Poland|PR Puerto Rico|PS Palestine|PT Portugal|PY Paraguay|QA Qatar|RE Reunion|" +
				"RO Romania|RS Serbia|RU Russia|RW Rwanda|SA Saudi Arabia|SC Seychelles|SD Sudan|SE Sweden|" +
				"SG Singapore|SI Slovenia|SK Slovakia|SL Sierra Leone|SM San Marino|SN Senegal|SO Somalia|" +
				"SR Suriname|SS South Sudan|SV El Salvador|SY Syria|SZ Eswatini|TD Chad|TG Togo|TH Thailand|" +
				"TJ Tajikistan|TL Timor-Leste|TM Turkmenistan|TN Tunisia|TO Tonga|TR Turkey|TT Trinidad and Tobago|" +
				"TW Taiwan|TZ Tanzania|UA Ukraine|UG Uganda|US United States|UY Uruguay|UZ Uzbekistan|" +
				"VA Vatican City|VC Saint Vincent and the Grenadines|VE Venezuela|VG British Virgin Islands|" +
				"VI US Virgin Islands|VN Vietnam|VU Vanuatu|WS Samoa|YE Yemen|ZA South Africa|ZM Zambia|ZW Zimbabwe"
			)
			.split('|')
			.mapNotNull { entry ->
				val space = entry.indexOf(' ')
				if (space < 0) null else entry.substring(0, space) to entry.substring(space + 1)
			}.toMap()

	/** Extra spellings that feeds and people use for the same place. */
	private val ALIASES: List<Pair<String, String>> =
		listOf(
			"holland" to "Netherlands",
			"nederland" to "Netherlands",
			"the netherlands" to "Netherlands",
			"usa" to "United States",
			"u.s." to "United States",
			"united states of america" to "United States",
			"america" to "United States",
			"uk" to "United Kingdom",
			"u.k." to "United Kingdom",
			"britain" to "United Kingdom",
			"great britain" to "United Kingdom",
			"england" to "United Kingdom",
			"uae" to "United Arab Emirates",
			"emirates" to "United Arab Emirates",
			"turkiye" to "Turkey",
			"deutschland" to "Germany",
			"russian federation" to "Russia",
			"korea" to "South Korea",
			"republic of korea" to "South Korea",
			"viet nam" to "Vietnam",
			"czech republic" to "Czechia",
			"ivory coast" to "Cote d'Ivoire",
			"hongkong" to "Hong Kong",
			"macao" to "Macau",
			"islamic republic of iran" to "Iran",
			"macedonia" to "North Macedonia",
			"burma" to "Myanmar",
			"swaziland" to "Eswatini",
			"cape verde" to "Cabo Verde",
			"east timor" to "Timor-Leste",
			"vatican" to "Vatican City",
			"curaçao" to "Curacao",
		)

	private val BY_NAME: List<Pair<String, String>> =
		(ISO.values.map { it.lowercase() to it } + ALIASES).sortedByDescending { it.first.length }

	/** The English name for a two-letter code, or null when the code is not a country we know. */
	fun byIso(code: String): String? = ISO[code.uppercase()]

	/** The longest country name or alias that appears in [text] as a whole word. */
	fun inText(text: String): String? {
		val lower = text.lowercase()
		for ((alias, name) in BY_NAME) {
			if (containsWord(lower, alias)) return name
		}
		return null
	}

	private fun containsWord(
		hay: String,
		needle: String,
	): Boolean {
		var from = 0
		while (true) {
			val at = hay.indexOf(needle, from)
			if (at < 0) return false
			val before = hay.getOrNull(at - 1)
			val after = hay.getOrNull(at + needle.length)
			val okBefore = before == null || !before.isLetterOrDigit()
			val okAfter = after == null || !after.isLetterOrDigit()
			if (okBefore && okAfter) return true
			from = at + 1
		}
	}

	/** The first flag emoji in [text], as its two-letter code. */
	fun flagIn(text: String): String? {
		var i = 0
		var first = 0
		while (i < text.length) {
			val cp = text.codePointAt(i)
			if (cp in 0x1F1E6..0x1F1FF) {
				if (first == 0) {
					first = cp
				} else {
					return "" + ('A' + (first - 0x1F1E6)) + ('A' + (cp - 0x1F1E6))
				}
			} else if (cp != 0xFE0F) {
				first = 0
			}
			i += Character.charCount(cp)
		}
		return null
	}
}
