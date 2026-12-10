package rs.clash.android.nodes.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NodesApp() {
	KaserNodesTheme {
		val vm: NodesViewModel = viewModel()
		val state by vm.state.collectAsState()
		val group by vm.group.collectAsState()
		val permission by vm.permissionIntent.collectAsState()
		var tab by rememberSaveable { mutableStateOf(0) }

		val context = LocalContext.current
		val copy: (String) -> Unit = remember(context) {
			{ text: String ->
				val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
				manager.setPrimaryClip(ClipData.newPlainText("Kaser Nodes config", text))
			}
		}
		val share: (String) -> Unit = remember(context) {
			{ text: String ->
				val send =
					Intent(Intent.ACTION_SEND).apply {
						type = "text/plain"
						putExtra(Intent.EXTRA_TEXT, text)
					}
				context.startActivity(Intent.createChooser(send, "Share config"))
			}
		}

		val launcher =
			rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
				vm.onPermissionResult(result.resultCode == android.app.Activity.RESULT_OK)
			}
		LaunchedEffect(permission) {
			permission?.let { launcher.launch(it) }
		}

		if (state.showNodeNotice) {
			AlertDialog(
				onDismissRequest = vm::acknowledgeNodeNotice,
				confirmButton = {
					TextButton(onClick = vm::acknowledgeNodeNotice) {
						Text("I understand")
					}
				},
				title = { Text("Before you connect") },
				text = {
					Text(
						"Nodes come from public third-party feeds. Top and verified are freshness " +
							"labels from the feed, not a safety guarantee. Whoever runs a node can see " +
							"the traffic that passes through it. Connect only if you accept that.",
					)
				},
			)
		}

		Column(
			modifier =
				Modifier
					.fillMaxSize()
					.background(KaserPalette.Black),
		) {
			Header(state = state, onDisconnect = vm::disconnect)
			Banner(state = state, onDismissNote = vm::consumeNote, onDismissError = vm::consumeError)
			if (state.showTestWarning) {
				AlertDialog(
					onDismissRequest = vm::dismissTestWarning,
					title = { Text("Testing switches your connection") },
					text = {
						Text(
							"You are connected. A test points the tunnel at the configs being measured, " +
								"so your current connection is replaced while it runs. Disconnect first, " +
								"or continue and it will switch.",
						)
					},
					confirmButton = {
						TextButton(onClick = vm::testAfterDisconnect) { Text("Disconnect and test") }
					},
					dismissButton = {
						Row {
							TextButton(onClick = vm::testAnyway) { Text("Test anyway") }
							TextButton(onClick = vm::dismissTestWarning) { Text("Cancel") }
						}
					},
				)
			}
			Box(modifier = Modifier.weight(1f)) {
				when (tab) {
					0 ->
						SourcesScreen(
							state = state,
							onRefresh = vm::refreshAll,
							onAddSource = vm::addSource,
							onRemoveSource = vm::removeSource,
							onToggleSource = vm::setSourceEnabled,
							onSetAutoRefresh = vm::setAutoRefresh,
							onSetRefreshHours = vm::setRefreshHours,
							onSetAllowLan = vm::setAllowLan,
							onSetIpv6 = vm::setIpv6,
						)
					1 ->
						GroupsScreen(
							state = state,
							group = group,
							onOpenGroup = vm::openSummary,
							onCloseGroup = vm::closeGroup,
							onLoadMore = vm::loadMore,
							onTest = vm::testLoaded,
							onTestProtocol = vm::testProtocol,
							onTestAll = vm::testAll,
							onToggleSort = vm::toggleSort,
							onSetConcurrency = vm::setTestConcurrency,
							onConnect = vm::connect,
							onDisconnect = vm::disconnect,
							onCopy = copy,
							onShare = share,
							onCopyAll = { copy(vm.loadedUris().joinToString("\n")) },
							onShareAll = { share(vm.loadedUris().joinToString("\n")) },
							onCountry = vm::setCountry,
							onSearch = vm::openSearch,
							onOpenFavourites = vm::openFavourites,
							onFavourite = vm::toggleFavourite,
						)
					else ->
						SettingsScreen(
							state = state,
							onRefresh = vm::refreshAll,
							onSetAutoRefresh = vm::setAutoRefresh,
							onSetRefreshHours = vm::setRefreshHours,
							onSetAllowLan = vm::setAllowLan,
							onSetIpv6 = vm::setIpv6,
							onSetConcurrency = vm::setTestConcurrency,
						)
				}
			}
			BottomBar(
				tab = tab,
				onSelect = { selected ->
					tab = selected
					if (selected != 1) vm.closeGroup()
				},
			)
		}
	}
}

