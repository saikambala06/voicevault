package com.voicevault.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.voicevault.app.R
import com.voicevault.app.data.FileKind

// Deep green for the vault. Marigold (tertiaryContainer) is kept for the microphone alone,
// so the way to speak is always the brightest thing on the screen.
private val Marigold = Color(0xFFFFB938)
private val OnMarigold = Color(0xFF2A1800)

private val Light = lightColorScheme(
    primary = Color(0xFF0B5D51), onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE3), onPrimaryContainer = Color(0xFF00201B),
    secondary = Color(0xFF4A635C), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E8E2), onSecondaryContainer = Color(0xFF10201B),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White,
    tertiaryContainer = Marigold, onTertiaryContainer = OnMarigold,
    background = Color(0xFFF7FAF8), onBackground = Color(0xFF13231F),
    surface = Color(0xFFF7FAF8), onSurface = Color(0xFF13231F),
    surfaceVariant = Color(0xFFDFE7E3), onSurfaceVariant = Color(0xFF4B5F58),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1F6F3),
    surfaceContainer = Color(0xFFEBF1EE), surfaceContainerHigh = Color(0xFFE5ECE8), surfaceContainerHighest = Color(0xFFDFE7E3),
    outline = Color(0xFF6F847C), outlineVariant = Color(0xFFCBD8D2),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF7FD6C4), onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF0F4D43), onPrimaryContainer = Color(0xFFCDEBE3),
    secondary = Color(0xFFB3CCC3), onSecondary = Color(0xFF1E352E),
    secondaryContainer = Color(0xFF2C4039), onSecondaryContainer = Color(0xFFDCE9E4),
    tertiary = Color(0xFFFFC66B), onTertiary = Color(0xFF452B00),
    tertiaryContainer = Marigold, onTertiaryContainer = OnMarigold,
    background = Color(0xFF0C1614), onBackground = Color(0xFFE0EAE6),
    surface = Color(0xFF0C1614), onSurface = Color(0xFFE0EAE6),
    surfaceVariant = Color(0xFF22332E), onSurfaceVariant = Color(0xFFA9BDB5),
    surfaceContainerLowest = Color(0xFF08110F), surfaceContainerLow = Color(0xFF111D1A),
    surfaceContainer = Color(0xFF152320), surfaceContainerHigh = Color(0xFF1B2A26), surfaceContainerHighest = Color(0xFF22332E),
    outline = Color(0xFF82968E), outlineVariant = Color(0xFF33453F),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF5C1A16), onErrorContainer = Color(0xFFFFDAD6),
)

private val Type = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun VaultTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}

/** The colour that marks each kind of file, readable on both light and dark backgrounds. */
val FileKind.color: Color
    @Composable get() {
        val dark = MaterialTheme.colorScheme.background == Dark.background
        return when (this) {
            FileKind.IMAGE -> if (dark) Color(0xFF6FD3DF) else Color(0xFF0A7582)
            FileKind.VIDEO -> if (dark) Color(0xFFFFB4A1) else Color(0xFFBE4027)
            FileKind.AUDIO -> if (dark) Color(0xFFCDBDFF) else Color(0xFF6B4EC7)
            FileKind.DOCUMENT -> if (dark) Color(0xFFADC6FF) else Color(0xFF2A62C4)
            FileKind.OTHER -> if (dark) Color(0xFFB7C7C1) else Color(0xFF56675F)
        }
    }

val FileKind.icon
    get() = when (this) {
        FileKind.IMAGE -> R.drawable.ic_image
        FileKind.VIDEO -> R.drawable.ic_movie
        FileKind.AUDIO -> R.drawable.ic_music_note
        FileKind.DOCUMENT -> R.drawable.ic_description
        FileKind.OTHER -> R.drawable.ic_draft
    }

val FileKind.title
    get() = when (this) {
        FileKind.IMAGE -> "Photos"
        FileKind.VIDEO -> "Videos"
        FileKind.AUDIO -> "Audio"
        FileKind.DOCUMENT -> "Documents"
        FileKind.OTHER -> "Other files"
    }
