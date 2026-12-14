package com.example.ghichu

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

data class CloudUser(
    val uid: String,
    val email: String,
    val name: String,
    val createdAt: Long,
    val emailVerified: Boolean
)

data class CloudSession(val signedInAt: Long, val tokenExpiresAt: Long)

/**
 * Toàn bộ phần nói chuyện với Firebase nằm ở đây.
 * - Firebase Authentication: đăng ký, đăng nhập, đổi mật khẩu, quên mật khẩu, quản lý phiên.
 * - Firestore: hồ sơ người dùng và bản sao nhật ký bảo mật, được bảo vệ bởi firestore.rules.
 * Các hàm ném AuthException với thông báo tiếng Việt an toàn để hiển thị.
 */
class CloudAuth {
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()

    private fun FirebaseUser.toCloudUser() = CloudUser(
        uid = uid,
        email = (email ?: "").lowercase(),
        name = displayName?.takeIf { it.isNotBlank() }
            ?: (email ?: "").substringBefore('@').ifBlank { "Người dùng" },
        createdAt = metadata?.creationTimestamp ?: System.currentTimeMillis(),
        emailVerified = isEmailVerified
    )

    /** Người dùng đang đăng nhập (Firebase tự lưu phiên qua các lần mở app), hoặc null. */
    fun currentUser(): CloudUser? = auth.currentUser?.toCloudUser()

    private fun friendly(e: Exception, wrongCredentials: String): String = when (e) {
        is FirebaseAuthWeakPasswordException -> "Mật khẩu quá yếu theo yêu cầu của Firebase"
        is FirebaseAuthUserCollisionException -> "Email đã được đăng ký"
        is FirebaseAuthInvalidUserException,
        is FirebaseAuthInvalidCredentialsException -> wrongCredentials
        is FirebaseTooManyRequestsException -> "Quá nhiều lần thử, vui lòng thử lại sau ít phút"
        is FirebaseNetworkException -> "Không có kết nối mạng"
        is FirebaseAuthRecentLoginRequiredException -> "Vui lòng đăng nhập lại để thực hiện thao tác này"
        else -> "Có lỗi xảy ra, vui lòng thử lại"
    }

    private suspend fun <T> call(
        wrongCredentials: String = "Email hoặc mật khẩu không đúng",
        block: suspend () -> T
    ): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: AuthException) {
        throw e
    } catch (e: Exception) {
        throw AuthException(friendly(e, wrongCredentials))
    }

    suspend fun register(name: String, email: String, password: String): CloudUser = call {
        val result = auth.createUserWithEmailAndPassword(email.trim(), password).await()
        val user = result.user ?: throw AuthException("Không tạo được tài khoản")
        user.updateProfile(
            UserProfileChangeRequest.Builder().setDisplayName(name.trim()).build()
        ).await()
        // Gửi thư xác minh email; không gửi được cũng không làm hỏng việc đăng ký
        try { user.sendEmailVerification().await() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        user.toCloudUser().copy(name = name.trim())
    }

    suspend fun login(email: String, password: String): CloudUser = call {
        val result = auth.signInWithEmailAndPassword(email.trim(), password).await()
        (result.user ?: throw AuthException("Đăng nhập thất bại")).toCloudUser()
    }

    /** Xác thực lại bằng mật khẩu (dùng khi mở khóa app và khi đổi mật khẩu). */
    suspend fun reauthenticate(password: String, wrongMessage: String = "Mật khẩu không đúng") =
        call(wrongCredentials = wrongMessage) {
            val user = auth.currentUser ?: throw AuthException("Chưa đăng nhập")
            val email = user.email ?: throw AuthException("Tài khoản không có email")
            user.reauthenticate(EmailAuthProvider.getCredential(email, password)).await()
            Unit
        }

    suspend fun changePassword(oldPassword: String, newPassword: String) {
        reauthenticate(oldPassword, wrongMessage = "Mật khẩu hiện tại không đúng")
        call {
            val user = auth.currentUser ?: throw AuthException("Chưa đăng nhập")
            user.updatePassword(newPassword).await()
            Unit
        }
    }

    /** Luôn báo thành công khi email không tồn tại, để không lộ email nào đã đăng ký. */
    suspend fun sendPasswordReset(email: String) = call {
        try {
            auth.sendPasswordResetEmail(email.trim()).await()
        } catch (e: FirebaseAuthInvalidUserException) {
            // bỏ qua có chủ đích
        }
        Unit
    }

    suspend fun sendVerification() = call {
        val user = auth.currentUser ?: throw AuthException("Chưa đăng nhập")
        user.sendEmailVerification().await()
        Unit
    }

    /** Tải lại hồ sơ từ máy chủ (để biết email đã được xác minh chưa). */
    suspend fun reload(): CloudUser? {
        val user = auth.currentUser ?: return null
        try {
            user.reload().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // mất mạng: dùng dữ liệu đang có
        }
        return auth.currentUser?.toCloudUser()
    }

    fun signOut() = auth.signOut()

    /**
     * Phiên còn hợp lệ không? Buộc làm mới ID token; máy chủ từ chối nếu tài khoản bị xóa/vô hiệu hóa
     * hoặc mật khẩu đã đổi ở nơi khác. Mất mạng thì coi như còn hợp lệ.
     */
    suspend fun isSessionValid(): Boolean {
        val user = auth.currentUser ?: return false
        return try {
            user.getIdToken(true).await()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthInvalidUserException) {
            false
        } catch (e: Exception) {
            true
        }
    }

    suspend fun sessionInfo(): CloudSession? {
        val user = auth.currentUser ?: return null
        return try {
            val r = user.getIdToken(false).await()
            CloudSession(r.authTimestamp * 1000, r.expirationTimestamp * 1000)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Tạo hồ sơ users/{uid} trên Firestore nếu chưa có. Rules chỉ cho chủ tài khoản tạo/đọc. */
    suspend fun ensureProfile() {
        val user = auth.currentUser ?: return
        try {
            withTimeoutOrNull(8_000) {
                val ref = db.collection("users").document(user.uid)
                if (!ref.get().await().exists()) {
                    ref.set(
                        mapOf(
                            "displayName" to (user.displayName?.takeIf { it.isNotBlank() }
                                ?: (user.email ?: "").substringBefore('@').ifBlank { "Người dùng" }).take(60),
                            "email" to (user.email ?: ""),
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Firestore lỗi hoặc Rules từ chối: không ảnh hưởng đăng nhập
        }
    }

    /**
     * Sao chép sự kiện nhật ký lên users/{uid}/audit. Rules chỉ cho phép THÊM MỚI,
     * không ai (kể cả chủ tài khoản) sửa hoặc xóa được. Gửi và quên, không chờ kết quả.
     */
    fun mirrorAudit(type: String, detail: String) {
        val uid = auth.currentUser?.uid ?: return
        db.collection("users").document(uid).collection("audit")
            .add(
                mapOf(
                    "type" to type.take(40),
                    "detail" to detail.take(200),
                    "at" to FieldValue.serverTimestamp()
                )
            )
            .addOnFailureListener { }
    }
}
