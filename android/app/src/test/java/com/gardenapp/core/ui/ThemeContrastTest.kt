package com.gardenapp.core.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.gardenapp.core.ui.theme.DarkColors
import com.gardenapp.core.ui.theme.LightColors
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeContrastTest {

    private val themes = mapOf("light" to LightColors, "dark" to DarkColors)

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    /** Everything the app puts plain, secondary, link and error text on. */
    private fun ColorScheme.surfaces() = mapOf(
        "background" to background, "surface" to surface, "surfaceVariant" to surfaceVariant,
        "sheet" to surfaceContainerLow, "navigation" to surfaceContainer,
        "dialog" to surfaceContainerHigh, "card" to surfaceContainerHighest,
    )

    @Test
    fun `text meets the 4_5 to 1 guideline`() {
        val failures = themes.flatMap { (theme, c) ->
            val onSurfaces = c.surfaces().flatMap { (name, bg) ->
                listOf(
                    Triple("onSurface on $name", c.onSurface, bg),
                    Triple("onSurfaceVariant on $name", c.onSurfaceVariant, bg),
                    Triple("primary on $name", c.primary, bg),
                    Triple("error on $name", c.error, bg),
                )
            }
            val pairs = onSurfaces + listOf(
                Triple("onPrimary", c.onPrimary, c.primary),
                Triple("onSecondary", c.onSecondary, c.secondary),
                Triple("onTertiary", c.onTertiary, c.tertiary),
                Triple("onError", c.onError, c.error),
                Triple("onPrimaryContainer", c.onPrimaryContainer, c.primaryContainer),
                Triple("onSecondaryContainer", c.onSecondaryContainer, c.secondaryContainer),
                Triple("onTertiaryContainer", c.onTertiaryContainer, c.tertiaryContainer),
                Triple("onErrorContainer", c.onErrorContainer, c.errorContainer),
                Triple("onSurfaceVariant on secondaryContainer", c.onSurfaceVariant, c.secondaryContainer),
                Triple("snackbar", c.inverseOnSurface, c.inverseSurface),
                Triple("snackbar action", c.inversePrimary, c.inverseSurface),
            )
            pairs.filter { (_, fg, bg) -> contrast(fg, bg) < 4.5f }
                .map { (name, fg, bg) -> "$theme $name %.2f".format(contrast(fg, bg)) }
        }
        assertEquals(emptyList<String>(), failures)
    }

    /** Text field borders must stand out; 3:1 is the guideline for controls. */
    @Test
    fun `outlines are visible`() {
        val failures = themes.flatMap { (theme, c) ->
            listOf("background" to c.background, "surface" to c.surface, "sheet" to c.surfaceContainerLow, "dialog" to c.surfaceContainerHigh)
                .filter { (_, bg) -> contrast(c.outline, bg) < 3f }
                .map { (name, bg) -> "$theme $name %.2f".format(contrast(c.outline, bg)) }
        }
        assertEquals(emptyList<String>(), failures)
    }

    /** Roles the theme leaves unset fall back to Material's lavender. */
    @Test
    fun `no role is left at Material's default`() {
        val roles = mapOf<String, (ColorScheme) -> Color>(
            "surfaceContainerLow" to { it.surfaceContainerLow },
            "surfaceContainer" to { it.surfaceContainer },
            "surfaceContainerHigh" to { it.surfaceContainerHigh },
            "surfaceContainerHighest" to { it.surfaceContainerHighest },
            "surfaceDim" to { it.surfaceDim },
            "surfaceBright" to { it.surfaceBright },
            "tertiaryContainer" to { it.tertiaryContainer },
            "errorContainer" to { it.errorContainer },
            "inverseSurface" to { it.inverseSurface },
            "inversePrimary" to { it.inversePrimary },
        )
        val unset = listOf("light" to (LightColors to lightColorScheme()), "dark" to (DarkColors to darkColorScheme()))
            .flatMap { (theme, schemes) ->
                roles.filterValues { it(schemes.first) == it(schemes.second) }.keys.map { "$theme $it" }
            }
        assertEquals(emptyList<String>(), unset)
    }
}
