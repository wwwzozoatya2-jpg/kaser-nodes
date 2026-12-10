package rs.clash.android.nodes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rs.clash.android.nodes.data.NodeRepository

/**
 * The Nodes tab: browse by protocol, transport, security and country, search everything, keep a
 * shortlist, and test. The list is paged, so a 110k-config feed never renders at once.
 */
@Composable
fun GroupsScreen(
	state: NodesUiState,
	group: GroupState,
	onOpenGroup: (NodeRepository.GroupSummary) -> Unit,
	onCloseGroup: () -> Unit,
	onLoadMore: () -> Unit,
	onTest: () -> Unit,
	onTestProtocol: (NodeRepository.GroupSummary) -> Unit,
	onTestAll: () -> Unit,
	onToggleSort: () -> Unit,
	onSetConcurrency: (Int) -> Unit,
	onConnect: (NodeRow) -> Unit,
	onDisconnect: () -> Unit,
	onCopy: (String) -> Unit,
	onShare: (String) -> Unit,
	onCopyAll: () -> Unit,
	onShareAll: () -> Unit,
	onCountry: (String?) -> Unit,
	onSearch: (String) -> Unit,
	onOpenFavourites: () -> Unit,
	onFavourite: (NodeRow) -> Unit,
) {
	if (group.mode.isEmpty()) {
		GroupsList(
			state = state,
			testing = state.busy?.startsWith("Testing") == true,
			onOpenGroup = onOpenGroup,
			onTestProtocol = onTestProtocol,
			onTestAll = onTestAll,
			onCountry = onCountry,
			onSearch = onSearch,
			onOpenFavourites = onOpenFavourites,
		)
	} else {
		GroupDetail(
			state = state,
			group = group,
			onCloseGroup = onCloseGroup,
			onLoadMore = onLoadMore,
			onTest = onTest,
			onToggleSort = onToggleSort,
			onSetConcurrency = onSetConcurrency,
			onConnect = onConnect,
			onDisconnect = onDisconnect,
			onCopy = onCopy,
			onShare = onShare,
			onCopyAll = onCopyAll,
			onShareAll = onShareAll,
			onCountry = onCountry,
			onFavourite = onFavourite,
		)
	}
}

@Composable
private fun SearchBar(
	query: String,
	onSearch: (String) -> Unit,
) {
	var text by remember { mutableStateOf(query) }
	OutlinedTextField(
		value = text,
		onValueChange = { text = it },
		modifier =
			Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(14.dp)),
		placeholder = { Text("Search name, server or country") },
		singleLine = true,
		keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
		keyboardActions = KeyboardActions(onSearch = { onSearch(text) }),
		trailingIcon = {
			Text(
				text = "Find",
				color = KaserPalette.Green,
				fontWeight = FontWeight.SemiBold,
				modifier =
					Modifier
						.clickable { onSearch(text) }
						.padding(8.dp),
			)
		},
	)
}

/** One scrolling row of country chips, with how many configs each holds. */
@Composable
private fun CountryRow(
	countries: List<NodeRepository.CountryCount>,
	selected: String?,
	onSelect: (String?) -> Unit,
) {
	if (countries.size < 2) return
	val total = countries.sumOf { it.count }
	val shown = ArrayList<NodeRepository.CountryCount>(16)
	countries.take(20).forEach { shown.add(it) }
	if (selected != null && shown.none { it.country == selected }) {
		countries.firstOrNull { it.country == selected }?.let { shown.add(0, it) }
	}
	LazyRow(
		modifier = Modifier.fillMaxWidth(),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
		contentPadding = PaddingValues(vertical = 2.dp),
	) {
		item {
			PillButton(
				text = "All $total",
				filled = selected == null,
				onClick = { onSelect(null) },
			)
		}
		items(shown) { country ->
			PillButton(
				text = "${country.country} ${country.count}",
				filled = selected == country.country,
				onClick = { onSelect(if (selected == country.country) null else country.country) },
			)
		}
	}
}

