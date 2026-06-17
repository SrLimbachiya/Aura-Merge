package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.GameRepository
import com.example.data.GameStateEntity
import com.example.data.HighScore
import com.example.game.GameEngine
import com.example.game.ElementType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class PowerupType {
    HAMMER, EVOLVE
}

data class GameUiState(
    val grid: Array<IntArray> = Array(4) { IntArray(4) },
    val elementGrid: Array<IntArray> = Array(4) { IntArray(4) },
    val score: Int = 0,
    val bestScore: Int = 0,
    val combo: Int = 0,
    val movesCount: Int = 0,
    val timeRemainingMs: Long = 60000,
    val selectedMode: String = "classic", // "classic", "zen", "time"
    val activePowerup: PowerupType? = null,
    val powerupHammer: Int = 2,
    val powerupEvolve: Int = 1,
    val powerupUndo: Int = 3,
    val auraEnergy: Int = 0, // 0 to 100%
    val gameOver: Boolean = false,
    val highestTile: Int = 2,
    val gameStarted: Boolean = false,
    val soundEnabled: Boolean = true,
    val currentTheme: String = "cosmic", // "cosmic", "sunset", "forest"
    val showTutorial: Boolean = false,
    val showStats: Boolean = false,
    val showHighScores: Boolean = false,
    val pointsPopValue: Int? = null,
    val comboTickerText: String? = null,
    val lastMeltedCount: Int = 0
) {
    val boardSize: Int
        get() = if (selectedMode == "zen") 5 else 4

    fun cloneGrid(): Array<IntArray> {
        return grid.map { it.clone() }.toTypedArray()
    }

    fun cloneElementGrid(): Array<IntArray> {
        return elementGrid.map { it.clone() }.toTypedArray()
    }
}

