package syncro.domain.city

import kotlin.random.Random

interface CityGenerator {
    fun generate(random: Random): City
    fun generateExpansion(current: City, random: Random): CityExpansion = CityExpansion.empty()
}
