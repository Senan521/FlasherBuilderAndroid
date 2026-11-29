package app.flasherbuilder.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** iOS Ayarlar uygulamasına yakın renk tonları. Material'ın primary/secondary yerine doğrudan bu isimler kullanılır. */
data class IosPalette(
    val bg: Color,
    val card: Color,
    val ink: Color,
    val mute: Color,
    val sep: Color,
    val fill: Color,
    val bar: Color,
    val seg: Color,
    val blue: Color,
    val green: Color,
    val red: Color,
)

private val Light = IosPalette(
    bg = Color(0xFFF2F2F7), card = Color(0xFFFFFFFF), ink = Color(0xFF000000), mute = Color(0xFF85858B),
    sep = Color(0x293C3C43), fill = Color(0x1F767680), bar = Color(0xCCF9F9F9), seg = Color(0xFFFFFFFF),
    blue = Color(0xFF007AFF), green = Color(0xFF34C759), red = Color(0xFFFF3B30),
)
private val Dark = IosPalette(
    bg = Color(0xFF000000), card = Color(0xFF1C1C1E), ink = Color(0xFFFFFFFF), mute = Color(0xFF98989F),
    sep = Color(0x99545458), fill = Color(0x3D767680), bar = Color(0xCC161618), seg = Color(0xFF636366),
    blue = Color(0xFF0A84FF), green = Color(0xFF30D158), red = Color(0xFFFF453A),
)

val LocalIosPalette = staticCompositionLocalOf { Light }

/** dark == null: sistem temasını izler. true/false: kullanıcının uygulama içi Koyu Mod anahtarı geçerli olur. */
@Composable
fun FlasherTheme(dark: Boolean? = null, content: @Composable () -> Unit) {
    val isDark = dark ?: isSystemInDarkTheme()
    val pal = if (isDark) Dark else Light
    val type = Typography(
        bodyLarge = TextStyle(fontSize = 17.sp, color = pal.ink),
        bodyMedium = TextStyle(fontSize = 15.sp, color = pal.ink),
        bodySmall = TextStyle(fontSize = 13.sp, color = pal.ink),
        labelMedium = TextStyle(fontSize = 13.sp, color = pal.ink),
        titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = pal.ink),
    )
    // Material3'ün varsayılan renk şeması (koyu modda bile) metinleri her zaman koyu renkte varsayar.
    // Burada şemayı gerçekten iOS paletiyle eşleyip yazı rengini de sabitliyoruz; aksi hâlde Koyu Mod'da
    // açık renk vermeyen bazı metinler (başlıklar, uyarı metni, günlük) siyah kalır.
    val scheme = if (isDark) {
        darkColorScheme(
            background = pal.bg, onBackground = pal.ink, surface = pal.card, onSurface = pal.ink,
            surfaceVariant = pal.card, onSurfaceVariant = pal.ink, primary = pal.blue, onPrimary = Color.White,
            secondaryContainer = pal.fill, onSecondaryContainer = pal.ink, error = pal.red, onError = Color.White,
            outline = pal.sep, outlineVariant = pal.sep,
        )
    } else {
        lightColorScheme(
            background = pal.bg, onBackground = pal.ink, surface = pal.card, onSurface = pal.ink,
            surfaceVariant = pal.card, onSurfaceVariant = pal.ink, primary = pal.blue, onPrimary = Color.White,
            secondaryContainer = pal.fill, onSecondaryContainer = pal.ink, error = pal.red, onError = Color.White,
            outline = pal.sep, outlineVariant = pal.sep,
        )
    }
    CompositionLocalProvider(LocalIosPalette provides pal) {
        MaterialTheme(colorScheme = scheme, typography = type) {
            CompositionLocalProvider(LocalContentColor provides pal.ink, content = content)
        }
    }
}
