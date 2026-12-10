package rs.clash.android.nodes.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kaser.nodes.config.ClashConfigBuilder
import com.kaser.nodes.config.Protocol
import com.kaser.nodes.config.ProxyNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rs.clash.android.data.AppData
import rs.clash.android.nodes.data.FeedFetcher
import rs.clash.android.nodes.data.NodeRepository
import rs.clash.android.nodes.data.NodeSource
import rs.clash.android.nodes.data.ResultStore
import rs.clash.android.nodes.data.SourceStore
import rs.clash.android.nodes.net.NodeTester
import rs.clash.android.nodes.service.NodeConnection

/** One config as the list shows it. [engineName] is the name the engine knows it by. */
data class NodeRow(
	val uri: String,
	val name: String,
	val server: String,
	val port: Int,
	val protocol: Protocol,
	val engineName: String?,
	/** Transport and security as the config declares them: WebSocket, gRPC, TCP... and REALITY, TLS, None. */
	val transport: String = "",
	val security: String = "",
	val pingMs: Int? = null,
	val speedMbps: Double? = null,
	val tested: Boolean = false,
	val testedAt: Long = 0L,
	val favourite: Boolean = false,
	val connected: Boolean = false,
	/** True while this config is being probed right now. */
	val testing: Boolean = false,
)

data class GroupState(
	val protocol: Protocol? = null,
	/** Which kind of list is open: "group", "search" or "favourites". Empty means the group list. */
	val mode: String = "",
	val title: String = "",
	val transport: String = "",
	val security: String = "",
	val rows: List<NodeRow> = emptyList(),
	val totalLines: Int = 0,
	val loading: Boolean = false,
	val testing: Boolean = false,
	val phase: String = "",
	val done: Int = 0,
	val target: Int = 0,
	val sortedFastestFirst: Boolean = false,
	/** One line under the progress bar explaining what the run does. */
	val hint: String = "",
)

data class NodesUiState(
	val sources: List<NodeSource> = emptyList(),
	val groups: List<NodeRepository.GroupSummary> = emptyList(),
	val countries: List<NodeRepository.CountryCount> = emptyList(),
	val country: String? = null,
	val query: String = "",
	val favouriteCount: Int = 0,
	val totalConfigs: Int = 0,
	val fetchedAt: Long = 0L,
	val busy: String? = null,
	val note: String? = null,
	val error: String? = null,
	val vpnRunning: Boolean = false,
	val connectedUri: String? = null,
	val showNodeNotice: Boolean = false,
	val autoRefresh: Boolean = true,
	val refreshHours: Int = 24,
	val allowLan: Boolean = false,
	val ipv6: Boolean = false,
)

class NodesViewModel(application: Application) : AndroidViewModel(application) {
	private val store = SourceStore(application)
	private val repository = NodeRepository(application, store)
	private val connection = NodeConnection(application)
	private val tester = NodeTester(AppData.core)
	private val results = ResultStore(application)

	private val _state = MutableStateFlow(NodesUiState())
	val state: StateFlow<NodesUiState> = _state.asStateFlow()

	private val _group = MutableStateFlow(GroupState())
	val group: StateFlow<GroupState> = _group.asStateFlow()

	private val _permissionIntent = MutableStateFlow<Intent?>(null)
	val permissionIntent: StateFlow<Intent?> = _permissionIntent.asStateFlow()

	private var groupLines: List<String> = emptyList()
	private var lastCatalog: NodeRepository.Catalog? = null
	private var pendingConnect: ProxyNode? = null
	private var testJob: Job? = null
	private var testAllJob: Job? = null
	private var loadedRows: MutableList<NodeRow> = ArrayList()
	private var pendingNoticeRow: NodeRow? = null

	init {
		refreshSettings()
		viewModelScope.launch {
			AppData.vpn.session.collect { session ->
				_state.update { it.copy(vpnRunning = session.running) }
			}
		}
		viewModelScope.launch {
			loadCatalog(showSpinner = true)
			if (store.needsRefresh()) refreshAll()
		}
	}

