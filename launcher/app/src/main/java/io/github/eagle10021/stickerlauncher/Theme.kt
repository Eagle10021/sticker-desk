package io.github.eagle10021.stickerlauncher

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer

/** The sticker look: thick outlines and a solid drop edge, coloured from the wallpaper. */
data class StickerColors(
    val ink: Color, val edge: Color, val card: Color, val text: Color, val faint: Color,
    val accent: Color, val onAccent: Color, val soft: Color, val warm: Color,
    // Text on the tinted blocks: in some dark palettes a container is pale, so the theme's text colour will not do.
    val onSoft: Color, val onWarm: Color,
)

val LocalSticker = staticCompositionLocalOf<StickerColors> { error("No sticker colours") }

/** Always light: pastel paper and tape tinted by the wallpaper, with a deep ink for lines and text. */
private fun stickerColors(scheme: ColorScheme): StickerColors {
    val ink = lerp(scheme.primary, Color(0xFF2A1420), 0.62f)
    return StickerColors(
        ink = ink, edge = ink, card = lerp(scheme.primaryContainer, Color(0xFFFFFBF5), 0.55f), text = ink, faint = lerp(ink, Color.White, 0.38f),
        accent = lerp(scheme.primaryContainer, Color.White, 0.2f), onAccent = ink,
        soft = lerp(scheme.secondaryContainer, Color.White, 0.3f), warm = lerp(scheme.tertiaryContainer, Color.White, 0.3f),
        onSoft = ink, onWarm = ink,
    )
}

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val Nunito = FontFamily(listOf(500, 600, 700, 800, 900).map { weight ->
    Font(R.font.nunito, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
})

@Composable
fun StickerTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    // The scrapbook stays light in dark mode too.
    val scheme = dynamicLightColorScheme(context)
    val base = Typography()
    fun TextStyle.round(weight: FontWeight) = copy(fontFamily = Nunito, fontWeight = weight)
    val type = Typography(
        displayLarge = base.displayLarge.round(FontWeight.Black), displayMedium = base.displayMedium.round(FontWeight.Black),
        displaySmall = base.displaySmall.round(FontWeight.Black), headlineLarge = base.headlineLarge.round(FontWeight.Black),
        headlineMedium = base.headlineMedium.round(FontWeight.Black), headlineSmall = base.headlineSmall.round(FontWeight.ExtraBold),
        titleLarge = base.titleLarge.round(FontWeight.ExtraBold), titleMedium = base.titleMedium.round(FontWeight.ExtraBold),
        titleSmall = base.titleSmall.round(FontWeight.Bold), bodyLarge = base.bodyLarge.round(FontWeight.Bold),
        bodyMedium = base.bodyMedium.round(FontWeight.SemiBold), bodySmall = base.bodySmall.round(FontWeight.SemiBold),
        labelLarge = base.labelLarge.round(FontWeight.ExtraBold), labelMedium = base.labelMedium.round(FontWeight.Bold),
        labelSmall = base.labelSmall.round(FontWeight.ExtraBold).copy(letterSpacing = 0.8.sp),
    )
    @OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
    MaterialTheme(colorScheme = scheme, motionScheme = androidx.compose.material3.MotionScheme.expressive(), typography = type) {
        val pastels = remember { Pastel.read(context) }
        val colors = pastels?.let {
            val ink = Color(it.ink)
            StickerColors(ink = ink, edge = ink, card = Color(it.paper), text = ink, faint = lerp(ink, Color.White, 0.38f),
                accent = Color(it.accent), onAccent = ink, soft = Color(it.soft), warm = Color(it.warm), onSoft = ink, onWarm = ink)
        } ?: stickerColors(scheme)
        CompositionLocalProvider(LocalSticker provides colors, content = content)
    }
}

