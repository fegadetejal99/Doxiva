package com.doxiva.core.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val LightColorScheme = lightColorScheme(
    primary = DoxivaPrimaryLight,
    onPrimary = DoxivaOnPrimaryLight,
    primaryContainer = DoxivaPrimaryContainerLight,
    onPrimaryContainer = DoxivaOnPrimaryContainerLight,
    secondary = DoxivaSecondaryLight,
    onSecondary = DoxivaOnSecondaryLight,
    secondaryContainer = DoxivaSecondaryContainerLight,
    onSecondaryContainer = DoxivaOnSecondaryContainerLight,
    tertiary = DoxivaTertiaryLight,
    onTertiary = DoxivaOnTertiaryLight,
    background = DoxivaBackgroundLight,
    onBackground = DoxivaOnBackgroundLight,
    surface = DoxivaSurfaceLight,
    onSurface = DoxivaOnSurfaceLight,
    surfaceVariant = DoxivaSurfaceVariantLight,
    onSurfaceVariant = DoxivaOnSurfaceVariantLight,
    outline = DoxivaOutlineLight
)

private val DarkColorScheme = darkColorScheme(
    primary = DoxivaPrimaryDark,
    onPrimary = DoxivaOnPrimaryDark,
    primaryContainer = DoxivaPrimaryContainerDark,
    onPrimaryContainer = DoxivaOnPrimaryContainerDark,
    secondary = DoxivaSecondaryDark,
    onSecondary = DoxivaOnSecondaryDark,
    secondaryContainer = DoxivaSecondaryContainerDark,
    onSecondaryContainer = DoxivaOnSecondaryContainerDark,
    tertiary = DoxivaTertiaryDark,
    onTertiary = DoxivaOnTertiaryDark,
    background = DoxivaBackgroundDark,
    onBackground = DoxivaOnBackgroundDark,
    surface = DoxivaSurfaceDark,
    onSurface = DoxivaOnSurfaceDark,
    surfaceVariant = DoxivaSurfaceVariantDark,
    onSurfaceVariant = DoxivaOnSurfaceVariantDark,
    outline = DoxivaOutlineDark
)

@Composable
fun DoxivaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = DoxivaTypography,
        content = content
    )
}