	private fun refreshSettings() {
		_state.update {
			it.copy(
				sources = store.sources(),
				autoRefresh = store.autoRefresh,
				refreshHours = store.refreshHours,
				allowLan = store.allowLan,
				ipv6 = store.ipv6,
			)
		}
	}

	private suspend fun loadCatalog(showSpinner: Boolean) {
		if (showSpinner) _state.update { it.copy(busy = "Reading saved configs") }
		val catalog = repository.catalog()
		lastCatalog = catalog
		_state.update {
			it.copy(
				groups = catalog.groups(it.country),
				countries = catalog.countryCounts(),
				totalConfigs = catalog.total,
				fetchedAt = catalog.fetchedAt,
				favouriteCount = repository.favourites().size,
				busy = null,
			)
		}
		val connectedUri = _state.value.connectedUri
		if (connectedUri != null && catalog.byProtocol.values.none { it.contains(connectedUri) }) {
			_state.update {
				it.copy(
					note =
						"The node you are connected to is no longer in the feed. " +
							"You stay on it until you disconnect or pick another one.",
				)
			}
		}
		_group.update { it.copy(totalLines = catalog.count(it.protocol ?: Protocol.VLESS)) }
		if (catalog.total == 0 && showSpinner) refreshAll()
	}

	fun refreshAll() {
		if (_state.value.busy != null) return
		viewModelScope.launch {
			_state.update { it.copy(busy = "Refreshing sources", note = null, error = null) }
			val outcome =
				repository.refreshAll { index, total, label, progress ->
					val detail =
						progress.note
							?: buildString {
								append(progress.lines).append(" configs")
								if (progress.part > 1) append(" · part ").append(progress.part)
							}
					_state.update { it.copy(busy = "Source $index/$total · $label · $detail") }
				}
			_state.update {
				it.copy(
					sources = outcome.sources,
					busy = null,
					note = if (outcome.failures.isEmpty()) "${outcome.totalLines} configs ready" else outcome.failures.first(),
					error = null,
				)
			}
			loadCatalog(showSpinner = false)
		}
	}

	fun addSource(
		label: String,
		url: String,
		expandParts: Boolean,
	) {
		val trimmed = url.trim()
		if (trimmed.isEmpty()) return
		val source =
			NodeSource(
				label = label.trim().ifEmpty { trimmed.substringAfterLast('/').ifEmpty { "Source" } },
				url = trimmed,
				expandParts = expandParts,
			)
		store.upsert(source)
		refreshSettings()
		viewModelScope.launch {
			_state.update { it.copy(busy = "Fetching ${source.label}") }
			val updated = repository.refresh(source) { progress ->
				_state.update { state ->
					state.copy(busy = "Fetching ${source.label} · ${progress.lines} configs")
				}
			}
			store.upsert(updated)
			_state.update {
				it.copy(
					sources = store.sources(),
					busy = null,
					note = updated.lastError ?: "${updated.lastCount} configs from ${updated.label}",
					error = null,
				)
			}
			store.lastRefreshAt = System.currentTimeMillis()
			loadCatalog(showSpinner = false)
		}
	}

	fun removeSource(id: String) {
		store.remove(id)
		refreshSettings()
		viewModelScope.launch { loadCatalog(showSpinner = false) }
	}

	fun setSourceEnabled(
		source: NodeSource,
		enabled: Boolean,
	) {
		store.upsert(source.copy(enabled = enabled))
		refreshSettings()
		viewModelScope.launch { loadCatalog(showSpinner = false) }
	}

	fun openGroup(
		protocol: Protocol,
		transport: String,
		security: String,
		autoTest: Boolean = false,
	) {
		testJob?.cancel()
		groupLines = emptyList()
		loadedRows = ArrayList()
		val title = "$transport \u00b7 $security"
		_group.value =
			GroupState(
				protocol = protocol,
				mode = "group",
				title = title,
				transport = transport,
				security = security,
				loading = true,
			)
		viewModelScope.launch {
			val catalog = repository.catalog()
			lastCatalog = catalog
			groupLines = catalog.lines(protocol, transport, security, _state.value.country)
			_group.update { it.copy(totalLines = groupLines.size) }
			loadPage(protocol)
			if (autoTest) testLoaded()
		}
	}

