package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.EngineSettings
import com.example.data.ThemeMode
import com.example.data.formatByteSize
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.MonoFontFamily
import kotlin.math.roundToInt

/**
 * Operational Settings Screen.
 * Strictly zero-configuration: NO API key inputs or paid credentials required.
 */
@Composable
fun SettingsScreen(
    settings: EngineSettings,
    dbSizeBytes: Long,
    onUpdateSettings: ((EngineSettings) -> EngineSettings) -> Unit,
    onBackupDb: (Uri) -> Unit,
    onRestoreDb: (Uri) -> Unit,
    onClearAllData: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var showResetDialog by remember { mutableStateOf(false) }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) onBackupDb(uri) }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onRestoreDb(uri) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Settings",
                subtitle = "Zero-configuration standalone engine • No API keys needed"
            )
        }

        // Appearance
        item {
            SectionCard {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }
        }

        // Collection Performance Controls
        item {
            SectionCard {
                Text("Extraction Engine Tuning", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))

                SliderSetting(
                    label = "Maximum URLs per Job",
                    valueText = "${settings.maxUrls} URLs",
                    value = settings.maxUrls.toFloat(),
                    range = 50f..500f,
                    steps = 8,
                    onValueChange = { v -> onUpdateSettings { it.copy(maxUrls = (v / 50f).roundToInt() * 50) } }
                )
                SliderSetting(
                    label = "Concurrent Requests (Default: 3)",
                    valueText = "${settings.concurrency} workers",
                    value = settings.concurrency.toFloat(),
                    range = 1f..6f,
                    steps = 4,
                    onValueChange = { v -> onUpdateSettings { it.copy(concurrency = v.roundToInt()) } }
                )
                SliderSetting(
                    label = "Request Timeout",
                    valueText = "${settings.timeoutSec}s",
                    value = settings.timeoutSec.toFloat(),
                    range = 5f..45f,
                    steps = 7,
                    onValueChange = { v -> onUpdateSettings { it.copy(timeoutSec = (v / 5f).roundToInt() * 5) } }
                )
                SliderSetting(
                    label = "Retry Attempts",
                    valueText = "${settings.retryAttempts}x",
                    value = settings.retryAttempts.toFloat(),
                    range = 0f..3f,
                    steps = 2,
                    onValueChange = { v -> onUpdateSettings { it.copy(retryAttempts = v.roundToInt()) } }
                )
                SliderSetting(
                    label = "Rate-Limit Processing Delay",
                    valueText = "${settings.delayMs} ms",
                    value = settings.delayMs.toFloat(),
                    range = 0f..2000f,
                    steps = 7,
                    onValueChange = { v -> onUpdateSettings { it.copy(delayMs = (v / 250f).roundToInt() * 250) } }
                )
            }
        }

        // Email Validation & Data Accuracy
        item {
            SectionCard {
                Text("Validation & Cleaning", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto DNS/MX Email Validation", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Validate syntax & MX records automatically during extraction.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoValidateEmail,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autoValidateEmail = c) } }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Strict Duplicate Detection", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Match only exact normalized domain, email, or phone (never name-only).",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.strictDuplicateDetection,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(strictDuplicateDetection = c) } }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto Remove Exact Duplicates", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Automatically clean exact domain/email/phone duplicates when a job finishes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoRemoveDuplicates,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autoRemoveDuplicates = c) } }
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Respect robots.txt", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Check website robots.txt disallow rules before crawling internal pages.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.respectRobotsTxt,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(respectRobotsTxt = c) } }
                    )
                }
            }
        }

        // Default Export Format
        item {
            SectionCard {
                Text("Export Preference", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("XLSX", "CSV", "TXT", "JSON").forEach { fmt ->
                        FilterChip(
                            selected = settings.defaultExportFormat == fmt,
                            onClick = { onUpdateSettings { it.copy(defaultExportFormat = fmt) } },
                            label = { Text(fmt) }
                        )
                    }
                }
            }
        }

        // Local SQLite Backup & Restore
        item {
            SectionCard {
                Text("Local SQLite Storage", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Database size: ${formatByteSize(dbSizeBytes)} • Stored strictly on-device",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { backupLauncher.launch("B2B_Collector_Backup.db") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Backup DB")
                    }
                    OutlinedButton(
                        onClick = { restoreLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore DB")
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showResetDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error)
                ) {
                    Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Clear All Local Data")
                }
            }
        }

        // Battery Optimization Guidance
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.BatterySaver, contentDescription = null, tint = cs.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Background & Battery Guidance", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "For uninterrupted 500-URL background jobs, Android may throttle apps under aggressive battery saver. Jobs are persisted in SQLite so interrupted runs always resume safely.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                }) {
                    Text("Open Battery Settings")
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Clear all local data?") },
            text = { Text("This permanently deletes all collected businesses, email validations, job history, and logs stored on this device.") },
            dismissButton = { TextButton(onClick = { showResetDialog = false }) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllData()
                        showResetDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = cs.error)
                ) { Text("Delete Everything") }
            }
        )
    }
}

@Composable
private fun SliderSetting(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                valueText,
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps
        )
    }
}