class GameViewModel(private val repository: GameRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(GameUiState())
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var scoreTickerJob: Job? = null

    // Undo trace
    private var lastSavedGrid: Array<IntArray>? = null
    private var lastSavedElementGrid: Array<IntArray>? = null
    private var lastSavedScore: Int = 0
    private var lastSavedCombo: Int = 0
    private var sessionMergesCount: Int = 0

    init {
        viewModelScope.launch {
            repository.topHighScores.collect { scores ->
                val best = scores.firstOrNull { it.gameMode == _uiState.value.selectedMode }?.score ?: 0
                _uiState.update { it.copy(bestScore = maxOf(it.bestScore, best)) }
            }
        }
        startTimerTicker()
    }

    private fun startTimerTicker() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                delay(100)
                if (_uiState.value.gameStarted && _uiState.value.selectedMode == "time" && !_uiState.value.gameOver) {
                    _uiState.update { state ->
                        val nextTime = maxOf(0L, state.timeRemainingMs - 100)
                        if (nextTime <= 0) {
                            handleGameOver(state)
                            state.copy(timeRemainingMs = 0, gameOver = true)
                        } else {
                            state.copy(timeRemainingMs = nextTime)
                        }
                    }
                }
            }
        }
    }

    fun selectMode(modeId: String) {
        _uiState.update { it.copy(selectedMode = modeId) }
        viewModelScope.launch {
            val savedState = repository.getGameState(modeId)
            val topScores = _uiState.value.bestScore

            if (savedState != null && savedState.isActive) {
                val size = if (modeId == "zen") 5 else 4
                val (restoredGrid, restoredElem) = GameEngine.deserializeGrid(savedState.gridSerialized, size)
                _uiState.update {
                    it.copy(
                        grid = restoredGrid,
                        elementGrid = restoredElem,
                        score = savedState.score,
                        bestScore = maxOf(topScores, savedState.score),
                        combo = savedState.combo,
                        movesCount = savedState.movesCount,
                        timeRemainingMs = savedState.timeRemainingMs,
                        powerupHammer = savedState.powerupHammerCharges,
                        powerupEvolve = savedState.powerupEvolveCharges,
                        powerupUndo = savedState.powerupUndoCharges,
                        highestTile = savedState.maxTile,
                        gameStarted = true,
                        gameOver = false
                    )
                }
                if (savedState.lastGridSerialized != null) {
                    val (uGrid, uElem) = GameEngine.deserializeGrid(savedState.lastGridSerialized, size)
                    lastSavedGrid = uGrid
                    lastSavedElementGrid = uElem
                    lastSavedScore = savedState.lastScore
                }
            } else {
                startNewGame(modeId)
            }
        }
    }

    fun startNewGame(modeId: String = _uiState.value.selectedMode) {
        viewModelScope.launch {
            val size = if (modeId == "zen") 5 else 4
            val freshGrid = Array(size) { IntArray(size) }
            val freshElem = Array(size) { IntArray(size) }

            GameEngine.spawnTile(freshGrid, freshElem)
            GameEngine.spawnTile(freshGrid, freshElem)

            if (modeId == "classic") {
                GameEngine.spawnTile(freshGrid, freshElem, spawnObstacle = true)
            }

            lastSavedGrid = null
            lastSavedElementGrid = null
            lastSavedScore = 0
            lastSavedCombo = 0
            sessionMergesCount = 0

            _uiState.update {
                it.copy(
                    grid = freshGrid,
                    elementGrid = freshElem,
                    score = 0,
                    combo = 0,
                    movesCount = 0,
                    timeRemainingMs = if (modeId == "time") 60000L else 0L,
                    selectedMode = modeId,
                    gameStarted = true,
                    gameOver = false,
                    activePowerup = null,
                    auraEnergy = 0,
                    highestTile = 2
                )
            }
            saveCurrentStateToDb()
        }
    }

    fun swipe(direction: String) {
        val state = _uiState.value
        if (state.gameOver || !state.gameStarted || state.activePowerup != null) return

        val gridBeforeMove = state.cloneGrid()
        val elementsBeforeMove = state.cloneElementGrid()
        val scoreBeforeMove = state.score
        val comboBeforeMove = state.combo

        // Compute Slide on both grids
        val result = GameEngine.slide(state.grid, state.elementGrid, direction)
        if (!result.changed) return

        var earnedScoreRaw = result.scoreAdded
        val multiplier = 1 + state.combo
        var finalScoreAdded = earnedScoreRaw * multiplier

        val mergesCount = result.mergesCount
        var nextCombo = if (mergesCount > 0) state.combo + 1 else 0

        // Element Reaction side-effects parsing
        val workingGrid = result.grid
        val workingElem = result.elementGrid
        var reactionText: String? = null
        var extraTime = 0L

        result.triggeredReactions.forEach { react ->
            when (react) {
                "STEAM" -> {
                    reactionText = "☄️ STEAM BURST! Blockers Vaporized!"
                }
                "CYCLONE" -> {
                    // Cyclone Boost! Upgrades 1 random low tier tile (2 or 4) on the grid
                    val lowCoords = mutableListOf<Pair<Int, Int>>()
                    for (r in 0 until state.boardSize) {
                        for (c in 0 until state.boardSize) {
                            if (workingGrid[r][c] == 2 || workingGrid[r][c] == 4) {
                                lowCoords.add(Pair(r, c))
                            }
                        }
                    }
                    if (lowCoords.isNotEmpty()) {
                        val chosen = lowCoords[Random.nextInt(lowCoords.size)]
                        workingGrid[chosen.first][chosen.second] *= 2
                        workingElem[chosen.first][chosen.second] = ElementType.AERO
                        reactionText = "🌪️ CYCLONE BOOST! Low tile upgraded!"
                    } else {
                        reactionText = "🌪️ CYCLONE FLURRY! Sparking breeze!"
                    }
                    extraTime += 4000L // +4 seconds
                }
                "SUPERNOVA" -> {
                    reactionText = "💥 SUPERNOVA! Skip-Level Fusion!"
                    nextCombo += 1 // combo speed bonus
                }
                "SINGULARITY" -> {
                    var devoured = 0
                    for (r in 0 until state.boardSize) {
                        for (c in 0 until state.boardSize) {
                            if (workingGrid[r][c] == 2) {
                                workingGrid[r][c] = 0
                                workingElem[r][c] = ElementType.NONE
                                devoured++
                            }
                        }
                    }
                    reactionText = if (devoured > 0) {
                        "🌌 SINGULARITY! $devoured [2]s Devoured!"
                    } else {
                        "🌌 SINGULARITY! Deep Force collapse!"
                    }
                }
            }
        }

        val popVal = if (finalScoreAdded > 0) finalScoreAdded else null
        val comboTxt = reactionText ?: if (nextCombo >= 2) "COMBO x$nextCombo!" else null

        val newScore = state.score + finalScoreAdded
        val topBest = maxOf(state.bestScore, newScore)

        var maxTile = 2
        for (r in 0 until state.boardSize) {
            for (c in 0 until state.boardSize) {
                maxTile = maxOf(maxTile, workingGrid[r][c])
            }
        }

        val nextMoves = state.movesCount + 1
        var iceSpawned = false
        if (state.selectedMode == "classic" && nextMoves % 15 == 0) {
            iceSpawned = true
        }

        GameEngine.spawnTile(workingGrid, workingElem, spawnObstacle = iceSpawned)

        var nextAura = state.auraEnergy
        var addedHammer = 0
        var addedUndo = 0
        var addedEvolve = 0

        if (finalScoreAdded > 0) {
            nextAura += (finalScoreAdded * 0.15f).toInt()
            if (nextAura >= 100) {
                when (Random.nextInt(3)) {
                    0 -> addedHammer = 1
                    1 -> addedEvolve = 1
                    2 -> addedUndo = 1
                }
                nextAura %= 100
            }
        }

        var bonusTime = extraTime
        if (state.selectedMode == "time" && mergesCount > 0) {
            bonusTime += (mergesCount * 1500L)
        }

        lastSavedGrid = gridBeforeMove
        lastSavedElementGrid = elementsBeforeMove
        lastSavedScore = scoreBeforeMove
        lastSavedCombo = comboBeforeMove
        sessionMergesCount += mergesCount

        _uiState.update {
            it.copy(
                grid = workingGrid,
                elementGrid = workingElem,
                score = newScore,
                bestScore = topBest,
                combo = nextCombo,
                movesCount = nextMoves,
                timeRemainingMs = if (state.selectedMode == "time") minOf(99000L, state.timeRemainingMs + bonusTime) else state.timeRemainingMs,
                highestTile = maxOf(state.highestTile, maxTile),
                powerupHammer = state.powerupHammer + addedHammer,
                powerupUndo = state.powerupUndo + addedUndo,
                powerupEvolve = state.powerupEvolve + addedEvolve,
                auraEnergy = nextAura,
                pointsPopValue = popVal,
                comboTickerText = comboTxt,
                lastMeltedCount = result.meltedPositions.size
            )
        }

        runTickerPopupJob()

        if (GameEngine.isGameOver(workingGrid)) {
            handleGameOver(_uiState.value)
        } else {
            saveCurrentStateToDb()
        }
    }

    private fun runTickerPopupJob() {
        scoreTickerJob?.cancel()
        scoreTickerJob = viewModelScope.launch {
            delay(1500)
            _uiState.update {
                it.copy(
                    pointsPopValue = null,
                    comboTickerText = null
                )
            }
        }
    }

    fun selectPowerup(type: PowerupType?) {
        val state = _uiState.value
        if (state.gameOver || !state.gameStarted) return

        if (type == PowerupType.HAMMER && state.powerupHammer <= 0) return
        if (type == PowerupType.EVOLVE && state.powerupEvolve <= 0) return

        _uiState.update { it.copy(activePowerup = type) }
    }

    fun onCellClicked(row: Int, col: Int) {
        val state = _uiState.value
        val power = state.activePowerup ?: return
        val tileVal = state.grid[row][col]

        when (power) {
            PowerupType.HAMMER -> {
                if (tileVal != 0) {
                    val nextGrid = state.cloneGrid()
                    val nextElem = state.cloneElementGrid()
                    nextGrid[row][col] = 0
                    nextElem[row][col] = ElementType.NONE

                    _uiState.update {
                        it.copy(
                            grid = nextGrid,
                            elementGrid = nextElem,
                            powerupHammer = maxOf(0, state.powerupHammer - 1),
                            activePowerup = null
                        )
                    }
                    saveCurrentStateToDb()
                }
            }
            PowerupType.EVOLVE -> {
                if (tileVal > 0) {
                    val nextGrid = state.cloneGrid()
                    val nextElem = state.cloneElementGrid()
                    val nextVal = tileVal * 2
                    nextGrid[row][col] = nextVal
                    // Infuse with ultimate VOID element aspect
                    nextElem[row][col] = ElementType.VOID

                    _uiState.update {
                        it.copy(
                            grid = nextGrid,
                            elementGrid = nextElem,
                            powerupEvolve = maxOf(0, state.powerupEvolve - 1),
                            activePowerup = null,
                            highestTile = maxOf(state.highestTile, nextVal)
                        )
                    }
                    saveCurrentStateToDb()
                }
            }
        }
    }

    fun performUndo() {
        val state = _uiState.value
        if (state.gameOver || !state.gameStarted || state.powerupUndo <= 0) return

        val pastGrid = lastSavedGrid ?: return
        val pastElems = lastSavedElementGrid ?: Array(pastGrid.size) { IntArray(pastGrid.size) }

        _uiState.update {
            it.copy(
                grid = pastGrid,
                elementGrid = pastElems,
                score = lastSavedScore,
                combo = lastSavedCombo,
                powerupUndo = maxOf(0, state.powerupUndo - 1),
                activePowerup = null
            )
        }

        lastSavedGrid = null
        lastSavedElementGrid = null
        saveCurrentStateToDb()
    }

    fun toggleSound() {
        _uiState.update { it.copy(soundEnabled = !it.soundEnabled) }
    }

    fun setTheme(themeId: String) {
        _uiState.update { it.copy(currentTheme = themeId) }
    }

    fun exitToMenu() {
        _uiState.update { it.copy(gameStarted = false, showStats = false, showHighScores = false, showTutorial = false) }
    }

    fun showStatsPage(show: Boolean) {
        _uiState.update { it.copy(showStats = show) }
    }

    fun showTutorialPage(show: Boolean) {
        _uiState.update { it.copy(showTutorial = show) }
    }

    fun showHighScoresPage(show: Boolean) {
        _uiState.update { it.copy(showHighScores = show) }
    }

    private fun handleGameOver(state: GameUiState) {
        _uiState.update { it.copy(gameOver = true) }
        viewModelScope.launch {
            repository.insertHighScore(state.score, state.highestTile, state.selectedMode)
            repository.recordGameFinished(state.score, state.highestTile, sessionMergesCount)
            repository.deleteGameState(state.selectedMode)
        }
    }

    private fun saveCurrentStateToDb() {
        val state = _uiState.value
        if (state.gameOver) return

        viewModelScope.launch {
            val gridStr = GameEngine.serializeGrid(state.grid, state.elementGrid)
            val undoStr = lastSavedGrid?.let { lastGrid ->
                GameEngine.serializeGrid(lastGrid, lastSavedElementGrid ?: Array(lastGrid.size) { IntArray(lastGrid.size) })
            }

            repository.saveGameState(
                GameStateEntity(
                    modeId = state.selectedMode,
                    score = state.score,
                    maxTile = state.highestTile,
                    gridSerialized = gridStr,
                    lastGridSerialized = undoStr,
                    lastScore = lastSavedScore,
                    combo = state.combo,
                    powerupHammerCharges = state.powerupHammer,
                    powerupEvolveCharges = state.powerupEvolve,
                    powerupUndoCharges = state.powerupUndo,
                    timeRemainingMs = state.timeRemainingMs,
                    movesCount = state.movesCount,
                    isActive = true
                )
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        scoreTickerJob?.cancel()
    }
}

class GameViewModelFactory(private val repository: GameRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(GameViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return GameViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
