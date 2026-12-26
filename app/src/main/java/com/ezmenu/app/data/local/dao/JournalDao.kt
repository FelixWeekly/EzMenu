package com.ezmenu.app.data.local.dao

import androidx.room.*
import com.ezmenu.app.data.local.entity.*
import kotlinx.coroutines.flow.Flow

data class JournalListItem(
    val id: Long, val cookedAt: Long, val servings: Int, val recipeTitle: String,
    val coverRef: String?, val note: String, val nextTime: String, val photosJson: String, val source: String,
    val currentTitle: String? = null,
)

data class JournalDish(val recipeId: Long?, val title: String, val meals: Int)
data class DraftListing(val listKey: String, val recipeId: Long?, val title: String, val updatedAt: Long, val isRecipeDraft: Boolean)
data class DraftSearchRow(@Embedded val listing: DraftListing, val payload: String)

private const val EDIT_COLUMNS = """
    'edit:' || d.key AS listKey, d.recipeId, d.title, d.updatedAt, COALESCE(r.isDraft,0) AS isRecipeDraft
"""
private const val VISIBLE_EDITS = """
    FROM editor_drafts d LEFT JOIN recipes r ON r.id=d.recipeId
    WHERE d.recipeId IS NULL OR (r.id IS NOT NULL AND r.trashedAt IS NULL)
"""

@Dao
interface JournalDao {
    @Query("SELECT * FROM cook_logs WHERE (:recipeId IS NULL OR recipeId=:recipeId) ORDER BY cookedAt DESC,id DESC LIMIT :limit")
    fun timeline(recipeId: Long? = null, limit: Int = 60): Flow<List<CookLogEntity>>
    @Query("""
        SELECT l.id,l.cookedAt,l.servings,l.recipeTitle,l.coverRef,l.note,l.nextTime,l.photosJson,l.source,r.title AS currentTitle
        FROM cook_logs l LEFT JOIN recipes r ON r.id=l.recipeId
        WHERE (:recipeId IS NULL OR l.recipeId=:recipeId)
          AND (:detachedTitle IS NULL OR (l.recipeId IS NULL AND l.recipeTitle=:detachedTitle))
          AND (:pattern='%' OR COALESCE(NULLIF(l.recipeTitle,''),'旧版料理记录') LIKE :pattern ESCAPE '\' OR r.title LIKE :pattern ESCAPE '\'
               OR l.note LIKE :pattern ESCAPE '\' OR l.nextTime LIKE :pattern ESCAPE '\')
        ORDER BY l.cookedAt DESC,l.id DESC LIMIT :limit
    """)
    fun searchEntries(pattern: String, recipeId: Long?, detachedTitle: String?, limit: Int): Flow<List<JournalListItem>>
    @Query("""
        SELECT l.recipeId, COALESCE(r.title,l.recipeTitle) AS title, COUNT(*) AS meals
        FROM cook_logs l LEFT JOIN recipes r ON r.id=l.recipeId
        WHERE :pattern='%' OR COALESCE(NULLIF(r.title,''),NULLIF(l.recipeTitle,''),'旧版料理记录') LIKE :pattern ESCAPE '\'
        GROUP BY l.recipeId, COALESCE(r.title,l.recipeTitle)
        ORDER BY MAX(l.cookedAt) DESC, MAX(l.id) DESC LIMIT :limit
    """)
    fun dishes(pattern: String, limit: Int): Flow<List<JournalDish>>
    @Query("SELECT EXISTS(SELECT 1 FROM recipes WHERE id=:id AND trashedAt IS NULL AND isDraft=0)")
    fun hasPublishedRecipe(id: Long): Flow<Boolean>
    @Query("SELECT * FROM cook_logs WHERE id=:id") suspend fun entry(id: Long): CookLogEntity?
    @Query("SELECT * FROM cook_logs WHERE id=:id") fun observeEntry(id: Long): Flow<CookLogEntity?>
    @Query("SELECT * FROM cook_logs WHERE sessionId=:id") suspend fun entryForSession(id: String): CookLogEntity?
    @Query("SELECT * FROM cook_logs WHERE recipeId=:recipeId AND source='USER' ORDER BY cookedAt DESC,id DESC LIMIT 1")
    fun latest(recipeId: Long): Flow<CookLogEntity?>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertEntry(entry: CookLogEntity): Long
    @Query("UPDATE cook_logs SET note=:note,nextTime=:nextTime,photosJson=:photos WHERE id=:id")
    suspend fun reflection(id: Long, note: String, nextTime: String, photos: String): Int
    @Query("DELETE FROM cook_logs WHERE id=:id")
    suspend fun deleteEntryRow(id: Long): Int

