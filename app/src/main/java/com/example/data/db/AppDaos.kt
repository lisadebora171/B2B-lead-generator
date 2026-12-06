package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

data class JoinedBusinessRow(
    val id: Int,
    val businessName: String,
    val companyName: String,
    val firstName: String,
    val lastName: String,
    val jobTitle: String,
    val businessEmail: String,
    val generalEmail: String,
    val phoneNumber: String,
    val internationalPhone: String,
    val website: String,
    val businessCategory: String,
    val industry: String,
    val businessDescription: String,
    val fullAddress: String,
    val city: String,
    val state: String,
    val postalCode: String,
    val country: String,
    val facebookUrl: String,
    val linkedinUrl: String,
    val instagramUrl: String,
    val twitterUrl: String,
    val youtubeUrl: String,
    val googleMapsUrl: String,
    val sourceUrl: String,
    val sourceType: String,
    val adapterUsed: String,
    val emailStatus: String,
    val extractionStatus: String,
    val statusMessage: String,
    val qualityScore: Int,
    val provenanceJson: String,
    val extractionTimestamp: String
)

data class SourceCountRow(
    val sourceType: String,
    val cnt: Int
)

data class StatusCountRow(
    val status: String,
    val cnt: Int
)

data class EmailJoinedRow(
    val id: Int,
    val businessName: String,
    val email: String,
    val domain: String,
    val isBusinessDomain: Boolean,
    val status: String,
    val syntaxValid: Boolean,
    val domainValid: Boolean,
    val mxAvailable: Boolean,
    val mxRecordsJson: String,
    val sourceUrl: String,
    val details: String,
    val checkedAt: String
)

data class JobQueueCounts(
    val total: Int,
    val processed: Int,
    val ok: Int,
    val partial: Int,
    val restricted: Int,
    val failed: Int
)

data class JobBizCounts(
    val bizCnt: Int,
    val emailCnt: Int,
    val phoneCnt: Int
)

@Dao
interface JobQueueDao {
    @Insert
    suspend fun insertJob(job: CollectionJobEntity): Long

    @Insert
    suspend fun insertSubmittedUrls(urls: List<SubmittedUrlEntity>)

    @Query("SELECT * FROM collection_jobs WHERE id = :id LIMIT 1")
    suspend fun getJobById(id: Int): CollectionJobEntity?

    @Query("SELECT * FROM collection_jobs ORDER BY id DESC LIMIT 1")
    suspend fun getLatestJob(): CollectionJobEntity?

    @Query("SELECT * FROM collection_jobs ORDER BY id DESC LIMIT :limit")
    suspend fun getRecentJobs(limit: Int = 100): List<CollectionJobEntity>

    @Query("SELECT * FROM collection_jobs ORDER BY id DESC LIMIT 5")
    fun observeRecentJobs(): Flow<List<CollectionJobEntity>>

    @Query("UPDATE collection_jobs SET status = :status, updatedAt = :updatedAt WHERE id = :jobId")
    suspend fun updateJobStatus(jobId: Int, status: String, updatedAt: String)

    @Query("UPDATE collection_jobs SET status = :status, updatedAt = :updatedAt, completedAt = :completedAt WHERE id = :jobId")
    suspend fun completeJob(jobId: Int, status: String, updatedAt: String, completedAt: String)

    @Query("SELECT * FROM submitted_urls WHERE jobId = :jobId AND queueStatus = 'PENDING' ORDER BY id ASC LIMIT 1")
    suspend fun peekNextPending(jobId: Int): SubmittedUrlEntity?

    @Query("UPDATE submitted_urls SET queueStatus = 'PROCESSING' WHERE id = :id AND queueStatus = 'PENDING'")
    suspend fun markProcessing(id: Int): Int

    @Transaction
    suspend fun claimNextPendingUrl(jobId: Int): SubmittedUrlEntity? {
        val next = peekNextPending(jobId) ?: return null
        val updated = markProcessing(next.id)
        return if (updated > 0) next else null
    }

    @Query("UPDATE submitted_urls SET queueStatus = 'PENDING' WHERE queueStatus = 'PROCESSING'")
    suspend fun recoverStuckProcessingUrls()

    @Query("UPDATE submitted_urls SET queueStatus = :status, httpStatus = :httpStatus, errorMessage = :error, processedAt = :processedAt WHERE id = :id")
    suspend fun markUrlFinished(id: Int, status: String, httpStatus: Int, error: String, processedAt: String)

    @Query("SELECT COUNT(*) FROM submitted_urls WHERE jobId = :jobId AND queueStatus IN ('PENDING', 'PROCESSING')")
    suspend fun countPendingForJob(jobId: Int): Int

    @Query("SELECT COUNT(*) FROM submitted_urls WHERE queueStatus IN ('PENDING', 'PROCESSING')")
    suspend fun countAllPending(): Int

    @Query("SELECT COUNT(*) FROM submitted_urls")
    suspend fun countAllSubmitted(): Int

