package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "collection_jobs")
data class CollectionJobEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val jobName: String,
    val status: String = "PENDING", // PENDING, RUNNING, PAUSED, COMPLETED, STOPPED, FAILED
    val totalUrls: Int = 0,
    val processedUrls: Int = 0,
    val successfulUrls: Int = 0,
    val partialUrls: Int = 0,
    val restrictedUrls: Int = 0,
    val failedUrls: Int = 0,
    val businessesFound: Int = 0,
    val emailsFound: Int = 0,
    val phonesFound: Int = 0,
    val concurrency: Int = 3,
    val createdAt: String,
    val updatedAt: String,
    val completedAt: String = ""
)

@Entity(
    tableName = "submitted_urls",
    foreignKeys = [
        ForeignKey(
            entity = CollectionJobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["jobId", "queueStatus"]),
        Index(value = ["normalizedUrl"])
    ]
)
data class SubmittedUrlEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val jobId: Int,
    val rawUrl: String,
    val normalizedUrl: String,
    val domain: String = "",
    val sourceType: String,
    val adapterName: String,
    val queueStatus: String = "PENDING", // PENDING, PROCESSING, SUCCESS, PARTIAL, RESTRICTED_OR_UNAVAILABLE, FAILED, SKIPPED
    val httpStatus: Int = 0,
    val errorMessage: String = "",
    val retryCount: Int = 0,
    val createdAt: String,
    val processedAt: String = ""
)

@Entity(
    tableName = "businesses",
    foreignKeys = [
        ForeignKey(
            entity = CollectionJobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = SubmittedUrlEntity::class,
            parentColumns = ["id"],
            childColumns = ["submittedUrlId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["sourceUrl"], unique = true),
        Index(value = ["jobId"]),
        Index(value = ["submittedUrlId"]),
        Index(value = ["sourceType"]),
        Index(value = ["country"]),
        Index(value = ["industry"]),
        Index(value = ["extractionStatus"])
    ]
)
data class BusinessEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val jobId: Int? = null,
    val submittedUrlId: Int? = null,
    val businessName: String = "",
    val companyName: String = "",
    val firstName: String = "",
    val lastName: String = "",
    val jobTitle: String = "",
    val professionalPosition: String = "",
    val companyAssociation: String = "",
    val profileUrl: String = "",
    val businessCategory: String = "",
    val industry: String = "",
    val businessDescription: String = "",
    val companyOverview: String = "",
    val headquarters: String = "",
    val fullAddress: String = "",
    val city: String = "",
    val state: String = "",
    val postalCode: String = "",
    val country: String = "",
    val website: String = "",
    val googleMapsUrl: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val rating: Double? = null,
    val sourceUrl: String,
    val sourceType: String = "WEBSITE",
    val adapterUsed: String = "",
    val extractionStatus: String = "SUCCESS",
    val statusMessage: String = "",
    val qualityScore: Int = 0,
    val provenanceJson: String = "{}",
    val extractionTimestamp: String,
    val updatedAt: String
)

@Entity(
    tableName = "business_contacts",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["businessId"], unique = true),
        Index(value = ["officialEmail"])
    ]
)
data class BusinessContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val businessId: Int,
    val officialEmail: String = "",
    val generalEmail: String = "",
    val allEmailsJson: String = "[]",
    val publicPhone: String = "",
    val internationalPhone: String = "",
    val allPhonesJson: String = "[]",
    val contactPageUrl: String = "",
    val contactFormUrl: String = "",
    val updatedAt: String
)

@Entity(
    tableName = "social_profiles",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["businessId"], unique = true)]
)
data class SocialProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val businessId: Int,
    val facebookUrl: String = "",
    val linkedinUrl: String = "",
    val instagramUrl: String = "",
    val twitterUrl: String = "",
    val youtubeUrl: String = "",
    val updatedAt: String
)

@Entity(
    tableName = "email_validations",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["email"], unique = true),
        Index(value = ["businessId"]),
        Index(value = ["status"])
    ]
)
data class EmailValidationEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val businessId: Int? = null,
    val email: String,
    val domain: String = "",
    val isBusinessDomain: Boolean = false,
    val status: String = "Extracted", // Extracted, Syntax Valid, Domain Valid, MX Available, Unknown, Invalid
    val syntaxValid: Boolean = false,
    val domainValid: Boolean = false,
    val mxAvailable: Boolean = false,
    val mxRecordsJson: String = "[]",
    val sourceUrl: String = "",
    val details: String = "",
    val checkedAt: String
)

@Entity(
    tableName = "extraction_logs",
    indices = [
        Index(value = ["createdAt"]),
        Index(value = ["jobId"])
    ]
)
data class ExtractionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val jobId: Int? = null,
    val level: String = "INFO", // INFO, SUCCESS, WARN, ERROR
    val url: String = "",
    val sourceType: String = "",
    val message: String,
    val createdAt: String
)

@Entity(tableName = "export_history")
data class ExportHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val filename: String,
    val format: String,
    val scope: String,
    val recordCount: Int = 0,
    val columnCount: Int = 0,
    val fileSizeBytes: Long = 0L,
    val createdAt: String
)

@Entity(tableName = "app_control")
data class AppControlEntity(
    @PrimaryKey val key: String,
    val value: String
)