@Composable
private fun GroupsList(
	state: NodesUiState,
	testing: Boolean,
	onOpenGroup: (NodeRepository.GroupSummary) -> Unit,
	onTestProtocol: (NodeRepository.GroupSummary) -> Unit,
	onTestAll: () -> Unit,
	onCountry: (String?) -> Unit,
	onSearch: (String) -> Unit,
	onOpenFavourites: () -> Unit,
) {
	LazyColumn(
		modifier =
			Modifier
				.fillMaxSize()
				.padding(horizontal = 14.dp),
		contentPadding = PaddingValues(vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(10.dp),
	) {
		item { SearchBar(state.query, onSearch) }
		item { CountryRow(state.countries, state.country, onCountry) }
		if (state.favouriteCount > 0) {
			item {
				Row(
					modifier =
						Modifier
							.fillMaxWidth()
							.clip(RoundedCornerShape(16.dp))
							.background(KaserPalette.Surface)
							.clickable { onOpenFavourites() }
							.padding(16.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Text(
						text = "\u2605",
						color = KaserPalette.Green,
						fontSize = 18.sp,
					)
					Spacer(Modifier.width(12.dp))
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = "Favourites",
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.SemiBold,
						)
						Text(
							text = "${state.favouriteCount} kept",
							style = MaterialTheme.typography.bodySmall,
						)
					}
					Text("Open", style = MaterialTheme.typography.labelLarge)
				}
			}
		}
		item {
			Column(
				modifier =
					Modifier
						.fillMaxWidth()
						.clip(RoundedCornerShape(16.dp))
						.background(KaserPalette.Surface)
						.padding(16.dp),
			) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = "Test the configs",
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.SemiBold,
						)
						Text(
							text = "Ping, then speed. The result is sorted fastest first.",
							style = MaterialTheme.typography.bodySmall,
						)
					}
					Spacer(Modifier.width(10.dp))
					PillButton(
						text = if (testing) "Stop" else "Test all",
						filled = true,
						enabled = state.groups.isNotEmpty(),
						onClick = onTestAll,
					)
				}
				if (testing) {
					Spacer(Modifier.height(10.dp))
					Text(
						text = state.busy ?: "Testing",
						style = MaterialTheme.typography.bodySmall,
						color = KaserPalette.Green,
					)
					Spacer(Modifier.height(6.dp))
					LinearProgressIndicator(
						modifier =
							Modifier
								.fillMaxWidth()
								.height(4.dp)
								.clip(RoundedCornerShape(50)),
						color = KaserPalette.Green,
						trackColor = KaserPalette.SurfaceHigh,
					)
				}
			}
		}
		if (state.groups.isEmpty()) {
			item {
				Column(
					modifier =
						Modifier
							.fillMaxWidth()
							.padding(24.dp),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {
					Text(
						text = if (state.totalConfigs == 0) "No configs yet" else "Nothing in this country",
						style = MaterialTheme.typography.titleMedium,
					)
					Spacer(Modifier.height(6.dp))
					Text(
						text =
							if (state.totalConfigs == 0) {
								"Add a source on the Sources tab and refresh."
							} else {
								"Pick another country above, or All."
							},
						style = MaterialTheme.typography.bodySmall,
					)
				}
			}
		}
		item {
			Text(
				"Tap a card for its configs, or Test to measure it here.",
				style = MaterialTheme.typography.bodySmall,
				modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
			)
		}
		itemsIndexed(state.groups) { _, card ->
			Column(
				modifier =
					Modifier
						.fillMaxWidth()
						.clip(RoundedCornerShape(16.dp))
						.background(KaserPalette.Surface)
						.clickable { onOpenGroup(card) }
						.padding(16.dp),
			) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Box(
						modifier =
							Modifier
								.clip(RoundedCornerShape(10.dp))
								.background(KaserPalette.GreenDeep)
								.padding(horizontal = 10.dp, vertical = 6.dp),
					) {
						Text(
							card.protocol.label,
							color = KaserPalette.Green,
							fontWeight = FontWeight.Bold,
							fontSize = 13.sp,
						)
					}
					Spacer(Modifier.width(14.dp))
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = card.facet,
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.SemiBold,
						)
						Text(
							text = "${card.count} configs" + if (card.protocol.connectable) "" else " \u00b7 copy and share only",
							style = MaterialTheme.typography.bodySmall,
						)
					}
					if (card.protocol.connectable) {
						PillButton(text = "Test", onClick = { onTestProtocol(card) })
					}
				}
			}
		}
	}
}

