package com.example.game

import kotlin.random.Random

object ElementType {
    const val NONE = 0
    const val PYRO = 1  // Fire (Red / Orange)
    const val HYDRO = 2 // Water (Blue / Cyan)
    const val AERO = 3  // Air / Wind (Green / Yellow)
    const val VOID = 4  // Void / Gravity (Purple / Magenta)
}

enum class ReactionType {
    STEAM_BURST,     // Pyro + Hydro
    CYCLONE_BOOST,   // Aero + Hydro
    SUPERNOVA,       // Pyro + Aero
    VOID_SINGULARITY,// Void + Any
    MONO_FUSION,     // Same element
    STANDARD         // None or one element
}

data class SlideRowStats(
    val pointsGained: Int,
    val mergedRow: BooleanArray,
    val steamBurstRow: BooleanArray,
    val reactions: List<String>
)

data class SlideResult(
    val values: IntArray,
    val elements: IntArray,
    val merged: BooleanArray,
    val steamBurst: BooleanArray,
    val points: Int,
    val reactions: List<String>
)

data class MoveResult(
    val grid: Array<IntArray>,
    val elementGrid: Array<IntArray>,
    val scoreAdded: Int,
    val mergesCount: Int,
    val changed: Boolean,
    val meltedPositions: List<Pair<Int, Int>>,
    val triggeredReactions: List<String>
)

object GameEngine {

    const val TILE_ICE = -1
    const val TILE_STONE = -2

    // Helper to rotate grid 90 degrees clockwise
    fun rotate90(grid: Array<IntArray>): Array<IntArray> {
        val size = grid.size
        val result = Array(size) { IntArray(size) }
        for (r in 0 until size) {
            for (c in 0 until size) {
                result[c][size - 1 - r] = grid[r][c]
            }
        }
        return result
    }

    // Helper to rotate boolean grid 90 degrees clockwise
    fun rotate90Bool(grid: Array<BooleanArray>): Array<BooleanArray> {
        val size = grid.size
        val result = Array(size) { BooleanArray(size) }
        for (r in 0 until size) {
            for (c in 0 until size) {
                result[c][size - 1 - r] = grid[r][c]
            }
        }
        return result
    }

    // Transpose grid (swap rows and columns)
    fun transpose(grid: Array<IntArray>): Array<IntArray> {
        val size = grid.size
        val result = Array(size) { IntArray(size) }
        for (r in 0 until size) {
            for (c in 0 until size) {
                result[c][r] = grid[r][c]
            }
        }
        return result
    }

    fun transposeBool(grid: Array<BooleanArray>): Array<BooleanArray> {
        val size = grid.size
        val result = Array(size) { BooleanArray(size) }
        for (r in 0 until size) {
            for (c in 0 until size) {
                result[c][r] = grid[r][c]
            }
        }
        return result
    }

    // Reverse each row in grid
    fun reverseRows(grid: Array<IntArray>): Array<IntArray> {
        return grid.map { it.reversed().toIntArray() }.toTypedArray()
    }

    fun reverseRowsBool(grid: Array<BooleanArray>): Array<BooleanArray> {
        return grid.map { it.reversed().toBooleanArray() }.toTypedArray()
    }

    // New element serialization: value_element format
    fun serializeGrid(grid: Array<IntArray>, elementGrid: Array<IntArray>): String {
        return grid.indices.joinToString(";") { r ->
            grid[r].indices.joinToString(",") { c ->
                "${grid[r][c]}_${elementGrid[r][c]}"
            }
        }
    }

    // Backwards-compatible deserialization
    fun deserializeGrid(serialized: String, size: Int): Pair<Array<IntArray>, Array<IntArray>> {
        val grid = Array(size) { IntArray(size) }
        val elementGrid = Array(size) { IntArray(size) }
        if (serialized.isEmpty()) return Pair(grid, elementGrid)
        try {
            val rows = serialized.split(";")
            for (r in 0 until minOf(size, rows.size)) {
                val cols = rows[r].split(",")
                for (c in 0 until minOf(size, cols.size)) {
                    val cell = cols[c]
                    if (cell.contains("_")) {
                        val parts = cell.split("_")
                        grid[r][c] = parts[0].toIntOrNull() ?: 0
                        elementGrid[r][c] = parts[1].toIntOrNull() ?: 0
                    } else {
                        grid[r][c] = cell.toIntOrNull() ?: 0
                        elementGrid[r][c] = ElementType.NONE
                    }
                }
            }
        } catch (e: Exception) {
            // fallback empty
        }
        return Pair(grid, elementGrid)
    }

