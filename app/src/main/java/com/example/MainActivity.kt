package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.AppDestination
import com.example.ui.MainViewModel
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.BulkCollectorScreen
import com.example.ui.screens.CollectedBusinessesScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DataCleaningScreen
import com.example.ui.screens.EmailValidationScreen
import com.example.ui.screens.ExportCenterScreen
import com.example.ui.screens.ExtractionCenterScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.B2BCollectorTheme
import com.example.ui.theme.LocalSemanticColors
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()

            B2BCollectorTheme(themeMode = settings.themeMode) {
                B2BCollectorAppShell(vm = vm)
            }
        }
    }
}

private data class NavMeta(
    val dest: AppDestination,
    val shortLabel: String,
    val filledIcon: ImageVector,
    val outlinedIcon: ImageVector
)

private val ALL_NAV_ITEMS = listOf(
    NavMeta(AppDestination.DASHBOARD, "Home", Icons.Filled.Dashboard, Icons.Outlined.Dashboard),
    NavMeta(AppDestination.COLLECTOR, "Collect", Icons.Filled.AddLink, Icons.Outlined.AddLink),
    NavMeta(AppDestination.EXTRACTION, "Queue", Icons.Filled.Sync, Icons.Outlined.Sync),
    NavMeta(AppDestination.BUSINESSES, "Data", Icons.Filled.TableChart, Icons.Outlined.TableChart),
    NavMeta(AppDestination.EMAIL_VALIDATION, "Emails", Icons.Filled.MarkEmailRead, Icons.Outlined.MarkEmailRead),
    NavMeta(AppDestination.DATA_CLEANING, "Clean", Icons.Filled.AutoFixHigh, Icons.Outlined.AutoFixHigh),
    NavMeta(AppDestination.EXPORT, "Export", Icons.Filled.Download, Icons.Outlined.Download),
    NavMeta(AppDestination.HISTORY, "History", Icons.Filled.History, Icons.Outlined.History),
    NavMeta(AppDestination.SETTINGS, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
    NavMeta(AppDestination.ABOUT, "About", Icons.Filled.Info, Icons.Outlined.Info)
)

private val BOTTOM_BAR_DESTINATIONS = listOf(
    AppDestination.DASHBOARD,
    AppDestination.COLLECTOR,
    AppDestination.EXTRACTION,
    AppDestination.BUSINESSES,
    AppDestination.EXPORT
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun B2BCollectorAppShell(vm: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val semantic = LocalSemanticColors.current

    val currentDest by vm.currentDestination.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val dashboard by vm.dashboard.collectAsStateWithLifecycle()
    val rawUrlInput by vm.rawUrlInput.collectAsStateWithLifecycle()
    val jobNameInput by vm.jobNameInput.collectAsStateWithLifecycle()
    val urlAnalysis by vm.urlAnalysis.collectAsStateWithLifecycle()
    val selectedPreviewIndices by vm.selectedPreviewIndices.collectAsStateWithLifecycle()
    val isAnalyzingUrls by vm.isAnalyzingUrls.collectAsStateWithLifecycle()
    val extraction by vm.extraction.collectAsStateWithLifecycle()
    val businesses by vm.businesses.collectAsStateWithLifecycle()
    val emails by vm.emails.collectAsStateWithLifecycle()
    val emailFilter by vm.emailStatusFilter.collectAsStateWithLifecycle()
    val emailSearch by vm.emailSearch.collectAsStateWithLifecycle()
    val isValidatingEmails by vm.isValidatingEmails.collectAsStateWithLifecycle()
    val cleaningReport by vm.cleaningReport.collectAsStateWithLifecycle()
    val isCleaning by vm.isCleaning.collectAsStateWithLifecycle()
    val exportConfig by vm.exportConfig.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()

    // Request Android 13+ notification permission when starting background job
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        vm.startCollectionJob()
    }

    val startJobWithPermissionCheck = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.startCollectionJob()
        }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    BackHandler(enabled = currentDest != AppDestination.DASHBOARD || drawerState.isOpen) {
        if (drawerState.isOpen) {
            scope.launch { drawerState.close() }
        } else {
            vm.navigateBack()
        }
    }

    val isJobRunning = extraction.queueState == "RUNNING"

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 840.dp

        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = !useRail,
            drawerContent = {
                ModalDrawerSheet(modifier = Modifier.width(292.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_b2b_collector_fg_1796540124084),
                                contentDescription = "App Logo",
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    "B2B Collector Pro",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "Native Kotlin • Room SQLite",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                        ALL_NAV_ITEMS.forEach { item ->
                            val selected = currentDest == item.dest
                            NavigationDrawerItem(
                                label = { Text(item.dest.label) },
                                selected = selected,
                                onClick = {
                                    vm.navigateTo(item.dest)
                                    scope.launch { drawerState.close() }
                                },
                                icon = {
                                    if (item.dest == AppDestination.EXTRACTION && isJobRunning) {
                                        BadgedBox(badge = { Badge() }) {
                                            Icon(if (selected) item.filledIcon else item.outlinedIcon, contentDescription = null)
                                        }
                                    } else {
                                        Icon(if (selected) item.filledIcon else item.outlinedIcon, contentDescription = null)
                                    }
                                },
                                badge = {
                                    when (item.dest) {
                                        AppDestination.BUSINESSES if dashboard.totalBusinesses > 0 -> {
                                            Text(dashboard.totalBusinesses.toString(), style = MaterialTheme.typography.labelSmall)
                                        }
                                        AppDestination.EMAIL_VALIDATION if dashboard.totalEmails > 0 -> {
                                            Text(dashboard.totalEmails.toString(), style = MaterialTheme.typography.labelSmall)
                                        }
                                        else -> Unit
                                    }
                                },
                                modifier = Modifier
                                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                                    .testTag("drawer_item_${item.dest.route}")
                            )
                            if (item.dest == AppDestination.BUSINESSES || item.dest == AppDestination.HISTORY) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "© 2026 Bikash Ahammed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            ALL_NAV_ITEMS.forEach { item ->
                                val selected = currentDest == item.dest
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { vm.navigateTo(item.dest) },
                                    icon = {
                                        Icon(if (selected) item.filledIcon else item.outlinedIcon, contentDescription = item.dest.label)
                                    },
                                    label = { Text(item.shortLabel, maxLines = 1) }
                                )
                            }
                        }
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    topBar = {
                        TopAppBar(
                            title = {
                                Text(
                                    text = currentDest.label,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            navigationIcon = {
                                if (!useRail) {
                                    IconButton(
                                        onClick = { scope.launch { drawerState.open() } },
                                        modifier = Modifier.testTag("open_drawer_button")
                                    ) {
                                        Icon(Icons.Filled.Menu, contentDescription = "Open navigation menu")
                                    }
                                }
                            },
                            actions = {
                                IconButton(
                                    onClick = { vm.toggleQuickTheme() },
                                    modifier = Modifier.testTag("toggle_theme_button")
                                ) {
                                    Icon(
                                        imageVector = if (semantic.isDark) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                        contentDescription = if (semantic.isDark) "Switch to light mode" else "Switch to dark mode"
                                    )
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                titleContentColor = MaterialTheme.colorScheme.onSurface
                            )
                        )
                    },
                    bottomBar = {
                        if (!useRail) {
                            NavigationBar(
                                windowInsets = WindowInsets.navigationBars,
                                containerColor = MaterialTheme.colorScheme.surface
                            ) {
                                BOTTOM_BAR_DESTINATIONS.forEach { dest ->
                                    val meta = ALL_NAV_ITEMS.first { it.dest == dest }
                                    val selected = currentDest == dest
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { vm.navigateTo(dest) },
                                        icon = {
                                            if (dest == AppDestination.EXTRACTION && isJobRunning) {
                                                BadgedBox(badge = { Badge() }) {
                                                    Icon(if (selected) meta.filledIcon else meta.outlinedIcon, contentDescription = meta.dest.label)
                                                }
                                            } else {
                                                Icon(if (selected) meta.filledIcon else meta.outlinedIcon, contentDescription = meta.dest.label)
                                            }
                                        },
                                        label = { Text(meta.shortLabel, maxLines = 1) },
                                        modifier = Modifier.testTag("bottom_nav_${dest.route}")
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        Crossfade(targetState = currentDest, label = "screenTransition") { dest ->
                            when (dest) {
                                AppDestination.DASHBOARD -> DashboardScreen(
                                    summary = dashboard,
                                    queueState = extraction.queueState,
                                    onNavigate = vm::navigateTo
                                )
                                AppDestination.COLLECTOR -> BulkCollectorScreen(
                                    rawInput = rawUrlInput,
                                    jobName = jobNameInput,
                                    maxLimit = settings.maxUrls,
                                    analysis = urlAnalysis,
                                    selectedIndices = selectedPreviewIndices,
                                    isAnalyzing = isAnalyzingUrls,
                                    onRawInputChange = vm::updateRawUrlInput,
                                    onJobNameChange = vm::updateJobNameInput,
                                    onAddSingleUrl = vm::addSingleUrl,
                                    onAnalyze = { vm.analyzePastedUrls(false) },
                                    onImportUri = vm::importUrlsFromUri,
                                    onRemoveDuplicates = vm::removeDuplicateUrls,
                                    onRemoveInvalid = vm::removeInvalidUrls,
                                    onNormalize = vm::normalizePreviewUrls,
                                    onToggleSelect = vm::togglePreviewSelection,
                                    onDeleteSelected = vm::deleteSelectedPreviewUrls,
                                    onClearAll = vm::clearAllCollectorUrls,
                                    onStartCollection = startJobWithPermissionCheck
                                )
                                AppDestination.EXTRACTION -> ExtractionCenterScreen(
                                    bundle = extraction,
                                    onPause = vm::pauseExtraction,
                                    onResume = vm::resumeExtraction,
                                    onStop = vm::stopExtraction,
                                    onRetryFailed = vm::retryFailedUrls,
                                    onClearQueue = vm::clearPendingQueue,
                                    onRefresh = vm::refreshExtractionStatus,
                                    onOpenCollector = { vm.navigateTo(AppDestination.COLLECTOR) },
                                    onOpenResults = { vm.navigateTo(AppDestination.BUSINESSES) }
                                )
                                AppDestination.BUSINESSES -> CollectedBusinessesScreen(
                                    state = businesses,
                                    onSearchChange = vm::updateBusinessSearch,
                                    onFilterChange = vm::updateBusinessFilters,
                                    onSortColumn = vm::toggleSortColumn,
                                    onToggleSelect = vm::toggleBusinessSelection,
                                    onToggleSelectAll = vm::toggleSelectAllBusinesses,
                                    onToggleColumn = vm::toggleVisibleColumn,
                                    onSaveEdit = vm::saveEditedBusiness,
                                    onDeleteSelected = vm::deleteSelectedBusinesses,
                                    onDeleteSingle = vm::deleteSingleBusiness,
                                    onExportSelected = vm::openExportWithSelected,
                                    onPrevPage = vm::prevBusinessesPage,
                                    onNextPage = vm::nextBusinessesPage,
                                    onOpenCollector = { vm.navigateTo(AppDestination.COLLECTOR) },
                                    onCopiedNotice = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                                )
                                AppDestination.EMAIL_VALIDATION -> EmailValidationScreen(
                                    bundle = emails,
                                    activeFilter = emailFilter,
                                    searchQuery = emailSearch,
                                    isValidating = isValidatingEmails,
                                    onFilterChange = vm::setEmailFilter,
                                    onSearchChange = vm::setEmailSearch,
                                    onValidateSingle = vm::validateSingleEmailInput,
                                    onValidateBatch = vm::validateEmailsBatch
                                )
                                AppDestination.DATA_CLEANING -> DataCleaningScreen(
                                    report = cleaningReport,
                                    isCleaning = isCleaning,
                                    onNormalizeAll = { vm.refreshCleaningReport(true) },
                                    onRemoveDuplicates = vm::removeExactDuplicates,
                                    onRefreshAudit = { vm.refreshCleaningReport(false) }
                                )
                                AppDestination.EXPORT -> ExportCenterScreen(
                                    config = exportConfig,
                                    totalRecords = businesses.totalCount,
                                    selectedRecordCount = businesses.selectedIds.size,
                                    countries = businesses.countries,
                                    industries = businesses.industries,
                                    suggestedFilename = vm.suggestedExportFilename(),
                                    onUpdateConfig = vm::updateExportConfig,
                                    onExportToUri = vm::exportToSafUri
                                )
                                AppDestination.HISTORY -> HistoryScreen(bundle = history)
                                AppDestination.SETTINGS -> SettingsScreen(
                                    settings = settings,
                                    dbSizeBytes = dashboard.dbSizeBytes,
                                    onUpdateSettings = vm::updateSettings,
                                    onBackupDb = vm::backupDatabaseToUri,
                                    onRestoreDb = vm::restoreDatabaseFromUri,
                                    onClearAllData = vm::clearAllLocalData
                                )
                                AppDestination.ABOUT -> AboutScreen()
                            }
                        }
                    }
                }
            }
        }
    }
}
