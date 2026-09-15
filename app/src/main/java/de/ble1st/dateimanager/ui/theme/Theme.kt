package de.ble1st.dateimanager.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val Amber80 = Color(0xFFFFDDB3)
private val Amber40 = Color(0xFF8C5000)
private val Slate90 = Color(0xFFF3EDF7)
private val Slate10 = Color(0xFF1D1B20)

private val LightColors = lightColorScheme(
    primary = Color(0xFF9C4400),
    onPrimary = Color.White,
    primaryContainer = Amber80,
    onPrimaryContainer = Color(0xFF321300),
    secondary = Color(0xFF6F5B40),
    background = Slate90,
    surface = Slate90,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB77C),
    onPrimary = Amber40,
    primaryContainer = Color(0xFF743A00),
    onPrimaryContainer = Amber80,
    secondary = Color(0xFFDDC2A1),
    background = Slate10,
    surface = Slate10,
)

/** Runderer, "expressiverer" Formsatz als die M3-Standardwerte – [MaterialExpressiveTheme] und
 * [MotionScheme] sind in material3 1.4.0 (stable) intern und lassen sich nicht mehr von
 * App-Code aus benutzen, daher wird der expressive Look hier über eigene, großzügigere
 * Ecken-Radien nachgebildet statt über die (nicht öffentliche) Expressive-Theme-API. */
private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun DateimanagerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = ExpressiveShapes,
        typography = DateimanagerTypography,
        content = content,
    )
}