	/** Opens one card from the list. */
	fun openSummary(group: NodeRepository.GroupSummary) {
		openGroup(group.protocol, group.transport, group.security)
	}

	/** Test from the group card: opens the group and measures it without another tap. */
	fun testProtocol(group: NodeRepository.GroupSummary) {
		openGroup(group.protocol, group.transport, group.security, autoTest = true)
	}

	/** Opens the starred configs as their own short list. */
	fun openFavourites() {
		testJob?.cancel()
		groupLines = repository.favourites()
		loadedRows = ArrayList()
		_group.value = GroupState(mode = "favourites", title = "Favourites", loading = true)
		viewModelScope.launch {
			_group.update { it.copy(totalLines = groupLines.size) }
			loadPage(null)
		}
	}

	/** Searches every downloaded config, not only the open group. */
	fun openSearch(query: String) {
		val needle = query.trim()
		_state.update { it.copy(query = needle) }
		if (needle.length < 2) return
		testJob?.cancel()
		loadedRows = ArrayList()
		groupLines = emptyList()
		_group.value = GroupState(mode = "search", title = "Results for \"$needle\"", loading = true)
		viewModelScope.launch {
			val catalog = lastCatalog ?: repository.catalog().also { lastCatalog = it }
			groupLines = catalog.search(needle, _state.value.country, 0, PAGE_SIZE)
			_group.update { it.copy(totalLines = groupLines.size, loading = false) }
			loadPage(null)
		}
	}

	/** Stars or unstars a config and keeps the shortlist count current. */
	fun toggleFavourite(row: NodeRow) {
		repository.toggleFavourite(row.uri)
		loadedRows = loadedRows.map { if (it.uri == row.uri) it.copy(favourite = !it.favourite) else it }.toMutableList()
		_group.update { it.copy(rows = sortedRows()) }
		_state.update { it.copy(favouriteCount = repository.favourites().size) }
	}

	/** Switches the country filter and recomputes the cards, keeping an open list in step. */
	fun setCountry(country: String?) {
		val catalog = lastCatalog ?: return
		val current = _group.value
		_state.update {
			it.copy(country = country, groups = catalog.groups(country), favouriteCount = repository.favourites().size)
		}
		when (current.mode) {
			"group" -> {
				val protocol = current.protocol ?: return
				openGroup(protocol, current.transport, current.security)
			}
			"search" -> openSearch(_state.value.query)
			else -> Unit
		}
	}

	/**
	 * Measures every group one after another, so "where is the fastest config" is one tap and not a
	 * walk through each protocol. Tapping again stops it.
	 */
	fun testAll() {
		if (testAllJob?.isActive == true) {
			testAllJob?.cancel()
			testJob?.cancel()
			testAllJob = null
			_group.update { it.copy(testing = false, phase = "") }
			_state.update { it.copy(busy = null) }
			return
		}
		val cards = _state.value.groups
		if (cards.isEmpty()) return
		testAllJob =
			viewModelScope.launch {
				cards.forEachIndexed { index, card ->
					_state.update {
						it.copy(busy = "Testing ${card.protocol.label} ${card.facet} · ${index + 1}/${cards.size}")
					}
					openGroup(card.protocol, card.transport, card.security, autoTest = true)
					// openGroup loads first, then starts the test: wait for that test to finish
					var waited = 0
					while (waited < 180_000) {
						val running = testJob
						if (running != null && !running.isActive) break
						delay(200)
						waited += 200
					}
				}
				_state.update { it.copy(busy = null, note = "Every group tested, fastest first") }
				testAllJob = null
			}
	}

