package com.example.data

import android.content.Context
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import com.example.data.db.AppControlEntity
import com.example.data.db.AppDatabase
import com.example.data.db.BusinessContactEntity
import com.example.data.db.BusinessEntity
import com.example.data.db.CollectionJobEntity
import com.example.data.db.EmailJoinedRow
import com.example.data.db.EmailValidationEntity
import com.example.data.db.ExportHistoryEntity
import com.example.data.db.ExtractionLogEntity
import com.example.data.db.JoinedBusinessRow
import com.example.data.db.SocialProfileEntity
import com.example.data.db.SubmittedUrlEntity
import com.example.engine.AdapterRegistry
import com.example.engine.DataCleanerEngine
import com.example.engine.EmailValidatorEngine
import com.example.engine.ExportEngine
import com.example.engine.ExtractionDraft
import com.example.engine.UrlClassifier
import com.example.engine.utcNowIso
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt

/**
 * 100% Native Kotlin repository coordinating Room SQLite storage with
 * the on-device URL classifier, extraction adapters, email validator,
 * strict data cleaner, and multi-format OOXML/CSV/TXT/JSON exporter.
 */
class B2BRepository(private val appContext: Context) {

    private fun db(): AppDatabase = AppDatabase.getInstance(appContext)

    // ---- URL Parsing & Classification ----

    suspend fun parseAndClassifyText(
        rawText: String,
        maxLimit: Int,
        deduplicate: Boolean = false
    ): UrlAnalysisResult = withContext(Dispatchers.Default) {
        val (urls, truncated) = UrlClassifier.parseBulkText(rawText, maxLimit)
        UrlClassifier.analyzeUrls(urls, deduplicate = deduplicate, truncated = truncated)
    }

    suspend fun parseAndClassifyCsv(
        csvText: String,
        maxLimit: Int,
        deduplicate: Boolean = false
    ): UrlAnalysisResult = withContext(Dispatchers.Default) {
        val (urls, truncated) = UrlClassifier.parseCsvContent(csvText, maxLimit)
        UrlClassifier.analyzeUrls(urls, deduplicate = deduplicate, truncated = truncated)
    }

    suspend fun analyzeUrls(
        rawUrls: List<String>,
        deduplicate: Boolean = false,
        truncated: Boolean = false
    ): UrlAnalysisResult = withContext(Dispatchers.Default) {
        UrlClassifier.analyzeUrls(rawUrls, deduplicate = deduplicate, truncated = truncated)
    }

    // ---- Lifecycle & Queue Control ----

    suspend fun recoverInterruptedJobs() = withContext(Dispatchers.IO) {
        val database = db()
        database.jobQueueDao().recoverStuckProcessingUrls()
        val state = database.logAndHistoryDao().getControl(KEY_QUEUE_STATE)
        val activeJobId = database.logAndHistoryDao().getControl(KEY_ACTIVE_JOB_ID)?.toIntOrNull()
        if (state == "RUNNING" && activeJobId != null) {
            val pending = database.jobQueueDao().countPendingForJob(activeJobId)
            if (pending == 0) {
                finalizeJobIfDone(activeJobId, autoRemoveDuplicates = false)
            }
        }
    }

    suspend fun createJobWithUrls(
        jobName: String,
        items: List<ClassifiedUrlItem>,
        concurrency: Int
    ): Int = withContext(Dispatchers.IO) {
        val validUnique = items.filter { it.isValid && !it.isDuplicate }
        if (validUnique.isEmpty()) return@withContext -1
        val now = utcNowIso()
        val database = db()

        database.withTransaction {
            val jobId = database.jobQueueDao().insertJob(
                CollectionJobEntity(
                    jobName = jobName.trim().ifEmpty { "Bulk Job (${validUnique.size} URLs)" },
                    status = "RUNNING",
                    totalUrls = validUnique.size,
                    concurrency = concurrency.coerceIn(1, 6),
                    createdAt = now,
                    updatedAt = now
                )
            ).toInt()

            val entities = validUnique.map { item ->
                SubmittedUrlEntity(
                    jobId = jobId,
                    rawUrl = item.rawUrl,
                    normalizedUrl = item.normalizedUrl,
                    domain = item.domain,
                    sourceType = item.sourceType,
                    adapterName = item.adapterName,
                    queueStatus = "PENDING",
                    createdAt = now
                )
            }
            database.jobQueueDao().insertSubmittedUrls(entities)
            database.logAndHistoryDao().setControl(AppControlEntity(KEY_QUEUE_STATE, "RUNNING"))
            database.logAndHistoryDao().setControl(AppControlEntity(KEY_ACTIVE_JOB_ID, jobId.toString()))
            logInternal(
                database = database,
                jobId = jobId,
                level = "INFO",
                url = "",
                sourceType = "SYSTEM",
                message = "Created collection job #$jobId with ${validUnique.size} validated URL(s)."
            )
            jobId
        }
    }

    suspend fun setQueueState(state: String, jobId: Int = -1) = withContext(Dispatchers.IO) {
        val database = db()
        val now = utcNowIso()
        database.logAndHistoryDao().setControl(AppControlEntity(KEY_QUEUE_STATE, state))
        if (jobId > 0) {
            database.logAndHistoryDao().setControl(AppControlEntity(KEY_ACTIVE_JOB_ID, jobId.toString()))
            database.jobQueueDao().updateJobStatus(jobId, state, now)
        }
    }

    suspend fun getQueueState(): String = withContext(Dispatchers.IO) {
        db().logAndHistoryDao().getControl(KEY_QUEUE_STATE) ?: "IDLE"
    }

