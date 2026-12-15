package com.musicdl.studio.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import com.musicdl.studio.data.AppSkin
import kotlin.math.PI
import kotlin.math.sin

data class MusicColorPalette(
    val bg: Color,
    val surface1: Color,
    val surface2: Color,
    val surface3: Color,
    val panelBg: Color,
    val hairline: Color,
    val text1: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val accentSoft: Color,
    val gold: Color,
    val isLight: Boolean,
    val playButtonBg: Color,
    val playButtonIcon: Color,
)

fun paletteFor(skin: AppSkin): MusicColorPalette = when (skin) {
    AppSkin.DARK -> MusicColorPalette(
        bg = Color(0xFF08090D),
        surface1 = Color(0x0AFFFFFF),
        surface2 = Color(0x12FFFFFF),
        surface3 = Color(0x1CFFFFFF),
        panelBg = Color(0xE80C0D13),
        hairline = Color(0x14FFFFFF),
        text1 = Color(0xFFF5F7FB),
        text2 = Color(0xA6EBF0FC),
        text3 = Color(0x66EBF0FC),
        accent = Color(0xFFFA3E64),
        accentSoft = Color(0x26FA3E64),
        gold = Color(0xFFEAB308),
        isLight = false,
        playButtonBg = Color(0xFFFFFFFF),
        playButtonIcon = Color(0xFF090A0F),
    )

    AppSkin.LIGHT -> MusicColorPalette(
        bg = Color(0xFFF3F5FA),
        surface1 = Color(0x090F172A),
        surface2 = Color(0x110F172A),
        surface3 = Color(0x1A0F172A),
        panelBg = Color(0xF2FFFFFF),
        hairline = Color(0x160F172A),
        text1 = Color(0xFF0F172A),
        text2 = Color(0xAD0F172A),
        text3 = Color(0x730F172A),
        accent = Color(0xFFE11D48),
        accentSoft = Color(0x1CE11D48),
        gold = Color(0xFFCA8A04),
        isLight = true,
        playButtonBg = Color(0xFF0F172A),
        playButtonIcon = Color(0xFFFFFFFF),
    )

    AppSkin.OCEAN -> MusicColorPalette(
        bg = Color(0xFF041322),
        surface1 = Color(0x0F7DD3FC),
        surface2 = Color(0x1A7DD3FC),
        surface3 = Color(0x267DD3FC),
        panelBg = Color(0xE805182B),
        hairline = Color(0x1FBAE6FD),
        text1 = Color(0xFFEFF9FF),
        text2 = Color(0xB8D6F0FF),
        text3 = Color(0x78BAE6FD),
        accent = Color(0xFF38BDF8),
        accentSoft = Color(0x2B38BDF8),
        gold = Color(0xFFFACC15),
        isLight = false,
        playButtonBg = Color(0xFF38BDF8),
        playButtonIcon = Color(0xFF041322),
    )

    AppSkin.AESTHETIC -> MusicColorPalette(
        bg = Color(0xFFFDF2F8),
        surface1 = Color(0x0C831843),
        surface2 = Color(0x14831843),
        surface3 = Color(0x20831843),
        panelBg = Color(0xF2FFF7FC),
        hairline = Color(0x1C9D174D),
        text1 = Color(0xFF31102A),
        text2 = Color(0xB544163A),
        text3 = Color(0x805E2652),
        accent = Color(0xFFDB2777),
        accentSoft = Color(0x20DB2777),
        gold = Color(0xFFD97706),
        isLight = true,
        playButtonBg = Color(0xFFDB2777),
        playButtonIcon = Color(0xFFFFFFFF),
    )
}

val LocalMusicColors = staticCompositionLocalOf { paletteFor(AppSkin.DARK) }