	private suspend fun loadPage(protocol: Protocol?) {
		val current = _group.value
		if (current.protocol != protocol && current.mode != "search" && current.mode != "favourites") return
		val offset = loadedRows.size
		_group.update { it.copy(loading = true) }
		if (current.mode == "search" && offset >= groupLines.size) {
			val catalog = lastCatalog
			if (catalog != null) {
				val more = catalog.search(_state.value.query, _state.value.country, offset, PAGE_SIZE)
				groupLines = groupLines + more
			}
		}
		val nodes = repository.page(groupLines, offset, PAGE_SIZE)
		val favourites = repository.favourites()
		val engineNames = ClashConfigBuilder.uniqueNames(loadedRows.map { it.toProxy() } + nodes)
		val newRows = ArrayList<NodeRow>(nodes.size)
		nodes.forEachIndexed { index, node ->
			val cached = results.get(node.uri)
			newRows.add(
				NodeRow(
					uri = node.uri,
					name = node.name,
					server = node.server,
					port = node.port,
					protocol = node.protocol,
					engineName = engineNames.getOrNull(offset + index),
					transport = transportOf(node),
					security = securityOf(node),
					pingMs = cached?.pingMs,
					speedMbps = cached?.speedMbps,
					tested = cached != null,
					testedAt = cached?.at ?: 0L,
					favourite = favourites.contains(node.uri),
				),
			)
		}
		loadedRows.addAll(newRows)
		_group.update {
			it.copy(
				rows = loadedRows.toList(),
				loading = false,
			)
		}
	}

	/** The transport the config declares, in the words the list shows. */
	private fun transportOf(node: ProxyNode): String {
		val network = (node.clash["network"] as? String)?.lowercase().orEmpty()
		return when (network) {
			"ws" -> "WebSocket"
			"grpc" -> "gRPC"
			"h2", "http" -> "HTTP"
			"kcp" -> "mKCP"
			"quic" -> "QUIC"
			"xhttp" -> "XHTTP"
			"tcp", "" -> "TCP"
			else -> network.uppercase()
		}
	}

	/** REALITY, TLS, or neither. */
	private fun securityOf(node: ProxyNode): String =
		when {
			node.clash.containsKey("reality-opts") -> "REALITY"
			node.clash["tls"] == true -> "TLS"
			(node.clash["security"] as? String)?.lowercase() == "tls" -> "TLS"
			(node.clash["security"] as? String)?.lowercase() == "xtls" -> "TLS"
			else -> "None"
		}

	fun loadMore() {
		val current = _group.value
		if (current.mode.isEmpty() || current.loading) return
		viewModelScope.launch { loadPage(current.protocol) }
	}

	fun connect(row: NodeRow) {
		viewModelScope.launch {
			_state.update { it.copy(busy = "Connecting", error = null) }
			if (!store.nodeNoticeSeen) {
				pendingNoticeRow = row
				_state.update { it.copy(showNodeNotice = true) }
				return@launch
			}
			val node = withContext(Dispatchers.Default) { com.kaser.nodes.config.ProxyUriParser.parseLine(row.uri) }
			if (node == null || !node.connectable) {
				_state.update { it.copy(busy = null, error = "This config cannot be run by the engine") }
				return@launch
			}
			pendingConnect = node
			val outcome = connection.connect(listOf(node), node.name)
			finishConnect(row.uri, outcome)
		}
	}

	private fun finishConnect(
		uri: String,
		outcome: NodeConnection.Outcome,
	) {
		when {
			outcome.needsPermission != null -> {
				_permissionIntent.value = outcome.needsPermission
				_state.update { it.copy(busy = null) }
			}
			outcome.started -> {
				_state.update {
					it.copy(
						busy = null,
						connectedUri = uri,
						note = "Connected",
						error = null,
					)
				}
				markConnected(uri)
			}
			else -> {
				_state.update { it.copy(busy = null, error = outcome.error ?: "Could not connect") }
			}
		}
	}

	private fun markConnected(uri: String) {
		loadedRows = loadedRows.map { it.copy(connected = it.uri == uri) }.toMutableList()
		_group.update { it.copy(rows = loadedRows.toList()) }
	}

	fun onPermissionResult(granted: Boolean) {
		_permissionIntent.value = null
		val node = pendingConnect
		if (!granted || node == null) {
			_state.update { it.copy(busy = null, error = if (granted) null else "VPN permission was not granted") }
			return
		}
		viewModelScope.launch {
			_state.update { it.copy(busy = "Connecting") }
			val outcome = connection.connect(listOf(node), node.name)
			finishConnect(node.uri, outcome)
		}
	}