@Composable
private fun GroupDetail(
	state: NodesUiState,
	group: GroupState,
	onCloseGroup: () -> Unit,
	onLoadMore: () -> Unit,
	onTest: () -> Unit,
	onToggleSort: () -> Unit,
	onSetConcurrency: (Int) -> Unit,
	onConnect: (NodeRow) -> Unit,
	onDisconnect: () -> Unit,
	onCopy: (String) -> Unit,
	onShare: (String) -> Unit,
	onCopyAll: () -> Unit,
	onShareAll: () -> Unit,
	onCountry: (String?) -> Unit,
	onFavourite: (NodeRow) -> Unit,
) {
	Column(modifier = Modifier.fillMaxSize()) {
		Column(
			modifier =
				Modifier
					.fillMaxWidth()
					.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 6.dp),
		) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = group.protocol?.label ?: group.title,
						style = MaterialTheme.typography.titleMedium,
						fontWeight = FontWeight.Bold,
					)
					Text(
						text =
							if (group.mode == "group") {
								"${group.title} \u00b7 ${group.totalLines} configs"
							} else {
								"${group.totalLines} configs"
							},
						style = MaterialTheme.typography.bodySmall,
					)
				}
				PillButton(text = "Back", onClick = onCloseGroup)
			}
			if (group.mode == "group") {
				Spacer(Modifier.height(6.dp))
				CountryRow(state.countries, state.country, onCountry)
			}
			Spacer(Modifier.height(8.dp))
			var showRate by remember { mutableStateOf(false) }
			val rate = if (group.testing && group.concurrency > 0) group.concurrency else state.testConcurrency
			Row(
				horizontalArrangement = Arrangement.spacedBy(8.dp),
				modifier = Modifier.horizontalScroll(rememberScrollState()),
			) {
				PillButton(
					text = if (group.testing) "Stop test" else "Test ${group.totalLines}",
					filled = true,
					enabled = group.totalLines > 0,
					onClick = onTest,
				)
				PillButton(
					text = "$rate at a time",
					onClick = { showRate = true },
				)
				PillButton(
					text = if (group.sortedFastestFirst) "Fastest first" else "Original order",
					onClick = onToggleSort,
				)
				PillButton(text = "Copy all", onClick = onCopyAll)
				PillButton(text = "Share all", onClick = onShareAll)
			}
			if (showRate) {
				ConcurrencyDialog(
					current = rate,
					warned = state.testConcurrencyWarned,
					onDismiss = { showRate = false },
					onPick = onSetConcurrency,
				)
			}
			if (group.testing) {
				Spacer(Modifier.height(10.dp))
				Text(
					text =
						buildString {
							append(if (group.target > 0) "${group.phase} \u00b7 ${group.done}/${group.target}" else group.phase)
							if (group.concurrency > 0) append(" \u00b7 ${group.concurrency} at a time")
							if (group.perSecond > 0) append(" \u00b7 ${group.perSecond}/s")
						},
					style = MaterialTheme.typography.bodySmall,
				)
				Spacer(Modifier.height(6.dp))
				LinearProgressIndicator(
					progress = {
						if (group.target > 0) (group.done.toFloat() / group.target).coerceIn(0f, 1f) else 0f
					},
					modifier =
						Modifier
							.fillMaxWidth()
							.height(4.dp)
							.clip(RoundedCornerShape(50)),
					color = KaserPalette.Green,
					trackColor = KaserPalette.SurfaceHigh,
				)
				if (group.hint.isNotEmpty()) {
					Spacer(Modifier.height(6.dp))
					Text(
						text = group.hint,
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			}
		}
		LazyColumn(
			modifier = Modifier.fillMaxSize(),
			contentPadding =
				PaddingValues(
					start = 14.dp,
					end = 14.dp,
					top = 4.dp,
					bottom = 16.dp,
				),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			val ranked = group.sortedFastestFirst || group.rows.any { it.tested }
			itemsIndexed(group.rows) { index, row ->
				NodeCard(
					row = row,
					rank = if (ranked && row.pingMs != null) index + 1 else null,
					onConnect = { onConnect(row) },
					onDisconnect = onDisconnect,
					onCopy = onCopy,
					onShare = onShare,
					onFavourite = { onFavourite(row) },
				)
			}
			item {
				Row(
					modifier =
						Modifier
							.fillMaxWidth()
							.padding(vertical = 10.dp),
					horizontalArrangement = Arrangement.Center,
				) {
					if (group.rows.size < group.totalLines || group.mode == "search") {
						PillButton(
							text = if (group.loading) "Loading..." else "Load more",
							enabled = !group.loading,
							onClick = onLoadMore,
						)
					} else if (group.rows.isNotEmpty()) {
						Text("End of list", style = MaterialTheme.typography.bodySmall)
					}
				}
			}
		}
	}
}

