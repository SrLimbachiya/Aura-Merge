package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class GameRepository(private val gameDao: GameDao) {

    val topHighScores: Flow<List<HighScore>> = gameDao.getTopHighScores()
    val globalStats: Flow<GameStatsEntity?> = gameDao.getGameStatsFlow()

    suspend fun insertHighScore(score: Int, maxTile: Int, gameMode: String) = withContext(Dispatchers.IO) {
        gameDao.insertHighScore(HighScore(score = score, maxTile = maxTile, gameMode = gameMode))
    }

    suspend fun getGameState(modeId: String): GameStateEntity? = withContext(Dispatchers.IO) {
        gameDao.getGameState(modeId)
    }

    suspend fun saveGameState(state: GameStateEntity) = withContext(Dispatchers.IO) {
        gameDao.saveGameState(state)
    }

    suspend fun deleteGameState(modeId: String) = withContext(Dispatchers.IO) {
        gameDao.deleteGameState(modeId)
    }

    suspend fun recordGameFinished(sessionScore: Int, sessionMaxTile: Int, sessionMerges: Int) = withContext(Dispatchers.IO) {
        val existing = gameDao.getGameStats() ?: GameStatsEntity()
        val updated = GameStatsEntity(
            id = "globals",
            totalGamesPlayed = existing.totalGamesPlayed + 1,
            totalMerges = existing.totalMerges + sessionMerges,
            totalScoreAccumulated = existing.totalScoreAccumulated + sessionScore,
            maxMergeTile = maxOf(existing.maxMergeTile, sessionMaxTile)
        )
        gameDao.saveGameStats(updated)
    }
}
