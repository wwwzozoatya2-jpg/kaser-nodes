package rs.clash.android.nodes.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.kaser.nodes.config.ClashConfigBuilder
import com.kaser.nodes.config.Protocol
import com.kaser.nodes.config.ProxyNode
import com.kaser.nodes.config.ProxyUriParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rs.clash.android.MainActivity
import rs.clash.android.R
import rs.clash.android.data.AppData
import rs.clash.android.nodes.data.NodeRepository
import rs.clash.android.nodes.data.ResultStore
import rs.clash.android.nodes.data.SourceStore
import rs.clash.android.nodes.net.DirectProbe
import rs.clash.android.nodes.net.NodeTester

/**
 * Runs a full test of the current selection in the foreground, so leaving the app or turning the
 * screen off does not stop it. The ongoing notification carries the progress and a stop action,
 * and every result is written to [ResultStore] as it arrives, so reopening the app shows the
 * ranking that was reached.
 */
class NodeTestService : Service() {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private var job: Job? = null
	private var wakeLock: PowerManager.WakeLock? = null
	private var lastNotified = 0L

	companion object {
		private const val CHANNEL_ID = "node_test"
		private const val NOTIFICATION_ID = 41
		private const val ACTION_START = "rs.clash.android.nodes.TEST_START"
		private const val ACTION_STOP = "rs.clash.android.nodes.TEST_STOP"
		private const val EXTRA_MODE = "mode"
		private const val EXTRA_PROTOCOL = "protocol"
		private const val EXTRA_TRANSPORT = "transport"
		private const val EXTRA_SECURITY = "security"
		private const val EXTRA_COUNTRY = "country"
		private const val EXTRA_QUERY = "query"
		private const val EXTRA_TITLE = "title"
		private const val EXTRA_CONCURRENCY = "concurrency"
		/** Configs per engine session: the core is restarted with a fresh config for each batch. */
		private const val ENGINE_BATCH = 4000
		/** The core's own ceiling on probes in flight; above it the run is batched at this rate. */
		private const val CORE_MAX_CONCURRENCY = 256
		private const val SPEED_SAMPLE = 10
		private const val WAKE_LOCK_TIMEOUT_MS = 45 * 60 * 1000L

		/** Starts a run over the current selection. */
		fun start(
			context: Context,
			mode: String,
			protocol: String?,
			transport: String,
			security: String,
			country: String?,
			query: String,
			title: String,
			concurrency: Int,
		) {
			val intent =
				Intent(context, NodeTestService::class.java)
					.setAction(ACTION_START)
					.putExtra(EXTRA_MODE, mode)
					.putExtra(EXTRA_PROTOCOL, protocol)
					.putExtra(EXTRA_TRANSPORT, transport)
					.putExtra(EXTRA_SECURITY, security)
					.putExtra(EXTRA_COUNTRY, country)
					.putExtra(EXTRA_QUERY, query)
					.putExtra(EXTRA_TITLE, title)
					.putExtra(EXTRA_CONCURRENCY, concurrency)
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
				context.startForegroundService(intent)
			} else {
				context.startService(intent)
			}
		}