    @Query("UPDATE recipes SET cookCount=MAX(0, cookCount-1) WHERE id=:recipeId")
    suspend fun decrementCookCount(recipeId: Long)

    @Query("DELETE FROM cooking_timers WHERE sessionId IN (SELECT id FROM cooking_sessions WHERE id=:id AND status='COMPLETED')")
    suspend fun deleteCompletedTimers(id: String)
    @Query("DELETE FROM cooking_sessions WHERE id=:id AND status='COMPLETED'")
    suspend fun deleteCompletedSession(id: String)

    @Transaction
    suspend fun deleteEntry(id: Long) {
        val log = requireNotNull(entry(id)) { "手记不存在" }
        check(deleteEntryRow(id) == 1)
        log.recipeId?.let { decrementCookCount(it) }
        log.sessionId?.let {
            deleteCompletedTimers(it)
            deleteCompletedSession(it)
        }
    }

    @Query("SELECT COUNT(*) FROM cook_logs WHERE source='USER'") fun personalCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM cook_logs WHERE source='LEGACY'") fun legacyCount(): Flow<Int>

    @Query("SELECT * FROM editor_drafts ORDER BY updatedAt DESC") fun drafts(): Flow<List<EditorDraftEntity>>
    @Query("SELECT $EDIT_COLUMNS, d.payload $VISIBLE_EDITS ORDER BY d.updatedAt DESC, listKey")
    fun searchableEdits(): Flow<List<DraftSearchRow>>

    @Query("""
        SELECT $EDIT_COLUMNS $VISIBLE_EDITS
        UNION ALL
        SELECT 'recipe:' || r.id, r.id, r.title, r.updatedAt, r.isDraft FROM recipes r
        WHERE NOT :editsOnly AND r.isDraft=1 AND r.trashedAt IS NULL AND r.origin!='BUILTIN'
          AND NOT EXISTS(SELECT 1 FROM editor_drafts d WHERE d.recipeId=r.id)
        ORDER BY updatedAt DESC, listKey LIMIT :limit
    """)
    fun draftListings(limit: Int, editsOnly: Boolean = false): Flow<List<DraftListing>>
    @Query("SELECT key FROM editor_drafts") suspend fun draftKeys(): List<String>
    @Query("UPDATE editor_drafts SET payload=:payload WHERE key=:key")
    suspend fun updateDraftPayload(key: String, payload: String)
    @Query("SELECT * FROM editor_drafts WHERE key=:key") suspend fun draft(key: String): EditorDraftEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveDraft(draft: EditorDraftEntity)
    @Query("DELETE FROM editor_drafts WHERE key=:key") suspend fun deleteDraft(key: String)
    @Query("DELETE FROM editor_drafts WHERE recipeId=:id") suspend fun deleteRecipeDraft(id: Long)

    @Query("SELECT * FROM cooking_sessions WHERE status IN ('ACTIVE','INTERRUPTED') ORDER BY startedAt DESC LIMIT 1")
    fun observeActive(): Flow<CookingSession?>
    @Query("SELECT * FROM cooking_sessions WHERE status IN ('ACTIVE','INTERRUPTED') ORDER BY startedAt DESC LIMIT 1")
    suspend fun active(): CookingSession?
    @Query("SELECT * FROM cooking_sessions WHERE id=:id") suspend fun session(id: String): CookingSession?
    @Query("SELECT * FROM cooking_sessions WHERE id=:id") fun observeSession(id: String): Flow<CookingSession?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveSession(session: CookingSession)
    @Query("UPDATE cooking_sessions SET status=:status WHERE id=:id") suspend fun setStatus(id: String, status: String)
    @Query("UPDATE cooking_sessions SET stepIndex=:step WHERE id=:id AND status='ACTIVE'") suspend fun setStep(id: String, step: Int)
    @Query("UPDATE cooking_sessions SET checkedJson=:checked WHERE id=:id") suspend fun setChecked(id: String, checked: String)
    @Query("SELECT * FROM cooking_timers WHERE sessionId=:id ORDER BY stepIndex") fun observeTimers(id: String): Flow<List<CookingTimer>>
    @Query("SELECT * FROM cooking_timers WHERE sessionId=:id") suspend fun timers(id: String): List<CookingTimer>
    @Query("SELECT * FROM cooking_timers WHERE state='RUNNING'") suspend fun runningTimers(): List<CookingTimer>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveTimer(timer: CookingTimer)
    @Query("UPDATE cooking_timers SET state='PAUSED',deadlineElapsed=NULL WHERE sessionId=:id") suspend fun pauseTimers(id: String)
    @Query("SELECT value FROM app_meta WHERE key=:key") suspend fun meta(key: String): String?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveMeta(meta: AppMeta)
}