	fun disconnect() {
		viewModelScope.launch {
			connection.stop()
			_state.update { it.copy(connectedUri = null, note = "Disconnected") }
			loadedRows = loadedRows.map { it.copy(connected = false) }.toMutableList()
			_group.update { it.copy(rows = loadedRows.toList()) }
		}
	}

	/** Called when the user reads the third-party node notice on the first connection. */
	fun acknowledgeNodeNotice() {
		store.nodeNoticeSeen = true
		_state.update { it.copy(showNodeNotice = false) }
		val row = pendingNoticeRow ?: return
		pendingNoticeRow = null
		connect(row)
	}

	/**
	 * Tests what is on screen in the open group and country filter: every loaded config is pinged in
	 * parallel waves, then only the quickest handful gets a speed measurement, because a speed test
	 * has to select each config in the engine one after another.
	 */
	fun testLoaded() {
		testCurrent(whole = false)
	}

	/** The bigger, explicit run: pulls the rest of the filtered list in first, up to [WHOLE_CAP]. */
	fun testWholeGroup() {
		testCurrent(whole = true)
	}

	private fun testCurrent(whole: Boolean) {
		if (testJob?.isActive == true) {
			testJob?.cancel()
			loadedRows = loadedRows.map { it.copy(testing = false) }.toMutableList()
			_group.update {
				it.copy(testing = false, phase = "", hint = "", done = 0, target = 0, rows = loadedRows.toList())
			}
			return
		}
		val current = _group.value
		val protocol = current.protocol ?: return
		testJob =
			viewModelScope.launch {
				if (whole && loadedRows.size < minOf(groupLines.size, WHOLE_CAP)) {
					_group.update { it.copy(testing = true, phase = "Loading configs", hint = "", done = 0, target = 0) }
					var guard = 0
					while (loadedRows.size < minOf(groupLines.size, WHOLE_CAP) && guard < 12) {
						val before = loadedRows.size
						loadPage(protocol)
						guard++
						if (loadedRows.size == before) break
					}
				}
				_group.update {
					it.copy(
						testing = true,
						phase = "Preparing engine",
						hint = "Ping runs in parallel \u00b7 speed is measured on the $SPEED_SAMPLE fastest only",
						done = 0,
						target = 0,
					)
				}
				val nodes =
					withContext(Dispatchers.Default) {
						loadedRows.mapNotNull { com.kaser.nodes.config.ProxyUriParser.parseLine(it.uri) }
					}
				val prepared = connection.prepareEngine(nodes)
				if (!prepared.started) {
					loadedRows = loadedRows.map { it.copy(testing = false) }.toMutableList()
					_group.update { it.copy(testing = false, phase = "", hint = "", rows = loadedRows.toList()) }
					if (prepared.needsPermission != null) {
						_permissionIntent.value = prepared.needsPermission
						_state.update { it.copy(error = null) }
					} else {
						_state.update { it.copy(error = prepared.error ?: "Engine did not start") }
					}
					return@launch
				}
				val names = ClashConfigBuilder.uniqueNames(nodes)
				val byName = HashMap<String, ProxyNode>(names.size)
				nodes.forEachIndexed { index, node -> names.getOrNull(index)?.let { byName[it] = node } }
				loadedRows = loadedRows.map { it.copy(testing = true) }.toMutableList()
				_group.update { it.copy(rows = loadedRows.toList(), phase = "Measuring ping", target = names.size, done = 0) }
				var done = 0
				tester.pingAll(names) { name, measurement ->
					done++
					val uri = byName[name]?.uri
					if (uri != null) {
						val at = System.currentTimeMillis()
						// A dead node must not keep an old good ping in the cache.
						if (measurement.pingMs != null) results.put(uri, pingMs = measurement.pingMs, at = at)
						loadedRows =
							loadedRows.map {
								if (it.uri == uri) {
									it.copy(pingMs = measurement.pingMs, tested = true, testedAt = at, testing = false)
								} else {
									it
								}
							}.toMutableList()
					}
					_group.update { it.copy(rows = sortedRows(), done = done) }
				}
				loadedRows = loadedRows.map { it.copy(testing = false) }.toMutableList()
				val quickest =
					loadedRows
						.filter { it.pingMs != null }
						.sortedBy { it.pingMs }
						.take(SPEED_SAMPLE)
				val port = connection.mixedPort()
				if (port != null && quickest.isNotEmpty()) {
					_group.update {
						it.copy(
							phase = "Measuring speed on the ${quickest.size} fastest",
							hint = "Everything else is ranked by ping",
							done = 0,
							target = quickest.size,
							rows = sortedRows(),
						)
					}
					var speedDone = 0
					val quickestNames = quickest.mapNotNull { row -> row.engineName?.let { row.uri to it } }
					val nameToUri = quickestNames.associate { (uri, engine) -> engine to uri }
					tester.speedTest(
						ClashConfigBuilder.DEFAULT_GROUP,
						quickestNames.map { it.second },
						port,
					) { engineName, measurement ->
						speedDone++
						val uri = nameToUri[engineName]
						if (uri != null && measurement.speedMbps != null) {
							results.put(uri, speedMbps = measurement.speedMbps)
							loadedRows =
								loadedRows.map {
									if (it.uri == uri) it.copy(speedMbps = measurement.speedMbps) else it
								}.toMutableList()
						}
						_group.update {
							it.copy(
								rows = sortedRows(),
								done = speedDone,
								sortedFastestFirst = true,
							)
						}
					}
				}
				results.prune()
				_group.update {
					it.copy(testing = false, phase = "", hint = "", done = 0, target = 0, sortedFastestFirst = true, rows = sortedRows())
				}
			}
	}