@Composable
private fun NodeCard(
	row: NodeRow,
	rank: Int?,
	onConnect: () -> Unit,
	onDisconnect: () -> Unit,
	onCopy: (String) -> Unit,
	onShare: (String) -> Unit,
	onFavourite: () -> Unit,
) {
	var expanded by remember { mutableStateOf(false) }
	Column(
		modifier =
			Modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(14.dp))
				.background(if (row.connected) KaserPalette.GreenDeep else KaserPalette.Surface)
				.clickable { expanded = !expanded }
				.padding(14.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			if (rank != null) {
				Box(
					modifier = Modifier.width(26.dp),
					contentAlignment = Alignment.Center,
				) {
					Text(
						text = "$rank",
						color = KaserPalette.Green,
						fontWeight = FontWeight.Bold,
						fontSize = 14.sp,
					)
				}
			}
			Column(modifier = Modifier.weight(1f)) {
				Text(
					text = row.name,
					style = MaterialTheme.typography.bodyMedium,
					fontWeight = FontWeight.SemiBold,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
				Text(
					text = "${row.server}:${row.port}",
					style = MaterialTheme.typography.labelSmall,
				)
			}
			Column(horizontalAlignment = Alignment.End) {
				val ping = row.pingMs
				val speed = row.speedMbps
				Text(
					text =
						when {
							row.testing -> "testing\u2026"
							ping != null && speed != null -> "$ping ms \u00b7 ${speed.toString().take(4)} Mbps"
							ping != null -> "$ping ms"
							row.tested -> "no reply"
							else -> "not tested"
						},
					style = MaterialTheme.typography.labelSmall,
					color =
						when {
							row.testing || ping != null -> KaserPalette.Green
							else -> MaterialTheme.colorScheme.onSurfaceVariant
						},
				)
				val age = if (row.testedAt > 0L && !row.testing) ageLabel(row.testedAt) else ""
				if (age.isNotEmpty()) {
					Text(
						text = age,
						style = MaterialTheme.typography.labelSmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				if (row.connected) {
					Text("connected", color = KaserPalette.Green, fontSize = 11.sp)
				}
			}
			Spacer(Modifier.width(8.dp))
			Text(
				text = if (row.favourite) "\u2605" else "\u2606",
				color = KaserPalette.Green,
				fontSize = 18.sp,
				modifier =
					Modifier
						.clickable { onFavourite() }
						.padding(6.dp),
			)
			Spacer(Modifier.width(2.dp))
			if (row.connected) {
				PillButton(text = "Disconnect", filled = true, onClick = onDisconnect)
			} else {
				PillButton(text = "Connect", filled = true, onClick = onConnect)
			}
		}
		if (expanded) {
			Spacer(Modifier.height(10.dp))
			Text(
				text = "${row.transport} \u00b7 ${row.security}",
				style = MaterialTheme.typography.bodySmall,
				color = KaserPalette.Green,
			)
			Spacer(Modifier.height(8.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				PillButton(text = "Copy", onClick = { onCopy(row.uri) })
				PillButton(text = "Share", onClick = { onShare(row.uri) })
			}
		}
	}
}

/** "tested 4m ago", or "stale" once a measurement is over half an hour old. */
private fun ageLabel(testedAt: Long): String {
	if (testedAt <= 0L) return ""
	val minutes = (System.currentTimeMillis() - testedAt) / 60_000L
	return when {
		minutes < 1L -> "just tested"
		minutes < 60L -> if (minutes > 30L) "stale \u00b7 ${minutes}m ago" else "${minutes}m ago"
		else -> "stale \u00b7 ${minutes / 60L}h ago"
	}
}

/** Picks how many configs the test probes at once, right where the test starts. */
@Composable
private fun ConcurrencyDialog(
	current: Int,
	warned: Boolean,
	onDismiss: () -> Unit,
	onPick: (Int) -> Unit,
) {
	var custom by remember { mutableStateOf("") }
	var pending by remember { mutableStateOf<Int?>(null) }

	fun choose(value: Int) {
		if (value > 200 && !warned) {
			pending = value
		} else {
			onPick(value)
			onDismiss()
		}
	}

	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text("Configs at a time") },
		text = {
			Column {
				Text(
					"The whole list is still tested. A higher number fills it in sooner and leans harder " +
						"on the phone and the network.",
					style = MaterialTheme.typography.bodySmall,
				)
				Spacer(Modifier.height(10.dp))
				listOf(listOf(10, 50, 100), listOf(200, 500, 1000)).forEach { line ->
					Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						line.forEach { value ->
							PillButton(
								text = "$value",
								filled = current == value,
								onClick = { choose(value) },
							)
						}
					}
					Spacer(Modifier.height(8.dp))
				}
				Row(
					verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(8.dp),
				) {
					OutlinedTextField(
						value = custom,
						onValueChange = { custom = it.filter(Char::isDigit).take(4) },
						label = { Text("Custom") },
						singleLine = true,
						modifier =
							Modifier
								.weight(1f)
								.clip(RoundedCornerShape(12.dp)),
					)
					PillButton(
						text = "Set",
						enabled = (custom.toIntOrNull() ?: 0) > 0,
						onClick = { custom.toIntOrNull()?.let { choose(it) } },
					)
				}
				val warning = pending
				if (warning != null) {
					Spacer(Modifier.height(10.dp))
					Text(
						"$warning at once is a lot. It can be rough on the phone and on the network, " +
							"and the core may run it in batches. It is your call.",
						style = MaterialTheme.typography.bodySmall,
						color = KaserPalette.Green,
					)
					Spacer(Modifier.height(6.dp))
					Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						PillButton(
							text = "Use $warning",
							filled = true,
							onClick = {
								onPick(warning)
								onDismiss()
							},
						)
						PillButton(text = "Cancel", onClick = { pending = null })
					}
				}
				Spacer(Modifier.height(8.dp))
				Text(
					"Now: ${current} at a time",
					style = MaterialTheme.typography.bodySmall,
					color = KaserPalette.Green,
				)
			}
		},
		confirmButton = { PillButton(text = "Close", onClick = onDismiss) },
	)
}
