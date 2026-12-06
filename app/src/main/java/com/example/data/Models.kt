package com.example.data

enum class AppDestination(val route: String, val label: String) {
    DASHBOARD("dashboard", "Dashboard"),
    COLLECTOR("collector", "Bulk URL Collector"),
    EXTRACTION("extraction", "Data Extraction"),
    BUSINESSES("businesses", "Collected Businesses"),
    EMAIL_VALIDATION("email_validation", "Email Validation"),
    DATA_CLEANING("data_cleaning", "Data Cleaning"),
    EXPORT("export", "Export Center"),
    HISTORY("history", "Processing History"),
    SETTINGS("settings", "Settings"),
    ABOUT("about", "About")
}

enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "System"),
    DARK("dark", "Dark"),
    LIGHT("light", "Light");

    companion object {
        fun fromKey(key: String): ThemeMode = entries.firstOrNull { it.key == key } ?: DARK
    }
}

data class EngineSettings(
    val maxUrls: Int = 500,
    val concurrency: Int = 3,
    val timeoutSec: Int = 15,
    val retryAttempts: Int = 1,
    val delayMs: Int = 300,
    val autoValidateEmail: Boolean = true,
    val autoRemoveDuplicates: Boolean = false,
    val strictDuplicateDetection: Boolean = true,
    val respectRobotsTxt: Boolean = true,
    val defaultExportFormat: String = "XLSX",
    val themeMode: ThemeMode = ThemeMode.DARK
)

data class ClassifiedUrlItem(
    val rawUrl: String,
    val normalizedUrl: String,
    val domain: String,
    val sourceType: String,
    val adapterName: String,
    val isValid: Boolean,
    val isDuplicate: Boolean,
    val errorReason: String
)

data class UrlStats(
    val total: Int = 0,
    val valid: Int = 0,
    val invalid: Int = 0,
    val duplicate: Int = 0,
    val website: Int = 0,
    val facebookPage: Int = 0,
    val facebookProfile: Int = 0,
    val linkedinCompany: Int = 0,
    val linkedinProfile: Int = 0,
    val googleMaps: Int = 0,
    val directory: Int = 0,
    val other: Int = 0
) {
    val facebook: Int get() = facebookPage + facebookProfile
    val linkedin: Int get() = linkedinCompany + linkedinProfile
}

data class UrlAnalysisResult(
    val items: List<ClassifiedUrlItem> = emptyList(),
    val stats: UrlStats = UrlStats(),
    val truncated: Boolean = false
)

data class ProcessingJob(
    val id: Int = 0,
    val jobName: String = "",
    val status: String = "IDLE",
    val totalUrls: Int = 0,
    val processedUrls: Int = 0,
    val successfulUrls: Int = 0,
    val partialUrls: Int = 0,
    val restrictedUrls: Int = 0,
    val failedUrls: Int = 0,
    val pendingUrls: Int = 0,
    val businessesFound: Int = 0,
    val emailsFound: Int = 0,
    val phonesFound: Int = 0,
    val concurrency: Int = 3,
    val createdAt: String = "",
    val completedAt: String = ""
) {
    val progressFraction: Float
        get() = if (totalUrls <= 0) 0f else (processedUrls.toFloat() / totalUrls.toFloat()).coerceIn(0f, 1f)
}

data class ExtractionLogItem(
    val id: Int,
    val jobId: Int?,
    val level: String,
    val url: String,
    val sourceType: String,
    val message: String,
    val createdAt: String
)

data class ExportHistoryItem(
    val id: Int,
    val filename: String,
    val format: String,
    val scope: String,
    val recordCount: Int,
    val columnCount: Int,
    val fileSizeBytes: Long,
    val createdAt: String
)

data class DashboardSummary(
    val totalBusinesses: Int = 0,
    val totalUrlsSubmitted: Int = 0,
    val successfulUrls: Int = 0,
    val failedUrls: Int = 0,
    val partialBusinesses: Int = 0,
    val restrictedSources: Int = 0,
    val totalEmails: Int = 0,
    val mxAvailableEmails: Int = 0,
    val totalPhones: Int = 0,
    val duplicateRecords: Int = 0,
    val avgQualityScore: Int = 0,
    val totalJobs: Int = 0,
    val totalExports: Int = 0,
    val pendingUrls: Int = 0,
    val bySource: Map<String, Int> = emptyMap(),
    val recentJobs: List<ProcessingJob> = emptyList(),
    val latestBusinesses: List<BusinessRecord> = emptyList(),
    val recentExports: List<ExportHistoryItem> = emptyList(),
    val dbSizeBytes: Long = 0L
)

