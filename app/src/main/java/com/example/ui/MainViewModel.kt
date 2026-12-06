package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.B2BCollectorApp
import com.example.data.ALL_TABLE_COLUMNS
import com.example.data.AppDestination
import com.example.data.BusinessRecord
import com.example.data.CleaningReport
import com.example.data.CollectionWorker
import com.example.data.DashboardSummary
import com.example.data.EmailValidationBundle
import com.example.data.EngineSettings
import com.example.data.ExtractionStatusBundle
import com.example.data.HistoryBundle
import com.example.data.ThemeMode
import com.example.data.UrlAnalysisResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil

data class BusinessesUiState(
    val records: List<BusinessRecord> = emptyList(),
    val totalCount: Int = 0,
    val page: Int = 0,
    val pageSize: Int = 25,
    val search: String = "",
    val sourceFilter: String = "ALL",
    val statusFilter: String = "ALL",
    val emailStatusFilter: String = "ALL",
    val countryFilter: String = "ALL",
    val industryFilter: String = "ALL",
    val countries: List<String> = emptyList(),
    val industries: List<String> = emptyList(),
    val sortBy: String = "id",
    val sortDir: String = "DESC",
    val selectedIds: Set<Int> = emptySet(),
    val visibleColumns: Set<String> = ALL_TABLE_COLUMNS.map { it.key }.toSet(),
    val isLoading: Boolean = false
) {
    val totalPages: Int
        get() = if (totalCount <= 0) 1 else ceil(totalCount.toDouble() / pageSize).toInt().coerceAtLeast(1)
}

