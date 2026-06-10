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
    private fun fmt1(value: Float) = String.format("%.1f", value)
    private fun fmt2(value: Float) = String.format("%.2f", value)

    override fun log(event: GameLogEvent) {
        val line = when (event) {
            is GameLogEvent.DestinationSelected ->
                return

            is GameLogEvent.DestinationSelectionFailed ->
                "${RED}${BOLD}DEST ✗$RST  ${vehicle(event.vehicleId)}  ${building(event.originBuildingId)}  ${phase(event.dayPhase)}  $RED${event.reason}$RST"

            is GameLogEvent.DestinationReached -> {
                val eff = if (event.elapsedTicks == 0) 1f
                          else minOf(event.perfectTravelTicks.toFloat() / event.elapsedTicks, 1f)
                "${GREEN}${BOLD}DEST ✓$RST  ${vehicle(event.vehicleId)}  ${building(event.destinationBuildingId)}  ${DIM}perf=${event.perfectTravelTicks}t  elapsed=${event.elapsedTicks}t  eff=${fmt2(eff)}$RST"
            }

            is GameLogEvent.CurrencyEarned ->
                "${YELLOW}${BOLD}EARN  $RST  ${vehicle(event.vehicleId)}  $YELLOW+${fmt1(event.amount)}$RST  ${DIM}total=${fmt1(event.newTotal)}$RST"

            is GameLogEvent.CurrencySpent ->
                "${RED}${BOLD}SPEND $RST  ${DIM}${event.reason}$RST  $RED−${event.amount}$RST  ${DIM}total=${fmt1(event.newTotal)}$RST"

            is GameLogEvent.ForceParkPenaltyApplied ->
                "${RED}${BOLD}PENALT$RST  ${event.vehicleCount}× force-parked  $RED−${fmt1(event.actualDeducted)}$RST  ${DIM}total=${fmt1(event.newTotal)}$RST"

            is GameLogEvent.DeparturePlanned ->
                "${BCYAN}${BOLD}DEPART$RST  ${vehicle(event.vehicleId)}  ${building(event.sourceBuildingId)} $DIM@(e${event.exitCellPos.edgeId}c${event.exitCellPos.cell})$RST $DIM→$RST ${building(event.destinationBuildingId)}  ${phase(event.dayPhase)}"

            is GameLogEvent.DepartureAborted ->
                "${BRED}${BOLD}ABORT $RST  ${building(event.buildingId)}  ${phase(event.dayPhase)}  $RED${event.reason}$RST"

            is GameLogEvent.DayPhaseChange ->
                "${BMAG}${BOLD}━━━ PHASE $MAGENTA${event.oldDayPhase}$RST $DIM→$RST $BMAG${BOLD}${event.newDayPhase} ━━━ $RST"

            is GameLogEvent.VehiclesCreated ->
                "${BOLD}FLEET ▲$RST  ${DIM}day ${event.day}$RST  ${GREEN}+${event.count} vehicles$RST"

            is GameLogEvent.MetricsRecorded ->
                "$DIM METR$RST  t${event.snapshot.time.tick}  cars=${event.snapshot.carCount}  vel=${"%.2f".format(event.snapshot.avgVelocity)}  queue=${"%.2f".format(event.snapshot.avgQueueLength)}"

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
