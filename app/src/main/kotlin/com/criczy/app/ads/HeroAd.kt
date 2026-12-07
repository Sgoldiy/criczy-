package com.criczy.app.ads

import android.view.LayoutInflater
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.criczy.app.R
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import kotlin.math.roundToInt

/** What the top of Matches shows: a loaded ad, the placement placeholder for screenshots, or nothing. */
sealed interface HeroAd {
    class Loaded(val ad: NativeAd) : HeroAd
    data object Preview : HeroAd
}

/** The hero ad for Matches, or null while there is none (then the top bar shows as usual). */
@Composable
fun rememberHeroAd(): HeroAd? {
    val ads = LocalAds.current
    val state by ads.state.collectAsState()
    if (!state.shows(AdUnit.NATIVE_HOME_HERO)) return null
    if (ads === PreviewAds) return HeroAd.Preview
    val ad by produceState<NativeAd?>(null, ads) { value = ads.nativeAd(AdUnit.NATIVE_HOME_HERO, HERO_SLOT) }
    return ad?.let { HeroAd.Loaded(it) }
}

private const val HERO_SLOT = "home-hero"

/**
 * The ad card: icon and headline, then the media at AdMob's minimum height (120dp, 16:9) beside the "Ad" label,
 * advertiser, text and call to action: about 176dp in all, so the scores stay in view. Its own card style and label keep it
 * apart from the match cards below.
 */
@Composable
fun HeroNativeAd(ad: HeroAd, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        when (ad) {
            HeroAd.Preview -> AdPlaceholder("Native video ad · native_home_hero", 176, Modifier)
            is HeroAd.Loaded -> AndroidView(
                factory = { context -> LayoutInflater.from(context).inflate(R.layout.ad_native_hero, null) as NativeAdView },
                update = { view ->
                    bindNative(view, ad.ad, colors.onSurface.toArgb(), colors.onSurfaceVariant.toArgb(), colors.primary.toArgb(), colors.onPrimary.toArgb())
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * How far the hero ad has scrolled away. Scrolling the list up first moves the ad off the top, revealing the top bar
 * in its place; scrolling back down first scrolls the list to its start, then brings the ad back and hides the bar.
 * Attach [connection] inside the pull-to-refresh box, so the ad comes back before a pull starts a refresh.
 */
@Stable
class HeroCollapse {
    var heroHeight by mutableIntStateOf(0)
    var offset by mutableFloatStateOf(0f)
        private set

    /** 0 with the ad fully shown, 1 with it scrolled away (and the top bar fully shown). */
    val progress: Float get() = if (heroHeight == 0) 0f else (offset / heroHeight).coerceIn(0f, 1f)

    private fun moveBy(delta: Float): Float {
        val before = offset
        offset = (offset - delta).coerceIn(0f, heroHeight.toFloat())
        return before - offset
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0) Offset(0f, moveBy(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0) Offset(0f, moveBy(available.y)) else Offset.Zero

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            // Never leave the ad half hidden: finish the move the way it was going.
            if (offset > 0f && offset < heroHeight) {
                val target = if (available.y > 0 || (available.y == 0f && progress < 0.5f)) 0f else heroHeight.toFloat()
                animate(offset, target, animationSpec = tween(200)) { value, _ -> offset = value }
            }
            return Velocity.Zero
        }
    }
}

/**
 * The top of Matches with a hero ad: the top bar, revealed as the ad scrolls away, and the ad below it. The bar
 * takes its own space and never covers the ad (AdMob forbids overlapping an ad).
 */
@Composable
fun HeroHeader(collapse: HeroCollapse, ad: HeroAd?, bar: @Composable () -> Unit) {
    Column {
        Column(
            Modifier.clipToBounds().layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val shown = if (ad == null) placeable.height else (placeable.height * collapse.progress).roundToInt()
                layout(placeable.width, shown) { placeable.place(0, shown - placeable.height) }
            },
        ) { bar() }
        if (ad != null) {
            Column(
                Modifier.clipToBounds().layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                    val scrolled = collapse.offset.roundToInt().coerceIn(0, placeable.height)
                    layout(placeable.width, placeable.height - scrolled) { placeable.place(0, -scrolled) }
                },
            ) {
                HeroNativeAd(ad, Modifier.onSizeChanged { collapse.heroHeight = it.height })
            }
        }
    }
}

@Composable
fun rememberHeroCollapse(): HeroCollapse = remember { HeroCollapse() }