@Composable
private fun Header(
	state: NodesUiState,
	onDisconnect: () -> Unit,
) {
	Column(
		modifier =
			Modifier
				.fillMaxWidth()
				.background(KaserPalette.Surface)
				.statusBarsPadding()
				.padding(horizontal = 18.dp, vertical = 14.dp),
	) {
		Row(
			modifier = Modifier.fillMaxWidth(),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.SpaceBetween,
		) {
			Column {
				Text("Kaser Nodes", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = KaserPalette.Green)
				Text(
					text = if (state.vpnRunning) "Connected" else "${state.totalConfigs} configs ready",
					style = MaterialTheme.typography.bodySmall,
				)
			}
			if (state.vpnRunning) {
				PillButton(text = "Disconnect", filled = false, onClick = onDisconnect)
			}
		}
		val busy = state.busy
		if (busy != null) {
			Spacer(Modifier.height(10.dp))
			Row(verticalAlignment = Alignment.CenterVertically) {
				Box(
					modifier =
						Modifier
							.size(8.dp)
							.clip(RoundedCornerShape(50))
							.background(KaserPalette.Green),
				)
				Spacer(Modifier.size(8.dp))
				Text(busy, style = MaterialTheme.typography.bodySmall)
			}
		}
	}
}

@Composable
private fun Banner(
	state: NodesUiState,
	onDismissNote: () -> Unit,
	onDismissError: () -> Unit,
) {
	val error = state.error
	val note = state.note
	val text: String
	val color: Color
	val dismiss: () -> Unit
	when {
		error != null -> {
			text = error
			color = KaserPalette.Danger
			dismiss = onDismissError
		}
		note != null -> {
			text = note
			color = KaserPalette.Green
			dismiss = onDismissNote
		}
		else -> return
	}
	Row(
		modifier =
			Modifier
				.fillMaxWidth()
				.background(color.copy(alpha = 0.12f))
				.clickable { dismiss() }
				.padding(horizontal = 18.dp, vertical = 8.dp),
	) {
		Text(text, color = color, style = MaterialTheme.typography.bodySmall)
	}
}

@Composable
private fun BottomBar(
	tab: Int,
	onSelect: (Int) -> Unit,
) {
	Row(
		modifier =
			Modifier
				.fillMaxWidth()
				.background(KaserPalette.Surface)
				.padding(vertical = 10.dp),
		horizontalArrangement = Arrangement.SpaceEvenly,
	) {
		BottomTab("Sources", tab == 0) { onSelect(0) }
		BottomTab("Nodes", tab == 1) { onSelect(1) }
		BottomTab("Settings", tab == 2) { onSelect(2) }
	}
}

@Composable
private fun BottomTab(
	label: String,
	selected: Boolean,
	onClick: () -> Unit,
) {
	Column(
		horizontalAlignment = Alignment.CenterHorizontally,
		modifier =
			Modifier
				.clip(RoundedCornerShape(12.dp))
				.clickable(onClick = onClick)
				.padding(horizontal = 22.dp, vertical = 4.dp),
	) {
		Text(
			text = label,
			color = if (selected) KaserPalette.Green else KaserPalette.TextDim,
			fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
			fontSize = 13.sp,
			textAlign = TextAlign.Center,
		)
		Spacer(Modifier.height(4.dp))
		Box(
			modifier =
				Modifier
					.size(width = 18.dp, height = 2.dp)
					.clip(RoundedCornerShape(50))
					.background(if (selected) KaserPalette.Green else Color.Transparent),
		)
	}
}

/** Small rounded action, used for the secondary actions on cards. */
@Composable
internal fun PillButton(
	text: String,
	filled: Boolean = false,
	enabled: Boolean = true,
	onClick: () -> Unit,
) {
	Box(
		modifier =
			Modifier
				.clip(RoundedCornerShape(50))
				.background(if (filled) KaserPalette.Green else KaserPalette.SurfaceHigh)
				.clickable(enabled = enabled, onClick = onClick)
				.padding(horizontal = 14.dp, vertical = 7.dp),
	) {
		Text(
			text = text,
			color = if (!enabled) KaserPalette.TextDim else if (filled) KaserPalette.Black else KaserPalette.Green,
			fontSize = 12.sp,
			fontWeight = FontWeight.SemiBold,
		)
	}
}

@Composable
internal fun SectionCard(
	modifier: Modifier = Modifier,
	content: @Composable () -> Unit,
) {
	Column(
		modifier =
			modifier
				.fillMaxWidth()
				.clip(RoundedCornerShape(16.dp))
				.background(KaserPalette.Surface)
				.padding(14.dp),
	) {
		content()
	}
}

@Composable
internal fun ThinDivider() {
	Box(
		modifier =
			Modifier
				.fillMaxWidth()
				.height(1.dp)
				.background(KaserPalette.Stroke),
	)
}

internal fun formatTime(millis: Long): String {
	if (millis <= 0L) return "never"
	return SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(millis))
}

internal fun formatSpeed(mbps: Double?): String =
	when {
		mbps == null -> ""
		mbps >= 10 -> String.format(Locale.US, "%.0f Mbps", mbps)
		mbps >= 1 -> String.format(Locale.US, "%.1f Mbps", mbps)
		else -> String.format(Locale.US, "%.2f Mbps", mbps)
	}
