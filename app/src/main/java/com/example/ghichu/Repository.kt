package com.example.ghichu

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Lỗi nghiệp vụ có thông điệp an toàn để hiển thị cho người dùng. */
class AuthException(message: String) : Exception(message)

/**
 * Nhật ký bảo mật có chuỗi hash: hash = SHA-256(hash dòng trước | userId | loại | chi tiết | thời điểm).
 * Ghi nhật ký không bao giờ được làm hỏng luồng chính nên mọi lỗi đều bị nuốt.
 */
class AuditLog(private val dao: AuditDao) {
    private val mutex = Mutex()

    /** Gọi sau khi ghi xong vào DB cục bộ, dùng để sao chép sự kiện lên Firestore. */
    @Volatile
    var mirror: ((type: String, detail: String) -> Unit)? = null

    private companion object {
        const val GENESIS = "GENESIS"
    }

    private fun chain(prev: String, userId: Long, type: String, detail: String, at: Long): String =
        Codec.encode(
            MessageDigest.getInstance("SHA-256")
                .digest("$prev|$userId|$type|$detail|$at".toByteArray(Charsets.UTF_8))
        )

    suspend fun add(userId: Long, type: String, detail: String = "") {
        withContext(Dispatchers.Default) {
            runCatching {
                mutex.withLock {
                    val prev = dao.last(userId)?.hash ?: GENESIS
                    val at = System.currentTimeMillis()
                    dao.insert(
                        AuditEntity(
                            userId = userId, type = type, detail = detail, occurredAt = at,
                            prevHash = prev, hash = chain(prev, userId, type, detail, at)
                        )
                    )
                }
                mirror?.invoke(type, detail)
            }
        }
    }

    fun observe(userId: Long, limit: Int = 40): Flow<List<AuditEntity>> = dao.observe(userId, limit)

    /** Duyệt lại toàn bộ chuỗi; trả về id của dòng đầu tiên bị sửa/mất liên kết. */
    suspend fun verify(userId: Long): IntegrityResult = withContext(Dispatchers.Default) {
        val all = dao.all(userId)
        var expectedPrev = GENESIS
        for (e in all) {
            val ok = e.prevHash == expectedPrev &&
                    e.hash == chain(e.prevHash, e.userId, e.type, e.detail, e.occurredAt)
            if (!ok) return@withContext IntegrityResult(all.size, e.id)
            expectedPrev = e.hash
        }
        IntegrityResult(all.size, null)
    }

    suspend fun failedSince(userId: Long, since: Long): Int =
        dao.countSince(userId, "LOGIN_FAIL", since) + dao.countSince(userId, "PIN_FAIL", since)

    suspend fun lastAt(userId: Long, type: String): Long? = dao.lastAt(userId, type)
}

/**
 * Phần dữ liệu tài khoản nằm trên máy: liên kết uid Firebase với id cục bộ và PIN.
 * Đăng nhập, mật khẩu và phiên do Firebase Authentication lo (xem CloudAuth).
 */
class AuthRepository(private val dao: UserDao, private val audit: AuditLog) {

    private companion object {
        const val MAX_ATTEMPTS = 5          // sai PIN 5 lần thì khóa tạm
        const val LOCK_MS = 30_000L         // khóa 30 giây
    }

    /**
     * Tìm hoặc tạo hàng cục bộ cho tài khoản Firebase và trả về id cục bộ (khóa của ghi chú).
     * Nếu máy này từng có tài khoản cũ cùng email thì nhận luôn, nên không mất ghi chú đã có.
     */
    suspend fun linkLocalUser(uid: String, email: String, name: String, createdAt: Long): Long =
        withContext(Dispatchers.Default) {
            dao.findByUid(uid)?.let { existing ->
                if (existing.displayName != name || existing.email != email) {
                    runCatching { dao.update(existing.copy(displayName = name, email = email)) }
                }
                return@withContext existing.id
            }
            val sameEmail = dao.findByEmail(email)
            if (sameEmail != null && sameEmail.firebaseUid == null) {
                dao.update(sameEmail.copy(firebaseUid = uid, displayName = name))
                return@withContext sameEmail.id
            }
            dao.insert(
                UserEntity(
                    // Email đã thuộc hàng khác (trường hợp hiếm): dùng email giữ chỗ để không vi phạm ràng buộc duy nhất
                    email = if (sameEmail == null) email else "$uid@firebase.invalid",
                    displayName = name,
                    passwordHash = "", salt = "", iterations = 0,
                    createdAt = createdAt,
                    firebaseUid = uid
                )
            )
        }

    /** Ghi nhật ký đăng nhập sai nếu email này đã có trên máy (không báo gì ra giao diện). */
    suspend fun logFailedLogin(email: String, source: String) {
        dao.findByEmail(email.trim().lowercase())?.let { audit.add(it.id, "LOGIN_FAIL", source) }
    }

    suspend fun profile(userId: Long): UserProfile? =
        dao.findById(userId)?.let { UserProfile(it.displayName, it.email, it.createdAt) }

    suspend fun hasPin(userId: Long): Boolean = dao.findById(userId)?.pinHash != null

