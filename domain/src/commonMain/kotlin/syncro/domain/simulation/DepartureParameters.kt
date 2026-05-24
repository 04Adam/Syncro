package syncro.domain.simulation

import kotlinx.serialization.Serializable

@Serializable
data class DepartureParameters(
    val departureProbabilityPerBuilding: Float,
)
