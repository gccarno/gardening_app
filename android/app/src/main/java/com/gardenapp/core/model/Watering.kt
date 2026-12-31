package com.gardenapp.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class WaterBedResponse(val undo: WateringUndo? = null)

/** Comes back from watering a bed, and is sent as is to reverse it. */
@Serializable
data class WateringUndo(
    val date: String,
    @SerialName("event_id") val eventId: Int? = null,
    val plants: List<WateredPlant> = emptyList(),
    /** Not sent yet, so undoing it only means not sending it. */
    @Transient val queued: Boolean = false,
)

@Serializable
data class WateredPlant(
    val id: Int,
    @SerialName("last_watered") val lastWatered: String? = null,
    @SerialName("plant_last_watered") val plantLastWatered: String? = null,
)

@Serializable
data class WateringStatus(
    @SerialName("has_weather_data") val hasWeatherData: Boolean = false,
    val beds: List<BedWatering> = emptyList(),
)

/** The watering engine's advice for one bed. */
@Serializable
data class BedWatering(
    @SerialName("bed_id") val bedId: Int,
    @SerialName("bed_name") val bedName: String,
    val label: String,
    val recommendation: String = "",
) {
    val needsWater: Boolean get() = label == "water_today" || label == "urgent"
}
