package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.EmailValidationBundle
import com.example.ui.components.EmptyStateView
import com.example.ui.components.SectionCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.emailStatusColors
import com.example.ui.theme.LocalSemanticColors
import com.example.ui.theme.MonoFontFamily

@Composable
fun EmailValidationScreen(
    bundle: EmailValidationBundle,
    activeFilter: String,
    searchQuery: String,
    isValidating: Boolean,
    onFilterChange: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onValidateSingle: (String) -> Unit,
    onValidateBatch: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    var manualEmail by remember { mutableStateOf("") }

    val statuses = listOf("ALL", "MX Available", "Domain Valid", "Syntax Valid", "Extracted", "Unknown", "Invalid")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("email_validation_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Email Validation Engine",
                subtitle = "RFC syntax • Corporate domain check • Real DNS & MX lookup"
            )
        }

        // Mandatory MX Non-Deliverability Disclaimer
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = sem.infoContainer.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, sem.info.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Filled.Info, contentDescription = null, tint = sem.info, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.mx_disclaimer),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface
                    )
                }
            }
        }

        // Batch Actions & Manual Single Check
        item {
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onValidateBatch(true) },
                        enabled = !isValidating && bundle.total > 0,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("validate_pending_emails_btn")
                    ) {
                        if (isValidating) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                        } else {
                            Icon(Icons.Filled.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Validate Pending")
                    }
                    OutlinedButton(
                        onClick = { onValidateBatch(false) },
                        enabled = !isValidating && bundle.total > 0,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Re-check All")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = manualEmail,
                        onValueChange = { manualEmail = it },
                        label = { Text("Quick check email") },
                        placeholder = { Text("contact@company.com") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manual_email_input")
                    )
                    FilledTonalButton(
                        onClick = {
                            if (manualEmail.isNotBlank()) {
                                onValidateSingle(manualEmail)
                                manualEmail = ""
                            }
                        },
                        enabled = !isValidating && manualEmail.isNotBlank(),
                        modifier = Modifier.testTag("manual_email_check_btn")
                    ) {
                        Text("Check")
                    }
                }
            }
        }

        // Search & 6-status filter chips
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = { Text("Search email, domain, or source URL...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(statuses) { st ->
                    val count = if (st == "ALL") bundle.total else (bundle.counts[st] ?: 0)
                    FilterChip(
                        selected = activeFilter == st,
                        onClick = { onFilterChange(st) },
                        label = { Text("$st ($count)") }
                    )
                }
            }
        }

        if (bundle.items.isEmpty()) {
            item {
                SectionCard {
                    EmptyStateView(
                        icon = Icons.Filled.MarkEmailRead,
                        title = "No emails in this view",
                        message = "Extracted business emails automatically appear here, or use the quick check field above to validate any address."
                    )
                }
            }
        } else {
            items(bundle.items, key = { it.id }) { item ->
                val (fg, bg) = emailStatusColors(item.status)
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.email,
                                style = MaterialTheme.typography.titleSmall.copy(fontFamily = MonoFontFamily),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (item.businessName.isNotBlank()) {
                                Text(
                                    text = item.businessName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(item.status, fg, bg)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusPill(
                            text = if (item.isBusinessDomain) "Business Domain" else "Webmail / Free",
                            color = if (item.isBusinessDomain) cs.primary else cs.onSurfaceVariant,
                            backgroundColor = if (item.isBusinessDomain) cs.primaryContainer else cs.surfaceContainerHigh
                        )
                        if (item.mxRecords.isNotEmpty()) {
                            StatusPill("${item.mxRecords.size} MX", sem.success, sem.successContainer)
                        }
                    }
                    if (item.mxRecords.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "MX: ${item.mxRecords.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = sem.success,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (item.details.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(item.details, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    if (item.sourceUrl.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Source: ${item.sourceUrl}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
