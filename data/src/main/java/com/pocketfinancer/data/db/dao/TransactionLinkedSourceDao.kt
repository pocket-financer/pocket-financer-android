package com.pocketfinancer.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.pocketfinancer.data.db.entity.TransactionLinkedSourceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionLinkedSourceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: TransactionLinkedSourceEntity): Long

    @Query("SELECT * FROM transaction_linked_sources WHERE transactionId = :transactionId ORDER BY occurredAt ASC, linkedAt ASC")
    suspend fun getForTransaction(transactionId: String): List<TransactionLinkedSourceEntity>

    @Query("SELECT * FROM transaction_linked_sources WHERE transactionId = :transactionId ORDER BY occurredAt ASC, linkedAt ASC")
    fun observeForTransaction(transactionId: String): Flow<List<TransactionLinkedSourceEntity>>

    @Query("SELECT * FROM transaction_linked_sources WHERE sourceId = :sourceId LIMIT 1")
    suspend fun findBySourceId(sourceId: String): TransactionLinkedSourceEntity?

    @Query(
        """
        SELECT * FROM transaction_linked_sources
        WHERE sourceConnector = :connector
          AND (
            sourceMessageId = :messageId
            OR (:providerMessageId IS NOT NULL AND sourceProviderMessageId = :providerMessageId)
            OR (
                (:providerMessageId IS NULL OR sourceProviderMessageId IS NULL)
                AND (
                    sourceFingerprint = :fingerprint
                    OR sourceAlternateFingerprint = :fingerprint
                    OR (
                        :alternateFingerprint IS NOT NULL
                        AND (
                            sourceFingerprint = :alternateFingerprint
                            OR sourceAlternateFingerprint = :alternateFingerprint
                        )
                    )
                )
            )
          )
        LIMIT 1
        """
    )
    suspend fun findBySourceIdentity(
        connector: String,
        messageId: String,
        providerMessageId: String?,
        fingerprint: String,
        alternateFingerprint: String?
    ): TransactionLinkedSourceEntity?

    @Query("DELETE FROM transaction_linked_sources WHERE transactionId = :transactionId")
    suspend fun deleteForTransaction(transactionId: String): Int

    @Query("SELECT * FROM transaction_linked_sources")
    suspend fun getAllOnce(): List<TransactionLinkedSourceEntity>
}
