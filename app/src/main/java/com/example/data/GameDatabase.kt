package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "high_scores")
data class HighScore(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val score: Int,
    val maxTile: Int,
    val gameMode: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "game_state")
data class GameStateEntity(
    @PrimaryKey val modeId: String, // "classic", "zen", "time"
    val score: Int,
    val maxTile: Int,
    val gridSerialized: String,
    val lastGridSerialized: String?,
    val lastScore: Int,
    val combo: Int,
    val powerupHammerCharges: Int,
    val powerupEvolveCharges: Int,
    val powerupUndoCharges: Int,
    val timeRemainingMs: Long,
    val movesCount: Int,
    val isActive: Boolean
)

@Entity(tableName = "game_stats")
data class GameStatsEntity(
    @PrimaryKey val id: String = "globals",
    val totalGamesPlayed: Int = 0,
    val totalMerges: Int = 0,
    val totalScoreAccumulated: Long = 0,
    val maxMergeTile: Int = 0
)

@Dao
interface GameDao {
    @Query("SELECT * FROM high_scores ORDER BY score DESC LIMIT 10")
    fun getTopHighScores(): Flow<List<HighScore>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHighScore(highScore: HighScore)

    @Query("SELECT * FROM game_state WHERE modeId = :modeId")
    suspend fun getGameState(modeId: String): GameStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveGameState(gameState: GameStateEntity)

    @Query("DELETE FROM game_state WHERE modeId = :modeId")
    suspend fun deleteGameState(modeId: String)

    @Query("SELECT * FROM game_stats WHERE id = 'globals'")
    fun getGameStatsFlow(): Flow<GameStatsEntity?>

    @Query("SELECT * FROM game_stats WHERE id = 'globals'")
    suspend fun getGameStats(): GameStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveGameStats(gameStats: GameStatsEntity)
}

@Database(entities = [HighScore::class, GameStateEntity::class, GameStatsEntity::class], version = 1, exportSchema = false)
abstract class GameDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao
}