    /**
     * Atomically claims the next PENDING URL for [jobId], runs its dedicated
     * native Kotlin extraction adapter, optionally validates emails via DNS/DoH,
     * persists results across normalized Room tables, and updates job counters.
     */
    suspend fun processNextUrl(
        jobId: Int,
        timeoutSec: Int,
        retries: Int,
        autoValidateEmail: Boolean,
        respectRobots: Boolean
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val database = db()
        val state = database.logAndHistoryDao().getControl(KEY_QUEUE_STATE) ?: "IDLE"
        if (state == "PAUSED" || state == "STOPPED") return@withContext false to state

        val next = database.jobQueueDao().claimNextPendingUrl(jobId)
            ?: return@withContext false to "EMPTY"

        val now = utcNowIso()
        val adapter = AdapterRegistry.get(next.sourceType)
        val draft: ExtractionDraft = try {
            adapter.extract(
                url = next.normalizedUrl,
                sourceType = next.sourceType,
                timeoutSec = timeoutSec,
                retries = retries,
                respectRobots = respectRobots
            )
        } catch (e: Exception) {
            ExtractionDraft(
                sourceUrl = next.normalizedUrl,
                normalizedUrl = next.normalizedUrl,
                sourceType = next.sourceType,
                adapterUsed = adapter.name,
                extractionStatus = "FAILED",
                statusMessage = e.message?.take(240) ?: "Unexpected extraction error"
            )
        }

        // Normalize extracted display fields without fabricating anything
        draft.businessName = DataCleanerEngine.normalizeCompanyName(draft.businessName)
        draft.companyName = DataCleanerEngine.normalizeCompanyName(draft.companyName.ifBlank { draft.businessName })
        if (draft.publicPhone.isNotBlank()) {
            draft.publicPhone = DataCleanerEngine.normalizePhoneDisplay(draft.publicPhone)
        }

        // Optional real DNS/MX email validation via DoH
        val validatedEmails = mutableListOf<Pair<String, com.example.engine.EmailCheckResult>>()
        val candidateEmails = (listOf(draft.officialEmail, draft.generalEmail) + draft.allEmails)
            .map { EmailValidatorEngine.normalizeEmail(it) }
            .filter { it.isNotEmpty() }
            .distinct()

        if (candidateEmails.isNotEmpty()) {
            for (em in candidateEmails.take(8)) {
                val res = if (autoValidateEmail) {
                    EmailValidatorEngine.validate(em, checkDns = true, timeoutSec = minOf(timeoutSec, 6))
                } else {
                    EmailValidatorEngine.validate(em, checkDns = false)
                }
                validatedEmails.add(em to res)
            }
            val primaryKey = EmailValidatorEngine.normalizeEmail(draft.officialEmail)
            draft.emailStatus = validatedEmails.firstOrNull { it.first == primaryKey }?.second?.status
                ?: if (autoValidateEmail) "Unknown" else "Extracted"
        } else {
            draft.emailStatus = "Unknown"
        }

        val qualityScore = DataCleanerEngine.computeQualityScore(
            businessName = draft.businessName,
            website = draft.website,
            businessEmail = draft.officialEmail,
            emailStatus = draft.emailStatus,
            phoneNumber = draft.publicPhone,
            fullAddress = draft.fullAddress,
            city = draft.city,
            country = draft.country,
            industry = draft.industry,
            category = draft.businessCategory,
            hasAnySocial = draft.facebookUrl.isNotBlank() || draft.linkedinUrl.isNotBlank() ||
                draft.instagramUrl.isNotBlank() || draft.twitterUrl.isNotBlank() ||
                draft.youtubeUrl.isNotBlank() || draft.googleMapsUrl.isNotBlank(),
            hasDecisionMaker = draft.firstName.isNotBlank() && draft.jobTitle.isNotBlank()
        )

        val finishedAt = utcNowIso()
        database.withTransaction {
            database.jobQueueDao().markUrlFinished(
                id = next.id,
                status = draft.extractionStatus,
                httpStatus = draft.httpStatus,
                error = if (draft.extractionStatus == "FAILED" || draft.extractionStatus == "RESTRICTED_OR_UNAVAILABLE") {
                    draft.statusMessage.take(300)
                } else "",
                processedAt = finishedAt
            )

            // Store record for SUCCESS, PARTIAL, and RESTRICTED_OR_UNAVAILABLE (honest status, never hidden)
            val shouldStoreBusiness = draft.extractionStatus in setOf("SUCCESS", "PARTIAL", "RESTRICTED_OR_UNAVAILABLE") ||
                draft.businessName.isNotBlank() || draft.officialEmail.isNotBlank() || draft.publicPhone.isNotBlank()

            if (shouldStoreBusiness) {
                val existingId = database.businessDao().findIdBySourceUrl(draft.sourceUrl) ?: 0
                val businessId = database.businessDao().insertBusiness(
                    BusinessEntity(
                        id = existingId,
                        jobId = jobId,
                        submittedUrlId = next.id,
                        businessName = draft.businessName,
                        companyName = draft.companyName,
                        firstName = draft.firstName,
                        lastName = draft.lastName,
                        jobTitle = draft.jobTitle,
                        professionalPosition = draft.professionalPosition,
                        companyAssociation = draft.companyAssociation,
                        profileUrl = draft.profileUrl,
                        businessCategory = draft.businessCategory,
                        industry = draft.industry,
                        businessDescription = draft.businessDescription,
                        companyOverview = draft.companyOverview,
                        headquarters = draft.headquarters,
                        fullAddress = draft.fullAddress,
                        city = draft.city,
                        state = draft.state,
                        postalCode = draft.postalCode,
                        country = draft.country,
                        website = draft.website,
                        googleMapsUrl = draft.googleMapsUrl,
                        latitude = draft.latitude,
                        longitude = draft.longitude,
                        rating = draft.rating,
                        sourceUrl = draft.sourceUrl,
                        sourceType = draft.sourceType,
                        adapterUsed = draft.adapterUsed,
                        extractionStatus = draft.extractionStatus,
                        statusMessage = draft.statusMessage,
                        qualityScore = qualityScore,
                        provenanceJson = draft.provenanceToJson(),
                        extractionTimestamp = draft.extractionTimestamp,
                        updatedAt = finishedAt
                    )
                ).toInt()

                val existingContactId = database.businessDao().getContactByBusinessId(businessId)?.id ?: 0
                database.businessDao().upsertContact(
                    BusinessContactEntity(
                        id = existingContactId,
                        businessId = businessId,
                        officialEmail = EmailValidatorEngine.normalizeEmail(draft.officialEmail),
                        generalEmail = EmailValidatorEngine.normalizeEmail(draft.generalEmail),
                        allEmailsJson = JSONArray(candidateEmails).toString(),
                        publicPhone = draft.publicPhone,
                        internationalPhone = draft.internationalPhone,
                        allPhonesJson = JSONArray(draft.allPhones).toString(),
                        contactPageUrl = draft.contactPageUrl,
                        contactFormUrl = draft.contactFormUrl,
                        updatedAt = finishedAt
                    )
                )

                val existingSocialId = database.businessDao().getSocialByBusinessId(businessId)?.id ?: 0
                database.businessDao().upsertSocial(
                    SocialProfileEntity(
                        id = existingSocialId,
                        businessId = businessId,
                        facebookUrl = draft.facebookUrl,
                        linkedinUrl = draft.linkedinUrl,
                        instagramUrl = draft.instagramUrl,
                        twitterUrl = draft.twitterUrl,
                        youtubeUrl = draft.youtubeUrl,
                        updatedAt = finishedAt
                    )
                )

                for ((email, res) in validatedEmails) {
                    val prev = database.emailValidationDao().getByEmail(email)
                    database.emailValidationDao().upsert(
                        EmailValidationEntity(
                            id = prev?.id ?: 0,
                            businessId = businessId,
                            email = email,
                            domain = res.domain,
                            isBusinessDomain = res.isBusinessDomain,
                            status = if (autoValidateEmail) res.status else "Extracted",
                            syntaxValid = res.syntaxValid,
                            domainValid = res.domainValid,
                            mxAvailable = res.mxAvailable,
                            mxRecordsJson = JSONArray(res.mxRecords).toString(),
                            sourceUrl = draft.sourceUrl,
                            details = res.details,
                            checkedAt = res.checkedAt
                        )
                    )
                }
            }

            refreshJobCountersInternal(database, jobId, finishedAt)

            val level = when (draft.extractionStatus) {
                "SUCCESS" -> "SUCCESS"
                "PARTIAL", "RESTRICTED_OR_UNAVAILABLE" -> "WARN"
                else -> "ERROR"
            }
            val summary = buildString {
                append(draft.extractionStatus)
                if (draft.businessName.isNotBlank()) append(" • ").append(draft.businessName.take(40))
                if (draft.officialEmail.isNotBlank()) append(" • ").append(draft.officialEmail)
                if (draft.statusMessage.isNotBlank()) append(" — ").append(draft.statusMessage.take(140))
            }
            logInternal(database, jobId, level, next.normalizedUrl, next.sourceType, summary, now)
        }

        true to draft.extractionStatus
    }

