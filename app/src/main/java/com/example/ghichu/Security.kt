package com.example.ghichu

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Patterns
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject
import kotlin.math.log2

/** Chuyển byte <-> Base64 để lưu vào cột TEXT. */
object Codec {
    fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
}

/**
 * Băm mật khẩu bằng PBKDF2-HMAC-SHA256 (chậm có chủ đích để chống brute-force).
 * - Mỗi người dùng một salt ngẫu nhiên 16 byte
 * - So sánh hằng thời gian (MessageDigest.isEqual) để tránh timing attack.
 */
object PasswordHasher {
    const val ITERATIONS = 150_000
    private const val KEY_BITS = 256

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun hash(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    fun verify(password: String, salt: ByteArray, iterations: Int, expected: ByteArray): Boolean =
        MessageDigest.isEqual(hash(password, salt, iterations), expected)
}

/**
 * Mã hóa AES-256-GCM với khóa nằm trong Android Keystore
 * - GCM vừa mã hóa vừa xác thực: dữ liệu bị sửa trong DB sẽ giải mã thất bại.
 * - IV ngẫu nhiên 12 byte cho mỗi lần mã hóa, ghép vào đầu chuỗi kết quả.
 * - AAD = userId: ghi chú bị chép sang tài khoản khác sẽ không giải mã được.
 */
object NoteCipher {
    private const val ALIAS = "ghichu_note_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    /** Khóa nằm trong chip bảo mật (TEE/StrongBox) hay chỉ trong phần mềm (thường gặp trên máy ảo). */
    @Suppress("DEPRECATION")
    fun isHardwareBacked(): Boolean = try {
        val key = secretKey()
        val factory = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore")
        val info = factory.getKeySpec(key, android.security.keystore.KeyInfo::class.java)
                as android.security.keystore.KeyInfo
        info.isInsideSecureHardware
    } catch (e: Exception) {
        false
    }

    fun encrypt(plain: String, aad: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Codec.encode(cipher.iv + cipherText)
    }

    fun decrypt(payload: String, aad: String): String {
        val all = Codec.decode(payload)
        val iv = all.copyOfRange(0, IV_BYTES)
        val cipherText = all.copyOfRange(IV_BYTES, all.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }
}

/** Kiểm tra dữ liệu đầu vào (luôn kiểm tra lại ở tầng repository, không chỉ ở UI). */
object Validators {
    fun emailError(email: String): String? =
        if (Patterns.EMAIL_ADDRESS.matcher(email).matches()) null else "Email không hợp lệ"

    fun passwordError(password: String): String? = when {
        password.length < 8 -> "Mật khẩu tối thiểu 8 ký tự"
        password.none { it.isLetter() } -> "Mật khẩu cần có ít nhất 1 chữ cái"
        password.none { it.isDigit() } -> "Mật khẩu cần có ít nhất 1 chữ số"
        PasswordStrength.isCommon(password) -> "Mật khẩu quá phổ biến, hãy chọn mật khẩu khác"
        else -> null
    }

    fun pinError(pin: String): String? = when {
        pin.length !in 4..8 -> "Mã PIN gồm 4-8 chữ số"
        pin.any { it !in '0'..'9' } -> "Mã PIN chỉ gồm chữ số"
        else -> null
    }
}

data class Strength(val score: Int, val label: String, val hint: String?)

/**
 * Ước lượng độ mạnh mật khẩu bằng entropy (số bit) có trừ điểm khi:
 * - nằm trong danh sách mật khẩu phổ biến,
 * - lặp ký tự hoặc chạy dãy liên tiếp (aaaa, 12345, abcd),
 * - chứa tên/email của chính người dùng.
 */
object PasswordStrength {
    private val COMMON = setOf(
        "password", "passw0rd", "p@ssw0rd", "p@ssword", "matkhau", "qwerty", "qwertyuiop", "qwerty123",
        "azerty", "abc", "abcdef", "abcd", "admin", "administrator", "letmein", "welcome", "iloveyou",
        "monkey", "dragon", "football", "baseball", "master", "login", "princess", "sunshine", "shadow",
        "superman", "trustno", "hello", "freedom", "whatever", "123456", "1234567", "12345678",
        "123456789", "1234567890", "0123456789", "123123", "111111", "000000", "11111111", "00000000",
        "987654321", "zaq12wsx", "vietnam", "hanoi", "saigon", "anhyeuem", "ghichu", "notes", "secret"
    )

    fun isCommon(password: String): Boolean {
        val p = password.lowercase()
        val stem = p.trimEnd { it.isDigit() || it == '!' || it == '@' || it == '#' || it == '.' }
        return p in COMMON || stem in COMMON
    }