data class ExportConfigState(
    val format: String = "XLSX",
    val scope: String = "ALL",
    val scopeValue: String = "",
    val selectedColumns: Set<String> = ALL_TABLE_COLUMNS.map { it.key }.toSet(),
    val isExporting: Boolean = false,
    val lastExportMessage: String = ""
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val container = (application as B2BCollectorApp).container
    private val repository = container.repository
    private val prefs = container.preferences

    val settings: StateFlow<EngineSettings> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EngineSettings())

    private val _currentDestination = MutableStateFlow(AppDestination.DASHBOARD)
    val currentDestination: StateFlow<AppDestination> = _currentDestination.asStateFlow()

    private val _navStack = mutableListOf(AppDestination.DASHBOARD)

    private val _dashboard = MutableStateFlow(DashboardSummary())
    val dashboard: StateFlow<DashboardSummary> = _dashboard.asStateFlow()

    // Bulk Collector state
    private val _rawUrlInput = MutableStateFlow("")
    val rawUrlInput: StateFlow<String> = _rawUrlInput.asStateFlow()

    private val _jobNameInput = MutableStateFlow("")
    val jobNameInput: StateFlow<String> = _jobNameInput.asStateFlow()

    private val _urlAnalysis = MutableStateFlow(UrlAnalysisResult())
    val urlAnalysis: StateFlow<UrlAnalysisResult> = _urlAnalysis.asStateFlow()

    private val _selectedPreviewIndices = MutableStateFlow<Set<Int>>(emptySet())
    val selectedPreviewIndices: StateFlow<Set<Int>> = _selectedPreviewIndices.asStateFlow()

    private val _isAnalyzingUrls = MutableStateFlow(false)
    val isAnalyzingUrls: StateFlow<Boolean> = _isAnalyzingUrls.asStateFlow()

    // Extraction Center state
    private val _extraction = MutableStateFlow(ExtractionStatusBundle())
    val extraction: StateFlow<ExtractionStatusBundle> = _extraction.asStateFlow()

    // Collected Businesses table state
    private val _businesses = MutableStateFlow(BusinessesUiState())
    val businesses: StateFlow<BusinessesUiState> = _businesses.asStateFlow()

    // Email Validation state
    private val _emails = MutableStateFlow(EmailValidationBundle())
    val emails: StateFlow<EmailValidationBundle> = _emails.asStateFlow()
    private val _emailStatusFilter = MutableStateFlow("ALL")
    val emailStatusFilter: StateFlow<String> = _emailStatusFilter.asStateFlow()
    private val _emailSearch = MutableStateFlow("")
    val emailSearch: StateFlow<String> = _emailSearch.asStateFlow()
    private val _isValidatingEmails = MutableStateFlow(false)
    val isValidatingEmails: StateFlow<Boolean> = _isValidatingEmails.asStateFlow()

    // Data Cleaning state
    private val _cleaningReport = MutableStateFlow(CleaningReport())
    val cleaningReport: StateFlow<CleaningReport> = _cleaningReport.asStateFlow()
    private val _isCleaning = MutableStateFlow(false)
    val isCleaning: StateFlow<Boolean> = _isCleaning.asStateFlow()

    // Export Center state
    private val _exportConfig = MutableStateFlow(ExportConfigState())
    val exportConfig: StateFlow<ExportConfigState> = _exportConfig.asStateFlow()

    // History state
    private val _history = MutableStateFlow(HistoryBundle())
    val history: StateFlow<HistoryBundle> = _history.asStateFlow()

    // Snackbar events
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private var pollingJob: Job? = null

    init {
        viewModelScope.launch {
            runCatching {
                repository.recoverInterruptedJobs()
                refreshDashboard()
                refreshExtractionStatus()
                if (_extraction.value.queueState == "RUNNING") {
                    startPolling()
                }
            }.onFailure { err ->
                emitMessage("Initialization error: ${err.message}")
            }
        }
    }

    private fun emitMessage(msg: String) {
        _messages.tryEmit(msg)
    }

    fun navigateTo(dest: AppDestination) {
        if (_currentDestination.value == dest) return
        _currentDestination.value = dest
        _navStack.remove(dest)
        _navStack.add(dest)
        when (dest) {
            AppDestination.DASHBOARD -> refreshDashboard()
            AppDestination.EXTRACTION -> refreshExtractionStatus()
            AppDestination.BUSINESSES -> refreshBusinesses()
            AppDestination.EMAIL_VALIDATION -> refreshEmails()
            AppDestination.DATA_CLEANING -> refreshCleaningReport(false)
            AppDestination.EXPORT -> refreshBusinesses()
            AppDestination.HISTORY -> refreshHistory()
            else -> Unit
        }
    }

    fun navigateBack(): Boolean {
        if (_navStack.size > 1) {
            _navStack.removeAt(_navStack.lastIndex)
            _currentDestination.value = _navStack.last()
            return true
        }
        if (_currentDestination.value != AppDestination.DASHBOARD) {
            _currentDestination.value = AppDestination.DASHBOARD
            return true
        }
        return false
    }

    fun toggleQuickTheme() {
        viewModelScope.launch {
            prefs.updateSettings { s ->
                val next = if (s.themeMode == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK
                s.copy(themeMode = next)
            }
        }
    }

    fun updateSettings(transform: (EngineSettings) -> EngineSettings) {
        viewModelScope.launch {
            prefs.updateSettings(transform)
        }
    }

    // ---- Dashboard ----
    fun refreshDashboard() {
        viewModelScope.launch {
            runCatching { _dashboard.value = repository.getDashboardSummary() }
        }
    }

    // ---- Bulk URL Collector ----
    fun updateRawUrlInput(text: String) {
        _rawUrlInput.value = text
    }

    fun updateJobNameInput(name: String) {
        _jobNameInput.value = name
    }

    fun addSingleUrl(url: String) {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) return
        val existing = _rawUrlInput.value.trim()
        _rawUrlInput.value = if (existing.isEmpty()) cleaned else "$existing\n$cleaned"
        analyzePastedUrls(deduplicate = false)
    }

    fun analyzePastedUrls(deduplicate: Boolean = false) {
        val text = _rawUrlInput.value
        if (text.isBlank()) {
            _urlAnalysis.value = UrlAnalysisResult()
            _selectedPreviewIndices.value = emptySet()
            return
        }
        viewModelScope.launch {
            _isAnalyzingUrls.value = true
            runCatching {
                val res = repository.parseAndClassifyText(text, settings.value.maxUrls, deduplicate)
                _urlAnalysis.value = res
                _selectedPreviewIndices.value = emptySet()
                if (res.truncated) {
                    emitMessage("Input capped at ${settings.value.maxUrls} URLs per job.")
                }
            }.onFailure { emitMessage("Parse error: ${it.message}") }
            _isAnalyzingUrls.value = false
        }
    }

    fun importUrlsFromUri(uri: Uri, isCsv: Boolean) {
        viewModelScope.launch {
            _isAnalyzingUrls.value = true
            runCatching {
                val content = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                }
                val limit = settings.value.maxUrls
                val res = if (isCsv) {
                    repository.parseAndClassifyCsv(content, limit, deduplicate = false)
                } else {
                    repository.parseAndClassifyText(content, limit, deduplicate = false)
                }
                val existing = _urlAnalysis.value.items.map { it.rawUrl }
                val merged = (existing + res.items.map { it.rawUrl }).take(limit)
                val finalRes = repository.analyzeUrls(merged, deduplicate = false, truncated = res.truncated)
                _urlAnalysis.value = finalRes
                _rawUrlInput.value = merged.joinToString("\n")
                _selectedPreviewIndices.value = emptySet()
                emitMessage("Imported ${res.items.size} URL(s) from ${if (isCsv) "CSV" else "TXT"}.")
            }.onFailure { emitMessage("Import failed: ${it.message}") }
            _isAnalyzingUrls.value = false
        }
    }

    fun removeDuplicateUrls() {
        val items = _urlAnalysis.value.items
        if (items.isEmpty()) {
            analyzePastedUrls(deduplicate = true)
            return
        }
        viewModelScope.launch {
            val res = repository.analyzeUrls(items.map { it.rawUrl }, deduplicate = true)
            val removed = items.size - res.items.size
            _urlAnalysis.value = res
            _rawUrlInput.value = res.items.joinToString("\n") { it.normalizedUrl.ifBlank { it.rawUrl } }
            _selectedPreviewIndices.value = emptySet()
            emitMessage("Removed $removed duplicate URL(s).")
        }
    }

    fun removeInvalidUrls() {
        val items = _urlAnalysis.value.items
        if (items.isEmpty()) return
        viewModelScope.launch {
            val validOnly = items.filter { it.isValid }.map { it.normalizedUrl.ifBlank { it.rawUrl } }
            val removed = items.size - validOnly.size
            val res = repository.analyzeUrls(validOnly, deduplicate = false)
            _urlAnalysis.value = res
            _rawUrlInput.value = validOnly.joinToString("\n")
            _selectedPreviewIndices.value = emptySet()
            emitMessage("Removed $removed invalid URL(s).")
        }
    }

    fun normalizePreviewUrls() {
        val items = _urlAnalysis.value.items
        if (items.isEmpty()) {
            analyzePastedUrls(false)
            return
        }
        val normalized = items.map { it.normalizedUrl.ifBlank { it.rawUrl } }
        _rawUrlInput.value = normalized.joinToString("\n")
        emitMessage("Normalized ${normalized.size} URL(s).")
    }

    fun togglePreviewSelection(index: Int) {
        val cur = _selectedPreviewIndices.value
        _selectedPreviewIndices.value = if (index in cur) cur - index else cur + index
    }

    fun deleteSelectedPreviewUrls() {
        val sel = _selectedPreviewIndices.value
        val items = _urlAnalysis.value.items
        if (sel.isEmpty() || items.isEmpty()) return
        viewModelScope.launch {
            val kept = items.filterIndexed { idx, _ -> idx !in sel }.map { it.rawUrl }
            val res = repository.analyzeUrls(kept, deduplicate = false)
            _urlAnalysis.value = res
            _rawUrlInput.value = kept.joinToString("\n")
            _selectedPreviewIndices.value = emptySet()
            emitMessage("Deleted ${sel.size} selected URL(s).")
        }
    }

    fun clearAllCollectorUrls() {
        _rawUrlInput.value = ""
        _urlAnalysis.value = UrlAnalysisResult()
        _selectedPreviewIndices.value = emptySet()
    }

    fun startCollectionJob() {
        viewModelScope.launch {
            var current = _urlAnalysis.value
            if (current.items.isEmpty() && _rawUrlInput.value.isNotBlank()) {
                current = repository.parseAndClassifyText(_rawUrlInput.value, settings.value.maxUrls, deduplicate = true)
                _urlAnalysis.value = current
            }
            val validUnique = current.items.filter { it.isValid && !it.isDuplicate }
            if (validUnique.isEmpty()) {
                emitMessage("Add at least one valid public URL before starting.")
                return@launch
            }
            val name = _jobNameInput.value.trim().ifEmpty {
                "Bulk Job (${validUnique.size} URLs)"
            }
            runCatching {
                val jobId = repository.createJobWithUrls(name, validUnique, settings.value.concurrency)
                if (jobId > 0) {
                    CollectionWorker.enqueue(appContext, jobId)
                    refreshExtractionStatus()
                    startPolling()
                    navigateTo(AppDestination.EXTRACTION)
                    emitMessage("Started collection job #$jobId (${validUnique.size} URLs).")
                }
            }.onFailure { emitMessage("Failed to start job: ${it.message}") }
        }
    }

    // ---- Extraction Center Controls ----
    fun refreshExtractionStatus() {
        viewModelScope.launch {
            runCatching {
                val bundle = repository.getExtractionStatus()
                _extraction.value = bundle
                if (bundle.queueState != "RUNNING") {
                    pollingJob?.cancel()
                    pollingJob = null
                }
            }
        }
    }

    private fun startPolling() {
        if (pollingJob?.isActive == true) return
        pollingJob = viewModelScope.launch {
            while (isActive) {
                runCatching {
                    val bundle = repository.getExtractionStatus()
                    _extraction.value = bundle
                    if (bundle.queueState in listOf("COMPLETED", "STOPPED", "PAUSED", "IDLE")) {
                        refreshDashboard()
                        if (_currentDestination.value == AppDestination.BUSINESSES) refreshBusinesses()
                        return@launch
                    }
                }
                delay(1000L)
            }
        }
    }

    fun pauseExtraction() {
        val jobId = _extraction.value.job?.id ?: -1
        viewModelScope.launch {
            repository.setQueueState("PAUSED", jobId)
            refreshExtractionStatus()
            emitMessage("Extraction paused. Pending URLs remain safely queued.")
        }
    }

    fun resumeExtraction() {
        val job = _extraction.value.job ?: return
        if (job.pendingUrls <= 0) {
            emitMessage("No pending URLs left to resume.")
            return
        }
        viewModelScope.launch {
            repository.setQueueState("RUNNING", job.id)
            CollectionWorker.enqueue(appContext, job.id)
            refreshExtractionStatus()
            startPolling()
            emitMessage("Resumed job #${job.id}.")
        }
    }

    fun stopExtraction() {
        val jobId = _extraction.value.job?.id ?: -1
        viewModelScope.launch {
            repository.setQueueState("STOPPED", jobId)
            CollectionWorker.cancel(appContext)
            refreshExtractionStatus()
            refreshDashboard()
            emitMessage("Extraction stopped.")
        }
    }

    fun retryFailedUrls() {
        val job = _extraction.value.job ?: return
        viewModelScope.launch {
            val count = repository.retryFailedUrls(job.id)
            if (count > 0) {
                CollectionWorker.enqueue(appContext, job.id)
                refreshExtractionStatus()
                startPolling()
                emitMessage("Re-queued $count failed URL(s).")
            } else {
                emitMessage("No failed URLs to retry in this job.")
            }
        }
    }

    fun clearPendingQueue() {
        val jobId = _extraction.value.job?.id ?: -1
        viewModelScope.launch {
            CollectionWorker.cancel(appContext)
            val removed = repository.clearPendingQueue(jobId)
            refreshExtractionStatus()
            refreshDashboard()
            emitMessage("Cleared $removed pending URL(s) from queue.")
        }
    }

    // ---- Collected Businesses Table (with Pagination) ----
    fun refreshBusinesses() {
        viewModelScope.launch {
            val st = _businesses.value
            _businesses.value = st.copy(isLoading = true)
            runCatching {
                val (records, total) = repository.queryBusinesses(
                    search = st.search,
                    sourceFilter = st.sourceFilter,
                    statusFilter = st.statusFilter,
                    emailStatusFilter = st.emailStatusFilter,
                    countryFilter = st.countryFilter,
                    industryFilter = st.industryFilter,
                    sortBy = st.sortBy,
                    sortDir = st.sortDir,
                    limit = st.pageSize,
                    offset = st.page * st.pageSize
                )
                val facets = repository.getFilterFacets()
                val maxPage = if (total <= 0) 0 else ((total - 1) / st.pageSize)
                val clampedPage = st.page.coerceIn(0, maxPage)
                _businesses.value = _businesses.value.copy(
                    records = records,
                    totalCount = total,
                    page = clampedPage,
                    countries = facets.first,
                    industries = facets.second,
                    isLoading = false
                )
            }.onFailure {
                _businesses.value = _businesses.value.copy(isLoading = false)
            }
        }
    }

    fun nextBusinessesPage() {
        val cur = _businesses.value
        if (cur.page + 1 < cur.totalPages) {
            _businesses.value = cur.copy(page = cur.page + 1)
            refreshBusinesses()
        }
    }

    fun prevBusinessesPage() {
        val cur = _businesses.value
        if (cur.page > 0) {
            _businesses.value = cur.copy(page = cur.page - 1)
            refreshBusinesses()
        }
    }

    fun updateBusinessSearch(q: String) {
        _businesses.value = _businesses.value.copy(search = q, page = 0)
        refreshBusinesses()
    }

    fun updateBusinessFilters(
        source: String = _businesses.value.sourceFilter,
        status: String = _businesses.value.statusFilter,
        emailStatus: String = _businesses.value.emailStatusFilter
    ) {
        _businesses.value = _businesses.value.copy(
            sourceFilter = source,
            statusFilter = status,
            emailStatusFilter = emailStatus,
            page = 0
        )
        refreshBusinesses()
    }

    fun toggleSortColumn(colKey: String) {
        val cur = _businesses.value
        val nextDir = if (cur.sortBy == colKey && cur.sortDir == "ASC") "DESC" else "ASC"
        _businesses.value = cur.copy(sortBy = colKey, sortDir = nextDir, page = 0)
        refreshBusinesses()
    }

    fun toggleBusinessSelection(id: Int) {
        val cur = _businesses.value.selectedIds
        _businesses.value = _businesses.value.copy(
            selectedIds = if (id in cur) cur - id else cur + id
        )
    }

    fun toggleSelectAllBusinesses() {
        val cur = _businesses.value
        val pageIds = cur.records.map { it.id }.toSet()
        val allOnPageSelected = pageIds.isNotEmpty() && pageIds.all { it in cur.selectedIds }
        val next = if (allOnPageSelected) cur.selectedIds - pageIds else cur.selectedIds + pageIds
        _businesses.value = cur.copy(selectedIds = next)
    }

    fun toggleVisibleColumn(key: String) {
        val cur = _businesses.value.visibleColumns
        if (key in cur && cur.size <= 1) return
        _businesses.value = _businesses.value.copy(
            visibleColumns = if (key in cur) cur - key else cur + key
        )
    }

    fun saveEditedBusiness(id: Int, fields: Map<String, String>) {
        viewModelScope.launch {
            runCatching {
                repository.updateBusiness(id, fields)
                refreshBusinesses()
                refreshDashboard()
                emitMessage("Record updated.")
            }.onFailure { emitMessage("Update failed: ${it.message}") }
        }
    }

    fun deleteSelectedBusinesses() {
        val ids = _businesses.value.selectedIds.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val count = repository.deleteBusinesses(ids)
                _businesses.value = _businesses.value.copy(selectedIds = emptySet(), page = 0)
                refreshBusinesses()
                refreshDashboard()
                emitMessage("Deleted $count business record(s).")
            }.onFailure { emitMessage("Delete failed: ${it.message}") }
        }
    }

    fun deleteSingleBusiness(id: Int) {
        viewModelScope.launch {
            runCatching {
                repository.deleteBusinesses(listOf(id))
                _businesses.value = _businesses.value.copy(selectedIds = _businesses.value.selectedIds - id)
                refreshBusinesses()
                refreshDashboard()
                emitMessage("Record deleted.")
            }
        }
    }

    fun openExportWithSelected() {
        _exportConfig.value = _exportConfig.value.copy(scope = "SELECTED")
        navigateTo(AppDestination.EXPORT)
    }

    // ---- Email Validation ----
    fun refreshEmails() {
        viewModelScope.launch {
            runCatching {
                _emails.value = repository.getEmails(_emailStatusFilter.value, _emailSearch.value)
            }
        }
    }

    fun setEmailFilter(status: String) {
        _emailStatusFilter.value = status
        refreshEmails()
    }

    fun setEmailSearch(q: String) {
        _emailSearch.value = q
        refreshEmails()
    }

    fun validateSingleEmailInput(email: String) {
        if (email.isBlank()) return
        viewModelScope.launch {
            _isValidatingEmails.value = true
            runCatching {
                val status = repository.validateSingleEmail(email.trim(), checkDns = true)
                refreshEmails()
                refreshDashboard()
                emitMessage("${email.trim()} -> $status")
            }.onFailure { emitMessage("Validation error: ${it.message}") }
            _isValidatingEmails.value = false
        }
    }

    fun validateEmailsBatch(onlyPending: Boolean) {
        viewModelScope.launch {
            _isValidatingEmails.value = true
            runCatching {
                val (checked, mxOk) = repository.validateEmailsBatch(onlyPending = onlyPending, checkDns = true)
                refreshEmails()
                refreshDashboard()
                emitMessage("Validated $checked email(s) • $mxOk MX Available.")
            }.onFailure { emitMessage("Batch validation failed: ${it.message}") }
            _isValidatingEmails.value = false
        }
    }

    // ---- Data Cleaning ----
    fun refreshCleaningReport(applyNormalization: Boolean) {
        viewModelScope.launch {
            _isCleaning.value = true
            runCatching {
                val rep = repository.getCleaningReport(applyNormalization)
                _cleaningReport.value = rep
                if (applyNormalization) {
                    refreshBusinesses()
                    refreshDashboard()
                    emitMessage("Normalized & rescored ${rep.normalizedCount} record(s).")
                }
            }.onFailure { emitMessage("Cleaning error: ${it.message}") }
            _isCleaning.value = false
        }
    }

    fun removeExactDuplicates() {
        viewModelScope.launch {
            _isCleaning.value = true
            runCatching {
                val removed = repository.removeExactDuplicates()
                _cleaningReport.value = repository.getCleaningReport(false)
                refreshBusinesses()
                refreshDashboard()
                emitMessage("Removed $removed exact duplicate record(s).")
            }.onFailure { emitMessage("Deduplication failed: ${it.message}") }
            _isCleaning.value = false
        }
    }

    // ---- Export Center (SAF direct stream) ----
    fun updateExportConfig(transform: (ExportConfigState) -> ExportConfigState) {
        _exportConfig.value = transform(_exportConfig.value)
    }

    fun suggestedExportFilename(): String {
        val cfg = _exportConfig.value
        val ext = cfg.format.lowercase()
        val base = when (cfg.scope) {
            "WITH_EMAIL" -> "B2B_Business_Emails"
            "WITH_PHONE" -> "B2B_Business_Phones"
            "VALIDATED_ONLY" -> "B2B_Validated_Records"
            "SELECTED" -> "B2B_Selected_Records"
            "ALL" -> "B2B_Complete_Records"
            else -> "B2B_Collected_Data"
        }
        return "$base.$ext"
    }

    fun exportToSafUri(destUri: Uri, displayFilename: String) {
        val cfg = _exportConfig.value
        viewModelScope.launch {
            _exportConfig.value = cfg.copy(isExporting = true, lastExportMessage = "")
            runCatching {
                val orderedCols = ALL_TABLE_COLUMNS.map { it.key }.filter { it in cfg.selectedColumns }
                val info = withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(destUri)?.use { out ->
                        repository.exportToStream(
                            outputStream = out,
                            format = cfg.format,
                            scope = cfg.scope,
                            selectedColumns = orderedCols,
                            scopeValue = cfg.scopeValue,
                            selectedIds = _businesses.value.selectedIds.toList(),
                            displayFilename = displayFilename
                        )
                    } ?: error("Could not open destination file")
                }
                val msg = "Saved ${info.recordCount} record(s) to $displayFilename (${info.format})."
                _exportConfig.value = _exportConfig.value.copy(isExporting = false, lastExportMessage = msg)
                refreshHistory()
                refreshDashboard()
                emitMessage(msg)
            }.onFailure { err ->
                _exportConfig.value = _exportConfig.value.copy(
                    isExporting = false,
                    lastExportMessage = "Export failed: ${err.message}"
                )
                emitMessage("Export failed: ${err.message}")
            }
        }
    }

    // ---- History ----
    fun refreshHistory() {
        viewModelScope.launch {
            runCatching { _history.value = repository.getHistoryBundle() }
        }
    }

    // ---- SQLite Backup & Restore ----
    fun backupDatabaseToUri(destUri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(destUri)?.use { out ->
                        repository.backupDatabaseToStream(out)
                    } ?: error("Unable to open backup file")
                }
                emitMessage("SQLite database backed up successfully.")
            }.onFailure { emitMessage("Backup failed: ${it.message}") }
        }
    }

    fun restoreDatabaseFromUri(srcUri: Uri) {
        viewModelScope.launch {
            runCatching {
                val temp = File(appContext.cacheDir, "restore_temp.db")
                withContext(Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(srcUri)?.use { inp ->
                        temp.outputStream().use { out -> inp.copyTo(out) }
                    } ?: error("Unable to read backup file")
                }
                repository.restoreDatabaseFromFile(temp)
                temp.delete()
                refreshDashboard()
                refreshBusinesses()
                refreshEmails()
                refreshHistory()
                emitMessage("Database restored successfully.")
            }.onFailure { emitMessage("Restore failed: ${it.message}") }
        }
    }

    fun clearAllLocalData() {
        viewModelScope.launch {
            runCatching {
                CollectionWorker.cancel(appContext)
                repository.clearAllData()
                _businesses.value = BusinessesUiState()
                _emails.value = EmailValidationBundle()
                _cleaningReport.value = CleaningReport()
                _history.value = HistoryBundle()
                _extraction.value = ExtractionStatusBundle()
                refreshDashboard()
                emitMessage("All local database records cleared.")
            }.onFailure { emitMessage("Reset failed: ${it.message}") }
        }
    }
}