    suspend fun finalizeJobIfDone(jobId: Int, autoRemoveDuplicates: Boolean) = withContext(Dispatchers.IO) {
        val database = db()
        val now = utcNowIso()
        refreshJobCountersInternal(database, jobId, now)
        val pending = database.jobQueueDao().countPendingForJob(jobId)
        val currentState = database.logAndHistoryDao().getControl(KEY_QUEUE_STATE) ?: "IDLE"

        if (pending == 0 && currentState != "STOPPED") {
            database.jobQueueDao().completeJob(jobId, "COMPLETED", now, now)
            database.logAndHistoryDao().setControl(AppControlEntity(KEY_QUEUE_STATE, "COMPLETED"))
            logInternal(database, jobId, "SUCCESS", "", "SYSTEM", "Collection job #$jobId completed.")

            if (autoRemoveDuplicates) {
                val removed = removeExactDuplicates()
                if (removed > 0) {
                    logInternal(
                        database,
                        jobId,
                        "INFO",
                        "",
                        "CLEANER",
                        "Auto-removed $removed exact duplicate record(s) after job completion."
                    )
                }
            }
        }
        database.logAndHistoryDao().trimOldLogs()
    }

    suspend fun retryFailedUrls(jobId: Int): Int = withContext(Dispatchers.IO) {
        val database = db()
        val now = utcNowIso()
        val count = database.jobQueueDao().requeueFailedUrls(jobId)
        if (count > 0) {
            database.jobQueueDao().updateJobStatus(jobId, "RUNNING", now)
            database.logAndHistoryDao().setControl(AppControlEntity(KEY_QUEUE_STATE, "RUNNING"))
            database.logAndHistoryDao().setControl(AppControlEntity(KEY_ACTIVE_JOB_ID, jobId.toString()))
            refreshJobCountersInternal(database, jobId, now)
            logInternal(database, jobId, "INFO", "", "SYSTEM", "Re-queued $count failed URL(s) for retry.")
        }
        count
    }

    suspend fun clearPendingQueue(jobId: Int = -1): Int = withContext(Dispatchers.IO) {
        val database = db()
        val now = utcNowIso()
        val removed = if (jobId > 0) {
            database.jobQueueDao().clearPendingForJob(jobId)
        } else {
            database.jobQueueDao().clearAllPending()
        }
        database.logAndHistoryDao().setControl(AppControlEntity(KEY_QUEUE_STATE, "IDLE"))
        if (jobId > 0) {
            refreshJobCountersInternal(database, jobId, now)
            database.jobQueueDao().updateJobStatus(jobId, "STOPPED", now)
        }
        removed
    }

    // ---- Dashboard & Extraction Status ----

