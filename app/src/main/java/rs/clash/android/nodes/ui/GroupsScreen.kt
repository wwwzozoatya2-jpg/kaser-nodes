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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaser.nodes.config.Protocol

@Composable
fun GroupsScreen(
	state: NodesUiState,
	group: GroupState,
	onOpenGroup: (Protocol) -> Unit,
	onCloseGroup: () -> Unit,
	onLoadMore: () -> Unit,
	onTest: () -> Unit,
	onToggleSort: () -> Unit,
	onConnect: (NodeRow) -> Unit,
	onDisconnect: () -> Unit,
	onCopy: (String) -> Unit,
	onShare: (String) -> Unit,
	onCopyAll: () -> Unit,
	onShareAll: () -> Unit,
) {
	val protocol = group.protocol
	if (protocol == null) {
		GroupsList(state = state, onOpenGroup = onOpenGroup)
	} else {
		GroupDetail(
			group = group,
			onCloseGroup = onCloseGroup,
			onLoadMore = onLoadMore,
			onTest = onTest,
			onToggleSort = onToggleSort,
			onConnect = onConnect,
			onDisconnect = onDisconnect,
			onCopy = onCopy,
			onShare = onShare,
			onCopyAll = onCopyAll,
			onShareAll = onShareAll,
		)
	}
}

@Composable
private fun GroupsList(
	state: NodesUiState,
	onOpenGroup: (Protocol) -> Unit,
) {
	if (state.groups.isEmpty()) {
		Column(
			modifier =
				Modifier
					.fillMaxSize()
					.padding(24.dp),
			verticalArrangement = Arrangement.Center,
			horizontalAlignment = Alignment.CenterHorizontally,
		) {
			Text("No configs yet", style = MaterialTheme.typography.titleMedium)
			Spacer(Modifier.height(6.dp))
			Text(
				"Add a source on the Sources tab and refresh.",
				style = MaterialTheme.typography.bodySmall,
			)
		}
		return
	}
	LazyColumn(
		modifier =
			Modifier
				.fillMaxSize()
				.padding(horizontal = 14.dp),
		contentPadding = PaddingValues(vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(10.dp),
	) {
		item {
			Text(
				"Grouped by protocol. Tap a group to see every config.",
				style = MaterialTheme.typography.bodySmall,
				modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
			)
		}
		itemsIndexed(state.groups) { _, group ->
			Row(
				modifier =
					Modifier
						.fillMaxWidth()
						.clip(RoundedCornerShape(16.dp))
						.background(KaserPalette.Surface)
						.clickable { onOpenGroup(group.protocol) }
						.padding(16.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Box(
					modifier =
						Modifier
							.clip(RoundedCornerShape(10.dp))
							.background(KaserPalette.GreenDeep)
							.padding(horizontal = 10.dp, vertical = 6.dp),
				) {
					Text(
						group.protocol.label,
						color = KaserPalette.Green,
						fontWeight = FontWeight.Bold,
						fontSize = 13.sp,
					)
				}
				Spacer(Modifier.width(14.dp))
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = "${group.count} configs",
						style = MaterialTheme.typography.bodyMedium,
						fontWeight = FontWeight.SemiBold,
					)
					if (!group.protocol.connectable) {
						Text("Copy and share only", style = MaterialTheme.typography.bodySmall)
					}
				}
				Text("Open", style = MaterialTheme.typography.labelLarge)
			}
		}
	}
}

@Composable
private fun GroupDetail(
	group: GroupState,
	onCloseGroup: () -> Unit,
	onLoadMore: () -> Unit,
	onTest: () -> Unit,
	onToggleSort: () -> Unit,
	onConnect: (NodeRow) -> Unit,
	onDisconnect: () -> Unit,
	onCopy: (String) -> Unit,
	onShare: (String) -> Unit,
	onCopyAll: () -> Unit,
	onShareAll: () -> Unit,
) {
	Column(modifier = Modifier.fillMaxSize()) {
		Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				PillButton(text = "Back", onClick = onCloseGroup)
				Spacer(Modifier.width(10.dp))
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = group.protocol?.label ?: "",
						style = MaterialTheme.typography.titleMedium,
					)
					Text(
						text = "${group.rows.size} of ${group.totalLines} loaded",
						style = MaterialTheme.typography.bodySmall,
					)
				}
			}
			Spacer(Modifier.height(8.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				PillButton(
					text = if (group.testing) "Stop test" else "Test",
					filled = true,
					enabled = group.rows.isNotEmpty(),
					onClick = onTest,
				)
				PillButton(
					text = if (group.sortedFastestFirst) "Fastest first" else "Original order",
					onClick = onToggleSort,
				)
				PillButton(text = "Copy all", onClick = onCopyAll)
				PillButton(text = "Share all", onClick = onShareAll)
			}
			if (group.testing) {
				Spacer(Modifier.height(10.dp))
				Text(
					text =
						if (group.target > 0) {
							"${group.phase} · ${group.done}/${group.target}"
						} else {
							group.phase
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
			}
		}
		LazyColumn(
			modifier = Modifier.fillMaxSize(),
			contentPadding = PaddingValues(
				start = 14.dp,
				end = 14.dp,
				top = 4.dp,
				bottom = 16.dp,
			),
			verticalArrangement = Arrangement.spacedBy(8.dp),
		) {
			itemsIndexed(group.rows) { _, row ->
				NodeCard(
					row = row,
					onConnect = { onConnect(row) },
					onDisconnect = onDisconnect,
					onCopy = onCopy,
					onShare = onShare,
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
					if (group.rows.size < group.totalLines) {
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
	onConnect: () -> Unit,
	onDisconnect: () -> Unit,
	onCopy: (String) -> Unit,
	onShare: (String) -> Unit,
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
				if (row.pingMs != null) {
					Text("${row.pingMs} ms", color = KaserPalette.Green, fontSize = 12.sp)
				}
				if (row.speedMbps != null) {
					Text(formatSpeed(row.speedMbps), color = KaserPalette.Amber, fontSize = 12.sp)
				}
				if (row.connected) {
					Text("connected", color = KaserPalette.Green, fontSize = 11.sp)
				}
			}
		}
		if (expanded) {
			Spacer(Modifier.height(10.dp))
			ThinDivider()
			Spacer(Modifier.height(10.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				if (row.connected) {
					PillButton(text = "Disconnect", filled = true, onClick = onDisconnect)
				} else {
					PillButton(text = "Connect", filled = true, onClick = onConnect)
				}
				PillButton(text = "Copy link", onClick = { onCopy(row.uri) })
			}
			Spacer(Modifier.height(8.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				PillButton(text = "Copy server", onClick = { onCopy("${row.server}:${row.port}") })
				PillButton(text = "Share", onClick = { onShare(row.uri) })
			}
		}
	}
}
