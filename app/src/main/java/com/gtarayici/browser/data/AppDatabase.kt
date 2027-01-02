package com.gtarayici.browser.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

const val DEFAULT_PROFILE_ID = "default"

/**
 * Bir tarayıcı profili. Her profilin GeckoView "contextId" değeri ayrıdır; böylece çerezler,
 * site verileri, oturumlar, geçmiş ve yer imleri profiller arasında tamamen ayrışır.
 * Varsayılan profilin contextId değeri null'dır (ilk sürümlerden kalan verilerle uyumlu).
 */
@Entity(tableName = "profiles")
data class Profile(
    @PrimaryKey val id: String,
    val name: String,
    val colorIndex: Int,
    val contextId: String?,
    val locked: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "history",
    primaryKeys = ["profileId", "url"],
    indices = [Index("lastVisited")],
)
data class HistoryEntry(
    val profileId: String,
    val url: String,
    val title: String,
    val lastVisited: Long,
    val visitCount: Int = 1,
)

@Entity(tableName = "bookmarks", indices = [Index(value = ["profileId", "url"], unique = true)])
data class Bookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: String = DEFAULT_PROFILE_ID,
    val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    /** Klasör adı; boşsa yer imi kök düzeydedir. */
    @ColumnInfo(defaultValue = "") val folder: String = "",
)

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY createdAt ASC")
    fun all(): Flow<List<Profile>>

    @Query("SELECT * FROM profiles ORDER BY createdAt ASC")
    suspend fun list(): List<Profile>

    @Upsert
    suspend fun upsert(profile: Profile)

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history WHERE profileId = :profileId ORDER BY lastVisited DESC LIMIT :limit")
    fun recent(profileId: String, limit: Int = 500): Flow<List<HistoryEntry>>

    /** Öneriler için aday listesi; eşleştirme Türkçe harfleri tanıyan [com.gtarayici.browser.search.TextMatch] ile yapılır. */
    @Query("SELECT * FROM history WHERE profileId = :profileId ORDER BY visitCount DESC, lastVisited DESC LIMIT :limit")
    suspend fun candidates(profileId: String, limit: Int = 2000): List<HistoryEntry>

    @Query("SELECT * FROM history WHERE profileId = :profileId AND url = :url")
    suspend fun find(profileId: String, url: String): HistoryEntry?

    @Upsert
    suspend fun upsert(entry: HistoryEntry)

    @Query("UPDATE history SET title = :title WHERE profileId = :profileId AND url = :url")
    suspend fun updateTitle(profileId: String, url: String, title: String)

    @Query("DELETE FROM history WHERE profileId = :profileId AND url = :url")
    suspend fun delete(profileId: String, url: String)

    @Query("DELETE FROM history WHERE profileId = :profileId")
    suspend fun clear(profileId: String)

    @Query("DELETE FROM history")
    suspend fun clearAll()

    @Query("DELETE FROM history WHERE lastVisited < :time")
    suspend fun deleteOlderThan(time: Long): Int

    @Query("SELECT * FROM history")
    suspend fun everything(): List<HistoryEntry>
}

/** Son kapatılan sekme (gizli sekmeler yazılmaz). */
@Entity(tableName = "closed_tabs", indices = [Index(value = ["profileId", "closedAt"])])
data class ClosedTab(
    @PrimaryKey val tabId: String,
    val profileId: String,
    val url: String,
    val title: String,
    val closedAt: Long,
)

@Dao
interface ClosedTabDao {
    @Query("SELECT * FROM closed_tabs WHERE profileId = :profileId ORDER BY closedAt DESC")
    fun recent(profileId: String): Flow<List<ClosedTab>>

    @Upsert
    suspend fun insert(tabs: List<ClosedTab>)

    @Query(
        "DELETE FROM closed_tabs WHERE profileId = :profileId AND tabId NOT IN " +
            "(SELECT tabId FROM closed_tabs WHERE profileId = :profileId ORDER BY closedAt DESC LIMIT :keep)",
    )
    suspend fun trim(profileId: String, keep: Int)

    @Query("DELETE FROM closed_tabs WHERE tabId IN (:ids)")
    suspend fun deleteTabs(ids: List<String>)

