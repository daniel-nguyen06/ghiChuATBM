package com.example.ghichu

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class CheckItem(
    val title: String,
    val ok: Boolean,
    val action: String? = null,
    val onAction: () -> Unit = {}
)

/**
 * Trung tâm bảo mật: điểm tổng, danh sách kiểm tra từng lớp bảo vệ và nhật ký hoạt động.
 * Mọi số liệu đều lấy thật từ DB/Keystore, không phải chữ cố định.
 */
@Composable
fun SecurityCenterScreen(
    report: SecurityReport?,
    logs: List<AuditEntity>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSetPin: (String, (String?) -> Unit) -> Unit,
    onSendVerification: (onResult: (String?) -> Unit) -> Unit,
    onVerify: ((IntegrityResult) -> Unit) -> Unit
) {
    var showSetPin by remember { mutableStateOf(false) }
    var verifyMessage by remember { mutableStateOf<String?>(null) }
    var integrity by remember { mutableStateOf<IntegrityResult?>(null) }
    var verifying by remember { mutableStateOf(false) }

    // Làm mới số liệu khi mở màn hình và mỗi khi có sự kiện mới trong nhật ký
    LaunchedEffect(logs.firstOrNull()?.id) { onRefresh() }

    val score = if (report == null) 0 else
        50 +
                (if (report.hasPin) 25 else 0) +
                (if (report.emailVerified) 25 else 0)
    val animatedScore by animateIntAsState(score, tween(900), label = "score")
    val progress by animateFloatAsState(score / 100f, tween(900), label = "scoreBar")

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Entrance(0) {
            ScreenHeader(
                "Trung tâm bảo mật", "Tình trạng bảo vệ của tài khoản",
                Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", onBack
            )
        }

        // Điểm tổng
        Entrance(1, Modifier.fillMaxWidth()) {
            Bento3DCard(
                Modifier.fillMaxWidth(),
                color = BentoColors.GreenDeep, edgeColor = BentoColors.GreenDeepEdge
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "$animatedScore", fontSize = 52.sp, fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        Text(
                            " / 100", fontSize = 18.sp, color = Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            when {
                                report == null -> ""
                                score >= 90 -> "Rất tốt"
                                score >= 70 -> "Tốt"
                                score >= 50 -> "Cần cải thiện"
                                else -> "Yếu"
                            },
                            fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.White.copy(alpha = 0.22f))
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress)
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(Color.White)
                        )
                    }
                    Text(
                        "Điểm tính từ: mã PIN và xác minh email.",
                        fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f)
                    )
                }
            }
        }

        if (report == null) {
            Text("Đang kiểm tra...", color = BentoColors.InkSoft, fontSize = 14.sp)
        } else {
            val checks = listOf(
                CheckItem(
                    "Mã PIN cho ghi chú khóa và kho ẩn",
                    ok = report.hasPin,
                    action = if (report.hasPin) null else "Đặt PIN",
                    onAction = { showSetPin = true }
                ),
                CheckItem(
                    "Email đã được xác minh",
                    ok = report.emailVerified,
                    action = if (report.emailVerified) null else "Gửi thư",
                    onAction = {
                        onSendVerification { r ->
                            verifyMessage = r ?: "Đã gửi thư xác minh. Mở thư, bấm liên kết rồi quay lại đây."
                        }
                    }
                )
            )
            checks.forEachIndexed { i, c ->
                Entrance(i + 2, Modifier.fillMaxWidth()) { CheckRow(c) }
            }

            verifyMessage?.let {
                Text(
                    it, fontSize = 12.sp, color = BentoColors.InkSoft,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            }

            Entrance(checks.size + 2, Modifier.fillMaxWidth()) {
                Bento3DCard(
                    Modifier.fillMaxWidth(),
                    color = BentoColors.Mint, edgeColor = BentoColors.MintEdge
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Phiên đăng nhập", fontWeight = FontWeight.Bold, color = BentoColors.Ink)
                        Text(
                            "Bắt đầu: ${report.signedInAt?.let(::formatDateTime) ?: "không rõ"}",
                            fontSize = 13.sp, color = BentoColors.InkSoft
                        )
                        Text(
                            "Token hiện tại hết hạn: ${report.tokenExpiresAt?.let(::formatDateTime) ?: "không rõ"} (tự làm mới)",
                            fontSize = 13.sp, color = BentoColors.InkSoft
                        )
                        Text(
                            "Đăng nhập gần nhất: ${report.lastLoginAt?.let(::formatDateTime) ?: "chưa có"}",
                            fontSize = 13.sp, color = BentoColors.InkSoft
                        )
                        Text(
                            "Đổi mật khẩu gần nhất: ${report.lastPasswordChangeAt?.let(::formatDateTime) ?: "chưa từng"}",
                            fontSize = 13.sp, color = BentoColors.InkSoft
                        )
                        Text(
                            "Ghi chú: ${report.lockedNotes} khóa · ${report.hiddenNotes} ẩn · ${report.timedNotes} hẹn giờ",
                            fontSize = 13.sp, color = BentoColors.InkSoft
                        )
                    }
                }
            }
        }

        // Nhật ký hoạt động
        Text(
            "NHẬT KÝ HOẠT ĐỘNG",
            modifier = Modifier.padding(start = 6.dp, top = 6.dp),
            fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BentoColors.InkSoft
        )

        Bento3DCard(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (logs.isEmpty()) {
                    Text("Chưa có sự kiện nào.", fontSize = 13.sp, color = BentoColors.InkSoft)
                }
                logs.take(30).forEach { e -> LogRow(e) }
            }
        }

        // Kiểm tra toàn vẹn nhật ký
        Bento3DCard(
            Modifier.fillMaxWidth(),
            color = BentoColors.Green, edgeColor = BentoColors.GreenEdge,
            onClick = {
                if (!verifying) {
                    verifying = true
                    onVerify { r -> integrity = r; verifying = false }
                }
            }
        ) {
            Text(
                if (verifying) "Đang kiểm tra..." else "Kiểm tra toàn vẹn nhật ký",
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White
            )
        }
        integrity?.let { r ->
            Text(
                if (r.firstBadId == null) "Nhật ký nguyên vẹn: ${r.total} mục, chuỗi hash khớp hoàn toàn."
                else "Phát hiện nhật ký bị chỉnh sửa hoặc mất mục, bắt đầu từ mục #${r.firstBadId}.",
                fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = if (r.firstBadId == null) BentoColors.GreenDeep else BentoColors.Danger,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
        Text(
            "Mỗi mục lưu hash của mục liền trước. Sửa hoặc xóa một mục ở giữa sẽ làm chuỗi đứt và bị phát hiện.",
            fontSize = 11.sp, color = BentoColors.InkSoft,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
    }

    if (showSetPin) {
        SetPinDialog(
            onDismiss = { showSetPin = false },
            onSubmit = onSetPin,
            onDone = { showSetPin = false }
        )
    }
}

@Composable
private fun CheckRow(c: CheckItem) {
    Bento3DCard(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        if (c.ok) BentoColors.Green.copy(alpha = 0.18f)
                        else BentoColors.Danger.copy(alpha = 0.18f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (c.ok) "✓" else "!",
                    fontSize = 18.sp, fontWeight = FontWeight.ExtraBold,
                    color = if (c.ok) BentoColors.GreenDeep else BentoColors.Danger
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = BentoColors.Ink)
            }
            if (c.action != null) {
                TextButton(onClick = c.onAction) {
                    Text(c.action, fontWeight = FontWeight.Bold, color = BentoColors.GreenDeep)
                }
            }
        }
    }
}

@Composable
private fun LogRow(e: AuditEntity) {
    val alert = AuditLabels.isAlert(e.type)
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(if (alert) BentoColors.Danger else BentoColors.Green)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                AuditLabels.label(e.type), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = if (alert) BentoColors.Danger else BentoColors.Ink
            )
            if (e.detail.isNotBlank()) {
                Text(e.detail, fontSize = 12.sp, color = BentoColors.InkSoft)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(formatDateTime(e.occurredAt), fontSize = 11.sp, color = BentoColors.InkSoft)
    }
}

fun formatDateTime(millis: Long): String =
    SimpleDateFormat("dd/MM HH:mm:ss", Locale("vi", "VN")).format(Date(millis))
