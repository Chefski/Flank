package com.chefski.flank.design

import android.content.Context
import androidx.collection.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import com.chefski.flank.R
import com.chefski.flank.data.api.imageUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

// Pictures from the network, and how to keep a logo readable on whatever it sits on.

// MARK: Colours of logos

/** Colours and tone of logos. Each is measured once, however many views ask. */
class LogoLibrary(private val context: Context, private val loader: ImageLoader, private val scope: CoroutineScope) {
    private val known = LruCache<String, LogoAnalysis>(500)
    private val running = HashMap<String, Deferred<LogoAnalysis?>>()

    /** What is known already, without any work. */
    fun cached(logo: String?): LogoAnalysis? = imageUrl(logo)?.let(known::get)

    /** Null when there is no logo or it couldn't be loaded. Call it on the main thread. */
    suspend fun analysis(logo: String?): LogoAnalysis? {
        val url = imageUrl(logo) ?: return null
        known[url]?.let { return it }
        return running.getOrPut(url) {
            // Not the caller's scope: another row may be waiting for the same logo.
            scope.async {
                val result = loader.execute(logoRequest(context, url).build()) as? SuccessResult
                val analysis = result?.let { withContext(Dispatchers.Default) { LogoAnalysis.of(it.image.toBitmap()) } }
                if (analysis != null) known.put(url, analysis)
                running.remove(url)
                analysis
            }
        }.await()
    }

    companion object {
        /** VLR.GG serves logos at 200 px. In software, so that their pixels can be read. */
        const val LogoPixels = 200

        fun logoRequest(context: Context, url: String) =
            ImageRequest.Builder(context).data(url).size(LogoPixels).allowHardware(false)
    }
}

val LocalLogos = staticCompositionLocalOf<LogoLibrary?> { null }

@Composable
fun rememberLogoAnalysis(logo: String?): LogoAnalysis? {
    val logos = LocalLogos.current ?: return null
    // Asked for on every change of logo: what was measured for the last one says nothing.
    val analysis: State<Pair<String?, LogoAnalysis?>> = produceState(logo to logos.cached(logo), logo) {
        value = logo to logos.analysis(logo)
    }
    val (measured, result) = analysis.value
    return if (measured == logo) result else logos.cached(logo)
}

// MARK: Pictures

private val Inverted = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)),
)

/** Keeps a black mark visible on a dark surface and a white one on a light surface. */
private fun contrastFilter(tone: LogoTone?, isDark: Boolean): ColorFilter? = when {
    isDark && tone == LogoTone.DarkMonochrome -> Inverted
    !isDark && tone == LogoTone.LightMonochrome -> Inverted
    else -> null
}

/** What stands in for a missing picture: an initial, or an icon where there is no name. */
@Composable
private fun PicturePlaceholder(name: String?, icon: Int, size: Dp) {
    val initial = name?.trim()?.firstOrNull()?.uppercase()
    if (initial == null) {
        FlankIcon(icon, size = size * 0.46f, color = Flank.colors.inkFaint)
    } else {
        Text(initial, style = Type.title.semibold.fixed(size * 0.42f), color = Flank.colors.inkSoft, maxLines = 1)
    }
}

/** Text that has to fit a picture of a fixed size, so it doesn't grow with the user's text size. */
@Composable
internal fun TextStyle.fixed(size: Dp): TextStyle {
    val scaled = (size.value / LocalDensity.current.fontScale).sp
    return copy(fontSize = scaled, lineHeight = scaled * 1.2f)
}

/**
 * A logo that fits its space and stays readable on the surface behind it. [onSurface] says
 * what that is when it isn't the page: a white plate, for example.
 */
@Composable
fun LogoImage(
    logo: String?,
    modifier: Modifier = Modifier,
    isOnDark: Boolean = Flank.colors.isDark,
    placeholder: @Composable () -> Unit = {},
) {
    RemoteImage(
        logo, modifier, placeholder, ContentScale.Fit,
        filter = { contrastFilter(rememberLogoAnalysis(logo)?.tone, isOnDark) },
        request = { context, url -> LogoLibrary.logoRequest(context, url) },
    )
}

