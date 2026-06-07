package syncro.domain.city

import kotlin.random.Random

interface CityGenerator {
    fun generate(random: Random): City
    fun generateEvolution(current: City, random: Random): CityEvolution = CityEvolution.empty()
}
