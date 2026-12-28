package de.subpath.jayantic.phone

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * The phone screens' colours, light or dark as the system is set. The window behind them (splash
 * screen, system bars) is themed the same way in `res/values` and `res/values-night`.
 */
@Composable
internal fun JayanticTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
        content = content,
    )
}
