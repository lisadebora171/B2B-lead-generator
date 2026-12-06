package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.ALL_TABLE_COLUMNS
import com.example.data.BusinessRecord
import com.example.ui.BusinessesUiState
import com.example.ui.components.EmptyStateView
import com.example.ui.components.StatusPill
import com.example.ui.components.emailStatusColors
import com.example.ui.components.extractionStatusColors
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoFontFamily

@Composable
fun CollectedBusinessesScreen(
    state: BusinessesUiState,
    onSearchChange: (String) -> Unit,
    onFilterChange: (source: String, status: String, emailStatus: String) -> Unit,
    onSortColumn: (String) -> Unit,
    onToggleSelect: (Int) -> Unit,
    onToggleSelectAll: () -> Unit,
    onToggleColumn: (String) -> Unit,
    onSaveEdit: (Int, Map<String, String>) -> Unit,
    onDeleteSelected: () -> Unit,
    onDeleteSingle: (Int) -> Unit,
    onExportSelected: () -> Unit,
    onPrevPage: () -> Unit,
    onNextPage: () -> Unit,
    onOpenCollector: () -> Unit,
    onCopiedNotice: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    val clipboard = LocalClipboardManager.current
    val hScroll = rememberScrollState()

    var showColumnsDialog by remember { mutableStateOf(false) }
    var editingRecord by remember { mutableStateOf<BusinessRecord?>(null) }

    val activeColumns = remember(state.visibleColumns) {
        ALL_TABLE_COLUMNS.filter { it.key in state.visibleColumns }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("collected_businesses_screen")
    ) {
        // Top Toolbar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Collected Businesses (${state.totalCount})", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${activeColumns.size}/20 columns visible • Tap cell to copy",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = { showColumnsDialog = true },
                    modifier = Modifier.testTag("toggle_columns_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Filled.ViewColumn, contentDescription = "Show/hide columns", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Columns")
                }
            }

            OutlinedTextField(
                value = state.search,
                onValueChange = onSearchChange,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text("Search business, email, phone, city, industry...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("businesses_search_input")
            )

            // Filter Chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val sources = listOf("ALL" to "All Sources", "WEBSITE" to "Websites", "DIRECTORY" to "Directory", "FACEBOOK" to "Facebook", "LINKEDIN" to "LinkedIn", "GOOGLE_MAPS" to "Maps")
                items(sources) { (key, label) ->
                    FilterChip(
                        selected = state.sourceFilter == key,
                        onClick = { onFilterChange(key, state.statusFilter, state.emailStatusFilter) },
                        label = { Text(label) }
                    )
                }
                val statuses = listOf("SUCCESS" to "Success", "PARTIAL" to "Partial", "RESTRICTED_OR_UNAVAILABLE" to "Restricted", "FAILED" to "Failed")
                items(statuses) { (key, label) ->
                    FilterChip(
                        selected = state.statusFilter == key,
                        onClick = {
                            val next = if (state.statusFilter == key) "ALL" else key
                            onFilterChange(state.sourceFilter, next, state.emailStatusFilter)
                        },
                        label = { Text(label) }
                    )
                }
            }

            // Bulk Selection Action Bar
            if (state.selectedIds.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = cs.primaryContainer,
                    border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${state.selectedIds.size} selected",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onPrimaryContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = onExportSelected) {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Export")
                            }
                            TextButton(onClick = onDeleteSelected) {
                                Icon(Icons.Filled.Delete, contentDescription = null, tint = cs.error, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete", color = cs.error)
                            }
                        }
                    }
                }
            }
        }

        if (state.isLoading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (state.records.isEmpty() && !state.isLoading) {
            EmptyStateView(
                icon = Icons.Filled.Business,
                title = "No business records match",
                message = "Run a collection job in Bulk URL Collector or clear your current search/filters.",
                actionLabel = "Open Bulk Collector",
                onAction = onOpenCollector,
                modifier = Modifier.padding(top = 24.dp)
            )
            return@Column
        }

        // Spreadsheet-style 20-column horizontal + vertical table
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
            border = BorderStroke(1.dp, sem.cardBorder),
            color = cs.surfaceContainer
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Sticky Header Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surfaceContainerHighest)
                        .horizontalScroll(hScroll)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                        val allOnPage = state.records.isNotEmpty() && state.records.all { it.id in state.selectedIds }
                        Checkbox(
                            checked = allOnPage,
                            onCheckedChange = { onToggleSelectAll() }
                        )
                    }
                    Box(modifier = Modifier.width(84.dp).padding(horizontal = 6.dp)) {
                        Text("Actions", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
                    }
                    activeColumns.forEach { col ->
                        val isSorted = state.sortBy == col.key
                        Row(
                            modifier = Modifier
                                .width(col.widthDp.dp)
                                .clickable(enabled = col.sortable) { onSortColumn(col.key) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = col.label,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (isSorted) cs.primary else cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (isSorted) {
                                Spacer(Modifier.width(3.dp))
                                Icon(
                                    imageVector = if (state.sortDir == "ASC") Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                                    contentDescription = "Sort direction",
                                    tint = cs.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = sem.cardBorder)

                // Virtualized Rows
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    items(state.records, key = { it.id }) { rec ->
                        val isSelected = rec.id in state.selectedIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (isSelected) cs.primaryContainer.copy(alpha = 0.25f)
                                    else cs.surfaceContainer
                                )
                                .horizontalScroll(hScroll)
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { onToggleSelect(rec.id) }
                                )
                            }
                            Row(modifier = Modifier.width(84.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { editingRecord = rec },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Edit record", modifier = Modifier.size(16.dp), tint = cs.primary)
                                }
                                IconButton(
                                    onClick = {
                                        val summary = "${rec.valueForColumn("business_name")} | ${rec.valueForColumn("business_email")} | ${rec.valueForColumn("phone_number")} | ${rec.valueForColumn("website")}"
                                        clipboard.setText(AnnotatedString(summary))
                                        onCopiedNotice("Copied business row")
                                    },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy row", modifier = Modifier.size(15.dp), tint = cs.onSurfaceVariant)
                                }
                            }
                            activeColumns.forEach { col ->
                                val valText = rec.valueForColumn(col.key)
                                Box(
                                    modifier = Modifier
                                        .width(col.widthDp.dp)
                                        .clickable(enabled = valText != "N/A") {
                                            clipboard.setText(AnnotatedString(valText))
                                            onCopiedNotice("Copied ${col.label}")
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    when (col.key) {
                                        "email_status" -> {
                                            if (valText == "N/A") {
                                                Text("N/A", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant.copy(alpha = 0.6f))
                                            } else {
                                                val (fg, bg) = emailStatusColors(valText)
                                                StatusPill(valText, fg, bg)
                                            }
                                        }
                                        "extraction_status" -> {
                                            val (fg, bg) = extractionStatusColors(valText)
                                            StatusPill(valText.replace("_", " "), fg, bg)
                                        }
                                        else -> {
                                            val isMono = col.key in setOf("business_email", "phone_number", "website", "source_url")
                                            Text(
                                                text = valText,
                                                style = if (isMono) MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily)
                                                else MaterialTheme.typography.bodySmall,
                                                color = if (valText == "N/A") cs.onSurfaceVariant.copy(alpha = 0.5f) else cs.onSurface,
                                                fontWeight = if (col.key == "business_name" && valText != "N/A") FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = sem.cardBorder.copy(alpha = 0.5f))
                    }
                }

                // Pagination Bar
                HorizontalDivider(color = sem.cardBorder)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surfaceContainerHighest)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onPrevPage,
                        enabled = state.page > 0,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("businesses_prev_page")
                    ) {
                        Text("Prev")
                    }
                    Text(
                        text = "Page ${state.page + 1} of ${state.totalPages} (${state.totalCount} total)",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                        color = cs.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onNextPage,
                        enabled = state.page + 1 < state.totalPages,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("businesses_next_page")
                    ) {
                        Text("Next")
                    }
                }
            }
        }
    }

    // Show / Hide Columns Dialog
    if (showColumnsDialog) {
        AlertDialog(
            onDismissRequest = { showColumnsDialog = false },
            title = { Text("Visible Table Columns") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    ALL_TABLE_COLUMNS.forEach { col ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleColumn(col.key) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = col.key in state.visibleColumns,
                                onCheckedChange = { onToggleColumn(col.key) }
                            )
                            Text(col.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showColumnsDialog = false }) { Text("Done") }
            }
        )
    }

    // Edit Record Dialog
    editingRecord?.let { rec ->
        EditBusinessDialog(
            record = rec,
            onDismiss = { editingRecord = null },
            onDelete = {
                onDeleteSingle(rec.id)
                editingRecord = null
            },
            onSave = { fields ->
                onSaveEdit(rec.id, fields)
                editingRecord = null
            }
        )
    }
}

