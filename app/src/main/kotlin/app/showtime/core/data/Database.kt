package app.showtime.core.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.DatabaseView
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import app.showtime.core.model.VolumeKind
import kotlinx.coroutines.flow.Flow

/** A drive this app has seen. It stays here when the drive is out, so its films can be shown in grey. */
@Entity(tableName = "volumes")
data class VolumeRow(
    @PrimaryKey val id: String,
    val kind: VolumeKind,
    val mounted: Boolean,
    val totalBytes: Long,
    val usedBytes: Long,
    val lastSeenAt: Long,
)

/** A folder the viewer opened for us because the unit does not list that drive. */
@Entity(tableName = "folder_grants")
data class FolderGrantRow(
    @PrimaryKey val treeUri: String,
    val volumeId: String,
    val grantedAt: Long,
)

/**
 * A video file. [path] is its place on the drive ("Films/Sintel_4K.webm") and with the volume is what
 * makes it the same film after a new scan, so the place reached is kept even when Android gives it a new uri.
 */
@Entity(
    tableName = "videos",
    indices = [Index("volumeId", "path", unique = true), Index("volumeId", "folder"), Index("lastPlayedAt")],
    foreignKeys = [
        ForeignKey(VolumeRow::class, parentColumns = ["id"], childColumns = ["volumeId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class VideoRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val volumeId: String,
    val path: String,
    val uri: String,
    val title: String,
    val fileName: String,
    val folder: String?,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val addedAt: Long,
    val modifiedAt: Long,
    val fromCamera: Boolean,
    val subtitleLanguages: List<String>,
    val positionMs: Long = 0,
    val watched: Boolean = false,
    val lastPlayedAt: Long? = null,
)

/**
 * What a new scan may change. The viewer's own marks are left alone, and so are the subtitle languages: those come
 * from reading the film and its subtitle files ([VideoDao.setSubtitleLanguages]), which a scan does not do.
 */
data class ScannedRow(
    val id: Long,
    val uri: String,
    val title: String,
    val folder: String?,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val addedAt: Long,
    val modifiedAt: Long,
    val fromCamera: Boolean,
)

/** A video together with what its drive says about it. */
@DatabaseView(
    viewName = "videos_with_volume",
    value = "SELECT v.*, d.kind AS volumeKind, d.mounted AS mounted FROM videos v JOIN volumes d ON d.id = v.volumeId",
)
data class VideoView(
    val id: Long,
    val volumeId: String,
    val path: String,
    val uri: String,
    val title: String,
    val fileName: String,
    val folder: String?,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val addedAt: Long,
    val modifiedAt: Long,
    val fromCamera: Boolean,
    val subtitleLanguages: List<String>,
    val positionMs: Long,
    val watched: Boolean,
    val lastPlayedAt: Long?,
    val volumeKind: VolumeKind,
    val mounted: Boolean,
)

@Entity(
    tableName = "queue",
    indices = [Index("videoId")],
    foreignKeys = [
        ForeignKey(VideoRow::class, parentColumns = ["id"], childColumns = ["videoId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class QueueRow(
    @PrimaryKey(autoGenerate = true) val entryId: Long = 0,
    val videoId: Long,
    val position: Int,
)

data class QueueView(
    val entryId: Long,
    @androidx.room.Embedded val video: VideoView,
)

/** What the viewer picked inside one film. */
@Entity(
    tableName = "track_choices",
    foreignKeys = [
        ForeignKey(VideoRow::class, parentColumns = ["id"], childColumns = ["videoId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class TrackChoiceRow(
    @PrimaryKey val videoId: Long,
    val subtitleTrack: String?,
    val subtitlesOff: Boolean,
    val audioTrack: String?,
    val subtitleOffsetMs: Long,
)

/** One subtitle line. */
@Entity(
    tableName = "subtitle_lines",
    indices = [Index("videoId", "startMs")],
    foreignKeys = [
        ForeignKey(VideoRow::class, parentColumns = ["id"], childColumns = ["videoId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class SubtitleLineRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val id: Long = 0,
    val videoId: Long,
    val language: String?,
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/** The words of [SubtitleLineRow], for searching. Accents and capitals do not matter. */
@Fts4(contentEntity = SubtitleLineRow::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "subtitle_words")
data class SubtitleWordsRow(val text: String)

/** Which films have had their subtitles read, and from which version of the file. */
@Entity(
    tableName = "subtitle_index",
    foreignKeys = [
        ForeignKey(VideoRow::class, parentColumns = ["id"], childColumns = ["videoId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class SubtitleIndexRow(
    @PrimaryKey val videoId: Long,
    /** Size and date of the film and its subtitle files. When it differs, read them again. */
    val stamp: String,
    val lineCount: Int,
    val indexedAt: Long,
)

@Entity(tableName = "recent_searches")
data class RecentSearchRow(@PrimaryKey val words: String, val usedAt: Long)

@Dao
interface VolumeDao {
    @Query("SELECT * FROM volumes ORDER BY CASE kind WHEN 'USB' THEN 0 WHEN 'SD' THEN 1 ELSE 2 END, id")
    fun observe(): Flow<List<VolumeRow>>

    @Query("SELECT * FROM volumes")
    suspend fun all(): List<VolumeRow>

    @Upsert
    suspend fun upsert(row: VolumeRow)

    @Query("UPDATE volumes SET mounted = (id IN (:ids))")
    suspend fun setMounted(ids: List<String>)

    @Query("DELETE FROM volumes WHERE id = :id")
    suspend fun forget(id: String)

    @Query("SELECT volumeId, COUNT(*) AS count FROM videos GROUP BY volumeId")
    fun observeCounts(): Flow<List<VolumeCount>>

    @Query("SELECT * FROM folder_grants")
    suspend fun grants(): List<FolderGrantRow>

    @Upsert
    suspend fun saveGrant(row: FolderGrantRow)

    @Query("DELETE FROM folder_grants WHERE treeUri = :treeUri")
    suspend fun removeGrant(treeUri: String)
}

data class VolumeCount(val volumeId: String, val count: Int)

@Dao
interface VideoDao {
    @Query("SELECT * FROM videos_with_volume WHERE :volumeId IS NULL OR volumeId = :volumeId ORDER BY addedAt DESC, id DESC")
    fun observe(volumeId: String?): Flow<List<VideoView>>

    @Query("SELECT * FROM videos_with_volume WHERE id = :id")
    fun observeOne(id: Long): Flow<VideoView?>

    @Query("SELECT * FROM videos_with_volume WHERE id = :id")
    suspend fun find(id: Long): VideoView?

    @Query("SELECT id, path, durationMs, sizeBytes, modifiedAt FROM videos WHERE volumeId = :volumeId")
    suspend fun stored(volumeId: String): List<StoredFile>

    @Insert
    suspend fun insert(row: VideoRow): Long

    @Update(entity = VideoRow::class)
    suspend fun updateScanned(row: ScannedRow)

    @Query("DELETE FROM videos WHERE id = :id")
    suspend fun remove(id: Long)

    @Query("UPDATE videos SET positionMs = :positionMs, lastPlayedAt = :at, watched = 0 WHERE id = :id")
    suspend fun savePosition(id: Long, positionMs: Long, at: Long)

    @Query(
        "UPDATE videos SET watched = :watched, positionMs = 0, " +
            "lastPlayedAt = CASE WHEN :watched THEN :at ELSE lastPlayedAt END WHERE id = :id",
    )
    suspend fun markWatched(id: Long, watched: Boolean, at: Long)

    /** The same file under another name. No other film may have it. */
    @Query("UPDATE videos SET path = :path, fileName = :fileName WHERE id = :id")
    suspend fun rename(id: Long, path: String, fileName: String)

    /** How many rows it changed. */
    @Query("UPDATE videos SET durationMs = :ms WHERE id = :id AND (durationMs <= 0 OR durationMs = :instead)")
    suspend fun saveLength(id: Long, ms: Long, instead: Long): Int

    @Query("UPDATE videos SET subtitleLanguages = :languages WHERE id = :id")
    suspend fun setSubtitleLanguages(id: Long, languages: List<String>)

    @Query("SELECT * FROM track_choices WHERE videoId = :videoId")
    suspend fun trackChoice(videoId: Long): TrackChoiceRow?

    @Upsert
    suspend fun saveTrackChoice(row: TrackChoiceRow)

    /** Keeps what the viewer did, adds what is new, and drops files which are gone. */
    @Transaction
    suspend fun replaceScan(volumeId: String, rows: List<VideoRow>, removeMissing: Boolean) {
        val known = stored(volumeId).associateBy { it.path }
        for (row in rows) {
            val old = known[row.path]
            if (old == null) {
                insert(row.copy(id = 0, volumeId = volumeId))
            } else {
                // The player may have found out the length since the scan looked. It holds while the file is the same.
                val same = old.sizeBytes == row.sizeBytes && old.modifiedAt == row.modifiedAt
                val length = if (row.durationMs <= 0 && same) old.durationMs else row.durationMs
                updateScanned(
                    ScannedRow(
                        old.id, row.uri, row.title, row.folder, length, row.width, row.height, row.sizeBytes,
                        row.addedAt, row.modifiedAt, row.fromCamera,
                    ),
                )
            }
        }
        if (removeMissing) {
            val seen = rows.mapTo(HashSet()) { it.path }
            known.filterKeys { it !in seen }.values.forEach { remove(it.id) }
        }
    }
}

/** What is known of a file before a scan changes it. */
data class StoredFile(val id: Long, val path: String, val durationMs: Long, val sizeBytes: Long, val modifiedAt: Long)

@Dao
interface QueueDao {
    @Query("SELECT q.entryId, v.* FROM queue q JOIN videos_with_volume v ON v.id = q.videoId ORDER BY q.position, q.entryId")
    fun observe(): Flow<List<QueueView>>

    @Query("SELECT q.entryId, v.* FROM queue q JOIN videos_with_volume v ON v.id = q.videoId ORDER BY q.position, q.entryId")
    suspend fun views(): List<QueueView>

    @Query("SELECT EXISTS(SELECT 1 FROM videos WHERE id = :videoId)")
    suspend fun hasVideo(videoId: Long): Boolean

    @Query("SELECT * FROM videos_with_volume WHERE id = :videoId")
    suspend fun film(videoId: Long): VideoView?

    @Query("SELECT * FROM queue ORDER BY position, entryId")
    suspend fun rows(): List<QueueRow>

    @Insert
    suspend fun insert(row: QueueRow): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun write(rows: List<QueueRow>)

    @Query("DELETE FROM queue")
    suspend fun clear()

    @Query("DELETE FROM queue WHERE entryId = :entryId")
    suspend fun delete(entryId: Long)

    /** Reads the list, changes it, and writes it back with fresh positions, in one step. */
    @Transaction
    suspend fun edit(change: suspend (MutableList<QueueRow>) -> Unit) {
        val rows = rows().toMutableList()
        change(rows)
        clear()
        write(rows.mapIndexed { i, row -> row.copy(position = i) })
    }
}

@Dao
interface SubtitleDao {
    @Insert
    suspend fun insert(lines: List<SubtitleLineRow>)

    @Query("DELETE FROM subtitle_lines WHERE videoId = :videoId")
    suspend fun removeLines(videoId: Long)

    @Query("SELECT * FROM subtitle_index WHERE videoId = :videoId")
    suspend fun index(videoId: Long): SubtitleIndexRow?

    @Upsert
    suspend fun saveIndex(row: SubtitleIndexRow)

    @Transaction
    suspend fun replace(index: SubtitleIndexRow, lines: List<SubtitleLineRow>) {
        removeLines(index.videoId)
        insert(lines)
        saveIndex(index)
    }

    /** Films that can play first. [match] is an FTS expression; build it with [ftsQuery]. */
    @Query(
        "SELECT l.* FROM subtitle_lines l JOIN subtitle_words w ON w.docid = l.rowid " +
            "JOIN videos_with_volume v ON v.id = l.videoId WHERE subtitle_words MATCH :match " +
            "ORDER BY v.mounted DESC, l.videoId, l.startMs, l.rowid LIMIT :limit OFFSET :offset",
    )
    suspend fun find(match: String, limit: Int = 200, offset: Int = 0): List<SubtitleLineRow>
}

/** Turns what someone typed into a safe FTS expression: every word must be there, the last may be unfinished. */
fun ftsQuery(words: String): String? = words
    .split(Regex("[^\\p{L}\\p{N}]+"))
    .filter { it.isNotEmpty() }
    .takeIf { it.isNotEmpty() }
    ?.let { list -> list.mapIndexed { i, w -> if (i == list.lastIndex) "$w*" else "\"$w\"" }.joinToString(" ") }

@Dao
interface RecentSearchDao {
    @Query("SELECT words FROM recent_searches ORDER BY usedAt DESC LIMIT :limit")
    fun observe(limit: Int): Flow<List<String>>

    @Upsert
    suspend fun save(row: RecentSearchRow)

    @Query("DELETE FROM recent_searches")
    suspend fun clear()

    @Insert
    suspend fun restore(rows: List<RecentSearchRow>)
}

class Converters {
    // Language tags hold no line breaks.
    @TypeConverter fun toText(list: List<String>): String = list.joinToString("\n")
    @TypeConverter fun toList(text: String): List<String> = if (text.isEmpty()) emptyList() else text.split("\n")
}

@Database(
    entities = [
        VolumeRow::class, FolderGrantRow::class, VideoRow::class, QueueRow::class, TrackChoiceRow::class,
        SubtitleLineRow::class, SubtitleWordsRow::class, SubtitleIndexRow::class, RecentSearchRow::class,
    ],
    views = [VideoView::class],
    version = 1,
)
@TypeConverters(Converters::class)
abstract class ShowtimeDatabase : RoomDatabase() {
    abstract fun volumes(): VolumeDao
    abstract fun videos(): VideoDao
    abstract fun queue(): QueueDao
    abstract fun subtitles(): SubtitleDao
    abstract fun recentSearches(): RecentSearchDao

    companion object {
        fun open(context: Context): ShowtimeDatabase =
            Room.databaseBuilder(context, ShowtimeDatabase::class.java, "showtime.db").build()
    }
}