		/** Stops the run that is in progress; everything measured so far stays saved. */
		fun stop(context: Context) {
			context.startService(Intent(context, NodeTestService::class.java).setAction(ACTION_STOP))
		}
	}

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onStartCommand(
		intent: Intent?,
		flags: Int,
		startId: Int,
	): Int {
		when (intent?.action) {
			ACTION_STOP -> {
				stopRun(stoppedByUser = true)
				return START_NOT_STICKY
			}
			ACTION_START -> startRun(intent)
		}
		return START_NOT_STICKY
	}

	override fun onDestroy() {
		job?.cancel()
		releaseWakeLock()
		super.onDestroy()
	}

	private fun startRun(intent: Intent) {
		job?.cancel()
		val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
		NodeTestRunner.status.value =
			NodeTestRunner.Status(running = true, title = title, phase = "Preparing")
		startForeground(NOTIFICATION_ID, buildNotification("Preparing", 0, 0, null))
		acquireWakeLock()
		val store = ResultStore(applicationContext)
		val connection = NodeConnection(applicationContext)
		val tester = NodeTester(AppData.core)
		job =
			scope.launch {
				try {
					val requested = intent.getIntExtra(EXTRA_CONCURRENCY, 50).coerceAtLeast(1)
					val concurrency = minOf(requested, CORE_MAX_CONCURRENCY)
					val concurrencyNote =
						if (requested > CORE_MAX_CONCURRENCY) {
							"$requested at once is above what the core takes, so it runs $CORE_MAX_CONCURRENCY at a time"
						} else {
							"$concurrency at a time"
						}
					val lines = selection(intent)
					if (lines.isEmpty()) {
						NodeTestRunner.status.value =
							NodeTestRunner.Status(error = "Nothing in this list to test", title = title)
						return@launch
					}
					val total = lines.size
					var done = 0
					var bestPing: Int? = null
					var bestName = ""
					val startedAt = System.currentTimeMillis()
					// A tunnel that is already up is his, not ours: nothing in this run may restart it.
					val connectedAtStart = AppData.vpn.session.value.running
					NodeTestRunner.status.value =
						NodeTestRunner.Status(
							running = true,
							title = title,
							phase = "Measuring ping",
							total = total,
							concurrency = concurrency,
							concurrencyNote = concurrencyNote,
						)
					// First pass: does the node answer at all? A plain TCP connection plus the TLS
					// handshake the config expects, made from the phone's own network, so the answer never
					// depends on the tunnel, on the engine, or on any probe URL.
					val prober = DirectProbe(applicationContext)
					val allNodes = ArrayList<ProxyNode>(lines.size)
					for (line in lines) ProxyUriParser.parseLine(line)?.let { allNodes.add(it) }
					val direct = ArrayList<ProxyNode>(allNodes.size)
					val engineOnly = ArrayList<ProxyNode>()
					for (node in allNodes) if (prober.supported(node)) direct.add(node) else engineOnly.add(node)
					val reachable = HashMap<String, Int>(direct.size)
					val reachableNodes = ArrayList<ProxyNode>(direct.size)
					suspend fun record(node: ProxyNode, pingMs: Int?) {
						done++
						val at = System.currentTimeMillis()
						// A config that did not answer is stored too, so the row keeps saying so.
						store.put(node.uri, pingMs = pingMs ?: -1, at = at)
						NodeTestRunner.results.tryEmit(NodeTestRunner.Result(node.uri, pingMs, at))
						if (pingMs != null) {
							val previousBest = bestPing
							if (previousBest == null || pingMs < previousBest) {
								bestPing = pingMs
								bestName = node.name
							}
						}
						NodeTestRunner.status.value =
							NodeTestRunner.Status(
								running = true,
								title = title,
								phase = if (connectedAtStart) "Reachability only \u00b7 your connection stays up" else "Measuring ping",
								done = done,
								total = total,
								bestPing = bestPing,
								bestName = bestName,
								concurrency = concurrency,
								concurrencyNote = concurrencyNote,
								perSecond = rate(done, startedAt),
							)
						notifyThrottled(done, total, bestPing, concurrency)
					}
					if (direct.isNotEmpty()) {
						NodeTestRunner.status.value =
							NodeTestRunner.Status(
								running = true,
								title = title,
								phase = "Checking reachability",
								done = done,
								total = total,
								concurrency = concurrency,
								concurrencyNote = concurrencyNote,
								perSecond = rate(done, startedAt),
							)
						prober.probeAll(direct, concurrency) { node, probe ->
							val ping = probe.pingMs
							withContext(Dispatchers.Main) {
								if (ping != null) {
									reachable[node.uri] = ping
									reachableNodes.add(node)
								} else {
									record(node, null)
								}
							}
						}
					}
					// Second pass: the configs that answered get a real request through the engine, so a
					// number on a row means the node carries traffic and not only that its port is open.
					val toMeasure = ArrayList<ProxyNode>(reachableNodes.size + engineOnly.size)
					toMeasure.addAll(reachableNodes)
					toMeasure.addAll(engineOnly)
					// Loading configs into the engine restarts the session, so it never happens while a
					// tunnel is up: his connection stays exactly as it is, and the rows report what the
					// reachability pass measured instead.
					val measuringThroughEngine = !AppData.vpn.session.value.running
					if (!measuringThroughEngine) {
						for (node in reachableNodes) withContext(Dispatchers.Main) { record(node, reachable[node.uri]) }
					}
					for (batch in if (measuringThroughEngine) toMeasure.chunked(ENGINE_BATCH) else emptyList()) {
						val prepared = connection.prepareEngine(batch)
						if (!prepared.started) {
							// Say what stopped it. A permission prompt is asked for out loud instead of
							// ending the run with a sentence he cannot act on.
							val permission = prepared.needsPermission
							if (permission != null) {
								runCatching { startActivity(permission.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
							}
							// Keep what the reachability pass found instead of throwing the run away.
							for (node in batch) withContext(Dispatchers.Main) { record(node, reachable[node.uri]) }
							NodeTestRunner.status.value =
								NodeTestRunner.Status(
									error = prepared.error ?: if (permission != null) "Allow the VPN connection, then test again" else "The engine did not start",
									title = title,
									done = done,
									total = total,
								)
							return@launch
						}
						val names = ClashConfigBuilder.uniqueNames(batch)
						val byName = HashMap<String, ProxyNode>(names.size)
						batch.forEachIndexed { index, node -> names.getOrNull(index)?.let { byName[it] = node } }
						NodeTestRunner.status.value =
							NodeTestRunner.Status(
								running = true,
								title = title,
								phase = "Measuring ping",
								done = done,
								total = total,
								bestPing = bestPing,
								bestName = bestName,
								concurrency = concurrency,
								concurrencyNote = concurrencyNote,
								perSecond = rate(done, startedAt),
							)
						tester.pingAll(names, concurrency = concurrency) { name, measurement ->
							val node = byName[name]
							if (node != null) {
								withContext(Dispatchers.Main) { record(node, measurement.pingMs) }
							}
						}
					}
					// Speed is measured only for the quickest handful: the engine selects one config at a time.
					val quickest = store.fastest(SPEED_SAMPLE)
					val port = connection.mixedPort()
					if (measuringThroughEngine && port != null && quickest.isNotEmpty()) {
						val quickNodes = ArrayList<ProxyNode>(quickest.size)
						for (uri in quickest) ProxyUriParser.parseLine(uri)?.let { quickNodes.add(it) }
						val prepared = connection.prepareEngine(quickNodes)
						if (prepared.started) {
							val names = ClashConfigBuilder.uniqueNames(quickNodes)
							val nameToUri = HashMap<String, String>(names.size)
							quickNodes.forEachIndexed { index, node -> names.getOrNull(index)?.let { nameToUri[it] = node.uri } }
							var speedDone = 0
							NodeTestRunner.status.value =
								NodeTestRunner.Status(
									running = true,
									title = title,
									phase = "Measuring speed on the ${quickest.size} fastest",
									done = speedDone,
									total = quickest.size,
									bestPing = bestPing,
									bestName = bestName,
								)
							tester.speedTest(ClashConfigBuilder.DEFAULT_GROUP, names, port) { engineName, measurement ->
								speedDone++
								val uri = nameToUri[engineName]
								if (uri != null && measurement.speedMbps != null) store.put(uri, speedMbps = measurement.speedMbps)
								NodeTestRunner.status.value =
									NodeTestRunner.Status(
										running = true,
										title = title,
										phase = "Measuring speed on the ${quickest.size} fastest",
										done = speedDone,
										total = quickest.size,
										bestPing = bestPing,
										bestName = bestName,
									)
							}
						}
					}
					store.prune()
					NodeTestRunner.status.value =
						NodeTestRunner.Status(
							running = false,
							title = title,
							phase = "Done",
							done = done,
							total = total,
							bestPing = bestPing,
							bestName = bestName,
						)
				} catch (e: kotlinx.coroutines.CancellationException) {
					NodeTestRunner.status.value =
						NodeTestRunner.status.value.copy(running = false, phase = "Stopped")
				} catch (e: Exception) {
					NodeTestRunner.status.value =
						NodeTestRunner.Status(error = e.message ?: "The test stopped", title = title)
				} finally {
					finishForeground()
				}
			}
	}

	private suspend fun selection(intent: Intent): List<String> {
		val repository = NodeRepository(applicationContext, SourceStore(applicationContext))
		val country = intent.getStringExtra(EXTRA_COUNTRY)
		return when (intent.getStringExtra(EXTRA_MODE) ?: "group") {
			"favourites" -> repository.favourites()
			"search" -> repository.catalog().search(intent.getStringExtra(EXTRA_QUERY).orEmpty(), country, 0, 200_000)
			else -> {
				val protocol = intent.getStringExtra(EXTRA_PROTOCOL) ?: return emptyList()
				repository
					.catalog()
					.lines(
						Protocol.valueOf(protocol),
						intent.getStringExtra(EXTRA_TRANSPORT).orEmpty(),
						intent.getStringExtra(EXTRA_SECURITY).orEmpty(),
						country,
					)
			}
		}
	}

	/** Finished configs per second since the run started, rounded down. */
	private fun rate(
		done: Int,
		startedAt: Long,
	): Int {
		val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
		return (done * 1000L / elapsed).toInt()
	}

	private fun notifyThrottled(
		done: Int,
		total: Int,
		bestPing: Int?,
		rate: Int = 0,
	) {
		val now = System.currentTimeMillis()
		if (now - lastNotified < 400L && done < total) return
		lastNotified = now
		val manager = getSystemService(NotificationManager::class.java) ?: return
		manager.notify(NOTIFICATION_ID, buildNotification("Measuring ping", done, total, bestPing, rate))
	}

	private fun buildNotification(
		phase: String,
		done: Int,
		total: Int,
		bestPing: Int?,
		rate: Int = 0,
	): Notification {
		val manager = getSystemService(NotificationManager::class.java)
		if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
			manager.createNotificationChannel(
				NotificationChannel(CHANNEL_ID, "Node testing", NotificationManager.IMPORTANCE_LOW).apply {
					description = "Progress while Kaser Nodes tests configs"
					setShowBadge(false)
				},
			)
		}
		val open =
			PendingIntent.getActivity(
				this,
				0,
				Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
				PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
			)
		val stop =
			PendingIntent.getService(
				this,
				1,
				Intent(this, NodeTestService::class.java).setAction(ACTION_STOP),
				PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
			)
		val text =
			buildString {
				append(phase)
				if (total > 0) append(" \u00b7 $done/$total")
				if (bestPing != null) append(" \u00b7 best $bestPing ms")
				if (rate > 0) append(" \u00b7 $rate at a time")
			}
		val builder =
			if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
				Notification.Builder(this, CHANNEL_ID)
			} else {
				@Suppress("DEPRECATION")
				Notification.Builder(this)
			}
		return builder
			.setContentTitle("Kaser Nodes")
			.setContentText(text)
			.setSmallIcon(R.drawable.ic_launcher_foreground)
			.setOngoing(true)
			.setOnlyAlertOnce(true)
			.setContentIntent(open)
			.addAction(
				Notification.Action
					.Builder(
						android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_launcher_foreground),
						"Stop",
						stop,
					).build(),
			)
			.apply {
				if (total > 0) {
					setProgress(total, done, false)
					setSubText("$done of $total")
				} else {
					setProgress(0, 0, true)
				}
			}.build()
	}

	private fun acquireWakeLock() {
		val power = getSystemService(PowerManager::class.java) ?: return
		wakeLock =
			power
				.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KaserNodes:test")
				.apply {
					setReferenceCounted(false)
					acquire(WAKE_LOCK_TIMEOUT_MS)
				}
	}

	private fun releaseWakeLock() {
		try {
			wakeLock?.let { if (it.isHeld) it.release() }
		} catch (_: Exception) {
		}
		wakeLock = null
	}

	private fun finishForeground() {
		job = null
		releaseWakeLock()
		stopForeground(STOP_FOREGROUND_REMOVE)
		stopSelf()
	}

	private fun stopRun(stoppedByUser: Boolean) {
		job?.cancel()
		job = null
		if (stoppedByUser) {
			NodeTestRunner.status.value = NodeTestRunner.status.value.copy(running = false, phase = "Stopped")
		}
		releaseWakeLock()
		stopForeground(STOP_FOREGROUND_REMOVE)
		stopSelf()
	}
}
