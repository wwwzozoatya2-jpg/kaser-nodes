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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen(
	state: NodesUiState,
	onRefresh: () -> Unit,
	onSetAutoRefresh: (Boolean) -> Unit,
	onSetRefreshHours: (Int) -> Unit,
	onSetAllowLan: (Boolean) -> Unit,
	onSetIpv6: (Boolean) -> Unit,
) {
	val context = LocalContext.current
	var showAbout by remember { mutableStateOf(false) }
	val version =
		remember(context) {
			runCatching {
				context.packageManager.getPackageInfo(context.packageName, 0).versionName
			}.getOrNull() ?: "1.0"
		}

	Column(
		modifier =
			Modifier
				.fillMaxWidth()
				.verticalScroll(rememberScrollState())
				.padding(horizontal = 14.dp, vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		SectionCard {
			Text("Refresh", style = MaterialTheme.typography.titleMedium)
			Spacer(Modifier.height(6.dp))
			SettingToggle(
				title = "Daily refresh",
				subtitle = "Pull every source again in the background",
				checked = state.autoRefresh,
				onChange = onSetAutoRefresh,
			)
			Spacer(Modifier.height(6.dp))
			Text("How often", style = MaterialTheme.typography.bodySmall)
			Spacer(Modifier.height(6.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				listOf(6, 12, 24, 48).forEach { hours ->
					PillButton(
						text = "${hours}h",
						filled = state.refreshHours == hours,
						onClick = { onSetRefreshHours(hours) },
					)
				}
			}
			Spacer(Modifier.height(10.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				PillButton(text = "Refresh now", filled = true, enabled = state.busy == null, onClick = onRefresh)
				Text(
					text = "Last: ${formatTime(state.fetchedAt)}",
					style = MaterialTheme.typography.bodySmall,
					modifier = Modifier.padding(top = 8.dp),
				)
			}
		}

		SectionCard {
			Text("Tunnel", style = MaterialTheme.typography.titleMedium)
			Spacer(Modifier.height(6.dp))
			SettingToggle(
				title = "Allow LAN",
				subtitle = "Let other devices on this network use the tunnel",
				checked = state.allowLan,
				onChange = onSetAllowLan,
			)
			SettingToggle(
				title = "IPv6",
				subtitle = "Route IPv6 traffic through the tunnel",
				checked = state.ipv6,
				onChange = onSetIpv6,
			)
		}

		SectionCard {
			Row(
				modifier =
					Modifier
						.fillMaxWidth()
						.clickable { showAbout = !showAbout },
				horizontalArrangement = Arrangement.SpaceBetween,
				verticalAlignment = Alignment.CenterVertically,
			) {
				Column {
					Text("About", style = MaterialTheme.typography.titleMedium)
					Text("Kaser Nodes $version", style = MaterialTheme.typography.bodySmall)
				}
				Text(if (showAbout) "Hide" else "Show", style = MaterialTheme.typography.labelLarge)
			}
			if (showAbout) {
				Spacer(Modifier.height(10.dp))
				Text(
					"Configs come from public feeds other people run. They are not private servers, " +
						"they can stop working at any moment, and their speed changes through the day. " +
						"Test before you rely on one.",
					style = MaterialTheme.typography.bodySmall,
				)
				Spacer(Modifier.height(8.dp))
				Text("No ads, no tracking, no analytics.", style = MaterialTheme.typography.bodySmall)
			}
		}
	}
}

@Composable
private fun SettingToggle(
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
