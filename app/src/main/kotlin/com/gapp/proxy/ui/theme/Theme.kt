package com.gapp.proxy.ui.theme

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
    primary = GappPrimaryLight,
    onPrimary = GappOnPrimaryLight,
    primaryContainer = GappPrimaryContainerLight,
    onPrimaryContainer = GappOnPrimaryContainerLight,
    secondary = GappSecondaryLight,
    onSecondary = GappOnSecondaryLight,
    secondaryContainer = GappSecondaryContainerLight,
    onSecondaryContainer = GappOnSecondaryContainerLight,
    tertiary = GappTertiaryLight,
    onTertiary = GappOnTertiaryLight,
    tertiaryContainer = GappTertiaryContainerLight,
    onTertiaryContainer = GappOnTertiaryContainerLight,
    error = GappErrorLight,
    onError = GappOnErrorLight,
    errorContainer = GappErrorContainerLight,
    onErrorContainer = GappOnErrorContainerLight,
    background = GappBackgroundLight,
    onBackground = GappOnBackgroundLight,
    surface = GappSurfaceLight,
    onSurface = GappOnSurfaceLight,
    surfaceVariant = GappSurfaceVariantLight,
    onSurfaceVariant = GappOnSurfaceVariantLight,
    outline = GappOutlineLight,
)

private val DarkColorScheme = darkColorScheme(
    primary = GappPrimaryDark,
    onPrimary = GappOnPrimaryDark,
    primaryContainer = GappPrimaryContainerDark,
    onPrimaryContainer = GappOnPrimaryContainerDark,
    secondary = GappSecondaryDark,
    onSecondary = GappOnSecondaryDark,
    secondaryContainer = GappSecondaryContainerDark,
    onSecondaryContainer = GappOnSecondaryContainerDark,
    tertiary = GappTertiaryDark,
    onTertiary = GappOnTertiaryDark,
    tertiaryContainer = GappTertiaryContainerDark,
    onTertiaryContainer = GappOnTertiaryContainerDark,
    error = GappErrorDark,
    onError = GappOnErrorDark,
    errorContainer = GappErrorContainerDark,
    onErrorContainer = GappOnErrorContainerDark,
    background = GappBackgroundDark,
    onBackground = GappOnBackgroundDark,
    surface = GappSurfaceDark,
    onSurface = GappOnSurfaceDark,
    surfaceVariant = GappSurfaceVariantDark,
    onSurfaceVariant = GappOnSurfaceVariantDark,
    outline = GappOutlineDark,
)

@Composable
fun GappTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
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
        typography = GappTypography,
        content = content,
    )
}
