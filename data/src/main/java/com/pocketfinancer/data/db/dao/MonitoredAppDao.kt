package com.pocketfinancer.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.pocketfinancer.data.db.entity.MonitoredAppEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MonitoredAppDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(apps: List<MonitoredAppEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(app: MonitoredAppEntity)

    @Query("SELECT * FROM monitored_apps ORDER BY enabled DESC, displayName COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<MonitoredAppEntity>>

    @Query("SELECT * FROM monitored_apps ORDER BY enabled DESC, displayName COLLATE NOCASE ASC")
    suspend fun getAllOnce(): List<MonitoredAppEntity>

    @Query("SELECT * FROM monitored_apps WHERE enabled = 1")
    suspend fun getEnabledOnce(): List<MonitoredAppEntity>

    @Query("SELECT * FROM monitored_apps WHERE packageName = :packageName LIMIT 1")
    suspend fun getByPackage(packageName: String): MonitoredAppEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM monitored_apps WHERE packageName = :packageName AND enabled = 1)")
    suspend fun isPackageEnabled(packageName: String): Boolean

    @Query(
        "UPDATE monitored_apps SET enabled = :enabled, userModified = :userModified, updatedAt = :updatedAt " +
            "WHERE packageName = :packageName"
    )
    suspend fun setEnabled(
        packageName: String,
        enabled: Boolean,
        userModified: Boolean = true,
        updatedAt: Long = System.currentTimeMillis()
    ): Int
}
