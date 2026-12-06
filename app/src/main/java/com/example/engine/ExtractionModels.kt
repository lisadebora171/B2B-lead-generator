package com.example.engine

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val ISO_FMT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

fun utcNowIso(): String = ISO_FMT.format(Instant.now())

data class FieldProvenance(
    val sourceUrl: String,
    val extractionTimestamp: String = utcNowIso(),
    val extractionMethod: String = "html_parse",
    val verificationStatus: String = "Extracted"
)

data class ExtractionDraft(
    val sourceUrl: String,
    val normalizedUrl: String = sourceUrl,
    val sourceType: String = "WEBSITE",
    val adapterUsed: String = "",
    var extractionStatus: String = "FAILED", // SUCCESS, PARTIAL, RESTRICTED_OR_UNAVAILABLE, FAILED
    var statusMessage: String = "",
    var httpStatus: Int = 0,
    var pagesInspected: Int = 0,

    // Business Info
    var businessName: String = "",
    var companyName: String = "",
    var businessCategory: String = "",
    var industry: String = "",
    var businessDescription: String = "",
    var companyOverview: String = "",
    var headquarters: String = "",
    var country: String = "",
    var state: String = "",
    var city: String = "",
    var fullAddress: String = "",
    var postalCode: String = "",
    var website: String = "",
    var googleMapsUrl: String = "",
    var latitude: Double? = null,
    var longitude: Double? = null,
    var rating: Double? = null,

    // Contact Info
    var officialEmail: String = "",
    var generalEmail: String = "",
    var allEmails: List<String> = emptyList(),
    var publicPhone: String = "",
    var internationalPhone: String = "",
    var allPhones: List<String> = emptyList(),
    var contactPageUrl: String = "",
    var contactFormUrl: String = "",

    // Social Info
    var facebookUrl: String = "",
    var linkedinUrl: String = "",
    var instagramUrl: String = "",
    var twitterUrl: String = "",
    var youtubeUrl: String = "",

    // Decision Maker Info (only publicly published, never invented)
    var firstName: String = "",
    var lastName: String = "",
    var jobTitle: String = "",
    var professionalPosition: String = "",
    var companyAssociation: String = "",
    var profileUrl: String = "",

    var emailStatus: String = "Unknown",
    val extractionTimestamp: String = utcNowIso(),
    val provenance: MutableMap<String, FieldProvenance> = linkedMapOf()
) {
    fun recordProvenance(
        field: String,
        url: String,
        method: String = "html_parse",
        status: String = "Extracted"
    ) {
        if (!provenance.containsKey(field)) {
            provenance[field] = FieldProvenance(
                sourceUrl = url,
                extractionTimestamp = utcNowIso(),
                extractionMethod = method,
                verificationStatus = status
            )
        }
    }

    fun provenanceToJson(): String {
        val root = JSONObject()
        provenance.forEach { (field, p) ->
            root.put(
                field,
                JSONObject().apply {
                    put("source_url", p.sourceUrl)
                    put("extraction_timestamp", p.extractionTimestamp)
                    put("extraction_method", p.extractionMethod)
                    put("verification_status", p.verificationStatus)
                }
            )
        }
        return root.toString()
    }
}

interface SourceAdapter {
    val name: String
    fun extract(
        url: String,
        sourceType: String,
        timeoutSec: Int = 15,
        retries: Int = 1,
        respectRobots: Boolean = true
    ): ExtractionDraft
}
