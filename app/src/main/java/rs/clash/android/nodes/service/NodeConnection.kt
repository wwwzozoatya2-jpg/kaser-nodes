package rs.clash.android.nodes.service

import android.content.Context
import androidx.core.content.edit
import com.kaser.nodes.config.ClashConfigBuilder
import com.kaser.nodes.config.ProxyNode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import rs.clash.android.data.AppData
import rs.clash.android.data.FfiClashRepository
import rs.clash.android.nodes.data.SourceStore
import rs.clash.android.service.VpnController
import rs.clash.android.service.VpnSessionState
import rs.clash.android.service.VpnStartResult
import java.io.File

/**
 * Turns a chosen config into a running tunnel: writes the engine file, points the existing VPN
 * service at it, starts or restarts the session, then selects the config inside the group.
 */
class NodeConnection(
	context: Context,
) {
	private val appContext = context.applicationContext
	private val store = SourceStore(appContext)
	private val configDir = File(appContext.filesDir, "configs").apply { mkdirs() }

	private companion object {
		/** Where the VPN service leaves the reason it could not start the core. */
		const val ENGINE_ERROR_FILE = "engine_error.txt"
	}

	data class Outcome(
		val started: Boolean,
		val needsPermission: android.content.Intent? = null,
		val error: String? = null,
	)

	fun builderOptions(): ClashConfigBuilder.Options =
		ClashConfigBuilder.Options(
			allowLan = store.allowLan,
			ipv6 = store.ipv6,
		)

	/** Writes the engine file for [nodes] unless an identical one is already on disk. */
	fun writeConfig(
		nodes: List<ProxyNode>,
		groupName: String = ClashConfigBuilder.DEFAULT_GROUP,
		forTest: Boolean = false,
	): Pair<File, List<String>> {
		val options = builderOptions().copy(groupName = groupName, systemDns = forTest)
		val built = ClashConfigBuilder.build(nodes, options)
		val hash = built.yaml.hashCode().toUInt().toString(16)
		val file = File(configDir, "nodes-$hash.yaml")
		if (!file.isFile || file.length() == 0L) {
			file.writeText(built.yaml)
			configDir.listFiles()?.forEach { stale ->
				if (stale.name != file.name) stale.delete()
			}
		}
		return file to built.names
	}

	private fun applyEngineSettings() {
		val prefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
		prefs.edit {
			putBoolean("ipv6", store.ipv6)
			putBoolean("allow_lan", store.allowLan)
			putString("app_filter_mode", "ALL")
			putBoolean("fake_ip", false)
		}
	}

	private fun pointProfileAt(file: File) {
		appContext
			.getSharedPreferences("file_prefs", Context.MODE_PRIVATE)
			.edit { putString("profile_path", file.absolutePath) }
	}

	/**
	 * Starts the tunnel for [nodes] and selects [nodeName] in the group. A session that is
	 * already running is restarted only when the engine file changed.
	 */
	suspend fun connect(
		nodes: List<ProxyNode>,
		nodeName: String,
		groupName: String = ClashConfigBuilder.DEFAULT_GROUP,
	): Outcome {
		if (nodes.isEmpty()) return Outcome(started = false, error = "No config to connect")
		val (file, names) = writeConfig(nodes, groupName)
		applyEngineSettings()
		val previous =
			appContext.getSharedPreferences("file_prefs", Context.MODE_PRIVATE).getString("profile_path", null)
		pointProfileAt(file)
		val vpn = AppData.vpn
		// Without an observer nothing publishes the session state, so a stopped mirror would look
		// like a dead engine before the service has even started.
		vpn.attach()
		try {
			val result =
				try {
					startOrRestart(vpn, previous != file.absolutePath)
				} catch (e: Exception) {
					return Outcome(started = false, error = e.message ?: "Could not start the tunnel")
				}
			when (result) {
				is VpnStartResult.PermissionRequired -> return Outcome(started = false, needsPermission = result.intent)
				VpnStartResult.MissingProfile -> return Outcome(started = false, error = "Config file was not written")
				VpnStartResult.Started -> Unit
			}
			awaitReady(vpn)?.let { return Outcome(started = false, error = it) }
			val target = nodeName.takeIf { names.contains(it) } ?: names.firstOrNull()
			if (target != null) {
				runCatching { AppData.core.selectProxy(groupName, target) }
			}
			return Outcome(started = true)
		} finally {
			vpn.detach()
		}
	}

	/** Loads [nodes] into the engine without changing the running tunnel, for delay/speed tests. */
	suspend fun prepareEngine(
		nodes: List<ProxyNode>,
		groupName: String = ClashConfigBuilder.DEFAULT_GROUP,
	): Outcome {
		if (nodes.isEmpty()) return Outcome(started = false, error = "Nothing to test")
		val (file, _) = writeConfig(nodes, groupName, forTest = true)
		applyEngineSettings()
		val previous =
			appContext.getSharedPreferences("file_prefs", Context.MODE_PRIVATE).getString("profile_path", null)
		pointProfileAt(file)
		val vpn = AppData.vpn
		vpn.attach()
		try {
			val result =
				try {
					startOrRestart(vpn, previous != file.absolutePath)
				} catch (e: Exception) {
					return Outcome(started = false, error = e.message ?: "Could not start the engine")
				}
			when (result) {
				is VpnStartResult.PermissionRequired -> return Outcome(started = false, needsPermission = result.intent)
				VpnStartResult.MissingProfile -> return Outcome(started = false, error = "Config file was not written")
				VpnStartResult.Started -> Unit
			}
			awaitReady(vpn)?.let { return Outcome(started = false, error = it) }
			return Outcome(started = true)
		} finally {
			vpn.detach()
		}
	}

	private suspend fun startOrRestart(
		vpn: VpnController,
		profileChanged: Boolean,
	): VpnStartResult {
		val wasRunning = vpn.session.value.running
		return when {
			wasRunning && profileChanged -> vpn.restart()
			wasRunning -> VpnStartResult.Started
			else -> vpn.start()
		}
	}

	/**
	 * Waits for the core to report ready and says plainly why it did not: the service's own words
	 * when it left a reason behind, a timeout when it stayed silent.
	 */
	private suspend fun awaitReady(vpn: VpnController): String? {
		val started = withTimeoutOrNull(20_000) { vpn.session.first { it.running } }
		if (started == null) {
			return engineReason() ?: "The VPN service did not start in 20 seconds"
		}
		// A test batch carries thousands of configs, so the core is given room to load them.
		val settled = withTimeoutOrNull(90_000) { vpn.session.first { it.coreReady || !it.running } }
		if (settled == null) {
			return engineReason() ?: "The engine did not finish loading the configs in 90 seconds"
		}
		if (settled !is VpnSessionState.Ready) {
			return engineReason() ?: "The engine stopped before it was ready"
		}
		return null
	}

	private fun engineReason(): String? =
		runCatching {
			File(appContext.filesDir, ENGINE_ERROR_FILE)
				.takeIf { it.isFile }
				?.readText()
				?.trim()
				?.takeIf { it.isNotEmpty() }
		}.getOrNull()

	fun mixedPort(): Int? = AppData.vpn.session.value.mixedPort

	fun stop() {
		AppData.vpn.stop()
	}

	fun controller(): FfiClashRepository = AppData.core
}
