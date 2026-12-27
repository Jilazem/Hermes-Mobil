package com.hermes.mobile.data.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.flow.Flow

/**
 * Bağımsız Akış (X + Cron) öğesi — Room tablosu.
 *
 * `saved` ve `dismissed` bayrakları kullanıcıya aittir; yeni akış sayfaları
 * indirildiğinde [FeedDao.upsertFreshItems] bu bayrakları ASLA ezmez.
 */
@Entity(
    tableName = "feed_items",
    indices = [
        Index(value = ["source", "dismissed", "published_at_ms"]),
        Index(value = ["saved", "dismissed", "published_at_ms"]),
    ],
)
data class FeedItemEntity(
    @PrimaryKey val id: String,
    /** `"x"` veya `"cron"` */
    val source: String,
    val author: String = "",
    val handle: String = "",
    val title: String = "",
    val summary: String = "",
    /** X zincir (thread) metni veya cron tam özeti. */
    @ColumnInfo(name = "thread_text") val threadText: String = "",
    /** `"none" | "photo" | "video" | "gif"` */
    @ColumnInfo(name = "media_type") val mediaType: String = "none",
    /** JSON dizi olarak görsel / önizleme URL'leri. */
    @ColumnInfo(name = "image_urls_json") val imageUrlsJson: String = "[]",
    @ColumnInfo(name = "source_url") val sourceUrl: String = "",
    @ColumnInfo(name = "session_id") val sessionId: String? = null,
    @ColumnInfo(name = "page_key") val pageKey: String = "",
    @ColumnInfo(name = "published_at_ms") val publishedAtMs: Long = 0L,
    val saved: Boolean = false,
    val dismissed: Boolean = false,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long = 0L,
)

/** Anlık çevrimdışı tam metin arama (FTS4) sanal tablosu. */
@Fts4(contentEntity = FeedItemEntity::class)
@Entity(tableName = "feed_items_fts")
data class FeedItemFtsEntity(
    val author: String,
    val handle: String,
    val title: String,
    val summary: String,
    @ColumnInfo(name = "thread_text") val threadText: String,
)

/**
 * 2+1 esnek proje ağacı:
 * - Üstte tek dokunuşluk yatay **Alan/Kategori Çipi** (`domain`),
 * - Altında **Proje** (`parentProjectId == null`),
 * - Yalnızca gerektiğinde en fazla 1 seviye **Alt-Proje** (`parentProjectId != null`).
 */
@Entity(
    tableName = "projects",
    indices = [
        Index(value = ["domain", "pinned", "updated_at_ms"]),
        Index(value = ["parent_project_id"]),
    ],
)
data class ProjectEntity(
    @PrimaryKey val id: String,
    val domain: String,
    @ColumnInfo(name = "parent_project_id") val parentProjectId: String? = null,
    val name: String,
    val description: String = "",
    @ColumnInfo(name = "system_note") val systemNote: String = "",
    @ColumnInfo(name = "default_model") val defaultModel: String = "",
    @ColumnInfo(name = "default_profile") val defaultProfile: String = "",
    @ColumnInfo(name = "workspace_path") val workspacePath: String = "",
    val pinned: Boolean = false,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long = 0L,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long = 0L,
    /**
     * v2: Mac'te arşivlenen/silinen proje telefonda SİLİNMEZ, gizlenir. Alt projeler,
     * notlar ve sohbet bağları yalnız telefonda durduğundan silmek geri alınamazdı.
     */
    @ColumnInfo(name = "archived", defaultValue = "0") val archived: Boolean = false,
    /** v3: alanı kullanıcı seçtiyse eşitleme ada bakıp başka alana taşımaz. */
    @ColumnInfo(name = "domain_locked", defaultValue = "0") val domainLocked: Boolean = false,
    /** v3: dava şablonu — mahkeme, esas no ve sonraki duruşma (epoch ms, yoksa 0). */
    @ColumnInfo(name = "case_court", defaultValue = "''") val caseCourt: String = "",
    @ColumnInfo(name = "case_number", defaultValue = "''") val caseNumber: String = "",
    @ColumnInfo(name = "hearing_at_ms", defaultValue = "0") val hearingAtMs: Long = 0L,
)

/** Gateway sohbet ID'si ↔ Proje/Alt-Proje eşlemesi. */
@Entity(
    tableName = "session_project_map",
    indices = [Index(value = ["project_id"])],
)
data class SessionProjectMapEntity(
    @PrimaryKey @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "project_id") val projectId: String,
    @ColumnInfo(name = "assigned_at_ms") val assignedAtMs: Long = 0L,
)

