package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.TableView
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.ALL_TABLE_COLUMNS
import com.example.ui.ExportConfigState
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.LocalSemanticColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportCenterScreen(
    config: ExportConfigState,
    totalRecords: Int,
    selectedRecordCount: Int,
    countries: List<String>,
    industries: List<String>,
    suggestedFilename: String,
    onUpdateConfig: ((ExportConfigState) -> ExportConfigState) -> Unit,
    onExportToUri: (Uri, String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    var pendingFilename by remember(suggestedFilename) { mutableStateOf(suggestedFilename) }

    val mimeType = when (config.format) {
        "XLSX" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "CSV" -> "text/csv"
        "JSON" -> "application/json"
        else -> "text/plain"
    }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(mimeType)
    ) { uri ->
        if (uri != null) {
            onExportToUri(uri, pendingFilename)
        }
    }

    val scopes = listOf(
        "ALL" to "All Records ($totalRecords)",
        "SELECTED" to "Selected ($selectedRecordCount)",
        "WITH_EMAIL" to "With Emails",
        "WITH_PHONE" to "With Phones",
        "VALIDATED_ONLY" to "Validated Only",
        "BY_SOURCE" to "By Source",
        "BY_COUNTRY" to "By Country",
        "BY_INDUSTRY" to "By Industry"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("export_center_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Export Center",
                subtitle = "Native Kotlin OOXML XLSX, CSV, TXT & JSON • Saved via Android Storage Access Framework"
            )
        }

        // Format Selection Cards (2x2)
        item {
            SectionCard {
                Text("1. Choose Export Format", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormatCard("XLSX", "Excel (.xlsx)", "Styled workbook", Icons.Filled.TableView, config.format == "XLSX", sem.success, Modifier.weight(1f)) {
                        onUpdateConfig { it.copy(format = "XLSX") }
                    }
                    FormatCard("CSV", "CSV (.csv)", "UTF-8 spreadsheet", Icons.Filled.TableChart, config.format == "CSV", cs.primary, Modifier.weight(1f)) {
                        onUpdateConfig { it.copy(format = "CSV") }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormatCard("TXT", "Text (.txt)", "Formatted report", Icons.Filled.Description, config.format == "TXT", sem.warning, Modifier.weight(1f)) {
                        onUpdateConfig { it.copy(format = "TXT") }
                    }
                    FormatCard("JSON", "JSON (.json)", "With provenance", Icons.Filled.Code, config.format == "JSON", cs.tertiary, Modifier.weight(1f)) {
                        onUpdateConfig { it.copy(format = "JSON") }
                    }
                }
            }
        }

        // Scope Selection (All 8 options)
        item {
            SectionCard {
                Text("2. Select Export Scope", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    scopes.forEach { (key, label) ->
                        FilterChip(
                            selected = config.scope == key,
                            onClick = { onUpdateConfig { it.copy(scope = key, scopeValue = "") } },
                            label = { Text(label) }
                        )
                    }
                }

                if (config.scope == "BY_SOURCE") {
                    Spacer(Modifier.height(10.dp))
                    Text("Source Type:", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("WEBSITE", "DIRECTORY", "FACEBOOK", "LINKEDIN", "GOOGLE_MAPS").forEach { src ->
                            FilterChip(
                                selected = config.scopeValue == src,
                                onClick = { onUpdateConfig { it.copy(scopeValue = src) } },
                                label = { Text(src.replace("_", " ")) }
                            )
                        }
                    }
                } else if (config.scope == "BY_COUNTRY") {
                    Spacer(Modifier.height(10.dp))
                    if (countries.isEmpty()) {
                        Text("No country values extracted yet.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            countries.forEach { c ->
                                FilterChip(
                                    selected = config.scopeValue == c,
                                    onClick = { onUpdateConfig { it.copy(scopeValue = c) } },
                                    label = { Text(c) }
                                )
                            }
                        }
                    }
                } else if (config.scope == "BY_INDUSTRY") {
                    Spacer(Modifier.height(10.dp))
                    if (industries.isEmpty()) {
                        Text("No industry values extracted yet.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            industries.forEach { ind ->
                                FilterChip(
                                    selected = config.scopeValue == ind,
                                    onClick = { onUpdateConfig { it.copy(scopeValue = ind) } },
                                    label = { Text(ind) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Column Selection Checklist
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("3. Columns (${config.selectedColumns.size}/20)", style = MaterialTheme.typography.titleMedium)
                    Row {
                        TextButton(onClick = {
                            onUpdateConfig { it.copy(selectedColumns = ALL_TABLE_COLUMNS.map { c -> c.key }.toSet()) }
                        }) { Text("All") }
                        TextButton(onClick = {
                            onUpdateConfig {
                                it.copy(
                                    selectedColumns = setOf(
                                        "business_name", "business_email", "phone_number", "website", "email_status", "source_url"
                                    )
                                )
                            }
                        }) { Text("Core 6") }
                    }
                }
                Spacer(Modifier.height(4.dp))
                ALL_TABLE_COLUMNS.chunked(2).forEach { pair ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        pair.forEach { col ->
                            val checked = col.key in config.selectedColumns
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        onUpdateConfig { st ->
                                            if (checked && st.selectedColumns.size <= 1) st
                                            else st.copy(
                                                selectedColumns = if (checked) st.selectedColumns - col.key else st.selectedColumns + col.key
                                            )
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        onUpdateConfig { st ->
                                            if (checked && st.selectedColumns.size <= 1) st
                                            else st.copy(
                                                selectedColumns = if (checked) st.selectedColumns - col.key else st.selectedColumns + col.key
                                            )
                                        }
                                    }
                                )
                                Text(col.label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Export Button
        item {
            Button(
                onClick = {
                    pendingFilename = suggestedFilename
                    createDocLauncher.launch(suggestedFilename)
                },
                enabled = !config.isExporting && totalRecords > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("export_save_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.primary,
                    contentColor = cs.onPrimary
                )
            ) {
                if (config.isExporting) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                } else {
                    Icon(Icons.Filled.Download, contentDescription = null)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Save $suggestedFilename",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            }

            if (config.lastExportMessage.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = sem.successContainer,
                    border = BorderStroke(1.dp, sem.success.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = sem.success, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(config.lastExportMessage, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun FormatCard(
    code: String,
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.14f) else cs.surfaceContainerLow,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) accent else sem.cardBorder)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = code, tint = accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
}
