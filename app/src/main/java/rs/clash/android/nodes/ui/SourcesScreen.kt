package rs.clash.android.nodes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rs.clash.android.nodes.data.NodeSource

private data class Preset(
	val label: String,
	val url: String,
	val parts: Boolean = false,
)

private val PRESETS =
	listOf(
		Preset("Top", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/top.txt"),
		Preset("Verified", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/verified.txt"),
		Preset("Discovery", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/top_discovery.txt"),
		Preset("Curated", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/curated.txt"),
		Preset("VLESS only", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/protocols/vless.txt", parts = true),
		Preset("Trojan only", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/protocols/trojan.txt", parts = true),
		Preset("VMess only", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/protocols/vmess.txt", parts = true),
		Preset("Shadowsocks only", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/protocols/ss.txt", parts = true),
		Preset("Stable (huge)", "https://raw.githubusercontent.com/rtwo2/FastNodes/outputs/sub/stable.txt"),
	)

@Composable
fun SourcesScreen(
	state: NodesUiState,
	onRefresh: () -> Unit,
	onAddSource: (label: String, url: String, expandParts: Boolean) -> Unit,
	onRemoveSource: (String) -> Unit,
	onToggleSource: (NodeSource, Boolean) -> Unit,
	onSetAutoRefresh: (Boolean) -> Unit,
	onSetRefreshHours: (Int) -> Unit,
	onSetAllowLan: (Boolean) -> Unit,
	onSetIpv6: (Boolean) -> Unit,
) {
	var showAdd by remember { mutableStateOf(false) }
	var showAdvanced by remember { mutableStateOf(false) }

	Column(
		modifier =
			Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 14.dp, vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		SectionCard {
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = Alignment.CenterVertically,
			) {
				Column {
					Text("Sources", style = MaterialTheme.typography.titleMedium)
					Text("Updated ${formatTime(state.fetchedAt)}", style = MaterialTheme.typography.bodySmall)
				}
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					PillButton(text = "Add", onClick = { showAdd = true })
					PillButton(text = "Refresh", filled = true, enabled = state.busy == null, onClick = onRefresh)
				}
			}
			Spacer(Modifier.height(12.dp))
			if (state.sources.isEmpty()) {
				Text("No sources yet. Paste a link to start.", style = MaterialTheme.typography.bodySmall)
			}
			state.sources.forEachIndexed { index, source ->
				if (index > 0) {
					Spacer(Modifier.height(10.dp))
					ThinDivider()
					Spacer(Modifier.height(10.dp))
				}
				Row(
					modifier = Modifier.fillMaxWidth(),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Column(modifier = Modifier.weight(1f)) {
						Text(
							text = source.label,
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.SemiBold,
						)
						Text(
							text = source.url,
							style = MaterialTheme.typography.labelSmall,
							maxLines = 1,
						)
						val detail =
							when {
								source.lastError != null -> source.lastError
								source.lastCount > 0 -> "${source.lastCount} configs · ${formatTime(source.lastFetchedAt)}"
								else -> "not fetched yet"
							}
						Text(
							text = detail ?: "",
							style = MaterialTheme.typography.bodySmall,
							color = if (source.lastError != null) KaserPalette.Danger else KaserPalette.TextDim,
						)
					}
					Switch(
						checked = source.enabled,
						onCheckedChange = { onToggleSource(source, it) },
					)
					PillButton(text = "Remove", onClick = { onRemoveSource(source.id) })
				}
			}
		}

		SectionCard {
			Text("FastNodes feeds", style = MaterialTheme.typography.titleMedium)
			Text(
				"One tap adds a published feed. Bigger feeds take longer to download.",
				style = MaterialTheme.typography.bodySmall,
			)
			Spacer(Modifier.height(10.dp))
			FlowChips { preset ->
				PillButton(text = preset.label) {
					onAddSource(preset.label, preset.url, preset.parts)
				}
			}
		}

		SectionCard {
			Row(
				modifier =
					Modifier
						.fillMaxWidth()
						.clickable { showAdvanced = !showAdvanced },
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text("Advanced", style = MaterialTheme.typography.titleMedium)
				Text(if (showAdvanced) "Hide" else "Show", style = MaterialTheme.typography.labelLarge)
			}
			if (showAdvanced) {
				Spacer(Modifier.height(10.dp))
				ToggleRow(
					title = "Daily refresh",
					subtitle = "Pull the feeds again in the background",
					checked = state.autoRefresh,
					onChange = onSetAutoRefresh,
				)
				Spacer(Modifier.height(8.dp))
				Text("Refresh every", style = MaterialTheme.typography.bodySmall)
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					listOf(6, 12, 24, 48).forEach { hours ->
						PillButton(
							text = "${hours}h",
							filled = state.refreshHours == hours,
							onClick = { onSetRefreshHours(hours) },
						)
					}
				}
				Spacer(Modifier.height(8.dp))
				ToggleRow(
					title = "Allow LAN",
					subtitle = "Share the tunnel with this device's local network",
					checked = state.allowLan,
					onChange = onSetAllowLan,
				)
				ToggleRow(
					title = "IPv6",
					subtitle = "Route IPv6 traffic through the tunnel",
					checked = state.ipv6,
					onChange = onSetIpv6,
				)
			}
		}

		SectionCard {
			Text("How it works", style = MaterialTheme.typography.titleMedium)
			Text(
				"Paste any feed link. Kaser Nodes downloads it, sorts every config by protocol, " +
					"and connects the one you tap. Testing measures ping and speed through the config itself.",
				style = MaterialTheme.typography.bodySmall,
			)
		}
	}

	if (showAdd) {
		AddSourceDialog(
			onDismiss = { showAdd = false },
			onConfirm = { label, url, parts ->
				showAdd = false
				onAddSource(label, url, parts)
			},
		)
	}
}

@Composable
private fun AddSourceDialog(
	onDismiss: () -> Unit,
	onConfirm: (label: String, url: String, expandParts: Boolean) -> Unit,
) {
	var label by remember { mutableStateOf("") }
	var url by remember { mutableStateOf("") }
	var parts by remember { mutableStateOf(false) }
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text("Add source") },
		text = {
			Column {
				OutlinedTextField(
					value = url,
					onValueChange = { url = it },
					label = { Text("Feed or repo link") },
					singleLine = false,
					modifier = Modifier.fillMaxWidth(),
				)
				Spacer(Modifier.height(10.dp))
				OutlinedTextField(
					value = label,
					onValueChange = { label = it },
					label = { Text("Name (optional)") },
					singleLine = true,
					modifier = Modifier.fillMaxWidth(),
				)
				Spacer(Modifier.height(10.dp))
				ToggleRow(
					title = "Chunked feed",
					subtitle = "Follow _part2, _part3... for big feeds",
					checked = parts,
					onChange = { parts = it },
				)
			}
		},
		confirmButton = {
			TextButton(
				enabled = url.isNotBlank(),
				onClick = { onConfirm(label, url, parts) },
			) { Text("Add") }
		},
		dismissButton = {
			TextButton(onClick = onDismiss) { Text("Cancel") }
		},
	)
}

@Composable
private fun ToggleRow(
	title: String,
	subtitle: String,
	checked: Boolean,
	onChange: (Boolean) -> Unit,
) {
	Row(
		modifier =
			Modifier
				.fillMaxWidth()
				.padding(vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Column(modifier = Modifier.weight(1f)) {
			Text(title, style = MaterialTheme.typography.bodyMedium)
			Text(subtitle, style = MaterialTheme.typography.bodySmall)
		}
		Switch(checked = checked, onCheckedChange = onChange)
	}
}

/** Wraps chips onto new lines without a lazy grid, so the card keeps its natural height. */
@Composable
private fun FlowChips(content: @Composable (Preset) -> Unit) {
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		// two a row, each half the width: a label never has to break to fit
		PRESETS.chunked(2).forEach { row ->
			Row(
				modifier = Modifier.fillMaxWidth(),
				horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				row.forEach { preset ->
					Box(
						modifier =
							Modifier
								.weight(1f)
								.clip(RoundedCornerShape(50))
								.background(KaserPalette.SurfaceHigh),
						contentAlignment = Alignment.Center,
					) {
						content(preset)
					}
				}
				if (row.size == 1) Spacer(Modifier.weight(1f))
			}
		}
	}
}