    fun getReaction(e1: Int, e2: Int): ReactionType {
        if (e1 == ElementType.NONE && e2 == ElementType.NONE) return ReactionType.STANDARD
        if (e1 == e2 && e1 != ElementType.NONE) return ReactionType.MONO_FUSION

        val s = setOf(e1, e2)
        return when {
            s.contains(ElementType.VOID) -> ReactionType.VOID_SINGULARITY
            s.contains(ElementType.PYRO) && s.contains(ElementType.HYDRO) -> ReactionType.STEAM_BURST
            s.contains(ElementType.AERO) && s.contains(ElementType.HYDRO) -> ReactionType.CYCLONE_BOOST
            s.contains(ElementType.PYRO) && s.contains(ElementType.AERO) -> ReactionType.SUPERNOVA
            else -> ReactionType.STANDARD
        }
    }

    private fun slideRowLeftWithElements(
        row: IntArray,
        rowElements: IntArray
    ): Triple<IntArray, IntArray, SlideRowStats> {
        val size = row.size
        val resultRow = IntArray(size)
        val resultElements = IntArray(size)
        val mergedRow = BooleanArray(size)
        val steamRow = BooleanArray(size)
        var pointsGained = 0
        val reactions = mutableListOf<String>()

        var start = 0
        while (start < size) {
            if (row[start] == TILE_ICE || row[start] == TILE_STONE) {
                resultRow[start] = row[start]
                resultElements[start] = ElementType.NONE
                start++
                continue
            }

            var end = start
            while (end < size && row[end] != TILE_ICE && row[end] != TILE_STONE) {
                end++
            }

            val segmentLength = end - start
            val segmentVal = row.copyOfRange(start, end)
            val segmentElem = rowElements.copyOfRange(start, end)

            val (slidVal, slidElem, mergedSeg, steamSeg, segPoints, segReactions) = standardSlideLeftWithElements(segmentVal, segmentElem)
            pointsGained += segPoints
            reactions.addAll(segReactions)

            for (i in 0 until segmentLength) {
                resultRow[start + i] = slidVal[i]
                resultElements[start + i] = slidElem[i]
                mergedRow[start + i] = mergedSeg[i]
                steamRow[start + i] = steamSeg[i]
            }

            start = end
        }

        return Triple(resultRow, resultElements, SlideRowStats(pointsGained, mergedRow, steamRow, reactions))
    }

    private fun standardSlideLeftWithElements(
        subArray: IntArray,
        subElements: IntArray
    ): SlideResult {
        val size = subArray.size
        val result = IntArray(size)
        val resultElems = IntArray(size)
        val merged = BooleanArray(size)
        val steamBurst = BooleanArray(size)
        var points = 0
        val reactions = mutableListOf<String>()

        val nonZeroIndices = mutableListOf<Int>()
        for (idx in subArray.indices) {
            if (subArray[idx] > 0) {
                nonZeroIndices.add(idx)
            }
        }

        val temp = IntArray(nonZeroIndices.size)
        val tempElems = IntArray(nonZeroIndices.size)
        val tempMerged = BooleanArray(nonZeroIndices.size)
        val tempSteam = BooleanArray(nonZeroIndices.size)

        var i = 0
        var targetIndex = 0
        while (i < nonZeroIndices.size) {
            val idx1 = nonZeroIndices[i]
            val val1 = subArray[idx1]
            val elem1 = subElements[idx1]

            if (i < nonZeroIndices.size - 1) {
                val idx2 = nonZeroIndices[i + 1]
                val val2 = subArray[idx2]
                val elem2 = subElements[idx2]

                if (val1 == val2) {
                    var mergedVal = val1 * 2
                    var mergedElem = ElementType.NONE
                    var isSteam = false

                    val reaction = getReaction(elem1, elem2)
                    when (reaction) {
                        ReactionType.STEAM_BURST -> {
                            mergedElem = ElementType.NONE
                            points += (mergedVal * 1.5f).toInt()
                            reactions.add("STEAM")
                            isSteam = true
                        }
                        ReactionType.CYCLONE_BOOST -> {
                            mergedElem = ElementType.AERO
                            points += mergedVal + 50
                            reactions.add("CYCLONE")
                        }
                        ReactionType.SUPERNOVA -> {
                            mergedVal *= 2 // Skip 1 tier! e.g. 4+4 becomes 16
                            mergedElem = ElementType.VOID
                            points += mergedVal
                            reactions.add("SUPERNOVA")
                        }
                        ReactionType.VOID_SINGULARITY -> {
                            mergedElem = ElementType.VOID
                            points += mergedVal + 120
                            reactions.add("SINGULARITY")
                        }
                        ReactionType.MONO_FUSION -> {
                            mergedElem = elem1
                            points += mergedVal
                            reactions.add("MONO")
                        }
                        ReactionType.STANDARD -> {
                            mergedElem = if (elem1 != ElementType.NONE) elem1 else elem2
                            points += mergedVal
                        }
                    }

                    temp[targetIndex] = mergedVal
                    tempElems[targetIndex] = mergedElem
                    tempMerged[targetIndex] = true
                    tempSteam[targetIndex] = isSteam
                    i += 2
                } else {
                    temp[targetIndex] = val1
                    tempElems[targetIndex] = elem1
                    i++
                }
            } else {
                temp[targetIndex] = val1
                tempElems[targetIndex] = elem1
                i++
            }
            targetIndex++
        }

        for (idx in 0 until size) {
            if (idx < targetIndex) {
                result[idx] = temp[idx]
                resultElems[idx] = tempElems[idx]
                merged[idx] = tempMerged[idx]
                steamBurst[idx] = tempSteam[idx]
            } else {
                result[idx] = 0
                resultElems[idx] = ElementType.NONE
                merged[idx] = false
                steamBurst[idx] = false
            }
        }

        return SlideResult(result, resultElems, merged, steamBurst, points, reactions)
    }

