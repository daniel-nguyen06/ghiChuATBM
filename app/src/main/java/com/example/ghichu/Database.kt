package com.example.ghichu

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.ColumnInfo
import kotlinx.coroutines.flow.Flow
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Bảng người dùng cục bộ. Mật khẩu do Firebase Authentication quản lý nên ở đây KHÔNG có mật khẩu
 * (passwordHash/salt để rỗng); bảng chỉ giữ liên kết tới uid Firebase và PIN của ghi chú.
 */
@Entity(
    tableName = "users",
    indices = [Index(value = ["email"], unique = true), Index(value = ["firebaseUid"], unique = true)]
)
data class UserEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val email: String,
    val displayName: String,
    val passwordHash: String,   // Base64 của PBKDF2-HMAC-SHA256
    val salt: String,           // Base64, 16 byte ngẫu nhiên
    val iterations: Int,        // số vòng lặp PBKDF2 (lưu lại để sau này nâng cấp được)
    val createdAt: Long,
    val failedAttempts: Int = 0, // chống dò mật khẩu
    val lockedUntil: Long = 0,
    val pinHash: String? = null,
    val pinSalt: String? = null,
    @ColumnInfo(defaultValue = "0") val pinIterations: Int = 0,
    @ColumnInfo(defaultValue = "0") val pinFailed: Int = 0,
    @ColumnInfo(defaultValue = "0") val pinLockedUntil: Long = 0,
    // Các cột recovery* không còn dùng (xác thực chuyển sang Firebase), giữ lại để không phải xóa cột
    val recoveryHash: String? = null,
    val recoverySalt: String? = null,
    @ColumnInfo(defaultValue = "0") val recoveryIterations: Int = 0,
    // uid của tài khoản Firebase tương ứng với hàng này; ghi chú vẫn khóa theo id cục bộ
    val firebaseUid: String? = null
)

/**
 * Bảng ghi chú. Tiêu đề và nội dung được mã hóa AES-256-GCM trước khi ghi xuống DB,
 * nên mở file .db ra cũng chỉ thấy chuỗi Base64 vô nghĩa.
 */
@Entity(
    tableName = "notes",
    foreignKeys = [
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["userId"])]
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val userId: Long,
    val titleEnc: String,
    val contentEnc: String,
    val createdAt: Long,
    val isFavorite: Boolean,
    @ColumnInfo(defaultValue = "0") val isLocked: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isHidden: Boolean = false,
    // Thời điểm tự xóa (mili giây); 0 = không hẹn giờ
    @ColumnInfo(defaultValue = "0") val expiresAt: Long = 0
)

@Dao
interface UserDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(user: UserEntity): Long

    @Query("SELECT * FROM users WHERE email = :email LIMIT 1")
    suspend fun findByEmail(email: String): UserEntity?

    @Query("SELECT * FROM users WHERE firebaseUid = :uid LIMIT 1")
    suspend fun findByUid(uid: String): UserEntity?

    @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): UserEntity?

    @Update
    suspend fun update(user: UserEntity)
}

@Dao
interface NoteDao {
    // Luôn lọc theo userId: người dùng này không thể đọc ghi chú của người khác.
    // hidden = false: danh sách thường; hidden = true: kho ghi chú ẩn
    @Query("SELECT * FROM notes WHERE userId = :userId AND isHidden = :hidden ORDER BY createdAt DESC")
    fun observe(userId: Long, hidden: Boolean): Flow<List<NoteEntity>>

    @Insert
    suspend fun insert(note: NoteEntity): Long

    @Query("UPDATE notes SET isFavorite = :favorite WHERE id = :id AND userId = :userId")
    suspend fun setFavorite(id: Long, userId: Long, favorite: Boolean)

    @Query("SELECT * FROM notes WHERE id = :id AND userId = :userId LIMIT 1")
    suspend fun find(id: Long, userId: Long): NoteEntity?

    // Sửa ghi chú: không đụng tới createdAt nên ngày tạo được giữ nguyên.
    @Query(
        "UPDATE notes SET titleEnc = :titleEnc, contentEnc = :contentEnc, " +
                "isFavorite = :favorite, isLocked = :locked, isHidden = :hidden, expiresAt = :expiresAt " +
                "WHERE id = :id AND userId = :userId"
    )
    suspend fun updateContent(
        id: Long, userId: Long, titleEnc: String, contentEnc: String,
        favorite: Boolean, locked: Boolean, hidden: Boolean, expiresAt: Long
    )

