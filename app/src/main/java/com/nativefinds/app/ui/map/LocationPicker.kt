package com.nativefinds.app.ui.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nativefinds.app.AppContainer
import kotlinx.coroutines.launch
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.GeoPoint

/** Close enough in that a spot on the screen means a spot on the ground. */
private const val PLACING_ZOOM = 13.0

/** Longitude as -180..180: the map can be dragged round the world, and New Zealand is next to the join. */
internal fun wrapLongitude(lng: Double): Double = (lng + 180).mod(360.0) - 180

/**
 * Covers the screen with a map to drag under a fixed pin. Starts at [start], or where the app was last
 * used, or over New Zealand.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationPicker(container: AppContainer, start: Pair<Double, Double>?, onCancel: () -> Unit, onPick: (Double, Double) -> Unit) {
    BackHandler(onBack = onCancel)
    val settings by container.settings.settings.collectAsState(initial = null)
    val places by container.db.places().observeAll().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var style by rememberSaveable { mutableStateOf(MapStyle.STANDARD) }
    /** Latitude, longitude and zoom under the pin, kept if the phone is turned round. */
    var view by rememberSaveable {
        val last = container.state.lastLocation
        mutableStateOf(
            when {
                start != null -> Triple(start.first, start.second, 17.0)
                last != null -> Triple(last.first, last.second, 12.0)
                else -> Triple(-41.0, 174.0, 5.5)
            },
        )
    }
    var locating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val frame = rememberMapFrame(style, settings?.offlineMode)
    val map = frame.map
    fun readMap() {
        // Before it has a size, the map can't say where its centre is.
        if (map.width > 0) view = map.mapCenter.let { Triple(it.latitude, wrapLongitude(it.longitude), map.zoomLevelDouble) }
    }
    fun goTo(lat: Double, lng: Double, zoom: Double) {
        map.controller.setZoom(zoom)
        map.controller.setCenter(GeoPoint(lat, lng))
        readMap()
    }
    DisposableEffect(map) {
        goTo(view.first, view.second, view.third)
        val listener = object : MapListener {
            override fun onScroll(event: ScrollEvent?) = false.also { readMap() }
            override fun onZoom(event: ZoomEvent?) = false.also { readMap() }
        }
        map.addMapListener(listener)
        // The map only applies the starting point once it's laid out, zoom first and then centre.
        map.addOnFirstLayoutListener { _, _, _, _, _ -> map.post { readMap() } }
        onDispose { map.removeMapListener(listener) }
    }
    val closeEnough = view.third >= PLACING_ZOOM

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Where was it?") },
                navigationIcon = { IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, "Cancel") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapStyle.entries.forEach { m -> FilterChip(selected = style == m, onClick = { style = m }, label = { Text(m.label) }) }
                places.forEach { p -> AssistChip(onClick = { goTo(p.latitude, p.longitude, 17.0) }, label = { Text(p.name) }) }
            }
            if (settings?.offlineMode == true) {
                Text(
                    "Offline mode: only map areas you've already viewed will show.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                AndroidView(factory = { frame.view }, modifier = Modifier.fillMaxSize())
                // Lifted so that the pin's point, not its middle, is at the centre of the map.
                Icon(
                    Icons.Filled.Place, "The find goes here",
                    Modifier.align(Alignment.Center).offset(y = (-20).dp).size(48.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                SmallFloatingActionButton(
                    onClick = {
                        scope.launch {
                            locating = true
                            val loc = container.location.current()
                            locating = false
                            message = if (loc == null) "Couldn't get your location. Check location permission and GPS." else null
                            if (loc != null) goTo(loc.latitude, loc.longitude, 17.0)
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                ) {
                    if (locating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.MyLocation, "Centre on me")
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    message ?: if (closeEnough) "Drag the map until the pin is on the spot: %.5f, %.5f".format(view.first, view.second)
                    else "Zoom in to place the pin.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = { readMap(); onPick(view.first, view.second) },
                    enabled = closeEnough,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Use this spot") }
            }
        }
    }
}