/** An outlined, rounded block with the solid edge below it. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
fun StickerBox(
    modifier: Modifier = Modifier,
    fill: Color = LocalSticker.current.card,
    radius: Dp = 24.dp,
    lift: Dp = 4.dp,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    alignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalSticker.current
    val style = LocalCardStyle.current
    val pressable = onClick != null || onLongClick != null
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val squish = LocalSquish.current && pressable
    val scale by animateFloatAsState(if (squish && pressed) 0.93f else 1f, Bounce.press(), label = "squish")
    // Expressive shape change: a rounded button's corners tighten while pressed and spring back.
    val corner by androidx.compose.animation.core.animateDpAsState(if (squish && pressed && style.edge == Edge.Rounded) radius * 0.55f else radius, Bounce.pressDp(), label = "corner")
    val shape = remember(style.edge, corner) { FancyShape(style.edge, corner) }
    var box = modifier
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .drawWithContent { drawContent(); decorate(style, colors) }
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            onDrawBehind { translate(0f, lift.toPx()) { drawOutline(outline, colors.edge) } }
        }
    // Curvy edges are only drawn, not clipped: a clip on a curvy outline makes Android miss taps inside it.
    box = if (style.edge == Edge.Rounded) box.clip(shape).background(fill)
    else box.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind { drawOutline(outline, fill) }
    }
    // The pattern is drawn once into a bitmap, since thousands of dots or hearts redrawn every frame make swiping slow.
    if (style.fill != Fill.Plain) box = box.drawWithCache {
        val w = size.width.toInt(); val h = size.height.toInt()
        if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind { }
        val bitmap = androidx.compose.ui.graphics.ImageBitmap(w, h)
        val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(bitmap), size) {
            clipPath(path) { pattern(style.fill, colors.ink.copy(alpha = 0.1f)) }
        }
        onDrawBehind { drawImage(bitmap) }
    }
    box = if (style.line == Line.Solid) box.border(2.5.dp, colors.ink, shape) else box.drawWithCache {
        // Drawn on the edge and half clipped, so the stroke is twice the wanted width.
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        val dots = style.line == Line.Dotted
        val stroke = Stroke(width = (if (dots) 6.dp else 5.dp).toPx(), cap = if (dots) StrokeCap.Round else StrokeCap.Butt,
            pathEffect = PathEffect.dashPathEffect(if (dots) floatArrayOf(0.1f, 8.dp.toPx()) else floatArrayOf(11.dp.toPx(), 7.dp.toPx())))
        onDrawWithContent { drawContent(); drawPath(outline, colors.ink, style = stroke) }
    }
    if (pressable) box = box.combinedClickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick ?: {}, onLongClick = onLongClick)
    Box(box, contentAlignment = alignment) { CompositionLocalProvider(LocalCardStyle provides CardStyle()) { content() } }
}

@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    /** Fill while selected instead of the accent; the text picks black or white for contrast. */
    fill: Color? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalSticker.current
    val selectedFill = fill ?: colors.accent
    val tint = when {
        !selected -> colors.text
        fill == null -> colors.onAccent
        fill.luminance() > 0.45f -> Color(0xFF2B2B2B)
        else -> Color.White
    }
    StickerBox(modifier, fill = if (selected) selectedFill else colors.card, radius = 50.dp, lift = 2.dp, onClick = onClick, alignment = Alignment.Center) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(18.dp), tint = tint)
                Spacer(Modifier.width(8.dp))
            }
            Text(text, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun RoundButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, size: Dp = 44.dp, selected: Boolean = false, onClick: () -> Unit) {
    val colors = LocalSticker.current
    StickerBox(modifier.size(size), fill = if (selected) colors.accent else colors.card, radius = 50.dp, lift = 2.dp, onClick = onClick, alignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(size * 0.5f), tint = if (selected) colors.onAccent else colors.text)
    }
}

/** A single-line or growing text entry with a placeholder, drawn without Material chrome. */
@Composable
fun Entry(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    color: Color = LocalSticker.current.text,
) {
    val colors = LocalSticker.current
    val style = MaterialTheme.typography.bodyLarge.copy(color = color, fontSize = 16.sp)
    BasicTextField(
        value, onChange, modifier, textStyle = style, singleLine = singleLine,
        cursorBrush = SolidColor(if (color == colors.text) colors.ink else color),
        keyboardOptions = keyboard, keyboardActions = actions,
        decorationBox = { field ->
            Box {
                if (value.isEmpty()) Text(hint, style = style, color = color.copy(alpha = 0.55f))
                field()
            }
        },
    )
}