    // Xóa ghi chú hẹn giờ đã đến hạn; trả về số ghi chú đã xóa
    @Query("DELETE FROM notes WHERE userId = :userId AND expiresAt > 0 AND expiresAt <= :now")
    suspend fun deleteExpired(userId: Long, now: Long): Int

    @Query("SELECT COUNT(*) FROM notes WHERE userId = :userId AND isLocked = 1")
    suspend fun countLocked(userId: Long): Int

    @Query("SELECT COUNT(*) FROM notes WHERE userId = :userId AND isHidden = 1")
    suspend fun countHidden(userId: Long): Int

    @Query("SELECT COUNT(*) FROM notes WHERE userId = :userId AND expiresAt > 0")
    suspend fun countTimed(userId: Long): Int

    @Query("DELETE FROM notes WHERE id = :id AND userId = :userId")
    suspend fun delete(id: Long, userId: Long)
}

/**
 * Nhật ký hoạt động bảo mật. Mỗi dòng chứa hash của dòng liền trước (chuỗi hash như blockchain thu nhỏ),
 * nên sửa hoặc xóa một dòng ở giữa sẽ bị phát hiện khi kiểm tra toàn vẹn.
 * Không có khóa ngoại để vẫn ghi được các sự kiện liên quan tới tài khoản.
 */
@Entity(tableName = "audit_log", indices = [Index(value = ["userId"])])
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val userId: Long,
    val type: String,
    val detail: String,
    val occurredAt: Long,
    val prevHash: String,
    val hash: String
)

@Dao
interface AuditDao {
    @Insert suspend fun insert(e: AuditEntity): Long

    @Query("SELECT * FROM audit_log WHERE userId = :userId ORDER BY id DESC LIMIT :limit")
    fun observe(userId: Long, limit: Int): Flow<List<AuditEntity>>

    @Query("SELECT * FROM audit_log WHERE userId = :userId ORDER BY id DESC LIMIT 1")
    suspend fun last(userId: Long): AuditEntity?

    @Query("SELECT * FROM audit_log WHERE userId = :userId ORDER BY id ASC")
    suspend fun all(userId: Long): List<AuditEntity>

    @Query("SELECT COUNT(*) FROM audit_log WHERE userId = :userId AND type = :type AND occurredAt > :since")
    suspend fun countSince(userId: Long, type: String, since: Long): Int

    @Query("SELECT MAX(occurredAt) FROM audit_log WHERE userId = :userId AND type = :type")
    suspend fun lastAt(userId: Long, type: String): Long?
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sessions` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`userId` INTEGER NOT NULL, `tokenHash` TEXT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, `expiresAt` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`userId`) REFERENCES `users`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sessions_userId` ON `sessions` (`userId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sessions_tokenHash` ON `sessions` (`tokenHash`)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notes ADD COLUMN isLocked INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE users ADD COLUMN pinHash TEXT")
        db.execSQL("ALTER TABLE users ADD COLUMN pinSalt TEXT")
        db.execSQL("ALTER TABLE users ADD COLUMN pinIterations INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE users ADD COLUMN pinFailed INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE users ADD COLUMN pinLockedUntil INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE users ADD COLUMN recoveryHash TEXT")
        db.execSQL("ALTER TABLE users ADD COLUMN recoverySalt TEXT")
        db.execSQL("ALTER TABLE users ADD COLUMN recoveryIterations INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE notes ADD COLUMN isHidden INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE notes ADD COLUMN expiresAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `audit_log` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`userId` INTEGER NOT NULL, `type` TEXT NOT NULL, `detail` TEXT NOT NULL, " +
                    "`occurredAt` INTEGER NOT NULL, `prevHash` TEXT NOT NULL, `hash` TEXT NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_log_userId` ON `audit_log` (`userId`)")
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE users ADD COLUMN firebaseUid TEXT")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_users_firebaseUid` ON `users` (`firebaseUid`)")
        // Phiên đăng nhập giờ do Firebase quản lý
        db.execSQL("DROP TABLE IF EXISTS `sessions`")
    }
}

@Database(
    entities = [UserEntity::class, NoteEntity::class, AuditEntity::class],
    version = 5,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun noteDao(): NoteDao
    abstract fun auditDao(): AuditDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "ghichu.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build().also { instance = it }
            }
    }
}