/** A photo or other picture cropped to fill its space, decoded no larger than it is shown. */
@Composable
fun PhotoImage(url: String?, modifier: Modifier = Modifier, placeholder: @Composable () -> Unit = {}) {
    RemoteImage(url, modifier, placeholder, ContentScale.Crop) { context, address ->
        ImageRequest.Builder(context).data(address)
    }
}

@Composable
private fun RemoteImage(
    url: String?,
    modifier: Modifier,
    placeholder: @Composable () -> Unit,
    scale: ContentScale,
    filter: @Composable () -> ColorFilter? = { null },
    request: (Context, String) -> ImageRequest.Builder,
) {
    val address = remember(url) { imageUrl(url) }
    var hasFailed by remember(address) { mutableStateOf(address == null) }
    if (address == null || hasFailed) {
        Box(modifier, contentAlignment = Alignment.Center) { placeholder() }
        return
    }
    val context = LocalContext.current
    AsyncImage(
        model = remember(address) { request(context, address).crossfade(true).build() },
        contentDescription = null,
        modifier = modifier,
        contentScale = scale,
        colorFilter = filter(),
        onError = { hasFailed = true },
    )
}

// MARK: Round holders

/**
 * A logo inside a soft circle, like a token in a wallet. Teams without a logo get their
 * initial, so a row never shows a broken or generic picture. Decorative: the text next to it
 * names what it shows.
 *
 * @param isOnColor Sits on a coloured card, so the circle is white in both appearances.
 */
@Composable
fun LogoMark(logo: String?, name: String?, size: Dp, modifier: Modifier = Modifier, isOnColor: Boolean = false) {
    val isGeneric = remember(logo) { isPlaceholderLogo(logo) }
    val shown = if (isGeneric) null else logo
    val isDark = Flank.colors.isDark
    // A dark, coloured logo gets a light circle instead of being inverted, which reads as one
    // shape and keeps its colours.
    val isLight = isOnColor || (isDark && rememberLogoAnalysis(shown)?.tone == LogoTone.DarkColored)
    Box(
        modifier
            .size(size)
            .background(if (isLight) Color.White else Flank.controlFill, CircleShape)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        LogoImage(
            shown,
            // The largest square that keeps clear of the circle's edge.
            Modifier.size(size * 0.64f).clip(RoundedCornerShape(size * 0.05f)),
            isOnDark = isDark && !isLight,
        ) {
            FlankColorsProvider(if (isLight) LightColors else Flank.colors) {
                PicturePlaceholder(name?.takeUnless { it.equals("TBD", ignoreCase = true) } ?: "?", R.drawable.ic_group, size)
            }
        }
    }
}

/** VLR.GG's own mark and silhouette, which it sends for teams and players without a picture. */
internal fun isPlaceholderLogo(url: String?) =
    url != null && (url.endsWith("/img/vlr/tmp/vlr.png") || url.endsWith("/img/base/ph/sil.png"))

/** A player's photo in a circle, or their initial. */
@Composable
fun PersonMark(photo: String?, name: String?, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Box(
        modifier.size(size).clip(CircleShape).background(Flank.controlFill).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        PhotoImage(photo.takeUnless(::isPlaceholderLogo), Modifier.fillMaxSize()) {
            PicturePlaceholder(name, R.drawable.ic_person, size)
        }
    }
}

/** An event's logo in a rounded square, or a trophy. */
@Composable
fun EventMark(logo: String?, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val isDark = Flank.colors.isDark
    val isLight = isDark && rememberLogoAnalysis(logo)?.tone == LogoTone.DarkColored
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape((size * 0.32f).coerceAtMost(Radius.medium)))
            .background(if (isLight) Color.White else Flank.controlFill)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        LogoImage(logo.takeUnless(::isPlaceholderLogo), Modifier.fillMaxSize().padding(size * 0.16f), isOnDark = isDark && !isLight) {
            FlankIcon(R.drawable.ic_trophy, size = size * 0.46f, color = Flank.colors.inkFaint)
        }
    }
}

/** A flag emoji in the same rounded square as [EventMark]. */
@Composable
fun FlagMark(flag: String, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Box(
        modifier
            .size(size)
            .background(Flank.controlFill, RoundedCornerShape((size * 0.32f).coerceAtMost(Radius.medium)))
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(flag, style = Type.title.fixed(size * 0.54f))
    }
}