    @Query("DELETE FROM closed_tabs WHERE profileId = :profileId AND url = :url")
    suspend fun deletePage(profileId: String, url: String)

    @Query("DELETE FROM closed_tabs WHERE profileId = :profileId")
    suspend fun clear(profileId: String)

    @Query("DELETE FROM closed_tabs")
    suspend fun clearAll()

    @Query("DELETE FROM closed_tabs WHERE closedAt < :time")
    suspend fun deleteOlderThan(time: Long)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE profileId = :profileId ORDER BY createdAt DESC")
    fun all(profileId: String): Flow<List<Bookmark>>

    @Query("SELECT * FROM bookmarks WHERE profileId = :profileId AND url = :url")
    suspend fun find(profileId: String, url: String): Bookmark?

    @Query("SELECT EXISTS(SELECT 1 FROM bookmarks WHERE profileId = :profileId AND url = :url)")
    fun isBookmarked(profileId: String, url: String): Flow<Boolean>

    @Query("SELECT * FROM bookmarks WHERE profileId = :profileId ORDER BY createdAt DESC")
    suspend fun list(profileId: String): List<Bookmark>

    @Upsert
    suspend fun upsert(bookmark: Bookmark)

    @Query("DELETE FROM bookmarks WHERE profileId = :profileId AND url = :url")
    suspend fun deleteByUrl(profileId: String, url: String)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Klasörü yeniden adlandırır (boş ad: klasörü kaldırıp yer imlerini köke taşır). */
    @Query("UPDATE bookmarks SET folder = :newName WHERE profileId = :profileId AND folder = :oldName")
    suspend fun renameFolder(profileId: String, oldName: String, newName: String)

    @Query("DELETE FROM bookmarks WHERE profileId = :profileId")
    suspend fun clear(profileId: String)

    @Query("SELECT * FROM bookmarks")
    suspend fun everything(): List<Bookmark>
}

/**
 * Kayıtlı parola. Kullanıcı adı ve parola Android anahtar deposundaki anahtarla şifrelenmiş olarak tutulur
 * (bkz. passwords/LoginCrypto); site adresi aramak için açık tutulur.
 */
@Entity(tableName = "logins", indices = [Index(value = ["profileId", "host"])])
data class LoginRow(
    @PrimaryKey val guid: String,
    val profileId: String,
    val origin: String,
    val host: String,
    val formActionOrigin: String?,
    val httpRealm: String?,
    val usernameField: String,
    val passwordField: String,
    val username: String,
    val password: String,
    val timesUsed: Long,
    val timeCreated: Long,
    val timeLastUsed: Long,
    val timePasswordChanged: Long,
)

@Dao
interface LoginDao {
    @Query("SELECT * FROM logins WHERE profileId = :profileId ORDER BY host")
    fun all(profileId: String): Flow<List<LoginRow>>

    @Query("SELECT * FROM logins WHERE profileId = :profileId")
    suspend fun allOnce(profileId: String): List<LoginRow>

    @Query("SELECT * FROM logins")
    suspend fun everything(): List<LoginRow>

    @Query("SELECT * FROM logins WHERE guid = :guid")
    suspend fun get(guid: String): LoginRow?

    @Upsert
    suspend fun upsert(row: LoginRow)

    /** Tek işlemde yazılır: liste bir kez yenilenir, yarıda kesilirse hiçbiri yazılmamış olur. */
    @Upsert
    suspend fun upsertAll(rows: List<LoginRow>)

    /** Yalnızca şifreleme biçimi değişir; kayıt bu arada düzenlendiyse dokunulmaz. */
    @Query("UPDATE logins SET username = :user, password = :password WHERE guid = :guid AND username = :oldUser AND password = :oldPassword")
    suspend fun reseal(guid: String, oldUser: String, oldPassword: String, user: String, password: String)

    @Query("DELETE FROM logins WHERE guid = :guid")
    suspend fun delete(guid: String)

    @Query("DELETE FROM logins WHERE profileId = :profileId")
    suspend fun clear(profileId: String)
}

/**
 * Formlara doldurulan adres ya da kart. Bütün içeriği ([data]) Android anahtar deposundaki anahtarla şifrelidir; açık
 * duran tek bilgi türüdür (bkz. autofill/FormStore).
 */