@Dao
interface FeedDao {
    @Query("SELECT * FROM feed_items WHERE source = :source AND dismissed = 0 ORDER BY published_at_ms DESC LIMIT :limit")
    fun observeBySource(source: String, limit: Int = 200): Flow<List<FeedItemEntity>>

    /** Gece işi için tek seferlik okuma (gizlenenler hariç). */
    @Query("SELECT * FROM feed_items WHERE source = :source AND dismissed = 0 ORDER BY published_at_ms DESC LIMIT :limit")
    suspend fun listBySource(source: String, limit: Int = 200): List<FeedItemEntity>

    @Query("SELECT * FROM feed_items WHERE saved = 1 AND dismissed = 0 ORDER BY updated_at_ms DESC, published_at_ms DESC LIMIT :limit")
    fun observeSaved(limit: Int = 200): Flow<List<FeedItemEntity>>

    @Query(
        """
        SELECT f.* FROM feed_items f
        JOIN feed_items_fts fts ON f.rowid = fts.rowid
        WHERE feed_items_fts MATCH :ftsQuery AND f.dismissed = 0
        ORDER BY f.published_at_ms DESC LIMIT :limit
        """
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 100): List<FeedItemEntity>

    @Query("SELECT id FROM feed_items WHERE saved = 1")
    suspend fun savedIds(): List<String>

    @Query("SELECT id FROM feed_items WHERE dismissed = 1")
    suspend fun dismissedIds(): List<String>

    @Query("SELECT COUNT(*) FROM feed_items WHERE source = :source AND dismissed = 0")
    suspend fun countVisibleBySource(source: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<FeedItemEntity>): List<Long>

    @Query(
        """
        UPDATE feed_items
        SET author = :author, handle = :handle, title = :title, summary = :summary,
            thread_text = :threadText, media_type = :mediaType, image_urls_json = :imageUrlsJson,
            source_url = :sourceUrl, session_id = :sessionId, page_key = :pageKey,
            published_at_ms = :publishedAtMs
        WHERE id = :id
        """
    )
    suspend fun updateContentPreservingFlags(
        id: String,
        author: String,
        handle: String,
        title: String,
        summary: String,
        threadText: String,
        mediaType: String,
        imageUrlsJson: String,
        sourceUrl: String,
        sessionId: String?,
        pageKey: String,
        publishedAtMs: Long,
    )

    /** Yeni akış verisini kullanıcı favori/gizli bayraklarını BOZMADAN yazar. */
    @Transaction
    suspend fun upsertFreshItems(items: List<FeedItemEntity>) {
        val inserted = insertIgnore(items)
        for (i in items.indices) {
            if (inserted[i] == -1L) {
                val it = items[i]
                updateContentPreservingFlags(
                    id = it.id,
                    author = it.author,
                    handle = it.handle,
                    title = it.title,
                    summary = it.summary,
                    threadText = it.threadText,
                    mediaType = it.mediaType,
                    imageUrlsJson = it.imageUrlsJson,
                    sourceUrl = it.sourceUrl,
                    sessionId = it.sessionId,
                    pageKey = it.pageKey,
                    publishedAtMs = it.publishedAtMs,
                )
            }
        }
    }

    @Query("UPDATE feed_items SET saved = :saved, updated_at_ms = :nowMs WHERE id = :id")
    suspend fun setSaved(id: String, saved: Boolean, nowMs: Long)

    @Query("UPDATE feed_items SET dismissed = 1, saved = 0, updated_at_ms = :nowMs WHERE id = :id")
    suspend fun dismiss(id: String, nowMs: Long)

    @Query("UPDATE feed_items SET dismissed = 0, updated_at_ms = :nowMs WHERE id = :id")
    suspend fun restore(id: String, nowMs: Long)

    @Transaction
    suspend fun applyRemoteSyncFlags(savedIds: Set<String>, dismissedIds: Set<String>, nowMs: Long) {
        for (id in savedIds) setSaved(id, true, nowMs)
        for (id in dismissedIds) dismiss(id, nowMs)
    }
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects WHERE archived = 0 ORDER BY pinned DESC, updated_at_ms DESC, name ASC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects")
    suspend fun listAllOnce(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    /** Dava şablonunda duruşma tarihi girilmiş, gizlenmemiş projeler (yakın olan önce). */
    @Query("SELECT * FROM projects WHERE archived = 0 AND hearing_at_ms >= :fromMs ORDER BY hearing_at_ms ASC")
    fun observeUpcomingHearings(fromMs: Long): Flow<List<ProjectEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ProjectEntity)