@Composable
fun MusicDLTheme(
    skin: AppSkin,
    content: @Composable () -> Unit,
) {
    val target = paletteFor(skin)
    val animSpec = tween<Color>(durationMillis = 360, easing = FastOutSlowInEasing)

    val animated = MusicColorPalette(
        bg = animateColorAsState(target.bg, animSpec, label = "bg").value,
        surface1 = animateColorAsState(target.surface1, animSpec, label = "s1").value,
        surface2 = animateColorAsState(target.surface2, animSpec, label = "s2").value,
        surface3 = animateColorAsState(target.surface3, animSpec, label = "s3").value,
        panelBg = animateColorAsState(target.panelBg, animSpec, label = "panel").value,
        hairline = animateColorAsState(target.hairline, animSpec, label = "line").value,
        text1 = animateColorAsState(target.text1, animSpec, label = "t1").value,
        text2 = animateColorAsState(target.text2, animSpec, label = "t2").value,
        text3 = animateColorAsState(target.text3, animSpec, label = "t3").value,
        accent = animateColorAsState(target.accent, animSpec, label = "acc").value,
        accentSoft = animateColorAsState(target.accentSoft, animSpec, label = "accs").value,
        gold = animateColorAsState(target.gold, animSpec, label = "gold").value,
        isLight = target.isLight,
        playButtonBg = animateColorAsState(target.playButtonBg, animSpec, label = "pbg").value,
        playButtonIcon = animateColorAsState(target.playButtonIcon, animSpec, label = "pico").value,
    )

    val scheme = if (animated.isLight) {
        lightColorScheme(
            primary = animated.accent,
            background = animated.bg,
            surface = animated.panelBg,
            onBackground = animated.text1,
            onSurface = animated.text1,
        )
    } else {
        darkColorScheme(
            primary = animated.accent,
            background = animated.bg,
            surface = animated.panelBg,
            onBackground = animated.text1,
            onSurface = animated.text1,
        )
    }

    CompositionLocalProvider(LocalMusicColors provides animated) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun SkinAmbientBackdrop(
    skin: AppSkin,
    modifier: Modifier = Modifier,
) {
    val colors = LocalMusicColors.current

    Box(modifier = modifier.fillMaxSize().background(colors.bg)) {
        when (skin) {
            AppSkin.DARK, AppSkin.LIGHT -> {
                // Static ambient glow: zero infinite animations, 0fps idle GPU cost
                val topColor = if (skin == AppSkin.DARK) Color(0x28FA3E64) else Color(0x22F43F5E)
                val sideColor = Color(0x246366F1)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val c1 = Offset(w * if (skin == AppSkin.DARK) 0.16f else 0.14f, h * 0.12f)
                    val r1 = w * if (skin == AppSkin.DARK) 0.85f else 0.8f
                    drawCircle(
                        brush = Brush.radialGradient(listOf(topColor, Color.Transparent), center = c1, radius = r1),
                        center = c1,
                        radius = r1,
                    )
                    val c2 = Offset(w * if (skin == AppSkin.DARK) 0.86f else 0.88f, h * if (skin == AppSkin.DARK) 0.24f else 0.22f)
                    val r2 = w * 0.8f
                    drawCircle(
                        brush = Brush.radialGradient(listOf(sideColor, Color.Transparent), center = c2, radius = r2),
                        center = c2,
                        radius = r2,
                    )
                }
            }

            AppSkin.OCEAN -> {
                val infinite = rememberInfiniteTransition(label = "oceanWave")
                val wavePhase by infinite.animateFloat(
                    initialValue = 0f,
                    targetValue = (2f * PI).toFloat(),
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 9000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                    label = "wavePhase",
                )
                val backPath = remember { Path() }
                val frontPath = remember { Path() }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x450EA5E9), Color.Transparent),
                            center = Offset(w * 0.18f, h * 0.12f),
                            radius = w * 0.9f,
                        ),
                        center = Offset(w * 0.18f, h * 0.12f),
                        radius = w * 0.9f,
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0x3806B6D4), Color.Transparent),
                            center = Offset(w * 0.85f, h * 0.28f),
                            radius = w * 0.85f,
                        ),
                        center = Offset(w * 0.85f, h * 0.28f),
                        radius = w * 0.85f,
                    )
                    val steps = 36
                    backPath.reset()
                    backPath.moveTo(0f, h)
                    for (i in 0..steps) {
                        val x = w * i / steps
                        val y = h * 0.67f + sin(wavePhase + i * 0.26f) * 34f
                        backPath.lineTo(x, y)
                    }
                    backPath.lineTo(w, h)
                    backPath.close()
                    drawPath(backPath, color = Color(0x2038BDF8))

                    frontPath.reset()
                    frontPath.moveTo(0f, h)
                    for (i in 0..steps) {
                        val x = w * i / steps
                        val y = h * 0.73f + sin(-wavePhase * 1.25f + i * 0.34f + 1.4f) * 26f
                        frontPath.lineTo(x, y)
                    }
                    frontPath.lineTo(w, h)
                    frontPath.close()
                    drawPath(frontPath, color = Color(0x2A0EA5E9))
                }
            }

            AppSkin.AESTHETIC -> {
                val infinite = rememberInfiniteTransition(label = "aestheticBokeh")
                val bokehDrift by infinite.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 12000, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "bokehDrift",
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val shift = (bokehDrift - 0.5f) * 56f
                    val c1 = Offset(w * 0.18f + shift, h * 0.14f - shift * 0.4f)
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x52F472B6), Color.Transparent), center = c1, radius = w * 0.82f),
                        center = c1,
                        radius = w * 0.82f,
                    )
                    val c2 = Offset(w * 0.84f - shift, h * 0.34f + shift * 0.5f)
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x48C084FC), Color.Transparent), center = c2, radius = w * 0.86f),
                        center = c2,
                        radius = w * 0.86f,
                    )
                    val c3 = Offset(w * 0.45f + shift * 0.6f, h * 0.86f - shift * 0.5f)
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color(0x3DFDBA74), Color.Transparent), center = c3, radius = w * 0.78f),
                        center = c3,
                        radius = w * 0.78f,
                    )
                }
            }
        }
    }
}
