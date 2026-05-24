package syncro.domain.city

interface CityGenerator {
    fun generate(): City
    fun generateExpansion(current: City): CityExpansion = CityExpansion.empty()
}
