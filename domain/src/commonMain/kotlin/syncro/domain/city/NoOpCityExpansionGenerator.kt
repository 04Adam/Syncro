package syncro.domain.city

class NoOpCityExpansionGenerator(private val delegate: CityGenerator) : CityGenerator by delegate {
    override fun generateExpansion(current: City): CityExpansion = CityExpansion.empty()
}
