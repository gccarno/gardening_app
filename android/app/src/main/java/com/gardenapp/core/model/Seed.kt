package com.gardenapp.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A packet of seeds the person has. */
@Serializable
data class Seed(
    val id: Int,
    val name: String,
    @SerialName("library_id") val libraryId: Int? = null,
    val variety: String? = null,
    val amount: String = "plenty",
    @SerialName("packet_year") val packetYear: Int? = null,
    val notes: String? = null,
    // From the packet; the plant library's are used when both are missing.
    @SerialName("sow_indoor_weeks") val sowIndoorWeeks: Int? = null,
    @SerialName("direct_sow_offset") val directSowOffset: Int? = null,
    val photo: String? = null,
    /** The photo, or else the plant library's picture. */
    @SerialName("image_filename") val imageFilename: String? = null,
    val sowing: Sowing? = null,
)

@Serializable
data class Sowing(val date: String, val where: String)

@Serializable
data class SeedList(
    @SerialName("has_frost_date") val hasFrostDate: Boolean,
    val seeds: List<Seed>,
)

@Serializable
data class SeedAdded(
    @SerialName("plant_name") val plantName: String,
    @SerialName("due_date") val dueDate: String? = null,
)
