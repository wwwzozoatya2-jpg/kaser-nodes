package rs.clash.android.nodes.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Kaser green on black. Fixed: the app has one look, no system or dynamic palette. */
object KaserPalette {
	val Green = Color(0xFF19E07A)
	val GreenDim = Color(0xFF0F9E56)
	val GreenDeep = Color(0xFF06301C)
	val Black = Color(0xFF050706)
	val Surface = Color(0xFF0B0F0D)
	val SurfaceHigh = Color(0xFF121815)
	val Stroke = Color(0xFF1E2A23)
	val Text = Color(0xFFE8F5EC)
	val TextDim = Color(0xFF8FA79A)
	val Danger = Color(0xFFFF6B6B)
	val Amber = Color(0xFFFFC857)
}

private val Scheme =
	darkColorScheme(
		primary = KaserPalette.Green,
		onPrimary = Color(0xFF04170C),
		primaryContainer = KaserPalette.GreenDeep,
		onPrimaryContainer = KaserPalette.Green,
		secondary = KaserPalette.GreenDim,
		onSecondary = KaserPalette.Black,
		background = KaserPalette.Black,
		onBackground = KaserPalette.Text,
		surface = KaserPalette.Surface,
		onSurface = KaserPalette.Text,
		surfaceVariant = KaserPalette.SurfaceHigh,
		onSurfaceVariant = KaserPalette.TextDim,
		outline = KaserPalette.Stroke,
		error = KaserPalette.Danger,
	)

private val KaserTypography =
	Typography(
		titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = KaserPalette.Text),
		titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = KaserPalette.Text),
		bodyMedium = TextStyle(fontSize = 14.sp, color = KaserPalette.Text),
		bodySmall = TextStyle(fontSize = 12.sp, color = KaserPalette.TextDim),
		labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, color = KaserPalette.Green),
		labelSmall = TextStyle(fontSize = 11.sp, color = KaserPalette.TextDim),
	)

@Composable
fun KaserNodesTheme(content: @Composable () -> Unit) {
	MaterialTheme(
		colorScheme = Scheme,
		typography = KaserTypography,
		content = content,
	)
}
