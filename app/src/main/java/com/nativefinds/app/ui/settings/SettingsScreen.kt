package com.nativefinds.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nativefinds.app.AppContainer
import com.nativefinds.app.BuildConfig
import com.nativefinds.app.data.AppSettings
import com.nativefinds.app.data.CsvExporter
import com.nativefinds.app.data.Region
import com.nativefinds.app.data.Regions
import com.nativefinds.app.id.OnDeviceClassifier
import com.nativefinds.app.ui.common.formatDate
import com.nativefinds.app.util.LongTask
import com.nativefinds.app.util.catching
import com.nativefinds.app.util.open
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(container: AppContainer, onOpenPlace: (Long) -> Unit = {}) {
    val saved by container.settings.settings.collectAsState(initial = null)
    val s = saved ?: return
    // Local editable copy so typing doesn't fight DataStore round-trips.
    var draft by remember(s.regionPlaceId, s.offlineMode) { mutableStateOf(s) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val packs by container.regions.packs.collectAsState(initial = emptyList())
    var status by remember { mutableStateOf<String?>(null) }
    val packTask by container.packTask.state.collectAsState()
    val refreshTask by container.refreshTask.state.collectAsState()

    fun persist(next: AppSettings) {
        draft = next
        // Backup and alert settings are saved by their own sections; keep whatever they last stored.
        scope.launch {
            container.settings.update { cur ->
                next.copy(
                    dropboxAppKey = cur.dropboxAppKey,
                    dropboxRefreshToken = cur.dropboxRefreshToken,
                    autoBackup = cur.autoBackup,
                    alertsEnabled = cur.alertsEnabled,
                    alertRadiusKm = cur.alertRadiusKm,
                )
            }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("Region")
            RegionPicker(draft) { r -> persist(draft.copy(regionPlaceId = r.placeId, regionName = r.name)) }
            Text(
                "Native or introduced status, and which species are expected, are based on this region. " +
                    "Download a region pack before a trip so matches and species names work offline.",
                style = MaterialTheme.typography.bodySmall,
            )
            val pack = packs.firstOrNull { it.placeId == draft.regionPlaceId }
            Text(
                if (pack == null) "No pack downloaded for ${draft.regionName}"
                else "${pack.name} pack: ${pack.speciesCount} species, ${formatDate(pack.downloadedAt)}",
            )
            TaskStatus(packTask)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !packTask.running && !draft.offlineMode, onClick = {
                    container.downloadPack(draft.regionPlaceId, draft.regionName)
                }) { Text(if (pack == null) "Download pack" else "Update pack") }
                if (pack != null) {
                    OutlinedButton(enabled = !packTask.running, onClick = { scope.launch { container.regions.delete(pack.placeId) } }) { Text("Remove") }
                }
            }
            if (packs.size > 1 || (packs.size == 1 && packs[0].placeId != draft.regionPlaceId)) {
                Text("Other packs on this phone: " + packs.filter { it.placeId != draft.regionPlaceId }.joinToString { it.name },
                    style = MaterialTheme.typography.bodySmall)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Offline mode", style = MaterialTheme.typography.titleSmall)
                    Text("Use on-phone models only, with no internet calls. For places like China, or no signal.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = draft.offlineMode, onCheckedChange = { persist(draft.copy(offlineMode = it)) })
            }

            com.nativefinds.app.ui.places.PlacesSection(container, onOpenPlace)

            AlertsSection(container)

            Text("Older finds", style = MaterialTheme.typography.titleSmall)
            Text(
                "Update the names, Māori names and native status of all your saved finds from iNaturalist. " +
                    "Your species choices, photos, dates and places stay as they are. To re-identify one find, open it and tap Review.",
                style = MaterialTheme.typography.bodySmall,
            )
            TaskStatus(refreshTask)
            OutlinedButton(enabled = !refreshTask.running && !draft.offlineMode, onClick = {
                val placeId = draft.regionPlaceId
                container.refreshTask.start("Checking your finds…", "Couldn't refresh") {
                    val n = container.species.refreshFinds(placeId) { done, total -> progress(done, total) }
                    if (n == 0) "All finds are up to date." else "Updated $n find${if (n == 1) "" else "s"}."
                }
            }) { Text("Refresh all finds") }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Save photos to gallery", style = MaterialTheme.typography.titleSmall)
                    Text("Photos taken in the app are also saved to your phone's gallery, in the Native Finds album.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = draft.saveToGallery, onCheckedChange = { persist(draft.copy(saveToGallery = it)) })
            }
            val birds = container.onDevice.isAvailable(OnDeviceClassifier.Model.BIRDS)
            val plants = container.onDevice.isAvailable(OnDeviceClassifier.Model.PLANTS)
            Text(
                "On-phone models: birds ${if (birds) "installed" else "missing"}, plants ${if (plants) "installed" else "missing"}",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()
            Section("Plant identification (Pl@ntNet)")
            OutlinedTextField(
                value = draft.plantNetApiKey,
                onValueChange = { draft = draft.copy(plantNetApiKey = it) },
                label = { Text("Pl@ntNet API key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = draft.plantNetApiKey.trim() != s.plantNetApiKey, onClick = { persist(draft) }) {
                    Text(if (draft.plantNetApiKey.trim() == s.plantNetApiKey && s.plantNetApiKey.isNotEmpty()) "Key saved" else "Save key")
                }
                TextButton(onClick = { ctx.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.plantnet.org/"))) }) {
                    Text("Get a free key")
                }
            }

            HorizontalDivider()
            Section("Second opinion from your PC (Ollama)")
            OutlinedTextField(
                value = draft.pcAiUrl,
                onValueChange = { draft = draft.copy(pcAiUrl = it) },
                label = { Text("Address, e.g. https://ai.example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.pcAiModel,
                onValueChange = { draft = draft.copy(pcAiModel = it) },
                label = { Text("Vision model name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.cfClientId,
                onValueChange = { draft = draft.copy(cfClientId = it) },
                label = { Text("Cloudflare Access client ID (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.cfClientSecret,
                onValueChange = { draft = draft.copy(cfClientSecret = it) },
                label = { Text("Cloudflare Access client secret (optional)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { persist(draft); status = "Saved" }) { Text("Save") }
                OutlinedButton(onClick = {
                    persist(draft)
                    status = "Contacting your PC…"
                    scope.launch {
                        status = catching { container.ollama.listModels(draft) }.fold(
                            onSuccess = { models ->
                                if (models.isEmpty()) "Connected, but no models are installed"
                                else if (models.any { it == draft.pcAiModel || it.substringBefore(':') == draft.pcAiModel })
                                    "Connected. ${draft.pcAiModel} is ready."
                                else "Connected, but ${draft.pcAiModel} isn't installed. Available: ${models.joinToString()}"
                            },
                            onFailure = { "Couldn't reach your PC: ${it.message}" },
                        )
                    }
                }) { Text("Test connection") }
            }

            status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            HorizontalDivider()
            Section("Your data")
            DropboxSection(container)
            OutlinedButton(onClick = {
                scope.launch {
                    catching { CsvExporter.shareIntent(ctx, container.db) }
                        .onSuccess { ctx.open(it) }.onFailure { status = "Couldn't export: ${it.message}" }
                }
            }) { Text("Export finds to CSV") }
            Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}

/** Progress and outcome of a job that keeps going when you leave this screen. */
@Composable
internal fun TaskStatus(t: LongTask.State) {
    if (t.running) {
        val p = t.progress
        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    t.message?.let {
        Text(it, style = MaterialTheme.typography.bodySmall,
            color = if (t.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RegionPicker(s: AppSettings, onPick: (Region) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf("") }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = s.regionName,
            onValueChange = {},
            readOnly = true,
            label = { Text("Region") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Regions.presets.forEach { r ->
                DropdownMenuItem(text = { Text(r.name) }, onClick = { onPick(r); expanded = false })
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = custom,
            onValueChange = { custom = it.filter(Char::isDigit) },
            label = { Text("Or an iNaturalist place ID") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = {
            custom.toIntOrNull()?.let { onPick(Region(it, Regions.nameFor(it))); custom = "" }
        }) { Text("Use") }
    }
}
