package com.example.ghichu

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Note(
    val id: Long,
    val title: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val isLocked: Boolean = false,
    val isHidden: Boolean = false,
    /** Thời điểm tự xóa (mili giây), 0 = không hẹn giờ */
    val expiresAt: Long = 0L
)

/** Dữ liệu người dùng nhập ở trình soạn thảo, gom lại cho gọn thay vì truyền nhiều tham số rời. */
data class NoteDraft(
    val title: String,
    val content: String,
    val favorite: Boolean = false,
    val locked: Boolean = false,
    val hidden: Boolean = false,
    val expiresAt: Long = 0L
)

data class UserProfile(
    val name: String,
    val email: String,
    val createdAt: Long
)

/** Số liệu hiển thị ở Trung tâm bảo mật. */
data class SecurityReport(
    val hardwareKey: Boolean,
    val hasPin: Boolean,
    val emailVerified: Boolean,
    val signedInAt: Long?,
    val tokenExpiresAt: Long?,
    val failedAuth24h: Int,
    val lastLoginAt: Long?,
    val lastPasswordChangeAt: Long?,
    val lockedNotes: Int,
    val hiddenNotes: Int,
    val timedNotes: Int
)

/** Kết quả kiểm tra chuỗi hash của nhật ký: firstBadId = null nghĩa là nguyên vẹn. */
data class IntegrityResult(val total: Int, val firstBadId: Long?)

enum class Screen { Home, List, Create, Favorites }

fun formatDate(millis: Long): String =
    SimpleDateFormat("dd/MM/yyyy", Locale("vi", "VN")).format(Date(millis))
