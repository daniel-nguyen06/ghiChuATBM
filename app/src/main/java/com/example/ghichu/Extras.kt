package com.example.ghichu

import android.content.Intent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Normalizer

// ---------------------------------------------------------------------------
// Tiện ích chung
// ---------------------------------------------------------------------------

/** Bỏ dấu tiếng Việt + chữ thường để tìm "gio" cũng ra "giờ". */
fun String.fold(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace('đ', 'd').replace('Đ', 'D')
        .lowercase()

/** Màu riêng cho ghi chú hẹn giờ (hổ phách) để nhìn là biết ngay khác ghi chú thường. */
object TimedColors {
    val Face: Color get() = if (Appearance.tokens.isDark) Color(0xFF4A3A1A) else Color(0xFFFFE9BF)
    val Edge: Color get() = if (Appearance.tokens.isDark) Color(0xFF6B5427) else Color(0xFFE2B866)
    val Accent: Color get() = if (Appearance.tokens.isDark) Color(0xFFFFC45C) else Color(0xFFB87400)
}

/** Số mili giây còn lại tới [expiresAt], tự cập nhật mỗi giây. Với expiresAt = 0 thì không chạy bộ đếm. */
@Composable
fun rememberRemaining(expiresAt: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(expiresAt) {
        while (expiresAt > 0) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    return expiresAt - now
}

fun formatRemaining(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s >= 86_400 -> "${s / 86_400} ngày ${(s % 86_400) / 3600} giờ"
        s >= 3600 -> "${s / 3600} giờ ${(s % 3600) / 60} phút"
        s >= 60 -> "${s / 60} phút ${s % 60} giây"
        else -> "$s giây"
    }
}

/** Các mốc hẹn giờ cho người dùng chọn. */
val TimerOptions = listOf(
    "1 phút" to 60_000L,
    "5 phút" to 5 * 60_000L,
    "1 giờ" to 60 * 60_000L,
    "1 ngày" to 24 * 60 * 60_000L,
    "7 ngày" to 7 * 24 * 60 * 60_000L
)

fun timerLabel(ms: Long): String = TimerOptions.firstOrNull { it.second == ms }?.first ?: formatRemaining(ms)

/** Tên hiển thị của từng loại sự kiện trong nhật ký. */
object AuditLabels {
    fun label(type: String): String = when (type) {
        "ACCOUNT_CREATED" -> "Tạo tài khoản"
        "LOGIN_OK" -> "Đăng nhập thành công"
        "LOGIN_FAIL" -> "Đăng nhập sai"
        "LOGIN_LOCKED" -> "Khóa tạm do sai nhiều lần"
        "LOGOUT" -> "Đăng xuất"
        "SESSION_EXPIRED" -> "Hết phiên đăng nhập"
        "APP_LOCKED" -> "Khóa ứng dụng"
        "PASSWORD_CHANGED" -> "Đổi mật khẩu"
        "PASSWORD_RESET" -> "Đặt lại mật khẩu bằng mã khôi phục"
        "RECOVERY_CREATED" -> "Tạo mã khôi phục"
        "RECOVERY_FAIL" -> "Nhập sai mã khôi phục"
        "PIN_SET" -> "Đặt mã PIN"
        "PIN_FAIL" -> "Nhập sai mã PIN"
        "PIN_LOCKED" -> "Khóa tạm do sai PIN"
        "NOTE_UNLOCKED" -> "Mở ghi chú đã khóa"
        "VAULT_OPENED" -> "Mở kho ghi chú ẩn"
        "NOTE_SHARED" -> "Chia sẻ ghi chú"
        "NOTE_IMPORTED" -> "Nhập ghi chú"
        "NOTE_EXPIRED" -> "Ghi chú hẹn giờ tự xóa"
        else -> type
    }

    /** Sự kiện đáng chú ý (thất bại, bị khóa) sẽ được tô màu cảnh báo. */
    fun isAlert(type: String): Boolean = type in setOf(
        "LOGIN_FAIL", "LOGIN_LOCKED", "RECOVERY_FAIL", "PIN_FAIL", "PIN_LOCKED"
    )
}

// ---------------------------------------------------------------------------
// Thanh đo độ mạnh mật khẩu
// ---------------------------------------------------------------------------

@Composable
fun PasswordStrengthMeter(password: String, userHint: String = "") {
    if (password.isEmpty()) return
    val s = remember(password, userHint) { PasswordStrength.evaluate(password, userHint) }
    val color = when (s.score) {
        0 -> BentoColors.Danger
        1 -> Color(0xFFE6783C)
        2 -> Color(0xFFE8A33D)
        3 -> BentoColors.Green
        else -> BentoColors.GreenDeep
    }
    val filled = if (s.score == 0) 1 else s.score
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(4) { i ->
                val c by animateColorAsState(
                    if (i < filled) color else BentoColors.GreyEdge.copy(alpha = 0.45f),
                    label = "strengthSegment"
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(c)
                )
            }
        }
        Row {
            Text(s.label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            if (s.hint != null) {
                Text("  ·  ${s.hint}", color = BentoColors.InkSoft, fontSize = 12.sp)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Quên mật khẩu (Firebase gửi thư đặt lại)
// ---------------------------------------------------------------------------

@Composable
fun ResetPasswordDialog(
    onDismiss: () -> Unit,
    onSubmit: (email: String, onResult: (String?) -> Unit) -> Unit
) {
    var email by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        containerColor = BentoColors.Background,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Quên mật khẩu", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (sent) {
                    Text(
                        "Nếu email này đã đăng ký, một thư hướng dẫn đặt lại mật khẩu đã được gửi. " +
                                "Hãy kiểm tra cả hộp thư rác.",
                        fontSize = 14.sp, color = BentoColors.Ink
                    )
                } else {
                    Text(
                        "Nhập email đã đăng ký, bạn sẽ nhận được thư chứa liên kết để đặt mật khẩu mới.",
                        fontSize = 13.sp, color = BentoColors.InkSoft
                    )
                    BentoTextField(
                        email, { email = it; error = null }, "Email",
                        keyboardType = KeyboardType.Email
                    )
                    error?.let { Text(it, color = BentoColors.Danger, fontSize = 13.sp) }
                }
            }
        },
        confirmButton = {
            if (sent) {
                TextButton(onClick = onDismiss) { Text("Đóng", fontWeight = FontWeight.Bold) }
            } else {
                TextButton(
                    enabled = email.isNotBlank() && !loading,
                    onClick = {
                        loading = true
                        onSubmit(email) { r ->
                            loading = false
                            if (r == null) sent = true else error = r
                        }
                    }
                ) { Text(if (loading) "Đang gửi..." else "Gửi thư", fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = {
            if (!sent) {
                TextButton(enabled = !loading, onClick = onDismiss) { Text("Hủy", color = BentoColors.InkSoft) }
            }
        }
    )
}

// ---------------------------------------------------------------------------
// Hẹn giờ tự xóa
// ---------------------------------------------------------------------------

/** onPick(0) = tắt hẹn giờ; onPick(ms) = tự xóa sau ms kể từ lúc LƯU ghi chú. */
@Composable
fun TimerDialog(onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BentoColors.Background,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Hẹn giờ tự xóa", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Ghi chú sẽ bị xóa vĩnh viễn khi hết thời gian, tính từ lúc bạn bấm lưu.",
                    fontSize = 13.sp, color = BentoColors.InkSoft
                )
                Spacer(Modifier.height(6.dp))
                TimerOptions.forEach { (label, ms) ->
                    TextButton(onClick = { onPick(ms) }, modifier = Modifier.fillMaxWidth()) {
                        Text(label, color = TimedColors.Accent, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = { onPick(0L) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Tắt hẹn giờ", color = BentoColors.InkSoft)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy", color = BentoColors.InkSoft) }
        }
    )
}

// ---------------------------------------------------------------------------
// Chia sẻ và nhập ghi chú
// ---------------------------------------------------------------------------

@Composable
fun ShareNoteDialog(
    title: String,
    content: String,
    onDismiss: () -> Unit,
    onShared: (encrypted: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var encrypted by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    val policyError = if (password.isEmpty()) null else Validators.passwordError(password)
    val canShare = !loading && (!encrypted || (password.isNotEmpty() && policyError == null))

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        containerColor = BentoColors.Background,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Chia sẻ ghi chú", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ModeCard(
                    "Có mã hóa (khuyên dùng)",
                    "Đặt mật khẩu riêng. Người nhận mở bằng mục Nhập ghi chú của ứng dụng.",
                    selected = encrypted, onClick = { encrypted = true }
                )
                ModeCard(
                    "Văn bản thường",
                    "Gửi nguyên văn, ai có tin nhắn đều đọc được.",
                    selected = !encrypted, onClick = { encrypted = false }
                )
                if (encrypted) {
                    BentoTextField(
                        password, { password = it }, "Mật khẩu chia sẻ",
                        password = true, isError = policyError != null
                    )
                    if (policyError != null) Text(policyError, color = BentoColors.Danger, fontSize = 12.sp)
                    PasswordStrengthMeter(password)
                    Text(
                        "Hãy gửi mật khẩu này qua một kênh khác với kênh gửi ghi chú.",
                        fontSize = 12.sp, color = BentoColors.InkSoft
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canShare,
                onClick = {
                    loading = true
                    scope.launch {
                        val body = withContext(Dispatchers.Default) {
                            if (encrypted) ShareCrypto.seal(title, content, password)
                            else "$title\n\n$content"
                        }
                        val text = if (encrypted) {
                            "Ghi chú đã mã hóa. Trong ứng dụng Ghi chú, chọn menu > Nhập ghi chú, " +
                                    "dán toàn bộ nội dung này rồi nhập mật khẩu mình gửi riêng.\n\n$body"
                        } else body
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, title)
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        context.startActivity(Intent.createChooser(send, "Chia sẻ ghi chú"))
                        loading = false
                        onShared(encrypted)
                        onDismiss()
                    }
                }
            ) { Text(if (loading) "Đang mã hóa..." else "Chia sẻ", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismiss) { Text("Hủy", color = BentoColors.InkSoft) }
        }
    )
}

@Composable
private fun ModeCard(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Bento3DCard(
        Modifier.fillMaxWidth(),
        color = if (selected) BentoColors.GreenDeep else BentoColors.Surface,
        edgeColor = if (selected) BentoColors.GreenDeepEdge else BentoColors.SurfaceEdge,
        depth = 4.dp,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
        onClick = onClick
    ) {
        Column {
            Text(
                title, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                color = if (selected) Color.White else BentoColors.Ink
            )
            Text(
                subtitle, fontSize = 12.sp,
                color = if (selected) Color.White.copy(alpha = 0.8f) else BentoColors.InkSoft
            )
        }
    }
}

@Composable
fun ImportNoteDialog(
    onDismiss: () -> Unit,
    onImport: (text: String, password: String, onResult: (String?) -> Unit) -> Unit,
    onDone: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        containerColor = BentoColors.Background,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Nhập ghi chú", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Dán nội dung ghi chú mã hóa mà bạn nhận được, rồi nhập mật khẩu người gửi đã cung cấp.",
                    fontSize = 13.sp, color = BentoColors.InkSoft
                )
                BentoTextField(
                    text, { text = it; error = null }, "Nội dung đã dán",
                    singleLine = false, minLines = 3
                )
                BentoTextField(password, { password = it; error = null }, "Mật khẩu chia sẻ", password = true)
                error?.let { Text(it, color = BentoColors.Danger, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank() && password.isNotEmpty() && !loading,
                onClick = {
                    loading = true
                    onImport(text, password) { r ->
                        loading = false
                        if (r == null) onDone() else error = r
                    }
                }
            ) { Text(if (loading) "Đang giải mã..." else "Nhập", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismiss) { Text("Hủy", color = BentoColors.InkSoft) }
        }
    )
}