@Entity(tableName = "form_entries", indices = [Index(value = ["profileId", "kind"])])
data class FormRow(
    @PrimaryKey val guid: String,
    val profileId: String,
    /** "address", "card" ya da "passkey". */
    val kind: String,
    val data: String,
    val timesUsed: Long,
    val timeCreated: Long,
    val timeLastUsed: Long,
)

@Dao
interface FormDao {
    @Query("SELECT * FROM form_entries WHERE profileId = :profileId AND kind = :kind ORDER BY timeLastUsed DESC")
    fun all(profileId: String, kind: String): Flow<List<FormRow>>

    @Query("SELECT * FROM form_entries WHERE profileId = :profileId AND kind = :kind ORDER BY timeLastUsed DESC")
    suspend fun allOnce(profileId: String, kind: String): List<FormRow>

    @Query("SELECT * FROM form_entries")
    suspend fun everything(): List<FormRow>

    @Query("SELECT * FROM form_entries WHERE guid = :guid")
    suspend fun get(guid: String): FormRow?

    @Upsert
    suspend fun upsert(row: FormRow)

    @Query("UPDATE form_entries SET data = :data WHERE guid = :guid AND data = :old")
    suspend fun reseal(guid: String, old: String, data: String)

    @Query("DELETE FROM form_entries WHERE guid = :guid")
    suspend fun delete(guid: String)

    @Query("DELETE FROM form_entries WHERE profileId = :profileId")
    suspend fun clear(profileId: String)
}

/** Sayfada vurgulanan yazı ve notu. Yeri, metnin kendisi ve hemen öncesi/sonrasıyla bulunur (bkz. marks.js). */
@Entity(tableName = "page_marks", indices = [Index(value = ["profileId", "page"])])
data class PageMark(
    @PrimaryKey val id: String,
    val profileId: String,
    /** Sayfanın sadeleştirilmiş adresi (bkz. marks/MarkPages.key). */
    val page: String,
    val url: String,
    val title: String,
    val quote: String,
    val before: String,
    val after: String,
    val color: String,
    val note: String,
    val createdAt: Long,
)

@Dao
interface PageMarkDao {
    @Query("SELECT * FROM page_marks WHERE profileId = :profileId ORDER BY createdAt DESC")
    fun all(profileId: String): Flow<List<PageMark>>

    @Query("SELECT * FROM page_marks WHERE profileId = :profileId AND page = :page ORDER BY createdAt")
    suspend fun forPage(profileId: String, page: String): List<PageMark>

    @Query("SELECT DISTINCT page FROM page_marks WHERE profileId = :profileId")
    fun pages(profileId: String): Flow<List<String>>

    @Query("SELECT * FROM page_marks WHERE id = :id")
    suspend fun get(id: String): PageMark?

    @Query("SELECT * FROM page_marks")
    suspend fun everything(): List<PageMark>

    @Upsert
    suspend fun upsert(mark: PageMark)

    @Query("DELETE FROM page_marks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM page_marks WHERE profileId = :profileId")
    suspend fun clear(profileId: String)
}

@Database(
    entities = [
        Profile::class, HistoryEntry::class, Bookmark::class, LoginRow::class, ClosedTab::class, FormRow::class, PageMark::class,
    ],
    version = 7,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun profiles(): ProfileDao

    abstract fun history(): HistoryDao

    abstract fun bookmarks(): BookmarkDao

    abstract fun logins(): LoginDao

    abstract fun closedTabs(): ClosedTabDao

    abstract fun forms(): FormDao

    abstract fun pageMarks(): PageMarkDao

    companion object {
        const val FILE = "gtarayici.db"

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, FILE)
                .addMigrations(*MIGRATIONS)
                .build()

        /** Her sürümden bir sonrakine geçiş; kullanıcının verisi korunur (bkz. Migrations.kt ve MigrationSqlTest). */
        val MIGRATIONS: Array<Migration> = MIGRATION_SQL.map { (from, statements) ->
            object : Migration(from, from + 1) {
                override fun migrate(db: SupportSQLiteDatabase) = statements.forEach(db::execSQL)
            }
        }.toTypedArray()
    }
}