    suspend fun getDashboardSummary(): DashboardSummary = withContext(Dispatchers.IO) {
        val database = db()
        val bizDao = database.businessDao()
        val jqDao = database.jobQueueDao()
        val emailDao = database.emailValidationDao()
        val logDao = database.logAndHistoryDao()

        val allRecords = queryBusinesses(limit = 5000, offset = 0).first
        val dupGroups = DataCleanerEngine.detectDuplicateGroups(allRecords)
        val duplicateRecordCount = dupGroups.sumOf { (it.recordIds.size - 1).coerceAtLeast(0) }

        val bySource = linkedMapOf<String, Int>()
        for (row in bizDao.countBySource()) {
            bySource[row.sourceType] = row.cnt
        }

        val recentJobs = jqDao.getRecentJobs(5).map { it.toDomain(jqDao.countPendingForJob(it.id)) }
        val latestBusinesses = allRecords.take(5)
        val recentExports = logDao.getExportHistory(5).map { it.toDomain() }
        val dbFile = AppDatabase.databaseFile(appContext)

        DashboardSummary(
            totalBusinesses = bizDao.countAll(),
            totalUrlsSubmitted = jqDao.countAllSubmitted(),
            successfulUrls = jqDao.countAllSuccessful(),
            failedUrls = jqDao.countAllFailed(),
            partialBusinesses = bizDao.countPartial(),
            restrictedSources = bizDao.countRestricted(),
            totalEmails = emailDao.countAll(),
            mxAvailableEmails = emailDao.countMxAvailable(),
            totalPhones = bizDao.countWithPhone(),
            duplicateRecords = duplicateRecordCount,
            avgQualityScore = bizDao.averageQualityScore().roundToInt(),
            totalJobs = jqDao.countAllJobs(),
            totalExports = logDao.countExports(),
            pendingUrls = jqDao.countAllPending(),
            bySource = bySource,
            recentJobs = recentJobs,
            latestBusinesses = latestBusinesses,
            recentExports = recentExports,
            dbSizeBytes = if (dbFile.exists()) dbFile.length() else 0L
        )
    }

    suspend fun getExtractionStatus(): ExtractionStatusBundle = withContext(Dispatchers.IO) {
        val database = db()
        val activeId = database.logAndHistoryDao().getControl(KEY_ACTIVE_JOB_ID)?.toIntOrNull()
        val jobEntity = (if (activeId != null) database.jobQueueDao().getJobById(activeId) else null)
            ?: database.jobQueueDao().getLatestJob()
        val queueState = database.logAndHistoryDao().getControl(KEY_QUEUE_STATE) ?: "IDLE"

        if (jobEntity == null) {
            return@withContext ExtractionStatusBundle(
                hasJob = false,
                job = null,
                queueState = "IDLE",
                logs = database.logAndHistoryDao().getRecentLogs(40).map { it.toDomain() }
            )
        }

        val pending = database.jobQueueDao().countPendingForJob(jobEntity.id)
        val logs = database.logAndHistoryDao().getLogsForJob(jobEntity.id, 80).map { it.toDomain() }
        ExtractionStatusBundle(
            hasJob = true,
            job = jobEntity.toDomain(pending),
            queueState = queueState,
            logs = logs
        )
    }

    // ---- Collected Businesses Query / Edit / Delete ----

