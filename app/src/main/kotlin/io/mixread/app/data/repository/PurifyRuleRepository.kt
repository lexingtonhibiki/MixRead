package io.mixread.app.data.repository

import io.mixread.app.data.db.PurifyRuleDao
import io.mixread.app.data.db.PurifyRuleEntity
import kotlinx.coroutines.flow.Flow

/**
 * Content purification / replacement rule repository.
 */
class PurifyRuleRepository(
    private val purifyRuleDao: PurifyRuleDao,
) {
    fun observeAll(): Flow<List<PurifyRuleEntity>> = purifyRuleDao.observeAll()

    suspend fun getAll(): List<PurifyRuleEntity> = purifyRuleDao.getAll()

    suspend fun getEnabled(): List<PurifyRuleEntity> = purifyRuleDao.getEnabled()

    suspend fun save(rule: PurifyRuleEntity): Long = purifyRuleDao.upsert(rule)

    suspend fun saveAll(rules: List<PurifyRuleEntity>) {
        if (rules.isNotEmpty()) {
            purifyRuleDao.upsertAll(rules)
        }
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) {
        purifyRuleDao.setEnabled(id, enabled)
    }

    suspend fun delete(id: Long) {
        purifyRuleDao.deleteById(id)
    }
}