@Composable
private fun EditBusinessDialog(
    record: BusinessRecord,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (Map<String, String>) -> Unit
) {
    var name by remember { mutableStateOf(record.businessName) }
    var firstName by remember { mutableStateOf(record.firstName) }
    var lastName by remember { mutableStateOf(record.lastName) }
    var jobTitle by remember { mutableStateOf(record.jobTitle) }
    var email by remember { mutableStateOf(record.businessEmail) }
    var phone by remember { mutableStateOf(record.phoneNumber) }
    var website by remember { mutableStateOf(record.website) }
    var category by remember { mutableStateOf(record.businessCategory) }
    var industry by remember { mutableStateOf(record.industry) }
    var address by remember { mutableStateOf(record.fullAddress) }
    var city by remember { mutableStateOf(record.city) }
    var state by remember { mutableStateOf(record.state) }
    var country by remember { mutableStateOf(record.country) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Business Record") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Source: ${record.sourceUrl}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (record.statusMessage.isNotBlank()) {
                    Text(
                        record.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                OutlinedTextField(name, { name = it }, label = { Text("Business Name") }, singleLine = true)
                OutlinedTextField(email, { email = it }, label = { Text("Business Email") }, singleLine = true)
                OutlinedTextField(phone, { phone = it }, label = { Text("Phone Number") }, singleLine = true)
                OutlinedTextField(website, { website = it }, label = { Text("Website") }, singleLine = true)
                OutlinedTextField(firstName, { firstName = it }, label = { Text("First Name") }, singleLine = true)
                OutlinedTextField(lastName, { lastName = it }, label = { Text("Last Name") }, singleLine = true)
                OutlinedTextField(jobTitle, { jobTitle = it }, label = { Text("Job Title") }, singleLine = true)
                OutlinedTextField(category, { category = it }, label = { Text("Category") }, singleLine = true)
                OutlinedTextField(industry, { industry = it }, label = { Text("Industry") }, singleLine = true)
                OutlinedTextField(address, { address = it }, label = { Text("Full Address") })
                OutlinedTextField(city, { city = it }, label = { Text("City") }, singleLine = true)
                OutlinedTextField(state, { state = it }, label = { Text("State") }, singleLine = true)
                OutlinedTextField(country, { country = it }, label = { Text("Country") }, singleLine = true)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    mapOf(
                        "business_name" to name.trim(),
                        "first_name" to firstName.trim(),
                        "last_name" to lastName.trim(),
                        "job_title" to jobTitle.trim(),
                        "business_email" to email.trim(),
                        "phone_number" to phone.trim(),
                        "website" to website.trim(),
                        "business_category" to category.trim(),
                        "industry" to industry.trim(),
                        "full_address" to address.trim(),
                        "city" to city.trim(),
                        "state" to state.trim(),
                        "country" to country.trim()
                    )
                )
            }) { Text("Save") }
        }
    )
}