    suspend fun queryBusinesses(
        search: String = "",
        sourceFilter: String = "ALL",
        statusFilter: String = "ALL",
        emailStatusFilter: String = "ALL",
        countryFilter: String = "ALL",
        industryFilter: String = "ALL",
        onlyWithEmail: Boolean = false,
        onlyWithPhone: Boolean = false,
        onlyValidated: Boolean = false,
        selectedIds: List<Int> = emptyList(),
        sortBy: String = "id",
        sortDir: String = "DESC",
        limit: Int = 25,
        offset: Int = 0
    ): Pair<List<BusinessRecord>, Int> = withContext(Dispatchers.IO) {
        val whereParts = mutableListOf<String>()
        val args = mutableListOf<Any>()

        if (search.isNotBlank()) {
            val like = "%${search.trim().lowercase()}%"
            whereParts.add(
                "(" +
                    "LOWER(b.businessName) LIKE ? OR " +
                    "LOWER(b.companyName) LIKE ? OR " +
                    "LOWER(b.firstName) LIKE ? OR " +
                    "LOWER(b.lastName) LIKE ? OR " +
                    "LOWER(b.jobTitle) LIKE ? OR " +
                    "LOWER(COALESCE(c.officialEmail,'')) LIKE ? OR " +
                    "LOWER(COALESCE(c.publicPhone,'')) LIKE ? OR " +
                    "LOWER(b.website) LIKE ? OR " +
                    "LOWER(b.industry) LIKE ? OR " +
                    "LOWER(b.businessCategory) LIKE ? OR " +
                    "LOWER(b.city) LIKE ? OR " +
                    "LOWER(b.country) LIKE ? OR " +
                    "LOWER(b.sourceUrl) LIKE ?" +
                    ")"
            )
            repeat(13) { args.add(like) }
        }

        when (sourceFilter.uppercase()) {
            "ALL", "" -> Unit
            "WEBSITE" -> whereParts.add("b.sourceType IN ('WEBSITE','CONTACT_PAGE','ABOUT_PAGE')")
            "FACEBOOK" -> whereParts.add("b.sourceType IN ('FACEBOOK_PAGE','FACEBOOK_PAGE_CUSTOM','FACEBOOK_PAGE_NUMERIC','FACEBOOK_PROFILE')")
            "LINKEDIN" -> whereParts.add("b.sourceType IN ('LINKEDIN_COMPANY','LINKEDIN_PROFILE')")
            "GOOGLE_MAPS" -> whereParts.add("b.sourceType IN ('GOOGLE_MAPS','GOOGLE_MAPS_SHORT')")
            "DIRECTORY" -> whereParts.add("b.sourceType = 'DIRECTORY'")
            else -> {
                whereParts.add("b.sourceType = ?")
                args.add(sourceFilter)
            }
        }

        if (statusFilter.isNotBlank() && statusFilter != "ALL") {
            whereParts.add("b.extractionStatus = ?")
            args.add(statusFilter)
        }

        if (emailStatusFilter.isNotBlank() && emailStatusFilter != "ALL") {
            whereParts.add("COALESCE(ev.status, CASE WHEN COALESCE(c.officialEmail,'') != '' THEN 'Extracted' ELSE 'Unknown' END) = ?")
            args.add(emailStatusFilter)
        }

        if (countryFilter.isNotBlank() && countryFilter != "ALL") {
            whereParts.add("LOWER(b.country) = LOWER(?)")
            args.add(countryFilter)
        }

        if (industryFilter.isNotBlank() && industryFilter != "ALL") {
            whereParts.add("(LOWER(b.industry) = LOWER(?) OR LOWER(b.businessCategory) = LOWER(?))")
            args.add(industryFilter)
            args.add(industryFilter)
        }

        if (onlyWithEmail) {
            whereParts.add("TRIM(COALESCE(c.officialEmail,'')) != ''")
        }
        if (onlyWithPhone) {
            whereParts.add("TRIM(COALESCE(c.publicPhone,'')) != ''")
        }
        if (onlyValidated) {
            whereParts.add("ev.status IN ('MX Available','Domain Valid','Syntax Valid')")
        }
        if (selectedIds.isNotEmpty()) {
            val placeholders = selectedIds.joinToString(",") { "?" }
            whereParts.add("b.id IN ($placeholders)")
            args.addAll(selectedIds)
        }

        val whereClause = if (whereParts.isEmpty()) "" else "WHERE ${whereParts.joinToString(" AND ")}"

        val fromJoin = """
            FROM businesses b
            LEFT JOIN business_contacts c ON c.businessId = b.id
            LEFT JOIN social_profiles s ON s.businessId = b.id
            LEFT JOIN email_validations ev ON LOWER(ev.email) = LOWER(c.officialEmail) AND TRIM(COALESCE(c.officialEmail,'')) != ''
        """.trimIndent()

        val sortColumn = when (sortBy) {
            "business_name" -> "LOWER(b.businessName)"
            "first_name" -> "LOWER(b.firstName)"
            "last_name" -> "LOWER(b.lastName)"
            "job_title" -> "LOWER(b.jobTitle)"
            "business_email" -> "LOWER(COALESCE(c.officialEmail,''))"
            "phone_number" -> "COALESCE(c.publicPhone,'')"
            "website" -> "LOWER(b.website)"
            "business_category" -> "LOWER(b.businessCategory)"
            "industry" -> "LOWER(b.industry)"
            "city" -> "LOWER(b.city)"
            "state" -> "LOWER(b.state)"
            "country" -> "LOWER(b.country)"
            "email_status" -> "emailStatus"
            "extraction_status" -> "b.extractionStatus"
            "quality_score" -> "b.qualityScore"
            else -> "b.id"
        }
        val direction = if (sortDir.equals("ASC", ignoreCase = true)) "ASC" else "DESC"

        val countSql = "SELECT COUNT(*) $fromJoin $whereClause"
        val total = db().businessDao().countBusinessesRaw(SimpleSQLiteQuery(countSql, args.toTypedArray()))

        val selectSql = """
            SELECT
                b.id, b.businessName, b.companyName, b.firstName, b.lastName, b.jobTitle,
                COALESCE(c.officialEmail, '') AS businessEmail,
                COALESCE(c.generalEmail, '') AS generalEmail,
                COALESCE(c.publicPhone, '') AS phoneNumber,
                COALESCE(c.internationalPhone, '') AS internationalPhone,
                b.website, b.businessCategory, b.industry, b.businessDescription,
                b.fullAddress, b.city, b.state, b.postalCode, b.country,
                COALESCE(s.facebookUrl, '') AS facebookUrl,
                COALESCE(s.linkedinUrl, '') AS linkedinUrl,
                COALESCE(s.instagramUrl, '') AS instagramUrl,
                COALESCE(s.twitterUrl, '') AS twitterUrl,
                COALESCE(s.youtubeUrl, '') AS youtubeUrl,
                b.googleMapsUrl, b.sourceUrl, b.sourceType, b.adapterUsed,
                COALESCE(ev.status, CASE WHEN TRIM(COALESCE(c.officialEmail,'')) != '' THEN 'Extracted' ELSE 'Unknown' END) AS emailStatus,
                b.extractionStatus, b.statusMessage, b.qualityScore, b.provenanceJson, b.extractionTimestamp
            $fromJoin
            $whereClause
            ORDER BY $sortColumn $direction, b.id DESC
            LIMIT ? OFFSET ?
        """.trimIndent()

        val selectArgs = (args + listOf(limit.coerceIn(1, 5000), offset.coerceAtLeast(0))).toTypedArray()
        val rows = db().businessDao().queryBusinessesRaw(SimpleSQLiteQuery(selectSql, selectArgs))
        rows.map { it.toDomain() } to total
    }

    suspend fun getFilterFacets(): Pair<List<String>, List<String>> = withContext(Dispatchers.IO) {
        val dao = db().businessDao()
        dao.distinctCountries() to dao.distinctIndustries()
    }

