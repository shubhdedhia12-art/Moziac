package app.mozaic.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

@Entity(tableName = "photos")
data class PhotoRow(
    @PrimaryKey val id: Long,
    val modified: Long,
    val r: Int,
    val g: Int,
    val b: Int,
    val luminance: Float,
    val l: Float,
    val labA: Float,
    val labB: Float
)

@Dao
interface PhotoDao {
    @Query("SELECT * FROM photos ORDER BY id")
    suspend fun all(): List<PhotoRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rows: List<PhotoRow>)

    @Query("DELETE FROM photos WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("DELETE FROM photos")
    suspend fun clear()
}

@Database(entities = [PhotoRow::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun photos(): PhotoDao

    companion object {
        @Volatile
        private var instance: Db? = null

        fun get(context: Context): Db = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, Db::class.java, "mozaic.db")
                .build().also { instance = it }
        }
    }
}
