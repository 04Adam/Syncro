package syncro.domain.city

import kotlin.random.Random

class NoOpCityExpansionGenerator(private val delegate: CityGenerator) : CityGenerator by delegate {
    override fun generateExpansion(current: City, random: Random): CityExpansion = CityExpansion.empty()
}