    suspend fun updateBusiness(id: Int, fields: Map<String, String>) = withContext(Dispatchers.IO) {
        val database = db()
        val now = utcNowIso()
        database.withTransaction {
            val entity = database.businessDao().getEntityById(id) ?: return@withTransaction
            val contact = database.businessDao().getContactByBusinessId(id)
                ?: BusinessContactEntity(businessId = id, updatedAt = now)
            val social = database.businessDao().getSocialByBusinessId(id)
                ?: SocialProfileEntity(businessId = id, updatedAt = now)

            val updatedBiz = entity.copy(
                businessName = fields["business_name"]?.trim() ?: entity.businessName,
                companyName = fields["company_name"]?.trim() ?: fields["business_name"]?.trim() ?: entity.companyName,
                firstName = fields["first_name"]?.trim() ?: entity.firstName,
                lastName = fields["last_name"]?.trim() ?: entity.lastName,
                jobTitle = fields["job_title"]?.trim() ?: entity.jobTitle,
                website = fields["website"]?.trim() ?: entity.website,
                businessCategory = fields["business_category"]?.trim() ?: entity.businessCategory,
                industry = fields["industry"]?.trim() ?: entity.industry,
                businessDescription = fields["business_description"]?.trim() ?: entity.businessDescription,
                fullAddress = fields["full_address"]?.trim() ?: entity.fullAddress,
                city = fields["city"]?.trim() ?: entity.city,
                state = fields["state"]?.trim() ?: entity.state,
                postalCode = fields["postal_code"]?.trim() ?: entity.postalCode,
                country = fields["country"]?.trim() ?: entity.country,
                googleMapsUrl = fields["google_maps_url"]?.trim() ?: entity.googleMapsUrl,
                updatedAt = now
            )

            val newEmail = fields["business_email"]?.let { EmailValidatorEngine.normalizeEmail(it) }
                ?: contact.officialEmail
            val updatedContact = contact.copy(
                officialEmail = newEmail,
                publicPhone = fields["phone_number"]?.trim() ?: contact.publicPhone,
                updatedAt = now
            )

            val updatedSocial = social.copy(
                facebookUrl = fields["facebook_url"]?.trim() ?: social.facebookUrl,
                linkedinUrl = fields["linkedin_url"]?.trim() ?: social.linkedinUrl,
                instagramUrl = fields["instagram_url"]?.trim() ?: social.instagramUrl,
                twitterUrl = fields["twitter_url"]?.trim() ?: social.twitterUrl,
                youtubeUrl = fields["youtube_url"]?.trim() ?: social.youtubeUrl,
                updatedAt = now
            )

            val emailStatus = if (newEmail.isNotBlank()) {
                val existingEv = database.emailValidationDao().getByEmail(newEmail)
                if (existingEv == null) {
                    val syntaxCheck = EmailValidatorEngine.validate(newEmail, checkDns = false)
                    database.emailValidationDao().insertIfAbsent(
                        EmailValidationEntity(
                            businessId = id,
                            email = newEmail,
                            domain = syntaxCheck.domain,
                            isBusinessDomain = syntaxCheck.isBusinessDomain,
                            status = if (syntaxCheck.syntaxValid) "Extracted" else "Invalid",
                            syntaxValid = syntaxCheck.syntaxValid,
                            sourceUrl = updatedBiz.sourceUrl,
                            details = syntaxCheck.details,
                            checkedAt = now
                        )
                    )
                    if (syntaxCheck.syntaxValid) "Extracted" else "Invalid"
                } else {
                    existingEv.status
                }
            } else "Unknown"

            val score = DataCleanerEngine.computeQualityScore(
                businessName = updatedBiz.businessName,
                website = updatedBiz.website,
                businessEmail = updatedContact.officialEmail,
                emailStatus = emailStatus,
                phoneNumber = updatedContact.publicPhone,
                fullAddress = updatedBiz.fullAddress,
                city = updatedBiz.city,
                country = updatedBiz.country,
                industry = updatedBiz.industry,
                category = updatedBiz.businessCategory,
                hasAnySocial = updatedSocial.facebookUrl.isNotBlank() ||
                    updatedSocial.linkedinUrl.isNotBlank() ||
                    updatedSocial.instagramUrl.isNotBlank() ||
                    updatedBiz.googleMapsUrl.isNotBlank(),
                hasDecisionMaker = updatedBiz.firstName.isNotBlank() && updatedBiz.jobTitle.isNotBlank()
            )

            database.businessDao().insertBusiness(updatedBiz.copy(qualityScore = score))
            database.businessDao().upsertContact(updatedContact)
            database.businessDao().upsertSocial(updatedSocial)
        }
    }

    suspend fun deleteBusinesses(ids: List<Int>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        db().businessDao().deleteByIds(ids)
    }

    // ---- Email Validation ----

    suspend fun getEmails(statusFilter: String = "ALL", search: String = ""): EmailValidationBundle =
        withContext(Dispatchers.IO) {
            val dao = db().emailValidationDao()
            val rows = dao.queryEmails(statusFilter, search.trim())
            val counts = linkedMapOf<String, Int>()
            for (r in dao.countByStatus()) counts[r.status] = r.cnt
            EmailValidationBundle(
                items = rows.map { it.toDomain() },
                counts = counts,
                total = dao.countAll()
            )
        }

    suspend fun validateSingleEmail(rawEmail: String, checkDns: Boolean = true): String =
        withContext(Dispatchers.IO) {
            val res = EmailValidatorEngine.validate(rawEmail, checkDns = checkDns)
            val key = res.normalizedEmail.ifEmpty { rawEmail.trim().lowercase() }
            if (key.isEmpty()) return@withContext "Invalid"

            val database = db()
            val prev = database.emailValidationDao().getByEmail(key)
            val linkedBizId = prev?.businessId ?: database.businessDao().findBusinessIdsByEmail(key).firstOrNull()
            database.emailValidationDao().upsert(
                EmailValidationEntity(
                    id = prev?.id ?: 0,
                    businessId = linkedBizId,
                    email = key,
                    domain = res.domain,
                    isBusinessDomain = res.isBusinessDomain,
                    status = res.status,
                    syntaxValid = res.syntaxValid,
                    domainValid = res.domainValid,
                    mxAvailable = res.mxAvailable,
                    mxRecordsJson = JSONArray(res.mxRecords).toString(),
                    sourceUrl = prev?.sourceUrl ?: "manual_check",
                    details = res.details,
                    checkedAt = res.checkedAt
                )
            )
            res.status
        }