    @Query("SELECT COUNT(*) FROM submitted_urls WHERE queueStatus IN ('SUCCESS', 'PARTIAL')")
    suspend fun countAllSuccessful(): Int

    @Query("SELECT COUNT(*) FROM submitted_urls WHERE queueStatus = 'FAILED'")
    suspend fun countAllFailed(): Int

    @Query("SELECT COUNT(*) FROM collection_jobs")
    suspend fun countAllJobs(): Int

    @Query(
        """
        SELECT
            COUNT(*) AS total,
            COALESCE(SUM(CASE WHEN queueStatus IN ('SUCCESS','PARTIAL','RESTRICTED_OR_UNAVAILABLE','FAILED','SKIPPED') THEN 1 ELSE 0 END), 0) AS processed,
            COALESCE(SUM(CASE WHEN queueStatus = 'SUCCESS' THEN 1 ELSE 0 END), 0) AS ok,
            COALESCE(SUM(CASE WHEN queueStatus = 'PARTIAL' THEN 1 ELSE 0 END), 0) AS partial,
            COALESCE(SUM(CASE WHEN queueStatus = 'RESTRICTED_OR_UNAVAILABLE' THEN 1 ELSE 0 END), 0) AS restricted,
            COALESCE(SUM(CASE WHEN queueStatus = 'FAILED' THEN 1 ELSE 0 END), 0) AS failed
        FROM submitted_urls WHERE jobId = :jobId
        """
    )
    suspend fun getJobQueueCounts(jobId: Int): JobQueueCounts

    @Query(
        """
        SELECT
            COUNT(b.id) AS bizCnt,
            COALESCE(SUM(CASE WHEN COALESCE(c.officialEmail,'') != '' THEN 1 ELSE 0 END), 0) AS emailCnt,
            COALESCE(SUM(CASE WHEN COALESCE(c.publicPhone,'') != '' THEN 1 ELSE 0 END), 0) AS phoneCnt
        FROM businesses b
        LEFT JOIN business_contacts c ON c.businessId = b.id
        WHERE b.jobId = :jobId
        """
    )
    suspend fun getJobBizCounts(jobId: Int): JobBizCounts

    @Query(
        """
        UPDATE collection_jobs SET
            totalUrls = :total, processedUrls = :processed, successfulUrls = :ok,
            partialUrls = :partial, restrictedUrls = :restricted, failedUrls = :failed,
            businessesFound = :bizCnt, emailsFound = :emailCnt, phonesFound = :phoneCnt,
            updatedAt = :updatedAt
        WHERE id = :jobId
        """
    )
    suspend fun updateJobCounters(
        jobId: Int,
        total: Int,
        processed: Int,
        ok: Int,
        partial: Int,
        restricted: Int,
        failed: Int,
        bizCnt: Int,
        emailCnt: Int,
        phoneCnt: Int,
        updatedAt: String
    )

    @Query("UPDATE submitted_urls SET queueStatus = 'PENDING', retryCount = retryCount + 1, errorMessage = '' WHERE jobId = :jobId AND queueStatus IN ('FAILED', 'SKIPPED')")
    suspend fun requeueFailedUrls(jobId: Int): Int

    @Query("DELETE FROM submitted_urls WHERE jobId = :jobId AND queueStatus IN ('PENDING', 'PROCESSING')")
    suspend fun clearPendingForJob(jobId: Int): Int

    @Query("DELETE FROM submitted_urls WHERE queueStatus IN ('PENDING', 'PROCESSING')")
    suspend fun clearAllPending(): Int

    @Query("DELETE FROM submitted_urls")
    suspend fun deleteAllSubmittedUrls()

    @Query("DELETE FROM collection_jobs")
    suspend fun deleteAllJobs()
}

