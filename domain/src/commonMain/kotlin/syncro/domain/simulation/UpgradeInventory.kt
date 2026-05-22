package syncro.domain.simulation

import syncro.domain.city.EdgeId
import syncro.domain.city.IntersectionId
import syncro.domain.traffic.SignalTier

sealed interface GlobalUpgrade {
    data object PatientDrivers : GlobalUpgrade
    data object AccidentCleaning : GlobalUpgrade
}

sealed interface IntersectionUpgrade {
    data class SensorTierUpgrade(val newTier: SignalTier) : IntersectionUpgrade
    data object PhaseSkipAutomation : IntersectionUpgrade
    data object PriorityModeAutomation : IntersectionUpgrade
}

sealed interface RoadUpgrade {
    // TODO: define advancement-rate semantics (cells/tick) when NS model parameters are tuned
    data class EdgeUpgrade(val edgeId: EdgeId) : RoadUpgrade
}

data class UpgradeInventory(
    val currency: Float,
    val ownedGlobalUpgrades: Set<GlobalUpgrade>,
    val intersectionUpgrades: Map<IntersectionId, Set<IntersectionUpgrade>>,
    val roadUpgrades: Set<RoadUpgrade>,
)