    suspend fun validateEmailsBatch(onlyPending: Boolean, checkDns: Boolean = true): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val database = db()
            val all = database.emailValidationDao().queryEmails("ALL", "")
            val targets = if (onlyPending) {
                all.filter { it.status in setOf("Extracted", "Unknown", "Syntax Valid") }
            } else {
                all
            }
            var checked = 0
            var mxOk = 0
            for (row in targets) {
                val res = EmailValidatorEngine.validate(row.email, checkDns = checkDns)
                val prev = database.emailValidationDao().getByEmail(row.email)
                database.emailValidationDao().upsert(
                    EmailValidationEntity(
                        id = prev?.id ?: row.id,
                        businessId = prev?.businessId,
                        email = row.email,
                        domain = res.domain,
                        isBusinessDomain = res.isBusinessDomain,
                        status = res.status,
                        syntaxValid = res.syntaxValid,
                        domainValid = res.domainValid,
                        mxAvailable = res.mxAvailable,
                        mxRecordsJson = JSONArray(res.mxRecords).toString(),
                        sourceUrl = row.sourceUrl,
                        details = res.details,
                        checkedAt = res.checkedAt
                    )
                )
                checked++
                if (res.mxAvailable) mxOk++
            }
            checked to mxOk
        }

    // ---- Data Cleaning & Strict Non-Fuzzy Deduplication ----

    suspend fun getCleaningReport(applyNormalization: Boolean): CleaningReport = withContext(Dispatchers.IO) {
        val database = db()
        var normalizedCount = 0
        if (applyNormalization) {
            val now = utcNowIso()
            val all = queryBusinesses(limit = 5000, offset = 0).first
            database.withTransaction {
                for (rec in all) {
                    val normName = DataCleanerEngine.normalizeCompanyName(rec.businessName)
                    val normPhone = DataCleanerEngine.normalizePhoneDisplay(rec.phoneNumber)
                    val normEmail = EmailValidatorEngine.normalizeEmail(rec.businessEmail)
                    val normWebsite = if (rec.website.isNotBlank()) UrlClassifier.normalizeUrl(rec.website) else ""
                    val newScore = DataCleanerEngine.computeQualityScore(
                        rec.copy(
                            businessName = normName,
                            phoneNumber = normPhone,
                            businessEmail = normEmail,
                            website = normWebsite
                        )
                    )
                    val changed = normName != rec.businessName ||
                        normPhone != rec.phoneNumber ||
                        normEmail != rec.businessEmail ||
                        normWebsite != rec.website ||
                        newScore != rec.qualityScore

                    if (changed) {
                        database.businessDao().getEntityById(rec.id)?.let { e ->
                            database.businessDao().insertBusiness(
                                e.copy(
                                    businessName = normName,
                                    companyName = DataCleanerEngine.normalizeCompanyName(e.companyName.ifBlank { normName }),
                                    website = normWebsite,
                                    qualityScore = newScore,
                                    updatedAt = now
                                )
                            )
                        }
                        database.businessDao().getContactByBusinessId(rec.id)?.let { c ->
                            database.businessDao().upsertContact(
                                c.copy(
                                    officialEmail = normEmail,
                                    publicPhone = normPhone,
                                    updatedAt = now
                                )
                            )
                        }
                        normalizedCount++
                    }
                }
            }
        }

        val fresh = queryBusinesses(limit = 5000, offset = 0).first
        CleaningReport(
            summary = DataCleanerEngine.analyzeSummary(fresh),
            duplicateGroups = DataCleanerEngine.detectDuplicateGroups(fresh),
            normalizedCount = normalizedCount
        )
    }

    /**
     * Strict duplicate removal: keeps the highest qualityScore record (oldest ID tie-breaker)
     * in each EXACT_DOMAIN / EXACT_EMAIL / EXACT_PHONE group. Never merges by similar names.
     */
    suspend fun removeExactDuplicates(): Int = withContext(Dispatchers.IO) {
        val all = queryBusinesses(limit = 5000, offset = 0).first
        val byId = all.associateBy { it.id }
        val groups = DataCleanerEngine.detectDuplicateGroups(all)
        val toDelete = linkedSetOf<Int>()

        for (group in groups) {
            val remaining = group.recordIds.filter { it !in toDelete }
            if (remaining.size < 2) continue
            val keeper = remaining.maxWithOrNull(
                compareBy<Int> { byId[it]?.qualityScore ?: 0 }
                    .thenBy { if (byId[it]?.businessEmail?.isNotBlank() == true) 1 else 0 }
                    .thenByDescending { it }
            ) ?: continue
            for (id in remaining) {
                if (id != keeper) toDelete.add(id)
            }
        }

        if (toDelete.isEmpty()) return@withContext 0
        val deleted = db().businessDao().deleteByIds(toDelete.toList())
        logInternal(
            db(),
            null,
            "INFO",
            "",
            "CLEANER",
            "Removed $deleted exact duplicate record(s) (strict domain/email/phone match)."
        )
        deleted
    }

    // ---- Export Center (Streams directly to SAF OutputStream) ----

    suspend fun exportToStream(
        outputStream: OutputStream,
        format: String,
        scope: String,
        selectedColumns: List<String>,
        scopeValue: String,
        selectedIds: List<Int>,
        displayFilename: String
    ): ExportResultInfo = withContext(Dispatchers.IO) {
        val records: List<BusinessRecord> = when (scope.uppercase()) {
            "SELECTED" -> {
                if (selectedIds.isEmpty()) emptyList()
                else queryBusinesses(selectedIds = selectedIds, limit = 5000).first
            }
            "BY_SOURCE" -> queryBusinesses(sourceFilter = scopeValue.ifBlank { "ALL" }, limit = 5000).first
            "BY_COUNTRY" -> queryBusinesses(countryFilter = scopeValue.ifBlank { "ALL" }, limit = 5000).first
            "BY_INDUSTRY" -> queryBusinesses(industryFilter = scopeValue.ifBlank { "ALL" }, limit = 5000).first
            "WITH_EMAIL" -> queryBusinesses(onlyWithEmail = true, limit = 5000).first
            "WITH_PHONE" -> queryBusinesses(onlyWithPhone = true, limit = 5000).first
            "VALIDATED_ONLY" -> queryBusinesses(onlyValidated = true, limit = 5000).first
            else -> queryBusinesses(limit = 5000).first
        }

        val info = ExportEngine.exportToStream(
            output = outputStream,
            records = records,
            format = format,
            selectedColumnKeys = selectedColumns
        )

        val now = utcNowIso()
        db().logAndHistoryDao().insertExport(
            ExportHistoryEntity(
                filename = displayFilename,
                format = info.format,
                scope = if (scopeValue.isNotBlank() && scope in setOf("BY_SOURCE", "BY_COUNTRY", "BY_INDUSTRY")) {
                    "$scope:$scopeValue"
                } else scope,
                recordCount = info.recordCount,
                columnCount = info.columnCount,
                fileSizeBytes = info.fileSizeBytes,
                createdAt = now
            )
        )
        logInternal(
            db(),
            null,
            "SUCCESS",
            "",
            "EXPORT",
            "Exported ${info.recordCount} record(s) (${info.columnCount} cols) to $displayFilename [${info.format}]."
        )
        info
    }

    // ---- History ----

    suspend fun getHistoryBundle(): HistoryBundle = withContext(Dispatchers.IO) {
        val database = db()
        val jobs = database.jobQueueDao().getRecentJobs(100).map {
            it.toDomain(database.jobQueueDao().countPendingForJob(it.id))
        }
        val logs = database.logAndHistoryDao().getRecentLogs(250).map { it.toDomain() }
        val exports = database.logAndHistoryDao().getExportHistory(100).map { it.toDomain() }
        HistoryBundle(jobs = jobs, logs = logs, exports = exports)
    }

    // ---- SQLite Backup / Restore / Reset ----

    suspend fun backupDatabaseToStream(outputStream: OutputStream) = withContext(Dispatchers.IO) {
        val database = db()
        database.checkpointWal()
        val dbFile = AppDatabase.databaseFile(appContext)
        require(dbFile.exists()) { "Local database file not found yet." }
        dbFile.inputStream().use { it.copyTo(outputStream) }
        outputStream.flush()
    }

    suspend fun restoreDatabaseFromFile(tempFile: File) = withContext(Dispatchers.IO) {
        AppDatabase.replaceWithBackup(appContext, tempFile)
    }

    suspend fun clearAllData() = withContext(Dispatchers.IO) {
        val database = db()
        database.withTransaction {
            database.emailValidationDao().deleteAll()
            database.businessDao().deleteAllContacts()
            database.businessDao().deleteAllSocials()
            database.businessDao().deleteAllBusinesses()
            database.jobQueueDao().deleteAllSubmittedUrls()
            database.jobQueueDao().deleteAllJobs()
            database.logAndHistoryDao().deleteAllLogs()
            database.logAndHistoryDao().deleteAllExports()
            database.logAndHistoryDao().deleteAllControls()
        }
    }

    // ---- Internal Helpers & Mappers ----

    private suspend fun refreshJobCountersInternal(database: AppDatabase, jobId: Int, now: String) {
        val q = database.jobQueueDao().getJobQueueCounts(jobId)
        val b = database.jobQueueDao().getJobBizCounts(jobId)
        database.jobQueueDao().updateJobCounters(
            jobId = jobId,
            total = q.total,
            processed = q.processed,
            ok = q.ok,
            partial = q.partial,
            restricted = q.restricted,
            failed = q.failed,
            bizCnt = b.bizCnt,
            emailCnt = b.emailCnt,
            phoneCnt = b.phoneCnt,
            updatedAt = now
        )
    }

    private suspend fun logInternal(
        database: AppDatabase,
        jobId: Int?,
        level: String,
        url: String,
        sourceType: String,
        message: String,
        createdAt: String = utcNowIso()
    ) {
        database.logAndHistoryDao().insertLog(
            ExtractionLogEntity(
                jobId = jobId,
                level = level,
                url = url,
                sourceType = sourceType,
                message = message,
                createdAt = createdAt
            )
        )
    }

    private fun CollectionJobEntity.toDomain(pending: Int) = ProcessingJob(
        id = id,
        jobName = jobName,
        status = status,
        totalUrls = totalUrls,
        processedUrls = processedUrls,
        successfulUrls = successfulUrls,
        partialUrls = partialUrls,
        restrictedUrls = restrictedUrls,
        failedUrls = failedUrls,
        pendingUrls = pending,
        businessesFound = businessesFound,
        emailsFound = emailsFound,
        phonesFound = phonesFound,
        concurrency = concurrency,
        createdAt = createdAt,
        completedAt = completedAt
    )

    private fun ExtractionLogEntity.toDomain() = ExtractionLogItem(
        id = id,
        jobId = jobId,
        level = level,
        url = url,
        sourceType = sourceType,
        message = message,
        createdAt = createdAt
    )

    private fun ExportHistoryEntity.toDomain() = ExportHistoryItem(
        id = id,
        filename = filename,
        format = format,
        scope = scope,
        recordCount = recordCount,
        columnCount = columnCount,
        fileSizeBytes = fileSizeBytes,
        createdAt = createdAt
    )

    private fun JoinedBusinessRow.toDomain() = BusinessRecord(
        id = id,
        businessName = businessName,
        companyName = companyName,
        firstName = firstName,
        lastName = lastName,
        jobTitle = jobTitle,
        businessEmail = businessEmail,
        generalEmail = generalEmail,
        phoneNumber = phoneNumber,
        internationalPhone = internationalPhone,
        website = website,
        businessCategory = businessCategory,
        industry = industry,
        businessDescription = businessDescription,
        fullAddress = fullAddress,
        city = city,
        state = state,
        postalCode = postalCode,
        country = country,
        facebookUrl = facebookUrl,
        linkedinUrl = linkedinUrl,
        instagramUrl = instagramUrl,
        twitterUrl = twitterUrl,
        youtubeUrl = youtubeUrl,
        googleMapsUrl = googleMapsUrl,
        sourceUrl = sourceUrl,
        sourceType = sourceType,
        adapterUsed = adapterUsed,
        emailStatus = emailStatus,
        extractionStatus = extractionStatus,
        statusMessage = statusMessage,
        qualityScore = qualityScore,
        provenanceJson = provenanceJson,
        extractionTimestamp = extractionTimestamp
    )

    private fun EmailJoinedRow.toDomain(): EmailValidationItem {
        val mxList = runCatching {
            val arr = JSONArray(mxRecordsJson)
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
        return EmailValidationItem(
            id = id,
            businessName = businessName,
            email = email,
            domain = domain,
            isBusinessDomain = isBusinessDomain,
            status = status,
            syntaxValid = syntaxValid,
            domainValid = domainValid,
            mxAvailable = mxAvailable,
            mxRecords = mxList,
            sourceUrl = sourceUrl,
            details = details,
            checkedAt = checkedAt
        )
    }

    companion object {
        private const val KEY_QUEUE_STATE = "queue_state"
        private const val KEY_ACTIVE_JOB_ID = "active_job_id"
    }
}