    fun evaluate(password: String, userHint: String = ""): Strength {
        if (password.isEmpty()) return Strength(0, "", null)
        if (isCommon(password)) return Strength(0, "Rất yếu", "Mật khẩu này quá phổ biến")

        var pool = 0
        if (password.any { it.isLowerCase() }) pool += 26
        if (password.any { it.isUpperCase() }) pool += 26
        if (password.any { it.isDigit() }) pool += 10
        if (password.any { !it.isLetterOrDigit() }) pool += 33
        if (pool == 0) pool = 26

        // Ký tự lặp chỉ tính 30% giá trị
        val unique = password.toSet().size
        var effective = unique + (password.length - unique) * 0.3

        // Mỗi ký tự nằm trong một dãy liên tiếp từ ký tự thứ 3 bị trừ 1
        var run = 1
        var penalty = 0.0
        for (i in 1 until password.length) {
            val d = password[i] - password[i - 1]
            if (d == 0 || d == 1 || d == -1) {
                run++
                if (run >= 3) penalty += 1.0
            } else run = 1
        }
        effective = (effective - penalty).coerceAtLeast(1.0)

        var bits = effective * log2(pool.toDouble())
        var hint: String? = null
        val h = userHint.trim().lowercase()
        if (h.length >= 3 && password.lowercase().contains(h)) {
            bits *= 0.5
            hint = "Đừng đưa tên hoặc email vào mật khẩu"
        }

        val score = when {
            bits < 28 -> 0
            bits < 36 -> 1
            bits < 50 -> 2
            bits < 65 -> 3
            else -> 4
        }
        val label = arrayOf("Rất yếu", "Yếu", "Trung bình", "Khá mạnh", "Rất mạnh")[score]
        if (hint == null && score < 4) {
            hint = when {
                password.length < 12 -> "Dùng từ 12 ký tự trở lên sẽ an toàn hơn"
                password.none { it.isUpperCase() } -> "Thêm chữ hoa"
                password.all { it.isLetterOrDigit() } -> "Thêm ký tự đặc biệt như ! @ #"
                else -> "Tránh các dãy liên tiếp và ký tự lặp"
            }
        }
        return Strength(score, label, hint)
    }
}

/**
 * Chia sẻ ghi chú có mã hóa: khóa AES-256 suy ra từ mật khẩu chia sẻ bằng PBKDF2 (salt ngẫu nhiên),
 * mã hóa AES-GCM nên người nhận sai mật khẩu hoặc nội dung bị sửa đều giải mã thất bại.
 * Định dạng: GHICHU1:<salt>:<iv+dữ liệu mã hóa> (Base64).
 */
object ShareCrypto {
    private const val PREFIX = "GHICHU1"
    private val PATTERN = Regex("GHICHU1:([A-Za-z0-9+/=]+):([A-Za-z0-9+/=]+)")

    fun seal(title: String, content: String, password: String): String {
        val salt = PasswordHasher.newSalt()
        val key = PasswordHasher.hash(password, salt, PasswordHasher.ITERATIONS)
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(PREFIX.toByteArray(Charsets.UTF_8))
            val plain = JSONObject().put("t", title).put("c", content).toString()
            val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            "$PREFIX:${Codec.encode(salt)}:${Codec.encode(iv + cipherText)}"
        } finally {
            key.fill(0)
        }
    }

    /** Trả về (tiêu đề, nội dung). Ném AuthException với thông báo an toàn nếu thất bại. */
    fun open(text: String, password: String): Pair<String, String> {
        val match = PATTERN.find(text.filterNot { it.isWhitespace() })
            ?: throw AuthException("Không tìm thấy dữ liệu ghi chú mã hóa trong nội dung đã dán")
        val (salt, all) = try {
            Codec.decode(match.groupValues[1]) to Codec.decode(match.groupValues[2])
        } catch (e: Exception) {
            throw AuthException("Dữ liệu ghi chú bị lỗi hoặc thiếu")
        }
        if (all.size < 13) throw AuthException("Dữ liệu ghi chú bị lỗi hoặc thiếu")

        val key = PasswordHasher.hash(password, salt, PasswordHasher.ITERATIONS)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, all.copyOfRange(0, 12))
            )
            cipher.updateAAD(PREFIX.toByteArray(Charsets.UTF_8))
            val json = JSONObject(String(cipher.doFinal(all.copyOfRange(12, all.size)), Charsets.UTF_8))
            json.getString("t") to json.getString("c")
        } catch (e: Exception) {
            throw AuthException("Sai mật khẩu hoặc nội dung đã bị chỉnh sửa")
        } finally {
            key.fill(0)
        }
    }
}
