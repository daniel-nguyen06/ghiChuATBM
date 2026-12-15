package com.example.ghichu

import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.graphics.*
import androidx.compose.material.icons.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.*

/** Màn hình khóa: luôn yêu cầu mật khẩu tài khoản (Firebase xác thực lại), không dùng PIN. */
@Composable
fun LockScreen(
    name: String,
    onUnlock: (password: String, onResult: (String?) -> Unit) -> Unit,
    onLogout: () -> Unit
) {
    var secret by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val canSubmit = !loading && secret.isNotEmpty()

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
                            "Nhập mật khẩu để tiếp tục, $name",
                            fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f)
                        )
                    }
                }
            }
        }
        Entrance(1, Modifier.fillMaxWidth()) {
            Bento3DCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BentoTextField(secret, { secret = it; error = null }, "Mật khẩu", password = true)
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
                        onUnlock(secret, done)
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
        Text(
            "Đăng xuất",
            modifier = Modifier.fillMaxWidth().clickable(enabled = !loading, onClick = onLogout).padding(12.dp),
            textAlign = TextAlign.Center, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, color = BentoColors.Danger
        )
    }
}
