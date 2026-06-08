package syncro.domain.city

internal data class GrowthHook(val pos: TilePos, val dir: CardinalDir)

// Returns every (tile, direction) pair where the tile has a growth-eligible side facing empty space.
// Any direction not in allConnectedArms() is a candidate, for every traversable tile type:
//   StraightH → N, S;  StraightV → E, W;  TurnNE → S, W;  ...
//   IntersectionT(missingArm=D) → D only;  DeadEnd(closedSide=D) → D and its 2 perpendiculars
//   IntersectionX → (none)
// DeadEnd growth from a perpendicular direction promotes it to a Turn tile, which is correct.
internal fun findGrowthHooks(tiles: Map<TilePos, TileType>): List<GrowthHook> =
    tiles.entries.flatMap { (pos, tile) ->
        if (tile == TileType.BuildingPart || tile == TileType.Empty) return@flatMap emptyList()
        (CardinalDir.entries.toSet() - tile.allConnectedArms())
            .filter { dir -> pos.step(dir) !in tiles }
            .map { dir -> GrowthHook(pos, dir) }
    }
