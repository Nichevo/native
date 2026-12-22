package com.nativefinds.app.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.nativefinds.app.AppContainer
import com.nativefinds.app.data.AppSettings
import com.nativefinds.app.info.SpeciesHit
import com.nativefinds.app.info.SpeciesSearch
import com.nativefinds.app.util.catching
import kotlinx.coroutines.delay

/**
 * Type a common, Māori or scientific name and pick the species. Names on the phone show at once, and
 * iNaturalist's are added when there's a connection. [onTyped] uses the text as the scientific name.
 */
@Composable
fun SpeciesPicker(container: AppContainer, settings: AppSettings, onPick: (SpeciesHit) -> Unit, onTyped: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SpeciesHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(text, settings.regionPlaceId, settings.offlineMode) {
        searching = false
        status = null
        val local = container.speciesSearch.onPhone(text, settings.regionPlaceId)
        hits = local
        if (text.trim().length < 3) return@LaunchedEffect
        if (!settings.offlineMode) {
            delay(400) // wait for a pause in the typing
            searching = true
            catching { container.speciesSearch.online(text, settings.regionPlaceId) }
                .onSuccess { hits = SpeciesSearch.combine(local, it) }
                .onFailure { status = "Couldn't reach iNaturalist, so these are only the names on your phone." }
            searching = false
        }
        if (hits.isEmpty() && status == null) status = "No species found with that name."
    }

    Column {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Common, Māori or scientific name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        hits.forEach { hit -> HitRow(hit) { onPick(hit) } }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (text.isNotBlank()) {
            TextButton(onClick = { onTyped(text) }) { Text("Use \"${text.trim()}\" as the scientific name") }
        }
    }
}

@Composable
private fun HitRow(hit: SpeciesHit, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        leadingContent = {
            Box(Modifier.size(44.dp)) {
                hit.photoUrl?.let {
                    AsyncImage(
                        model = it,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)),
                    )
                }
            }
        },
        headlineContent = { Text(listOfNotNull(hit.commonName, hit.maoriName).distinct().joinToString(" · ").ifEmpty { hit.scientificName }) },
        supportingContent = { Text(hit.scientificName, fontStyle = FontStyle.Italic) },
    )
}