    fun slide(
        grid: Array<IntArray>,
        elementGrid: Array<IntArray>,
        direction: String
    ): MoveResult {
        val size = grid.size
        var workingGrid = grid.map { it.clone() }.toTypedArray()
        var workingElem = elementGrid.map { it.clone() }.toTypedArray()

        // 1. Transform both grids equally
        when (direction) {
            "LEFT" -> { /* No-op */ }
            "RIGHT" -> {
                workingGrid = reverseRows(workingGrid)
                workingElem = reverseRows(workingElem)
            }
            "UP" -> {
                workingGrid = transpose(workingGrid)
                workingElem = transpose(workingElem)
            }
            "DOWN" -> {
                workingGrid = transpose(workingGrid)
                workingElem = transpose(workingElem)
                workingGrid = reverseRows(workingGrid)
                workingElem = reverseRows(workingElem)
            }
        }

        // 2. Perform slide and merge left with elements on each row
        val resultsVal = Array(size) { IntArray(size) }
        val resultsElem = Array(size) { IntArray(size) }
        val mergedCells = Array(size) { BooleanArray(size) }
        val steamBursts = Array(size) { BooleanArray(size) }
        var totalPoints = 0
        var totalMerges = 0
        val allReactions = mutableListOf<String>()

        for (r in 0 until size) {
            val (slidRow, slidElemRow, stats) = slideRowLeftWithElements(workingGrid[r], workingElem[r])
            resultsVal[r] = slidRow
            resultsElem[r] = slidElemRow
            mergedCells[r] = stats.mergedRow
            steamBursts[r] = stats.steamBurstRow
            totalPoints += stats.pointsGained
            totalMerges += stats.mergedRow.count { it }
            allReactions.addAll(stats.reactions)
        }

        // 3. Transform back
        var finalGrid = resultsVal
        var finalElem = resultsElem
        var finalMergedCells = mergedCells
        var finalSteam = steamBursts

        when (direction) {
            "LEFT" -> { /* No-op */ }
            "RIGHT" -> {
                finalGrid = reverseRows(finalGrid)
                finalElem = reverseRows(finalElem)
                finalMergedCells = reverseRowsBool(finalMergedCells)
                finalSteam = reverseRowsBool(finalSteam)
            }
            "UP" -> {
                finalGrid = transpose(finalGrid)
                finalElem = transpose(finalElem)
                finalMergedCells = transposeBool(finalMergedCells)
                finalSteam = transposeBool(finalSteam)
            }
            "DOWN" -> {
                finalGrid = reverseRows(finalGrid)
                finalGrid = transpose(finalGrid)
                finalElem = reverseRows(finalElem)
                finalElem = transpose(finalElem)
                finalMergedCells = reverseRowsBool(finalMergedCells)
                finalMergedCells = transposeBool(finalMergedCells)
                finalSteam = reverseRowsBool(finalSteam)
                finalSteam = transposeBool(finalSteam)
            }
        }

        // 4. Check if changed
        var changed = false
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (finalGrid[r][c] != grid[r][c] || finalElem[r][c] != elementGrid[r][c]) {
                    changed = true
                    break
                }
            }
        }

        // 5. Melt ICE obstacles on neighbor merges (standard system)
        val melted = mutableListOf<Pair<Int, Int>>()
        if (totalMerges > 0) {
            for (r in 0 until size) {
                for (c in 0 until size) {
                    if (finalGrid[r][c] == TILE_ICE) {
                        val hasNeighborMerge = isNeighborMerged(finalMergedCells, r, c, size)
                        if (hasNeighborMerge) {
                            finalGrid[r][c] = if (Random.nextFloat() < 0.15f) 4 else 2
                            finalElem[r][c] = if (Random.nextFloat() < 0.35f) Random.nextInt(1, 4) else ElementType.NONE
                            melted.add(Pair(r, c))
                        }
                    }
                }
            }
        }

        // 6. PROCESS STEAM BUSTRS SHATTER EFFECT (diagonals + cardinals)
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (finalSteam[r][c]) {
                    val dr = intArrayOf(-1, 1, 0, 0, -1, -1, 1, 1)
                    val dc = intArrayOf(0, 0, -1, 1, -1, 1, -1, 1)
                    for (offset in 0 until 8) {
                        val nr = r + dr[offset]
                        val nc = c + dc[offset]
                        if (nr in 0 until size && nc in 0 until size) {
                            if (finalGrid[nr][nc] == TILE_ICE || finalGrid[nr][nc] == TILE_STONE) {
                                finalGrid[nr][nc] = 0
                                finalElem[nr][nc] = ElementType.NONE
                                melted.add(Pair(nr, nc)) // report as cleared/melted
                            }
                        }
                    }
                }
            }
        }

        return MoveResult(
            grid = finalGrid,
            elementGrid = finalElem,
            scoreAdded = totalPoints,
            mergesCount = totalMerges,
            changed = changed || melted.isNotEmpty(),
            meltedPositions = melted,
            triggeredReactions = allReactions
        )
    }

    private fun isNeighborMerged(mergedCells: Array<BooleanArray>, r: Int, c: Int, size: Int): Boolean {
        val dr = intArrayOf(-1, 1, 0, 0)
        val dc = intArrayOf(0, 0, -1, 1)
        for (i in 0 until 4) {
            val nr = r + dr[i]
            val nc = c + dc[i]
            if (nr in 0 until size && nc in 0 until size) {
                if (mergedCells[nr][nc]) return true
            }
        }
        return false
    }

    fun spawnTile(grid: Array<IntArray>, elementGrid: Array<IntArray>, spawnObstacle: Boolean = false): Boolean {
        val size = grid.size
        val emptyCells = mutableListOf<Pair<Int, Int>>()
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (grid[r][c] == 0) {
                    emptyCells.add(Pair(r, c))
                }
            }
        }

        if (emptyCells.isEmpty()) return false

        val chosen = emptyCells[Random.nextInt(emptyCells.size)]
        val r = chosen.first
        val c = chosen.second
        if (spawnObstacle) {
            grid[r][c] = TILE_ICE
            elementGrid[r][c] = ElementType.NONE
        } else {
            grid[r][c] = if (Random.nextFloat() < 0.10f) 4 else 2
            
            // 35% chance to be born with Pyro, Hydro, or Aero element
            if (Random.nextFloat() < 0.35f) {
                elementGrid[r][c] = Random.nextInt(1, 4)
            } else {
                elementGrid[r][c] = ElementType.NONE
            }
        }
        return true
    }

    fun isGameOver(grid: Array<IntArray>): Boolean {
        val size = grid.size
        for (r in 0 until size) {
            for (c in 0 until size) {
                if (grid[r][c] == 0) return false
            }
        }

        for (r in 0 until size) {
            for (c in 0 until size - 1) {
                val current = grid[r][c]
                val next = grid[r][c + 1]
                if (current > 0 && current == next) return false
            }
        }

        for (c in 0 until size) {
            for (r in 0 until size - 1) {
                val current = grid[r][c]
                val next = grid[r + 1][c]
                if (current > 0 && current == next) return false
            }
        }

        return true
    }
}