    @Query("UPDATE projects SET pinned = :pinned, updated_at_ms = :nowMs WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean, nowMs: Long)

    /** Projeyi alt projeleriyle birlikte gizler ya da geri getirir; hiçbir satır silinmez. */
    @Query("UPDATE projects SET archived = :archived WHERE id = :id OR parent_project_id = :id")
    suspend fun setArchivedWithChildren(id: String, archived: Boolean)

    @Query("UPDATE projects SET parent_project_id = :newParentId WHERE parent_project_id = :oldParentId")
    suspend fun reparentChildren(oldParentId: String, newParentId: String)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM projects WHERE id = :id OR parent_project_id = :id")
    suspend fun deleteProjectAndChildren(id: String)

    /** Gizlenmiş projenin sohbetleri "projesiz" görünür; bağ satırı durur, proje dönünce geri gelir. */
    @Query("SELECT * FROM session_project_map WHERE project_id NOT IN (SELECT id FROM projects WHERE archived = 1)")
    fun observeSessionMappings(): Flow<List<SessionProjectMapEntity>>

    @Query("SELECT * FROM session_project_map")
    suspend fun listSessionMappingsOnce(): List<SessionProjectMapEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun assignSession(mapping: SessionProjectMapEntity)

    @Query("UPDATE session_project_map SET project_id = :newProjectId WHERE project_id = :oldProjectId")
    suspend fun remapSessions(oldProjectId: String, newProjectId: String)

    @Query("DELETE FROM session_project_map WHERE project_id = :projectId")
    suspend fun clearSessionsForProject(projectId: String)

    @Query("DELETE FROM session_project_map WHERE session_id = :sessionId")
    suspend fun unassignSession(sessionId: String)
}

@Database(
    entities = [
        FeedItemEntity::class,
        FeedItemFtsEntity::class,
        ProjectEntity::class,
        SessionProjectMapEntity::class,
    ],
    version = HermesDatabase.VERSION,
    exportSchema = true,
)
abstract class HermesDatabase : RoomDatabase() {
    abstract fun feedDao(): FeedDao
    abstract fun projectDao(): ProjectDao

    companion object {
        const val VERSION = 3
        private const val FILE_NAME = "hermes_v9.db"

        /** v2: `projects.archived`. */
        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `projects` ADD COLUMN `archived` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Şema değişince buraya adım eklenir ve [VERSION] artırılır. Veri silen yedek yol
         * KASITLI olarak yok: eksik adım testte patlar, kullanıcının verisini götürmez.
         */
        /** v3: alan kilidi ve dava şablonu (mahkeme, esas no, duruşma). Satır silinmez. */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `projects` ADD COLUMN `domain_locked` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `projects` ADD COLUMN `case_court` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `projects` ADD COLUMN `case_number` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `projects` ADD COLUMN `hearing_at_ms` INTEGER NOT NULL DEFAULT 0")
            }
        }

        internal val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)

        /** Geçişten önce dosyaların kopyası alınır; bir şey ters giderse eski hâl durur. */
        internal fun backupBeforeMigration(context: Context, name: String = FILE_NAME): File? {
            val db = context.getDatabasePath(name)
            if (!db.isFile || db.length() < 100L) return null
            val from = runCatching {
                RandomAccessFile(db, "r").use { it.seek(60L); it.readInt() }
            }.getOrNull() ?: return null
            if (from <= 0 || from >= VERSION) return null
            val dir = File(context.filesDir, "db-yedek/$name-v$from")
            if (File(dir, name).isFile) return dir
            return runCatching {
                dir.mkdirs()
                listOf("-wal", "-shm", "").forEach { suffix ->
                    val source = File(db.path + suffix)
                    if (source.isFile) source.copyTo(File(dir, name + suffix), overwrite = true)
                }
                dir
            }.onFailure { com.hermes.mobile.data.DiagLog.w("db", "geçiş öncesi yedek alınamadı: ${it.javaClass.simpleName}") }.getOrNull()
        }

        @Volatile
        private var instance: HermesDatabase? = null

        fun get(context: Context): HermesDatabase =
            instance ?: synchronized(this) {
                instance ?: run {
                    backupBeforeMigration(context.applicationContext)
                    open(context.applicationContext, FILE_NAME)
                }.also { instance = it }
            }

        internal fun open(context: Context, name: String): HermesDatabase =
            Room.databaseBuilder(context, HermesDatabase::class.java, name)
                .addMigrations(*MIGRATIONS)
                .build()

        /** Birim/Robolectric testleri için bellek içi izole veritabanı. */
        internal fun inMemory(context: Context): HermesDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, HermesDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
