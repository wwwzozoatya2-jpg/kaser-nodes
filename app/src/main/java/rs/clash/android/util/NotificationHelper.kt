package rs.clash.android.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import rs.clash.android.MainActivity
import rs.clash.android.R
import rs.clash.android.formatSize

object NotificationHelper {
	private const val CHANNEL_ID = "clash_vpn_service"
	const val NOTIFICATION_ID = 1

	fun createNotificationChannel(context: Context) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
			val channel =
				NotificationChannel(
					CHANNEL_ID,
					context.getString(R.string.proxy_service_channel),
					NotificationManager.IMPORTANCE_LOW,
				).apply {
					setShowBadge(false)
				}

			val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
			notificationManager.createNotificationChannel(channel)
		}
	}

	fun createNotification(
		context: Context,
		download: Long = 0,
		upload: Long = 0,
	): Notification {
		createNotificationChannel(context)

		val intent =
			Intent(context, MainActivity::class.java).apply {
				flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
			}

		val pendingIntent =
			PendingIntent.getActivity(
				context,
				0,
				intent,
				PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
			)

		return NotificationCompat
			.Builder(context, CHANNEL_ID)
			.setContentTitle(context.getString(R.string.stat_vpn))
			.setContentText(
				if (download + upload > 0) {
					context.getString(R.string.stat_vpn_running_traffic, formatSize(download), formatSize(upload))
				} else {
					context.getString(R.string.stat_vpn_running)
				},
			)
			.setSmallIcon(R.drawable.ic_launcher_foreground)
			.setContentIntent(pendingIntent)
			.setOngoing(true)
			.setPriority(NotificationCompat.PRIORITY_LOW)
			.setCategory(NotificationCompat.CATEGORY_SERVICE)
			.build()
	}

	/** Refreshes the ongoing notification with the session's running traffic totals. */
	fun updateTraffic(
		context: Context,
		download: Long,
		upload: Long,
	) {
		val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
		manager.notify(NOTIFICATION_ID, createNotification(context, download, upload))
	}
}
