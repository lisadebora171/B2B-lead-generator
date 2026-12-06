package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.UrlAnalysisResult
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.sourceTypeColors
import com.example.ui.components.sourceTypeLabel
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BulkCollectorScreen(
    rawInput: String,
    jobName: String,
    maxLimit: Int,
    analysis: UrlAnalysisResult,
    selectedIndices: Set<Int>,
    isAnalyzing: Boolean,
    onRawInputChange: (String) -> Unit,
    onJobNameChange: (String) -> Unit,
    onAnalyze: () -> Unit,
    onImportUri: (Uri, Boolean) -> Unit,
    onRemoveDuplicates: () -> Unit,
    onRemoveInvalid: () -> Unit,
    onNormalize: () -> Unit,
    onToggleSelect: (Int) -> Unit,
    onDeleteSelected: () -> Unit,
    onClearAll: () -> Unit,
    onStartCollection: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    val clipboard = LocalClipboardManager.current

    val txtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportUri(uri, false)
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportUri(uri, true)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("bulk_collector_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Bulk URL Collector",
                subtitle = "Paste or import up to $maxLimit URLs per job • Auto source classification"
            )
        }

        // Input Card
        item {
            SectionCard {
                OutlinedTextField(
                    value = jobName,
                    onValueChange = onJobNameChange,
                    label = { Text("Job Name (optional)") },
                    placeholder = { Text("e.g., SaaS Agencies — Q4 Outreach") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("job_name_input")
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = rawInput,
                    onValueChange = onRawInputChange,
                    label = { Text("Business URLs (one per line, comma, or semicolon)") },
                    placeholder = {
                        Text(
                            "https://example-company.com\nhttps://company.com/contact\nhttps://www.facebook.com/page\nhttps://www.linkedin.com/company/org\nhttps://maps.app.goo.gl/..."
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                    minLines = 6,
                    maxLines = 10,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bulk_url_input")
                )
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            val clipText = clipboard.getText()?.text.orEmpty()
                            if (clipText.isNotBlank()) {
                                val next = if (rawInput.isBlank()) clipText else "$rawInput\n$clipText"
                                onRawInputChange(next)
                            }
                        },
                        modifier = Modifier.testTag("paste_urls_button")
                    ) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Paste")
                    }
                    OutlinedButton(
                        onClick = { txtLauncher.launch(arrayOf("text/plain", "*/*")) },
                        modifier = Modifier.testTag("import_txt_button")
                    ) {
                        Icon(Icons.Filled.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import TXT")
                    }
                    OutlinedButton(
                        onClick = { csvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "*/*")) },
                        modifier = Modifier.testTag("import_csv_button")
                    ) {
                        Icon(Icons.Filled.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import CSV")
                    }
                    Button(
                        onClick = onAnalyze,
                        enabled = !isAnalyzing,
                        modifier = Modifier.testTag("analyze_urls_button")
                    ) {
                        if (isAnalyzing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = cs.onPrimary
                            )
                        } else {
                            Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Validate & Classify")
                    }
                }
            }
        }

        // 9 Live URL Statistics
        item {
            val s = analysis.stats
            SectionCard {
                Text("URL Classification Statistics", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatBadge("Total", s.total, cs.onSurface, cs.surfaceContainerHigh)
                    StatBadge("Valid", s.valid, sem.success, sem.successContainer)
                    StatBadge("Invalid", s.invalid, cs.error, cs.errorContainer)
                    StatBadge("Duplicates", s.duplicate, sem.warning, sem.warningContainer)
                    StatBadge("Website", s.website, cs.primary, cs.primaryContainer)
                    StatBadge("Facebook", s.facebook, sem.info, sem.infoContainer)
                    StatBadge("LinkedIn", s.linkedin, cs.tertiary, cs.tertiaryContainer)
                    StatBadge("Google Maps", s.googleMaps, sem.success, sem.successContainer)
                    StatBadge("Other", s.other, cs.onSurfaceVariant, cs.surfaceContainerHighest)
                }
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onRemoveDuplicates, enabled = analysis.items.isNotEmpty()) {
                        Icon(Icons.Filled.FilterAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Dedupe")
                    }
                    OutlinedButton(onClick = onRemoveInvalid, enabled = s.invalid > 0) {
                        Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Remove Invalid")
                    }
                    OutlinedButton(onClick = onNormalize, enabled = analysis.items.isNotEmpty()) {
                        Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Normalize")
                    }
                    if (selectedIndices.isNotEmpty()) {
                        OutlinedButton(onClick = onDeleteSelected) {
                            Icon(Icons.Filled.Delete, contentDescription = null, tint = cs.error, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Delete (${selectedIndices.size})", color = cs.error)
                        }
                    }
                    OutlinedButton(onClick = onClearAll, enabled = rawInput.isNotBlank() || analysis.items.isNotEmpty()) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear All")
                    }
                }
            }
        }

        // Primary Start Collection CTA
        item {
            val readyCount = analysis.stats.valid
            Button(
                onClick = onStartCollection,
                enabled = rawInput.isNotBlank() || readyCount > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("start_collection_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = sem.success,
                    contentColor = Color(0xFF022C22)
                )
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (readyCount > 0) "Start Collection ($readyCount Valid URLs)" else "Start Collection",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
        }

        // Preview List
        if (analysis.items.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "URL Preview (${analysis.items.size})",
                    subtitle = "Tap checkboxes to select & delete entries • SSRF/private IPs auto-blocked"
                )
            }
            itemsIndexed(analysis.items, key = { idx, it -> "$idx-${it.rawUrl}" }) { idx, item ->
                val (fg, bg) = sourceTypeColors(item.sourceType)
                val selected = idx in selectedIndices
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleSelect(idx) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) cs.primaryContainer.copy(alpha = 0.35f) else cs.surfaceContainer,
                    border = BorderStroke(
                        1.dp,
                        when {
                            !item.isValid -> cs.error.copy(alpha = 0.45f)
                            item.isDuplicate -> sem.warning.copy(alpha = 0.45f)
                            else -> sem.cardBorder
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = { onToggleSelect(idx) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.normalizedUrl.ifBlank { item.rawUrl },
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(sourceTypeLabel(item.sourceType), fg, bg)
                                if (item.isDuplicate) {
                                    StatusPill("Duplicate", sem.warning, sem.warningContainer)
                                }
                                if (!item.isValid && item.errorReason.isNotBlank()) {
                                    Text(
                                        text = item.errorReason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.error,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun StatBadge(label: String, count: Int, fg: Color, bg: Color) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(0.5.dp, fg.copy(alpha = 0.3f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily, fontWeight = FontWeight.Bold),
                color = fg
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.9f)
            )
        }
    }
}
