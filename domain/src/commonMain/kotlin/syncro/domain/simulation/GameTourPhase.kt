package syncro.domain.simulation

sealed class GameTourPhase {
    data class DaySimulation(val dayPhase: DayPhase) : GameTourPhase()
    data object NightGeneration : GameTourPhase()
    data object NightUpgrade : GameTourPhase()
}