	fun toggleSort() {
		_group.update { it.copy(sortedFastestFirst = !it.sortedFastestFirst, rows = sortedRows(!it.sortedFastestFirst)) }
	}

	fun closeGroup() {
		testJob?.cancel()
		groupLines = emptyList()
		loadedRows = ArrayList()
		_group.value = GroupState()
	}

	private fun sortedRows(fastestFirst: Boolean = _group.value.sortedFastestFirst): List<NodeRow> {
		if (!fastestFirst) return loadedRows.toList()
		val measured = loadedRows.filter { it.speedMbps != null }.sortedByDescending { it.speedMbps }
		val pingOnly = loadedRows.filter { it.speedMbps == null && it.pingMs != null }.sortedBy { it.pingMs }
		val untested = loadedRows.filter { it.speedMbps == null && it.pingMs == null }
		return measured + pingOnly + untested
	}

	fun setAutoRefresh(enabled: Boolean) {
		store.autoRefresh = enabled
		refreshSettings()
	}

	fun setRefreshHours(hours: Int) {
		store.refreshHours = hours
		refreshSettings()
	}

	fun setAllowLan(enabled: Boolean) {
		store.allowLan = enabled
		refreshSettings()
	}

	fun setIpv6(enabled: Boolean) {
		store.ipv6 = enabled
		refreshSettings()
	}

	fun consumeNote() {
		_state.update { it.copy(note = null) }
	}

	fun consumeError() {
		_state.update { it.copy(error = null) }
	}

	/** Raw URIs of what is loaded, for copy-all and share-all. */
	fun loadedUris(): List<String> = loadedRows.map { it.uri }

	private fun NodeRow.toProxy(): ProxyNode =
		ProxyNode(
			protocol = protocol,
			name = name,
			server = server,
			port = port,
			uri = uri,
			clash = LinkedHashMap(),
		)

	companion object {
		const val PAGE_SIZE = 200
		const val SPEED_SAMPLE = 10
		/** Upper bound for testing a whole group, so a tap cannot start an hour of work. */
		const val WHOLE_CAP = 600
	}

	internal fun feedProgressNote(progress: FeedFetcher.Progress): String =
		buildString {
			append(progress.lines).append(" configs")
			if (progress.part > 1) append(" · part ").append(progress.part)
		}
}
