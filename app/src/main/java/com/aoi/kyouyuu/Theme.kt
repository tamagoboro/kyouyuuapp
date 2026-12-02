package com.aoi.kyouyuu

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class Palette(
    val brand: Color,
    val cream: Color,
    val ink: Color,
    val peach: Color,
    val paper: Color,
    val mine: Color,
    val errorBg: Color,
)

private val LightPalette = Palette(
    brand = Color(0xFFE07A3F), cream = Color(0xFFFFF8EF), ink = Color(0xFF3E2C1C), peach = Color(0xFFFFE3CF),
    paper = Color.White, mine = Color(0xFFFFF0E2), errorBg = Color(0xFFFFEBEE),
)

private val DarkPalette = Palette(
    brand = Color(0xFFF0955E), cream = Color(0xFF1C1712), ink = Color(0xFFF2E6D9), peach = Color(0xFF4A3424),
    paper = Color(0xFF2A221B), mine = Color(0xFF3A2A1E), errorBg = Color(0xFF4A2226),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

val Brand: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.brand
val Cream: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.cream
val Ink: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.ink
val Peach: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.peach
val Paper: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.paper
val MineBg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.mine
val ErrorBg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.errorBg
val Danger = Color(0xFFD84343)

/** 見た目の設定（画面にすぐ反映するため状態として持つ） */
object Look {
    /** 0=スマホに合わせる 1=ライト 2=ダーク */
    var theme by mutableIntStateOf(0)
    var fontScale by mutableFloatStateOf(1f)

    val fontScales = listOf(0.9f to "小", 1f to "ふつう", 1.2f to "大", 1.4f to "特大")

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("look", Context.MODE_PRIVATE)

    fun load(c: Context) {
        theme = sp(c).getInt("theme", 0)
        fontScale = sp(c).getFloat("font", 1f)
    }

    fun setThemeMode(c: Context, v: Int) { theme = v; sp(c).edit().putInt("theme", v).apply() }
    fun setFont(c: Context, v: Float) { fontScale = v; sp(c).edit().putFloat("font", v).apply() }
}

@Composable
fun KyouyuuTheme(content: @Composable () -> Unit) {
    val dark = when (Look.theme) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val p = if (dark) DarkPalette else LightPalette
    val scheme = if (dark) darkColorScheme(
        primary = p.brand, onPrimary = Color.White, secondaryContainer = p.peach, onSecondaryContainer = p.ink,
        background = p.cream, surface = p.cream, onSurface = p.ink, onBackground = p.ink,
        surfaceContainer = p.paper, surfaceVariant = p.paper,
    ) else lightColorScheme(
        primary = p.brand, onPrimary = Color.White, secondaryContainer = p.peach, onSecondaryContainer = p.ink,
        background = p.cream, surface = p.cream, onSurface = p.ink, onBackground = p.ink,
        surfaceContainer = p.paper,
    )
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalPalette provides p,
        LocalDensity provides Density(density.density, density.fontScale * Look.fontScale),
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

// ===================== 人ごとの色とアイコン =====================

object MemberLook {
    private val colors = listOf(
        0xFFE07A3F, 0xFF3F8FE0, 0xFF4CAF50, 0xFFAB47BC, 0xFFE0B33F, 0xFF26A69A, 0xFFEC407A, 0xFF8D6E63,
    )

    fun color(id: String?): Color {
        if (id == null) return Color(0xFF9E9E9E)
        return Color(colors[(id.hashCode() and 0x7fffffff) % colors.size])
    }

    fun initial(name: String): String =
        name.trim().firstOrNull()?.toString() ?: "?"
}

@Composable
fun Avatar(id: String?, name: String, size: Dp = 32.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(MemberLook.color(id)),
        contentAlignment = Alignment.Center,
    ) {
        Text(MemberLook.initial(name), color = Color.White, fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.45f).sp)
    }
}
