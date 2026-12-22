package com.nativefinds.app.ui.map

import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay

/**
 * A map and the [view] to show it in. The map sits inside a frame that clips to its own bounds, so
 * tiles can never be drawn over the bars and buttons around it (Compose doesn't clip Android views for us).
 */
class MapFrame(val map: MapView, val view: FrameLayout)

/** A map that starts over New Zealand and follows the screen's lifecycle. Null [offline] means not known yet. */
@Composable
fun rememberMapFrame(style: MapStyle, offline: Boolean?): MapFrame {
    val ctx = LocalContext.current
    val frame = remember {
        val map = MapView(ctx).apply {
            setTileSource(style.source)
            setMultiTouchControls(true)
            // Map tiles stop at zoom 19; osmdroid would otherwise zoom to 29 and show an empty grid.
            minZoomLevel = 3.0
            maxZoomLevel = 19.0
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(5.5)
            controller.setCenter(GeoPoint(-41.0, 174.0))
            overlays.add(CopyrightOverlay(ctx))
        }
        MapFrame(
            map,
            FrameLayout(ctx).apply {
                clipChildren = true
                clipToPadding = true
                outlineProvider = ViewOutlineProvider.BOUNDS
                clipToOutline = true
                addView(map, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            },
        )
    }
    val map = frame.map
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(map, lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) map.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            map.onPause()
            map.onDetach()
        }
    }
    LaunchedEffect(style) {
        map.setTileSource(style.source)
        map.maxZoomLevel = style.source.maximumZoomLevel.toDouble().coerceAtMost(19.0)
        map.invalidate()
    }
    // Offline mode promises no internet calls, and that includes map tiles.
    LaunchedEffect(offline) { map.setUseDataConnection(offline == false) }
    return frame
}