@Dao
interface BusinessDao {
    @Query("SELECT id FROM businesses WHERE sourceUrl = :sourceUrl LIMIT 1")
    suspend fun findIdBySourceUrl(sourceUrl: String): Int?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBusiness(entity: BusinessEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContact(entity: BusinessContactEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSocial(entity: SocialProfileEntity)

    @Query("SELECT COUNT(*) FROM businesses")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM businesses WHERE extractionStatus = 'PARTIAL'")
    suspend fun countPartial(): Int

    @Query("SELECT COUNT(*) FROM businesses WHERE extractionStatus = 'RESTRICTED_OR_UNAVAILABLE'")
    suspend fun countRestricted(): Int

    @Query("SELECT COUNT(*) FROM business_contacts WHERE TRIM(officialEmail) != ''")
    suspend fun countWithEmail(): Int

    @Query("SELECT COUNT(*) FROM business_contacts WHERE TRIM(publicPhone) != ''")
    suspend fun countWithPhone(): Int

    @Query("SELECT COALESCE(AVG(qualityScore), 0) FROM businesses")
    suspend fun averageQualityScore(): Double

    @Query("SELECT sourceType, COUNT(*) AS cnt FROM businesses GROUP BY sourceType")
    suspend fun countBySource(): List<SourceCountRow>

    @Query("SELECT DISTINCT country FROM businesses WHERE TRIM(country) != '' ORDER BY country ASC")
    suspend fun distinctCountries(): List<String>

    @Query("SELECT DISTINCT industry FROM businesses WHERE TRIM(industry) != '' ORDER BY industry ASC")
    suspend fun distinctIndustries(): List<String>

    @RawQuery
    suspend fun queryBusinessesRaw(query: SupportSQLiteQuery): List<JoinedBusinessRow>

    @RawQuery
    suspend fun countBusinessesRaw(query: SupportSQLiteQuery): Int

    @Query("SELECT * FROM businesses WHERE id = :id LIMIT 1")
    suspend fun getEntityById(id: Int): BusinessEntity?

    @Query("SELECT * FROM business_contacts WHERE businessId = :businessId LIMIT 1")
    suspend fun getContactByBusinessId(businessId: Int): BusinessContactEntity?

    @Query("SELECT * FROM social_profiles WHERE businessId = :businessId LIMIT 1")
    suspend fun getSocialByBusinessId(businessId: Int): SocialProfileEntity?

    @Query("UPDATE businesses SET qualityScore = :score, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateQualityScore(id: Int, score: Int, updatedAt: String)

    @Query("SELECT businessId FROM business_contacts WHERE officialEmail = :email")
    suspend fun findBusinessIdsByEmail(email: String): List<Int>

    @Query("DELETE FROM businesses WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Int>): Int

    @Query("DELETE FROM businesses")
    suspend fun deleteAllBusinesses()

    @Query("DELETE FROM business_contacts")
    suspend fun deleteAllContacts()

    @Query("DELETE FROM social_profiles")
    suspend fun deleteAllSocials()
}

@Dao
interface EmailValidationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: EmailValidationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EmailValidationEntity)

    @Query("SELECT * FROM email_validations WHERE email = :email LIMIT 1")
    suspend fun getByEmail(email: String): EmailValidationEntity?

    @Query(
        """
        SELECT
            ev.id, COALESCE(b.businessName, '') AS businessName,
            ev.email, ev.domain, ev.isBusinessDomain, ev.status,
            ev.syntaxValid, ev.domainValid, ev.mxAvailable,
            ev.mxRecordsJson, ev.sourceUrl, ev.details, ev.checkedAt
        FROM email_validations ev
        LEFT JOIN businesses b ON b.id = ev.businessId
        WHERE (:statusFilter = 'ALL' OR ev.status = :statusFilter)
          AND (:search = '' OR LOWER(ev.email) LIKE '%' || LOWER(:search) || '%'
               OR LOWER(ev.domain) LIKE '%' || LOWER(:search) || '%'
               OR LOWER(ev.sourceUrl) LIKE '%' || LOWER(:search) || '%')
        ORDER BY ev.id DESC
        LIMIT 500
        """
    )
    suspend fun queryEmails(statusFilter: String, search: String): List<EmailJoinedRow>

    @Query("SELECT status, COUNT(*) AS cnt FROM email_validations GROUP BY status")
    suspend fun countByStatus(): List<StatusCountRow>

    @Query("SELECT COUNT(*) FROM email_validations")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM email_validations WHERE status = 'MX Available'")
    suspend fun countMxAvailable(): Int

    @Query("DELETE FROM email_validations")
    suspend fun deleteAll()
}

@Dao
interface LogAndHistoryDao {
    @Insert
    suspend fun insertLog(log: ExtractionLogEntity)

    @Query("DELETE FROM extraction_logs WHERE id NOT IN (SELECT id FROM extraction_logs ORDER BY id DESC LIMIT 1500)")
    suspend fun trimOldLogs()

    @Query("SELECT * FROM extraction_logs WHERE jobId = :jobId ORDER BY id DESC LIMIT :limit")
    suspend fun getLogsForJob(jobId: Int, limit: Int = 80): List<ExtractionLogEntity>

    @Query("SELECT * FROM extraction_logs ORDER BY id DESC LIMIT :limit")
    suspend fun getRecentLogs(limit: Int = 250): List<ExtractionLogEntity>

    @Insert
    suspend fun insertExport(export: ExportHistoryEntity)

    @Query("SELECT * FROM export_history ORDER BY id DESC LIMIT :limit")
    suspend fun getExportHistory(limit: Int = 100): List<ExportHistoryEntity>

    @Query("SELECT COUNT(*) FROM export_history")
    suspend fun countExports(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setControl(control: AppControlEntity)

    @Query("SELECT value FROM app_control WHERE key = :key LIMIT 1")
    suspend fun getControl(key: String): String?

    @Query("DELETE FROM extraction_logs")
    suspend fun deleteAllLogs()

    @Query("DELETE FROM export_history")
    suspend fun deleteAllExports()

    @Query("DELETE FROM app_control")
    suspend fun deleteAllControls()
}
