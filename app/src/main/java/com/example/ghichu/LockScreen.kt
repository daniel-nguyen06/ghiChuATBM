package com.example.ghichu

import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.graphics.*
import androidx.compose.material.icons.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.*
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.*

/**
 * Màn hình khóa. Có PIN thì mở bằng PIN (kiểm tra trên máy, không cần mạng);
 * có thể chuyển sang nhập mật khẩu, khi đó Firebase xác thực lại.
 */
@Composable
fun LockScreen(
    name: String,
    hasPin: Boolean,
    onUnlock: (password: String, onResult: (String?) -> Unit) -> Unit,
    onUnlockPin: (pin: String, onResult: (String?) -> Unit) -> Unit,
    onLogout: () -> Unit
) {
    var usePin by remember { mutableStateOf(hasPin) }
    var secret by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val canSubmit = !loading && if (usePin) secret.length >= 4 else secret.isNotEmpty()

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Entrance(0, Modifier.fillMaxWidth()) {
            Bento3DCard(Modifier.fillMaxWidth(), color = BentoColors.GreenDeep, edgeColor = BentoColors.GreenDeepEdge) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBubble(Icons.Default.Lock, Color.White.copy(alpha = 0.18f), Color.White, 56.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("Đã khóa", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        Text(
                            if (usePin) "Nhập mã PIN để tiếp tục, $name" else "Nhập mật khẩu để tiếp tục, $name",
                            fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f)
                        )
                    }
                }
            }
        }
        Entrance(1, Modifier.fillMaxWidth()) {
            Bento3DCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (usePin) {
                        BentoTextField(
                            secret, { if (it.length <= 8 && it.all { c -> c in '0'..'9' }) { secret = it; error = null } },
                            "Mã PIN", password = true, keyboardType = KeyboardType.NumberPassword
                        )
                    } else {
                        BentoTextField(secret, { secret = it; error = null }, "Mật khẩu", password = true)
                    }
                    error?.let { Text(it, color = BentoColors.Danger, fontSize = 13.sp) }
                }
            }
        }
        Entrance(2, Modifier.fillMaxWidth().height(86.dp)) {
            Bento3DCard(
                Modifier.fillMaxSize(),
                color = if (canSubmit) BentoColors.Green else BentoColors.Grey,
                edgeColor = if (canSubmit) BentoColors.GreenEdge else BentoColors.GreyEdge,
                onClick = {
                    if (canSubmit) {
                        loading = true
                        val done: (String?) -> Unit = { r -> loading = false; error = r; if (r != null) secret = "" }
                        if (usePin) onUnlockPin(secret, done) else onUnlock(secret, done)
                    }
                }
            ) {
                Text(
                    if (loading) "Đang xử lý..." else "Mở khóa",
                    modifier = Modifier.align(Alignment.Center),
                    fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    color = if (canSubmit) Color.White else BentoColors.InkSoft
                )
            }
        }
        if (hasPin) {
            Text(
                if (usePin) "Dùng mật khẩu thay cho PIN" else "Dùng mã PIN",
                modifier = Modifier.fillMaxWidth()
                    .clickable(enabled = !loading) { usePin = !usePin; secret = ""; error = null }
                    .padding(8.dp),
                textAlign = TextAlign.Center, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, color = BentoColors.GreenDeep
            )
        }
        Text(
            "Đăng xuất",
            modifier = Modifier.fillMaxWidth().clickable(enabled = !loading, onClick = onLogout).padding(12.dp),
            textAlign = TextAlign.Center, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, color = BentoColors.Danger
        )
    }
}
