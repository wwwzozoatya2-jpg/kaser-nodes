package rs.clash.android.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import rs.clash.android.MainActivity
import rs.clash.android.data.AppData

/**
 * Kaser Lab's own quick settings tile. It is deliberately separate from the Kaser VPN tile
 * so the two apps never show the same label in the shade.
 */
@RequiresApi(Build.VERSION_CODES.N)
class LabTileService : TileService() {
	override fun onStartListening() {
		super.onStartListening()
		render()
	}

	override fun onClick() {
		super.onClick()
		val vpn = AppData.vpn
		if (vpn.session.value.running) {
			vpn.stop()
			render()
			return
		}
		when (val result = vpn.start()) {
			is VpnStartResult.PermissionRequired -> collapseTo(result.intent)
			VpnStartResult.MissingProfile -> collapseTo(Intent(this, MainActivity::class.java))
			VpnStartResult.Started -> Unit
		}
		render()
	}

	private fun collapseTo(intent: Intent) {
		intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
			val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
			startActivityAndCollapse(pending)
		} else {
			@Suppress("DEPRECATION")
			startActivityAndCollapse(intent)
		}
	}

	private fun render() {
		val tile = qsTile ?: return
		tile.state = if (AppData.vpn.session.value.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
		tile.updateTile()
	}
}
