package com.criczy.app.ads

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.criczy.app.R
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdView
import kotlinx.coroutines.delay

/**
 * A native ad in a list, as a card like the app's own. Draws nothing until an ad has loaded, so a slot with no ad
 * never leaves a gap. [slot] keeps the same ad in the same place while it is fresh.
 */
@Composable
fun NativeAdSlot(unit: AdUnit, slot: String, modifier: Modifier = Modifier) {
    val ads = LocalAds.current
    val state by ads.state.collectAsState()
    if (!state.shows(unit)) return
    if (ads === PreviewAds) {
        AdPlaceholder("Native ad · ${unit.key}", 144, modifier)
        return
    }
    val loaded = rememberNativeAd(unit, slot) ?: return
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
        AndroidView(
            factory = { context -> LayoutInflater.from(context).inflate(R.layout.ad_native_card, null) as NativeAdView },
            update = { view ->
                val text = colors.onSurface.toArgb()
                val muted = colors.onSurfaceVariant.toArgb()
                bindNative(view, loaded, text, muted, colors.primary.toArgb(), colors.onPrimary.toArgb())
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The slot's ad while it is on screen: asks again when there was none (after a wait) and when the ad expires. */
@Composable
internal fun rememberNativeAd(unit: AdUnit, slot: String): NativeAd? {
    val ads = LocalAds.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(ads, slot) {
        ads.holdNative(slot)
        onDispose { ads.releaseNative(slot) }
    }
    val ad by produceState<NativeAd?>(null, ads, unit, slot, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            value = ads.nativeOnReturn(unit, slot) ?: value
            while (true) {
                value = ads.nativeAd(unit, slot)
                delay(ads.nativeRecheckIn(unit, slot))
            }
        }
    }
    return ad
}

internal fun bindNative(view: NativeAdView, ad: NativeAd, text: Int, muted: Int, accent: Int, onAccent: Int) {
    val headline = view.findViewById<TextView>(R.id.ad_headline)
    val body = view.findViewById<TextView>(R.id.ad_body)
    val advertiser = view.findViewById<TextView>(R.id.ad_advertiser)
    // The list card has no icon; the hero has one.
    val icon: ImageView? = view.findViewById(R.id.ad_icon)
    val cta = view.findViewById<Button>(R.id.ad_cta)
    val badge = view.findViewById<TextView>(R.id.ad_badge)
    val media = view.findViewById<MediaView>(R.id.ad_media)

    headline.text = ad.headline
    headline.setTextColor(text)
    body.text = ad.body
    body.setTextColor(muted)
    body.visibility = if (ad.body.isNullOrBlank()) View.GONE else View.VISIBLE
    advertiser.text = ad.advertiser ?: ad.store ?: ""
    advertiser.setTextColor(muted)
    icon?.setImageDrawable(ad.icon?.drawable)
    icon?.visibility = if (ad.icon == null) View.GONE else View.VISIBLE
    badge.setTextColor(onAccent)
    badge.background = GradientDrawable().apply { cornerRadius = 8f * view.resources.displayMetrics.density; setColor(accent) }
    cta.text = ad.callToAction
    cta.visibility = if (ad.callToAction.isNullOrBlank()) View.GONE else View.VISIBLE
    cta.setTextColor(onAccent)
    cta.backgroundTintList = ColorStateList.valueOf(accent)
    // Images fill the small media box (cropped by the SDK, as AdMob allows); videos keep their own framing.
    media.setImageScaleType(ImageView.ScaleType.CENTER_CROP)
    media.mediaContent = ad.mediaContent
    media.visibility = if (ad.mediaContent == null) View.GONE else View.VISIBLE

    view.headlineView = headline
    view.bodyView = body
    view.advertiserView = advertiser
    view.iconView = icon
    view.callToActionView = cta
    view.mediaView = media
    view.setNativeAd(ad)
}

/**
 * A banner slot. The request is made when the slot comes on screen. A labelled banner (in a page's content) keeps its
 * place while the ad loads, so the ad appears in view and nothing moves under a finger, and gives it up if there is no
 * ad. The sticky banner takes space only once loaded, with a line and a gap between it and the bottom bar.
 */
@Composable
fun BannerAdSlot(unit: AdUnit, modifier: Modifier = Modifier, label: Boolean = true) {
    val ads = LocalAds.current
    val state by ads.state.collectAsState()
    if (!state.shows(unit)) return
    if (ads === PreviewAds) {
        AdPlaceholder("Banner ad · ${unit.key}", if (label) 60 else 50, modifier)
        return
    }
    val context = LocalContext.current
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = maxWidth.value.toInt()
        val handle = remember(unit, width) { ads.banner(context, unit, width) } ?: return@BoxWithConstraints
        val slot = remember(handle) { Any() }
        DisposableEffect(handle) {
            handle.attach(slot)
            onDispose { handle.detach(slot) }
        }
        val phase by handle.phase.collectAsState()
        val owner by handle.owner.collectAsState()
        val loaded = phase == BannerPhase.LOADED
        // No ad came: ask again now and then while the slot stays on screen, whatever refresh is set in AdMob.
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        if (phase == BannerPhase.EMPTY && owner === slot) {
            LaunchedEffect(handle, lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        delay(handle.retryIn())
                        handle.retry()
                    }
                }
            }
        }
        Column(
            if (label && phase == BannerPhase.LOADING) Modifier.heightIn(min = 76.dp) else Modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (loaded && label) {
                Text("Ad", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
            }
            if (loaded && !label) HorizontalDivider(Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            // The banner outlives this slot, so it sits in a frame of its own and moves to the slot that has it now.
            // Laid out even before it loads (the SDK needs it attached), but with no height until then.
            AndroidView(
                factory = { FrameLayout(it) },
                update = { frame ->
                    if (owner === slot && handle.view.parent !== frame) {
                        (handle.view.parent as? ViewGroup)?.removeView(handle.view)
                        frame.addView(handle.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
                    }
                },
                onRelease = { it.removeAllViews() },
                modifier = if (loaded) Modifier else Modifier.height(0.dp),
            )
        }
    }
}

/** Lets a main screen hide the sticky banner for part of itself (the community tab). */
@Stable
class StickyBannerControl {
    var hidden by mutableStateOf(false)
}

val LocalStickyBanner = staticCompositionLocalOf { StickyBannerControl() }

/** Hides the sticky banner while [hide] is true and this is on screen. */
@Composable
fun HideStickyBanner(hide: Boolean) {
    val control = LocalStickyBanner.current
    DisposableEffect(control, hide) {
        control.hidden = hide
        onDispose { control.hidden = false }
    }
}

/**
 * The bottom of the five main screens: [bar] (the floating bottom bar, or nothing beside a rail), then the sticky
 * banner ([screen] is a [StickyScreen] key) on an opaque strip that runs down under the system navigation bar, so
 * the list scrolling behind never shows around the ad. One banner for all five screens, so switching tabs keeps it;
 * it takes no space until an ad has loaded. Without the banner, the bar keeps clear of the navigation bar itself.
 */
@Composable
fun StickyBannerArea(screen: String?, bar: @Composable () -> Unit) {
    val state by LocalAds.current.state.collectAsState()
    val control = LocalStickyBanner.current
    val show = screen != null && !control.hidden && state.showsSticky(screen)
    Column(if (show) Modifier else Modifier.navigationBarsPadding()) {
        bar()
        if (show) {
            Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                Box(Modifier.navigationBarsPadding()) { BannerAdSlot(AdUnit.BANNER_STICKY, label = false) }
            }
        }
    }
}

/** What placement screenshots show in place of an ad: the slot's real size and the unit's name. */
@Composable
internal fun AdPlaceholder(label: String, heightDp: Int, modifier: Modifier) {
    Box(
        modifier.fillMaxWidth().height(heightDp.dp)
            .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    }
}