data class ExtractionStatusBundle(
    val hasJob: Boolean = false,
    val job: ProcessingJob? = null,
    val queueState: String = "IDLE",
    val logs: List<ExtractionLogItem> = emptyList()
)

data class BusinessRecord(
    val id: Int,
    val businessName: String,
    val companyName: String = "",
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
    val provenanceJson: String = "{}",
    val extractionTimestamp: String
) {
    fun valueForColumn(key: String): String {
        val raw = when (key) {
            "business_name" -> businessName
            "first_name" -> firstName
            "last_name" -> lastName
            "job_title" -> jobTitle
            "business_email" -> businessEmail
            "phone_number" -> phoneNumber
            "website" -> website
            "business_category" -> businessCategory
            "industry" -> industry
            "full_address" -> fullAddress
            "city" -> city
            "state" -> state
            "country" -> country
            "facebook_url" -> facebookUrl
            "linkedin_url" -> linkedinUrl
            "instagram_url" -> instagramUrl
            "google_maps_url" -> googleMapsUrl
            "source_url" -> sourceUrl
            "email_status" -> emailStatus
            "extraction_status" -> extractionStatus
            else -> ""
        }
        return raw.trim().ifEmpty { "N/A" }
    }
}

data class TableColumnDef(
    val key: String,
    val label: String,
    val widthDp: Int,
    val sortable: Boolean = true
)

val ALL_TABLE_COLUMNS: List<TableColumnDef> = listOf(
    TableColumnDef("business_name", "Business Name", 180),
    TableColumnDef("first_name", "First Name", 115),
    TableColumnDef("last_name", "Last Name", 115),
    TableColumnDef("job_title", "Job Title", 150),
    TableColumnDef("business_email", "Business Email", 215),
    TableColumnDef("phone_number", "Phone Number", 150),
    TableColumnDef("website", "Website", 190),
    TableColumnDef("business_category", "Category", 145),
    TableColumnDef("industry", "Industry", 170),
    TableColumnDef("full_address", "Full Address", 230, sortable = false),
    TableColumnDef("city", "City", 115),
    TableColumnDef("state", "State", 100),
    TableColumnDef("country", "Country", 115),
    TableColumnDef("facebook_url", "Facebook URL", 185, sortable = false),
    TableColumnDef("linkedin_url", "LinkedIn URL", 185, sortable = false),
    TableColumnDef("instagram_url", "Instagram URL", 185, sortable = false),
    TableColumnDef("google_maps_url", "Google Maps URL", 185, sortable = false),
    TableColumnDef("source_url", "Source URL", 215, sortable = false),
    TableColumnDef("email_status", "Email Status", 130),
    TableColumnDef("extraction_status", "Status", 165)
)

data class EmailValidationItem(
    val id: Int,
    val businessName: String,
    val email: String,
    val domain: String,
    val isBusinessDomain: Boolean,
    val status: String,
    val syntaxValid: Boolean,
    val domainValid: Boolean,
    val mxAvailable: Boolean,
    val mxRecords: List<String>,
    val sourceUrl: String,
    val details: String,
    val checkedAt: String
)

data class EmailValidationBundle(
    val items: List<EmailValidationItem> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val total: Int = 0
)

data class DuplicateGroup(
    val matchType: String,
    val matchKey: String,
    val recordIds: List<Int>,
    val businessNames: List<String>,
    val sourceUrls: List<String>
)

data class CleaningSummary(
    val totalRecords: Int = 0,
    val avgQualityScore: Int = 0,
    val highQualityCount: Int = 0,
    val mediumQualityCount: Int = 0,
    val lowQualityCount: Int = 0,
    val missingEmail: Int = 0,
    val missingPhone: Int = 0,
    val missingAddress: Int = 0,
    val missingIndustry: Int = 0,
    val missingName: Int = 0,
    val invalidEmails: Int = 0,
    val duplicateEmailCount: Int = 0
)

data class CleaningReport(
    val summary: CleaningSummary = CleaningSummary(),
    val duplicateGroups: List<DuplicateGroup> = emptyList(),
    val normalizedCount: Int = 0
)

data class HistoryBundle(
    val jobs: List<ProcessingJob> = emptyList(),
    val logs: List<ExtractionLogItem> = emptyList(),
    val exports: List<ExportHistoryItem> = emptyList()
)

data class ExportResultInfo(
    val format: String,
    val recordCount: Int,
    val columnCount: Int,
    val fileSizeBytes: Long
)

fun formatByteSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format("%.2f MB", mb)
}
