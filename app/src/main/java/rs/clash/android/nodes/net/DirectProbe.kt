package rs.clash.android.nodes.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.kaser.nodes.config.Protocol
import com.kaser.nodes.config.ProxyNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Measures a config without asking the engine anything: it opens the connection the node itself
 * expects (TCP, then the TLS handshake when the config speaks TLS) from the phone's own network.
 *
 * The engine's own URL test goes through the running tunnel and through the engine's resolver, so
 * a probe could fail for reasons that have nothing to do with the node. This probe binds to the
 * network the phone uses without the VPN, so it measures the node and only the node.
 */
class DirectProbe(
	context: Context,
) {
	private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

	data class Probe(
		val pingMs: Int? = null,
		val error: String? = null,
	)

	/** The network the phone would use with no VPN, so a probe can never loop back into the tunnel. */
	private fun underlying(): Network? {
		val manager = connectivity ?: return null
		var fallback: Network? = null
		for (network in manager.allNetworks) {
			val caps = manager.getNetworkCapabilities(network) ?: continue
			if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
			if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
			if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return network
			if (fallback == null) fallback = network
		}
		return fallback
	}

	/** True for protocols a TCP handshake can speak; QUIC-based configs cannot answer one. */
	fun supported(node: ProxyNode): Boolean =
		when (node.protocol) {
			Protocol.HYSTERIA2, Protocol.TUIC -> false
			else -> node.connectable
		}

	suspend fun probe(
		node: ProxyNode,
		timeoutMs: Int = 1500,
	): Probe =
		withContext(Dispatchers.IO) {
			val network = underlying()
			val started = System.currentTimeMillis()
			var socket: Socket? = null
			try {
				val raw = Socket()
				socket = raw
				if (network != null) runCatching { network.bindSocket(raw) }
				raw.tcpNoDelay = true
				raw.connect(InetSocketAddress(node.server, node.port), timeoutMs)
				if (!needsTls(node)) {
					return@withContext Probe(pingMs = (System.currentTimeMillis() - started).toInt())
				}
				val tls =
					(SSLSocketFactory.getDefault() as SSLSocketFactory)
						.createSocket(raw, tlsName(node), node.port, true) as SSLSocket
				socket = tls
				tls.soTimeout = timeoutMs
				tls.startHandshake()
				Probe(pingMs = (System.currentTimeMillis() - started).toInt())
			} catch (e: Exception) {
				Probe(error = e.message ?: e.javaClass.simpleName)
			} finally {
				runCatching { socket?.close() }
			}
		}

	private fun needsTls(node: ProxyNode): Boolean {
		if (node.clash["tls"] == true) return true
		return node.protocol == Protocol.TROJAN
	}

	private fun tlsName(node: ProxyNode): String {
		val name = node.clash["servername"] ?: node.clash["sni"]
		return (name as? String)?.takeIf { it.isNotBlank() } ?: node.server
	}

	/** Probes in waves of [concurrency], reporting each config as it settles. */
	suspend fun probeAll(
		nodes: List<ProxyNode>,
		concurrency: Int,
		timeoutMs: Int = 1500,
		onEach: suspend (ProxyNode, Probe) -> Unit,
	): Int {
		val size = concurrency.coerceAtLeast(1)
		var index = 0
		while (index < nodes.size) {
			val wave = nodes.subList(index, minOf(index + size, nodes.size))
			index += wave.size
			coroutineScope {
				wave
					.map { node ->
						async(Dispatchers.IO) {
							val probe = probe(node, timeoutMs)
							onEach(node, probe)
						}
					}.awaitAll()
			}
		}
		return index
	}
}
