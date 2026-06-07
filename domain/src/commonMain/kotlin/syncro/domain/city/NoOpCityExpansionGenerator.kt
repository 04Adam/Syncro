package syncro.domain.city

import kotlin.random.Random

class NoOpCityEvolutionGenerator(private val delegate: CityGenerator) : CityGenerator by delegate {
    override fun generateEvolution(current: City, random: Random): CityEvolution = CityEvolution.empty()
}
