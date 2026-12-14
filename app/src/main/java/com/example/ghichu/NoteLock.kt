package com.example.ghichu

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

object BiometricHelper {
    private const val AUTH = BiometricManager.Authenticators.BIOMETRIC_STRONG

    fun isAvailable(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTH) == BiometricManager.BIOMETRIC_SUCCESS

    /** Hủy hoặc lỗi thì không làm gì: người dùng vẫn còn ô nhập PIN. */
    fun prompt(activity: FragmentActivity, title: String, subtitle: String?, onSuccess: () -> Unit) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(AUTH)
            .setNegativeButtonText("Dùng mã PIN")
            .build()
        prompt.authenticate(info)
    }
}

fun Context.findFragmentActivity(): FragmentActivity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

/** Đặt mã PIN lần đầu, hiện khi người dùng bật khóa mà tài khoản chưa có PIN. */
@Composable
fun SetPinDialog(
    onDismiss: () -> Unit,
    onSubmit: (pin: String, onResult: (String?) -> Unit) -> Unit,
    onDone: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    val policyError = if (pin.isEmpty()) null else Validators.pinError(pin)
    val mismatch = confirm.isNotEmpty() && confirm != pin
    val valid = pin.isNotEmpty() && Validators.pinError(pin) == null && pin == confirm

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        containerColor = BentoColors.Background,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Đặt mã PIN ghi chú", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Mã PIN này dùng chung cho mọi ghi chú bị khóa của tài khoản.",
                    fontSize = 13.sp, color = BentoColors.InkSoft
                )
                BentoTextField(
                    pin, { if (it.length <= 8 && it.all { c -> c in '0'..'9' }) { pin = it; error = null } },
                    "Mã PIN (4-8 chữ số)", password = true,
                    keyboardType = KeyboardType.NumberPassword, isError = policyError != null
                )
                if (policyError != null) Text(policyError, color = BentoColors.Danger, fontSize = 12.sp)
                BentoTextField(
                    confirm, { if (it.length <= 8 && it.all { c -> c in '0'..'9' }) { confirm = it; error = null } },
                    "Nhập lại mã PIN", password = true,
                    keyboardType = KeyboardType.NumberPassword, isError = mismatch
                )
                if (mismatch) Text("Mã PIN nhập lại không khớp", color = BentoColors.Danger, fontSize = 12.sp)
                error?.let { Text(it, color = BentoColors.Danger, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid && !loading,
                onClick = {
                    loading = true
                    onSubmit(pin) { r -> loading = false; if (r == null) onDone() else error = r }
                }
            ) { Text(if (loading) "Đang xử lý..." else "Lưu", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismiss) { Text("Hủy", color = BentoColors.InkSoft) }
        }
    )
}

/** Xác thực để mở ghi chú khóa: tự bật vân tay nếu có, hoặc nhập PIN. */
@Composable
fun NoteUnlockDialog(
    noteTitle: String,
    dialogTitle: String = "Ghi chú đã khóa",
    onDismiss: () -> Unit,
    onVerifyPin: (pin: String, onResult: (String?) -> Unit) -> Unit,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val canBiometric = remember { BiometricHelper.isAvailable(context) }

    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }

    fun askBiometric() {
        activity?.let { BiometricHelper.prompt(it, dialogTitle, noteTitle, onUnlocked) }
    }
    LaunchedEffect(Unit) { if (canBiometric) askBiometric() }

    AlertDialog(
        onDismissRequest = { if (!loading) onDismiss() },
        containerColor = BentoColors.Background,
        shape = RoundedCornerShape(28.dp),
        title = { Text(dialogTitle, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BentoTextField(
                    pin, { if (it.length <= 8 && it.all { c -> c in '0'..'9' }) { pin = it; error = null } },
                    "Mã PIN", password = true, keyboardType = KeyboardType.NumberPassword
                )
                error?.let { Text(it, color = BentoColors.Danger, fontSize = 13.sp) }
                if (canBiometric) {
                    TextButton(onClick = { askBiometric() }) {
                        Text("Dùng vân tay", color = BentoColors.GreenDeep, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = pin.length >= 4 && !loading,
                onClick = {
                    loading = true
                    onVerifyPin(pin) { r ->
                        loading = false
                        if (r == null) onUnlocked() else { error = r; pin = "" }
                    }
                }
            ) { Text(if (loading) "Đang xử lý..." else "Mở khóa", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismiss) { Text("Hủy", color = BentoColors.InkSoft) }
        }
    )
}