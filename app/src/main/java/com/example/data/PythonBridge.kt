package com.example.data

import android.content.Context
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Direct Kotlin-to-Python bridge powered by Chaquopy.
 * Executes all embedded Python extraction, validation, cleaning, SQLite, and export
 * calls off the main thread on Dispatchers.IO without any local HTTP server.
 */
class PythonBridge(context: Context) {

    private val appContext = context.applicationContext
    private val dbFile = File(appContext.filesDir, "b2b_collector_pro.db")
    @Volatile
    private var initialized = false
    @Volatile
    var pythonVersion: String = "3.12"
        private set

    private fun module(): PyObject {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(appContext))
        }
        val py = Python.getInstance()
        val mod = py.getModule("b2b_engine.engine")
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    val raw = mod.callAttr("initialize", dbFile.absolutePath).toString()
                    val data = unwrapObj(raw)
                    pythonVersion = data.optString("python_version", "3.12")
                    initialized = true
                }
            }
        }
        return mod
    }

    private fun unwrapObj(rawJson: String): JSONObject {
        val root = JSONObject(rawJson)
        if (!root.optBoolean("ok", false)) {
            throw IllegalStateException(root.optString("error", "Unknown Python engine error"))
        }
        return root.optJSONObject("data") ?: JSONObject()
    }

    suspend fun ensureInitialized(): String = withContext(Dispatchers.IO) {
        module()
        pythonVersion
    }

    suspend fun parseAndClassifyText(
        rawText: String,
        maxLimit: Int = 500,
        deduplicate: Boolean = false
    ): UrlAnalysisResult = withContext(Dispatchers.IO) {
        val raw = module().callAttr("parse_and_classify_text", rawText, maxLimit, deduplicate).toString()
        parseUrlAnalysis(unwrapObj(raw))
    }

    suspend fun parseAndClassifyCsv(
        csvText: String,
        maxLimit: Int = 500,
        deduplicate: Boolean = false
    ): UrlAnalysisResult = withContext(Dispatchers.IO) {
        val raw = module().callAttr("parse_and_classify_csv", csvText, maxLimit, deduplicate).toString()
        parseUrlAnalysis(unwrapObj(raw))
    }

    suspend fun analyzeUrls(urls: List<String>, deduplicate: Boolean = false): UrlAnalysisResult =
        withContext(Dispatchers.IO) {
            val arr = JSONArray()
            urls.forEach { arr.put(it) }
            val raw = module().callAttr("analyze_urls_json", arr.toString(), deduplicate).toString()
            parseUrlAnalysis(unwrapObj(raw))
        }

    suspend fun createCollectionJob(
        jobName: String,
        items: List<ClassifiedUrlItem>,
        concurrency: Int
    ): Int = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        items.forEach { it ->
            arr.put(JSONObject().apply {
                put("raw_url", it.rawUrl)
                put("normalized_url", it.normalizedUrl)
                put("domain", it.domain)
                put("source_type", it.sourceType)
                put("adapter_name", it.adapterName)
                put("is_valid", it.isValid)
                put("is_duplicate", it.isDuplicate)
            })
        }
        val raw = module().callAttr("create_collection_job", jobName, arr.toString(), concurrency).toString()
        unwrapObj(raw).optInt("job_id", -1)
    }

    suspend fun setQueueState(state: String, jobId: Int = -1) = withContext(Dispatchers.IO) {
        val raw = module().callAttr("set_queue_state", state, jobId).toString()
        unwrapObj(raw)
    }

    suspend fun getQueueState(): String = withContext(Dispatchers.IO) {
        val raw = module().callAttr("get_queue_state").toString()
        unwrapObj(raw).optString("state", "IDLE")
    }

    suspend fun processNextUrl(
        jobId: Int,
        timeoutSec: Int,
        retries: Int,
        autoValidateEmail: Boolean
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val raw = module().callAttr(
            "process_next_url",
            jobId,
            timeoutSec.toDouble(),
            retries,
            autoValidateEmail
        ).toString()
        val data = unwrapObj(raw)
        data.optBoolean("processed", false) to data.optString("reason", data.optString("status", ""))
    }

    suspend fun finalizeJobIfDone(jobId: Int): String = withContext(Dispatchers.IO) {
        val raw = module().callAttr("finalize_job_if_done", jobId).toString()
        unwrapObj(raw).optString("status", "IDLE")
    }

    suspend fun retryFailedForJob(jobId: Int): Int = withContext(Dispatchers.IO) {
        val raw = module().callAttr("retry_failed_for_job", jobId).toString()
        unwrapObj(raw).optInt("requeued", 0)
    }

    suspend fun clearQueue(jobId: Int = -1): Int = withContext(Dispatchers.IO) {
        val raw = module().callAttr("clear_queue", jobId).toString()
        unwrapObj(raw).optInt("removed", 0)
    }

    suspend fun getDashboard(): DashboardSummary = withContext(Dispatchers.IO) {
        val raw = module().callAttr("get_dashboard").toString()
        val d = unwrapObj(raw)
        val bySourceObj = d.optJSONObject("by_source") ?: JSONObject()
        val bySource = mutableMapOf<String, Int>()
        bySourceObj.keys().forEach { k -> bySource[k] = bySourceObj.optInt(k, 0) }
        DashboardSummary(
            totalBusinesses = d.optInt("total_businesses"),
            successfulBusinesses = d.optInt("successful_businesses"),
            partialBusinesses = d.optInt("partial_businesses"),
            restrictedSources = d.optInt("restricted_sources"),
            totalEmails = d.optInt("total_emails"),
            mxAvailableEmails = d.optInt("mx_available_emails"),
            totalPhones = d.optInt("total_phones"),
            avgQualityScore = d.optInt("avg_quality_score"),
            totalJobs = d.optInt("total_jobs"),
            totalExports = d.optInt("total_exports"),
            pendingUrls = d.optInt("pending_urls"),
            bySource = bySource,
            recentJobs = parseJobs(d.optJSONArray("recent_jobs")),
            recentLogs = parseLogs(d.optJSONArray("recent_logs")),
            dbSizeBytes = d.optLong("db_size_bytes"),
            pythonVersion = pythonVersion
        )
    }

    suspend fun getExtractionStatus(): ExtractionStatusBundle = withContext(Dispatchers.IO) {
        val raw = module().callAttr("get_extraction_status").toString()
        val d = unwrapObj(raw)
        val hasJob = d.optBoolean("has_job", false)
        ExtractionStatusBundle(
            hasJob = hasJob,
            job = if (hasJob) d.optJSONObject("job")?.let(::parseJob) else null,
            queueState = d.optString("queue_state", "IDLE"),
            logs = parseLogs(d.optJSONArray("logs"))
        )
    }

    suspend fun getBusinesses(
        search: String = "",
        sourceFilter: String = "ALL",
        statusFilter: String = "ALL",
        emailStatusFilter: String = "ALL",
        countryFilter: String = "ALL",
        industryFilter: String = "ALL",
        sortBy: String = "id",
        sortDir: String = "DESC",
        limit: Int = 250,
        offset: Int = 0
    ): Triple<List<BusinessRecord>, Int, Pair<List<String>, List<String>>> = withContext(Dispatchers.IO) {
        val filters = JSONObject().apply {
            put("search", search)
            put("source_filter", sourceFilter)
            put("status_filter", statusFilter)
            put("email_status_filter", emailStatusFilter)
            put("country_filter", countryFilter)
            put("industry_filter", industryFilter)
            put("sort_by", sortBy)
            put("sort_dir", sortDir)
            put("limit", limit)
            put("offset", offset)
        }
        val raw = module().callAttr("get_businesses", filters.toString()).toString()
        val d = unwrapObj(raw)
        val arr = d.optJSONArray("records") ?: JSONArray()
        val list = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    BusinessRecord(
                        id = o.optInt("id"),
                        businessName = o.optString("business_name", ""),
                        firstName = o.optString("first_name", ""),
                        lastName = o.optString("last_name", ""),
                        jobTitle = o.optString("job_title", ""),
                        businessEmail = o.optString("business_email", ""),
                        generalEmail = o.optString("general_email", ""),
                        phoneNumber = o.optString("phone_number", ""),
                        internationalPhone = o.optString("international_phone", ""),
                        website = o.optString("website", ""),
                        businessCategory = o.optString("business_category", ""),
                        industry = o.optString("industry", ""),
                        businessDescription = o.optString("business_description", ""),
                        fullAddress = o.optString("full_address", ""),
                        city = o.optString("city", ""),
                        state = o.optString("state", ""),
                        postalCode = o.optString("postal_code", ""),
                        country = o.optString("country", ""),
                        facebookUrl = o.optString("facebook_url", ""),
                        linkedinUrl = o.optString("linkedin_url", ""),
                        instagramUrl = o.optString("instagram_url", ""),
                        twitterUrl = o.optString("twitter_url", ""),
                        youtubeUrl = o.optString("youtube_url", ""),
                        googleMapsUrl = o.optString("google_maps_url", ""),
                        sourceUrl = o.optString("source_url", ""),
                        sourceType = o.optString("source_type", "WEBSITE"),
                        adapterUsed = o.optString("adapter_used", ""),
                        emailStatus = o.optString("email_status", "N/A"),
                        extractionStatus = o.optString("extraction_status", "SUCCESS"),
                        statusMessage = o.optString("status_message", ""),
                        qualityScore = o.optInt("quality_score", 0),
                        extractionTimestamp = o.optString("extraction_timestamp", "")
                    )
                )
            }
        }
        val facets = d.optJSONObject("facets") ?: JSONObject()
        val countries = facets.optJSONArray("countries").toStringList()
        val industries = facets.optJSONArray("industries").toStringList()
        Triple(list, d.optInt("total_count", list.size), countries to industries)
    }

    suspend fun updateBusiness(bizId: Int, fields: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            val obj = JSONObject()
            fields.forEach { (k, v) -> obj.put(k, v) }
            val raw = module().callAttr("update_business", bizId, obj.toString()).toString()
            unwrapObj(raw).optBoolean("updated", false)
        }

    suspend fun deleteBusinesses(ids: List<Int>): Int = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        val raw = module().callAttr("delete_businesses", arr.toString()).toString()
        unwrapObj(raw).optInt("deleted", 0)
    }

    suspend fun getEmails(statusFilter: String = "ALL", search: String = ""): EmailValidationBundle =
        withContext(Dispatchers.IO) {
            val raw = module().callAttr("get_emails", statusFilter, search).toString()
            val d = unwrapObj(raw)
            val arr = d.optJSONArray("items") ?: JSONArray()
            val items = buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        EmailValidationItem(
                            id = o.optInt("id"),
                            businessName = o.optString("business_name", ""),
                            email = o.optString("email", ""),
                            domain = o.optString("domain", ""),
                            isBusinessDomain = o.optInt("is_business_domain", 0) == 1,
                            status = o.optString("status", "Extracted"),
                            syntaxValid = o.optInt("syntax_valid", 0) == 1,
                            domainValid = o.optInt("domain_valid", 0) == 1,
                            mxAvailable = o.optInt("mx_available", 0) == 1,
                            mxRecords = o.optJSONArray("mx_records").toStringList(),
                            sourceUrl = o.optString("source_url", ""),
                            details = o.optString("details", ""),
                            checkedAt = o.optString("checked_at", "")
                        )
                    )
                }
            }
            val countsObj = d.optJSONObject("counts") ?: JSONObject()
            val counts = mutableMapOf<String, Int>()
            countsObj.keys().forEach { k -> counts[k] = countsObj.optInt(k, 0) }
            EmailValidationBundle(items = items, counts = counts, total = d.optInt("total", items.size))
        }

    suspend fun validateSingleEmail(email: String, checkDns: Boolean = true): String =
        withContext(Dispatchers.IO) {
            val raw = module().callAttr("validate_single_email", email, checkDns).toString()
            unwrapObj(raw).optString("status", "Unknown")
        }

    suspend fun validateEmailsBatch(onlyPending: Boolean = true, checkDns: Boolean = true): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val raw = module().callAttr("validate_emails_batch", onlyPending, checkDns, 150).toString()
            val d = unwrapObj(raw)
            d.optInt("checked", 0) to d.optInt("mx_available", 0)
        }

    suspend fun getCleaningReport(applyNormalization: Boolean = false): CleaningReport =
        withContext(Dispatchers.IO) {
            val raw = module().callAttr("get_cleaning_report", applyNormalization).toString()
            val d = unwrapObj(raw)
            val s = d.optJSONObject("summary") ?: JSONObject()
            val summary = CleaningSummary(
                totalRecords = s.optInt("total_records"),
                avgQualityScore = s.optInt("avg_quality_score"),
                highQualityCount = s.optInt("high_quality_count"),
                mediumQualityCount = s.optInt("medium_quality_count"),
                lowQualityCount = s.optInt("low_quality_count"),
                missingEmail = s.optInt("missing_email"),
                missingPhone = s.optInt("missing_phone"),
                missingAddress = s.optInt("missing_address"),
                missingIndustry = s.optInt("missing_industry"),
                missingName = s.optInt("missing_name"),
                invalidEmails = s.optInt("invalid_emails"),
                duplicateEmailCount = s.optInt("duplicate_email_count")
            )
            val gArr = d.optJSONArray("duplicate_groups") ?: JSONArray()
            val groups = buildList(gArr.length()) {
                for (i in 0 until gArr.length()) {
                    val g = gArr.getJSONObject(i)
                    val idArr = g.optJSONArray("record_ids") ?: JSONArray()
                    val ids = buildList(idArr.length()) {
                        for (j in 0 until idArr.length()) add(idArr.getInt(j))
                    }
                    add(
                        DuplicateGroup(
                            matchType = g.optString("match_type", ""),
                            matchKey = g.optString("match_key", ""),
                            recordIds = ids,
                            businessNames = g.optJSONArray("business_names").toStringList(),
                            sourceUrls = g.optJSONArray("source_urls").toStringList()
                        )
                    )
                }
            }
            CleaningReport(summary, groups, d.optInt("normalized_count"))
        }

    suspend fun deduplicateBusinesses(): Int = withContext(Dispatchers.IO) {
        val raw = module().callAttr("deduplicate_businesses").toString()
        unwrapObj(raw).optInt("deleted", 0)
    }

    suspend fun generateExport(
        stagingPath: String,
        format: String,
        scope: String,
        selectedColumns: List<String>,
        scopeValue: String = "",
        selectedIds: List<Int> = emptyList(),
        displayFilename: String = ""
    ): ExportResultInfo = withContext(Dispatchers.IO) {
        val colsArr = JSONArray().apply { selectedColumns.forEach { put(it) } }
        val idsArr = JSONArray().apply { selectedIds.forEach { put(it) } }
        val raw = module().callAttr(
            "generate_export",
            stagingPath,
            format,
            scope,
            colsArr.toString(),
            scopeValue,
            idsArr.toString(),
            displayFilename
        ).toString()
        val d = unwrapObj(raw)
        ExportResultInfo(
            filePath = d.optString("file_path", stagingPath),
            format = d.optString("format", format.uppercase()),
            recordCount = d.optInt("record_count", 0),
            columnCount = d.optInt("column_count", selectedColumns.size),
            fileSizeBytes = d.optLong("file_size_bytes", 0L)
        )
    }

    suspend fun getHistory(): HistoryBundle = withContext(Dispatchers.IO) {
        val raw = module().callAttr("get_history").toString()
        val d = unwrapObj(raw)
        val expArr = d.optJSONArray("exports") ?: JSONArray()
        val exports = buildList(expArr.length()) {
            for (i in 0 until expArr.length()) {
                val e = expArr.getJSONObject(i)
                add(
                    ExportHistoryItem(
                        id = e.optInt("id"),
                        filename = e.optString("filename", ""),
                        format = e.optString("format", ""),
                        scope = e.optString("scope", ""),
                        recordCount = e.optInt("record_count"),
                        columnCount = e.optInt("column_count"),
                        fileSizeBytes = e.optLong("file_size_bytes"),
                        createdAt = e.optString("created_at", "")
                    )
                )
            }
        }
        HistoryBundle(
            jobs = parseJobs(d.optJSONArray("jobs")),
            logs = parseLogs(d.optJSONArray("logs")),
            exports = exports
        )
    }

    suspend fun backupDatabase(destPath: String): Long = withContext(Dispatchers.IO) {
        val raw = module().callAttr("backup_db", destPath).toString()
        unwrapObj(raw).optLong("size_bytes", 0L)
    }

    suspend fun restoreDatabase(srcPath: String) = withContext(Dispatchers.IO) {
        val raw = module().callAttr("restore_db", srcPath).toString()
        unwrapObj(raw)
    }

    suspend fun resetAllData() = withContext(Dispatchers.IO) {
        val raw = module().callAttr("reset_all_data").toString()
        unwrapObj(raw)
    }

    private fun parseUrlAnalysis(d: JSONObject): UrlAnalysisResult {
        val arr = d.optJSONArray("items") ?: JSONArray()
        val items = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    ClassifiedUrlItem(
                        rawUrl = o.optString("raw_url", ""),
                        normalizedUrl = o.optString("normalized_url", ""),
                        domain = o.optString("domain", ""),
                        sourceType = o.optString("source_type", "INVALID"),
                        adapterName = o.optString("adapter_name", "none"),
                        isValid = o.optBoolean("is_valid", false),
                        isDuplicate = o.optBoolean("is_duplicate", false),
                        errorReason = o.optString("error_reason", "")
                    )
                )
            }
        }
        val s = d.optJSONObject("stats") ?: JSONObject()
        val stats = UrlStats(
            total = s.optInt("total"),
            valid = s.optInt("valid"),
            invalid = s.optInt("invalid"),
            duplicate = s.optInt("duplicate"),
            website = s.optInt("website"),
            facebook = s.optInt("facebook"),
            linkedin = s.optInt("linkedin"),
            googleMaps = s.optInt("google_maps"),
            other = s.optInt("other")
        )
        return UrlAnalysisResult(items, stats, d.optBoolean("truncated", false))
    }

    private fun parseJob(o: JSONObject): ProcessingJob = ProcessingJob(
        id = o.optInt("id"),
        jobName = o.optString("job_name", ""),
        status = o.optString("status", "IDLE"),
        totalUrls = o.optInt("total_urls"),
        processedUrls = o.optInt("processed_urls"),
        successfulUrls = o.optInt("successful_urls"),
        partialUrls = o.optInt("partial_urls"),
        restrictedUrls = o.optInt("restricted_urls"),
        failedUrls = o.optInt("failed_urls"),
        pendingUrls = o.optInt("pending_urls"),
        businessesFound = o.optInt("businesses_found"),
        emailsFound = o.optInt("emails_found"),
        phonesFound = o.optInt("phones_found"),
        concurrency = o.optInt("concurrency", 3),
        createdAt = o.optString("created_at", ""),
        completedAt = o.optString("completed_at", "")
    )

    private fun parseJobs(arr: JSONArray?): List<ProcessingJob> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) add(parseJob(arr.getJSONObject(i)))
        }
    }

    private fun parseLogs(arr: JSONArray?): List<ExtractionLogItem> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    ExtractionLogItem(
                        id = o.optInt("id"),
                        jobId = if (o.isNull("job_id")) null else o.optInt("job_id"),
                        level = o.optString("level", "INFO"),
                        url = o.optString("url", ""),
                        sourceType = o.optString("source_type", ""),
                        message = o.optString("message", ""),
                        createdAt = o.optString("created_at", "")
                    )
                )
            }
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList(length()) {
            for (i in 0 until length()) add(optString(i, ""))
        }
    }
}