@Composable
fun Avatar(name: String, size: Dp, picture: String = "", onClick: (() -> Unit)? = null) {
    val colors = LocalSticker.current
    val image = rememberArt(picture)
    StickerBox(Modifier.size(size), fill = colors.warm, radius = size, lift = 2.dp, alignment = Alignment.Center, onClick = onClick) {
        if (image != null) androidx.compose.foundation.Image(image, name, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Text((name.trim().firstOrNull() ?: '?').uppercase(), style = MaterialTheme.typography.titleLarge, color = colors.onWarm)
    }
}

val Circle = CircleShape

/** The launcher's own line icons on a 24 unit grid. */
object Icons {
    private fun icon(vararg paths: String, stroke: Boolean = true): ImageVector {
        val builder = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        paths.forEach {
            builder.addPath(
                addPathNodes(it), fill = if (stroke) null else SolidColor(Color.Black), stroke = if (stroke) SolidColor(Color.Black) else null,
                strokeLineWidth = 2.2f, strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
                strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
            )
        }
        return builder.build()
    }
    val search = icon("M11,4a7,7 0,1 1,-0.01 0z", "M16.5,16.5L21,21")
    val settings = icon("M18.80,10.34 L21.52,10.76 L21.52,13.24 L18.80,13.66 L17.98,15.63 L19.61,17.85 L17.85,19.61 L15.63,17.98 L13.66,18.80 L13.24,21.52 L10.76,21.52 L10.34,18.80 L8.37,17.98 L6.15,19.61 L4.39,17.85 L6.02,15.63 L5.20,13.66 L2.48,13.24 L2.48,10.76 L5.20,10.34 L6.02,8.37 L4.39,6.15 L6.15,4.39 L8.37,6.02 L10.34,5.20 L10.76,2.48 L13.24,2.48 L13.66,5.20 L15.63,6.02 L17.85,4.39 L19.61,6.15 L17.98,8.37Z", "M12,8.6a3.4,3.4 0,1 1,-0.01 0z")
    val image = icon("M5,4h14a2,2 0,0 1,2 2v12a2,2 0,0 1,-2 2H5a2,2 0,0 1,-2 -2V6a2,2 0,0 1,2 -2z", "M4,18l5,-6 4,4 3,-3 4,5", "M15.5,8.2a0.6,0.6 0,1 1,-0.01 0z")
    val wifi = icon("M3,9.5a13,13 0,0 1,18 0", "M6,13a8.5,8.5 0,0 1,12 0", "M9,16.5a4,4 0,0 1,6 0", "M12,19.8v0.1")
    val bluetooth = icon("M7,7.5l10,9 -5,4.500V3l5,4.5 -10,9")
    val torch = icon("M8,3h8v4l-2,3v10a1,1 0,0 1,-1 1h-2a1,1 0,0 1,-1 -1V10L8,7z", "M8,7h8", "M12,13v2")
    val moon = icon("M20,14.5A8.5,8.5 0,0 1,9.5 4a8.5,8.5 0,1 0,10.5 10.5z")
    val sound = icon("M4,9h4l5,-4v14l-5,-4H4z", "M16.5,9a4,4 0,0 1,0 6", "M19,6.5a8,8 0,0 1,0 11")
    val sun = icon("M12,8a4,4 0,1 1,-0.01 0z", "M12,2v2M12,20v2M2,12h2M20,12h2M5,5l1.4,1.4M17.6,17.6L19,19M19,5l-1.4,1.4M6.4,17.6L5,19")
    val warning = icon("M12,3.500l10,17.500H2z", "M12,10v4.500M12,17.600v0.100")
    val cloud = icon("M7.500,18.500a4,4 0,0 1,-0.600 -7.950a5.500,5.500 0,0 1,10.500 -1.200a3.600,3.600 0,0 1,0.600 9.150z")
    val rain = icon("M7.500,14.500a4,4 0,0 1,-0.600 -7.450a5.500,5.500 0,0 1,10.500 -1.200a3.600,3.600 0,0 1,0.600 8.650z", "M8.500,18l-1,2.500M12.500,18l-1,2.500M16.500,18l-1,2.500")
    val close = icon("M6,6l12,12M18,6L6,18")
    val grid = icon("M5,5h4v4H5zM15,5h4v4h-4zM5,15h4v4H5zM15,15h4v4h-4z")
    val plus = icon("M12,5v14M5,12h14")
    val check = icon("M5,12.5l4.500,4.500L19,7")
    val left = icon("M14.500,5.500L8,12l6.500,6.500")
    val right = icon("M9.500,5.500L16,12l-6.500,6.500")
    val play = icon("M8,5l11,7 -11,7z", stroke = false)
    val pause = icon("M7,5h4v14H7zM13,5h4v14h-4z", stroke = false)
    val next = icon("M6,5l9,7 -9,7zM16,5h3v14h-3z", stroke = false)
    val previous = icon("M18,5l-9,7 9,7zM5,5h3v14H5z", stroke = false)
    val bolt = icon("M13,2L5,14h6l-1,8 8,-12h-6z", stroke = false)
}
