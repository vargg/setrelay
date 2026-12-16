package dev.setrelay.app

import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = Color(0xFF315F29), onPrimary = Color.White,
    primaryContainer = Color(0xFFD7EDC9), onPrimaryContainer = Color(0xFF183617),
    secondary = Color(0xFF4C6347), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3ECDC), onSecondaryContainer = Color(0xFF253923),
    tertiary = Color(0xFF72571B), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF4E5BA), onTertiaryContainer = Color(0xFF4C350A),
    background = Color(0xFFF8F9F3), onBackground = Color(0xFF20271D),
    surface = Color(0xFFF8F9F3), onSurface = Color(0xFF20271D),
    surfaceVariant = Color(0xFFE4EADF), onSurfaceVariant = Color(0xFF434D40),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F4EB),
    surfaceContainer = Color(0xFFEAF0E4),
    surfaceContainerHigh = Color(0xFFE2EADC),
    surfaceContainerHighest = Color(0xFFDCE4D6),
    outline = Color(0xFF697565), outlineVariant = Color(0xFFC6D0C0),
    inverseSurface = Color(0xFF293228), inverseOnSurface = Color(0xFFEAF0E4),
    inversePrimary = Color(0xFFA9D598), surfaceTint = Color(0xFF315F29),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE6E6E6), onPrimary = Color(0xFF141414),
    primaryContainer = Color(0xFF3D3D3D), onPrimaryContainer = Color(0xFFF4F4F4),
    secondary = Color(0xFFC7C7C7), onSecondary = Color(0xFF242424),
    secondaryContainer = Color(0xFF333333), onSecondaryContainer = Color(0xFFE6E6E6),
    tertiary = Color(0xFFE6C77D), onTertiary = Color(0xFF3E2D05),
    tertiaryContainer = Color(0xFF4E3D14), onTertiaryContainer = Color(0xFFF7E3AE),
    background = Color(0xFF101010), onBackground = Color(0xFFF0F0F0),
    surface = Color(0xFF101010), onSurface = Color(0xFFF0F0F0),
    surfaceVariant = Color(0xFF333333), onSurfaceVariant = Color(0xFFBDBDBD),
    surfaceContainerLowest = Color(0xFF0C0C0C),
    surfaceContainerLow = Color(0xFF1C1C1C),
    surfaceContainer = Color(0xFF242424),
    surfaceContainerHigh = Color(0xFF2C2C2C),
    surfaceContainerHighest = Color(0xFF353535),
    outline = Color(0xFF939393), outlineVariant = Color(0xFF505050),
    inverseSurface = Color(0xFFE6E6E6), inverseOnSurface = Color(0xFF292929),
    inversePrimary = Color(0xFF454545), surfaceTint = Color(0xFFE6E6E6),
)

private val HeadingFont = FontFamily(Font(R.font.barlow_semi_condensed_semibold, FontWeight.SemiBold))

private fun heading(size: Int, lineHeight: Int) = TextStyle(
    fontFamily = HeadingFont, fontWeight = FontWeight.SemiBold,
    fontSize = size.sp, lineHeight = lineHeight.sp,
)

private val BaseTypography = Typography()
private val RelayTypography = Typography(
    displaySmall = heading(40, 44),
    headlineLarge = heading(34, 38),
    headlineMedium = heading(30, 34),
    headlineSmall = heading(25, 30),
    titleLarge = heading(23, 28),
    titleMedium = BaseTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = BaseTypography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

private val RelayShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

internal val ContentWidth = 680.dp
internal val ControlHeight = 48.dp
internal val BodyPadding = PaddingValues(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 24.dp)
internal val ItemSpacing = Arrangement.spacedBy(12.dp)
internal val CardPadding = Modifier.fillMaxWidth().padding(16.dp)
internal const val ShortMotionMillis = 160

internal fun <T> shortMotion() = tween<T>(durationMillis = ShortMotionMillis)

@Composable
internal fun RelayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        typography = RelayTypography,
        shapes = RelayShapes,
        content = content,
    )
}

@Composable
internal fun RelayIcon(icon: Int, description: String? = null) {
    Icon(painterResource(icon), contentDescription = description)
}

@Composable
internal fun PrimaryAction(label: String, enabled: Boolean = true, action: () -> Unit) {
    Button(
        onClick = action,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp),
    ) {
        Text(label)
    }
}
