package syncro

import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger

object StderrGameLogger : GameLogger {
    private const val RST = "[0m"
    private const val BOLD = "[1m"
    private const val DIM = "[2m"
    private const val RED = "[31m"
    private const val GREEN = "[32m"
    private const val YELLOW = "[33m"
    private const val MAGENTA = "[35m"
    private const val CYAN = "[36m"
    private const val BRED = "[91m"
    private const val BCYAN = "[96m"
    private const val BMAG = "[95m"

    private fun vehicle(id: Any) = "$DIM#$id$RST"
    private fun building(id: Any) = "$CYAN$id$RST"
    private fun phase(p: Any) = "$DIM[$p]$RST"

    override fun log(event: GameLogEvent) {
        val line = when (event) {
            is GameLogEvent.DestinationSelected ->
                return

            is GameLogEvent.DestinationSelectionFailed ->
                "${RED}${BOLD}DEST ✗$RST  ${vehicle(event.vehicleId)}  ${building(event.originBuildingId)}  ${phase(event.dayPhase)}  $RED${event.reason}$RST"

            is GameLogEvent.DestinationReached ->
                "${GREEN}${BOLD}DEST ✓$RST  ${vehicle(event.vehicleId)}  ${building(event.destinationBuildingId)}$RST"

            is GameLogEvent.DeparturePlanned ->
                "${BCYAN}${BOLD}DEPART$RST  ${vehicle(event.vehicleId)}  ${building(event.sourceBuildingId)} $DIM@(e${event.exitCellPos.edgeId}c${event.exitCellPos.cell})$RST $DIM→$RST ${building(event.destinationBuildingId)}  ${phase(event.dayPhase)}"

            is GameLogEvent.DepartureAborted ->
                "${BRED}${BOLD}ABORT $RST  ${building(event.buildingId)}  ${phase(event.dayPhase)}  $RED${event.reason}$RST"

            is GameLogEvent.DayPhaseChange ->
                "${BMAG}${BOLD}━━━ PHASE $MAGENTA${event.oldDayPhase}$RST $DIM→$RST $BMAG${BOLD}${event.newDayPhase} ━━━ $RST"

            GameLogEvent.NoDealershipBuildingsWarning ->
                "${YELLOW}${BOLD}WARN $RST  ${YELLOW}no dealership buildings$RST"

            GameLogEvent.NoResidentialBuildingsWarning ->
                "${YELLOW}${BOLD}WARN $RST  ${YELLOW}no residential buildings$RST"

            is GameLogEvent.Message ->
                "$DIM MSG  $RST  ${event.message}"
        }
        System.err.println(line)
    }
}