    suspend fun setPin(userId: Long, pin: String): Result<Unit> =
        withContext(Dispatchers.Default) {
            runCatching {
                Validators.pinError(pin)?.let { throw AuthException(it) }
                val user = dao.findById(userId) ?: throw AuthException("Tài khoản không tồn tại")
                if (user.pinHash != null) throw AuthException("Đã có mã PIN")
                val salt = PasswordHasher.newSalt()
                val hash = PasswordHasher.hash(pin, salt, PasswordHasher.ITERATIONS)
                dao.update(
                    user.copy(
                        pinHash = Codec.encode(hash),
                        pinSalt = Codec.encode(salt),
                        pinIterations = PasswordHasher.ITERATIONS,
                        pinFailed = 0, pinLockedUntil = 0
                    )
                )
                audit.add(userId, "PIN_SET")
            }
        }

    suspend fun verifyPin(userId: Long, pin: String): Result<Unit> =
        withContext(Dispatchers.Default) {
            runCatching {
                val user = dao.findById(userId) ?: throw AuthException("Tài khoản không tồn tại")
                val hash = user.pinHash
                val salt = user.pinSalt
                if (hash == null || salt == null) throw AuthException("Chưa thiết lập mã PIN")

                val now = System.currentTimeMillis()
                if (user.pinLockedUntil > now) {
                    val seconds = (user.pinLockedUntil - now + 999) / 1000
                    throw AuthException("Sai quá nhiều lần. Thử lại sau $seconds giây")
                }

                val ok = PasswordHasher.verify(
                    pin, Codec.decode(salt), user.pinIterations, Codec.decode(hash)
                )
                if (!ok) {
                    val attempts = user.pinFailed + 1
                    if (attempts >= MAX_ATTEMPTS) {
                        dao.update(user.copy(pinFailed = 0, pinLockedUntil = now + LOCK_MS))
                        audit.add(userId, "PIN_LOCKED", "Sai PIN $MAX_ATTEMPTS lần, khóa ${LOCK_MS / 1000} giây")
                    } else {
                        dao.update(user.copy(pinFailed = attempts))
                        audit.add(userId, "PIN_FAIL", "Lần sai thứ $attempts")
                    }
                    throw AuthException("Mã PIN không đúng")
                }
                if (user.pinFailed != 0 || user.pinLockedUntil != 0L) {
                    dao.update(user.copy(pinFailed = 0, pinLockedUntil = 0))
                }
            }
        }
}

class NotesRepository(private val dao: NoteDao) {

    /** hidden = false: danh sách thường; hidden = true: kho ghi chú ẩn. */
    fun observe(userId: Long, hidden: Boolean): Flow<List<Note>> =
        dao.observe(userId, hidden)
            .map { list -> list.map { it.toNote(userId) } }
            .flowOn(Dispatchers.Default)

    suspend fun add(userId: Long, d: NoteDraft) {
        withContext(Dispatchers.Default) {
            val aad = userId.toString()
            dao.insert(
                NoteEntity(
                    userId = userId,
                    titleEnc = NoteCipher.encrypt(d.title, aad),
                    contentEnc = NoteCipher.encrypt(d.content, aad),
                    createdAt = System.currentTimeMillis(),
                    isFavorite = d.favorite,
                    isLocked = d.locked,
                    isHidden = d.hidden,
                    expiresAt = d.expiresAt
                )
            )
        }
    }

    suspend fun update(userId: Long, noteId: Long, d: NoteDraft) {
        withContext(Dispatchers.Default) {
            // Mã hóa lại bằng IV mới; điều kiện userId ở câu lệnh SQL chặn sửa ghi chú của người khác.
            val aad = userId.toString()
            dao.updateContent(
                id = noteId, userId = userId,
                titleEnc = NoteCipher.encrypt(d.title, aad),
                contentEnc = NoteCipher.encrypt(d.content, aad),
                favorite = d.favorite, locked = d.locked,
                hidden = d.hidden, expiresAt = d.expiresAt
            )
        }
    }

    /** Giải mã nội dung theo yêu cầu (dùng sau khi đã xác thực mở ghi chú khóa). */
    suspend fun readContent(userId: Long, noteId: Long): String? =
        withContext(Dispatchers.Default) {
            dao.find(noteId, userId)?.let { decryptOrPlaceholder(it.contentEnc, userId.toString()) }
        }

    suspend fun setFavorite(userId: Long, noteId: Long, favorite: Boolean) =
        dao.setFavorite(noteId, userId, favorite)

    suspend fun delete(userId: Long, noteId: Long) = dao.delete(noteId, userId)

    /** Xóa các ghi chú hẹn giờ đã đến hạn. Trả về số ghi chú đã xóa. */
    suspend fun purgeExpired(userId: Long): Int = dao.deleteExpired(userId, System.currentTimeMillis())

    suspend fun counts(userId: Long): Triple<Int, Int, Int> =
        Triple(dao.countLocked(userId), dao.countHidden(userId), dao.countTimed(userId))

    private fun NoteEntity.toNote(userId: Long): Note {
        val aad = userId.toString()
        return Note(
            id = id,
            title = decryptOrPlaceholder(titleEnc, aad),
            // Ghi chú khóa: KHÔNG giải mã, nội dung chỉ được đọc qua readContent() sau khi xác thực
            content = if (isLocked) "" else decryptOrPlaceholder(contentEnc, aad),
            createdAt = createdAt,
            isFavorite = isFavorite,
            isLocked = isLocked,
            isHidden = isHidden,
            expiresAt = expiresAt
        )
    }

    private fun decryptOrPlaceholder(payload: String, aad: String): String =
        try {
            NoteCipher.decrypt(payload, aad)
        } catch (e: Exception) {
            "[Không giải mã được]"
        }
}
