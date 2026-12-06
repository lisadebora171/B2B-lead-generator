package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.formatByteSize
import com.example.ui.components.SectionCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.LocalSemanticColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(pythonVersion: String) {
    val cs = MaterialTheme.colorScheme
    val sem = LocalSemanticColors.current
    val context = LocalContext.current
    val linkedInUrl = stringResource(R.string.developer_linkedin)
    val appVersion = stringResource(R.string.app_version)
    val scope = rememberCoroutineScope()

    val apkFile = remember(context) {
        context.applicationInfo.sourceDir?.let(::File)?.takeIf { it.exists() && it.canRead() }
    }
    var isSavingApk by remember { mutableStateOf(false) }
    var apkStatusMsg by remember { mutableStateOf<String?>(null) }

    val saveApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive")
    ) { destUri ->
        if (destUri != null && apkFile != null) {
            scope.launch {
                isSavingApk = true
                apkStatusMsg = null
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            apkFile.inputStream().use { inp -> inp.copyTo(out) }
                        } ?: error("Could not open destination file")
                    }
                }
                isSavingApk = false
                apkStatusMsg = if (result.isSuccess) {
                    "APK saved (${formatByteSize(apkFile.length())})."
                } else {
                    "Could not save APK: ${result.exceptionOrNull()?.message}"
                }
            }
        }
    }

    val openLinkedIn: () -> Unit = {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(linkedInUrl))
            context.startActivity(intent)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("about_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // App Identity Card
        item {
            SectionCard {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_b2b_collector_fg_1796540124084),
                        contentDescription = "B2B Data Collector Pro logo",
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(20.dp))
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Version ${stringResource(R.string.app_version)} • Standalone Edition",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("Python $pythonVersion", sem.success, sem.successContainer)
                        StatusPill("Zero-Config", cs.primary, cs.primaryContainer)
                    }
                }
            }
        }

        // Developer & Clickable Copyright Owner Card
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Person, contentDescription = null, tint = cs.primary)
                    Spacer(Modifier.width(8.dp))
                    Text("Developer & Copyright", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(12.dp))

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = openLinkedIn)
                        .testTag("developer_linkedin_link"),
                    shape = RoundedCornerShape(12.dp),
                    color = cs.primaryContainer.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Copyright Owner", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.developer_name),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    textDecoration = TextDecoration.Underline
                                ),
                                color = cs.primary
                            )
                            Text(
                                text = "Tap to view LinkedIn profile",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Open LinkedIn profile",
                            tint = cs.primary
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                val notice = buildAnnotatedString {
                    append("© 2026 ")
                    withStyle(
                        SpanStyle(
                            color = cs.primary,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = TextDecoration.Underline
                        )
                    ) {
                        append("Bikash Ahammed")
                    }
                    append(". All Rights Reserved.")
                }
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.clickable(onClick = openLinkedIn)
                )
            }
        }

        // Technology Stack Card
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Verified, contentDescription = null, tint = sem.success)
                    Spacer(Modifier.width(8.dp))
                    Text("Technology Stack", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val stack = listOf(
                        "Kotlin", "Jetpack Compose", "Material 3", "WorkManager",
                        "Storage Access Framework", "Chaquopy 17", "Python $pythonVersion",
                        "BeautifulSoup4", "HTTPX", "Pydantic", "OpenPyXL",
                        "dnspython", "SQLite (WAL)", "DataStore"
                    )
                    stack.forEach { tech ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = cs.surfaceContainerHigh,
                            border = BorderStroke(0.5.dp, sem.cardBorder)
                        ) {
                            Text(
                                text = tech,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // Security & Privacy Guarantees
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = cs.tertiary)
                    Spacer(Modifier.width(8.dp))
                    Text("Security, Privacy & Compliance", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(8.dp))
                val rules = listOf(
                    "100% standalone on-device processing — no VPS, backend, or external upload.",
                    "SSRF protection blocks localhost, RFC1918 private networks, and metadata IPs.",
                    "Collects only publicly available business information; never fabricates missing data.",
                    "Respects login walls, CAPTCHAs, and platform access restrictions transparently.",
                    "DNS MX validation checks domain mail routing only without SMTP mailbox probing."
                )
                rules.forEach { rule ->
                    Text(
                        text = "• $rule",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 3.dp)
                    )
                }
            }
        }

        // Compact APK Export / Download Button
        if (apkFile != null) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    OutlinedButton(
                        onClick = {
                            saveApkLauncher.launch("B2B_Data_Collector_Pro_v${appVersion}.apk")
                        },
                        enabled = !isSavingApk,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("download_apk_button")
                    ) {
                        if (isSavingApk) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.download_apk_saving),
                                style = MaterialTheme.typography.labelMedium
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = stringResource(R.string.download_apk_button),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${stringResource(R.string.download_apk_button)} (${formatByteSize(apkFile.length())})",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    apkStatusMsg?.let { msg ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (msg.startsWith("APK saved")) sem.success else cs.error
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
