package com.example.ghichu

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Cầu nối giữa UI và backend.
 * UI chỉ gọi các hàm ở đây; không có chỗ nào trong UI chạm trực tiếp vào DB hay mã hóa.
 * Các hàm có onResult trả về null nếu thành công, hoặc thông báo lỗi để hiển thị.
 */
class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val db = AppDatabase.get(app)
    private val cloud = CloudAuth()
    private val audit = AuditLog(db.auditDao())
    private val auth = AuthRepository(db.userDao(), audit)
    private val notesRepo = NotesRepository(db.noteDao())
    private val drafts = DraftStore(app)

    /** Bản nháp đang soạn dở của người dùng hiện tại (đã mã hóa trên đĩa). */
    private val _draft = MutableStateFlow<EditorDraft?>(null)
    val draft: StateFlow<EditorDraft?> = _draft

    private val _userId = MutableStateFlow<Long?>(null)
    val userId: StateFlow<Long?> = _userId

    private val _profile = MutableStateFlow<UserProfile?>(null)
    val profile: StateFlow<UserProfile?> = _profile

    private val _hasPin = MutableStateFlow(false)
    val hasPin: StateFlow<Boolean> = _hasPin

    /** Khởi tạo xong việc kiểm tra phiên chưa? Tránh nháy màn hình đăng nhập lúc mở app. */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked

    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired

    private val _securityReport = MutableStateFlow<SecurityReport?>(null)
    val securityReport: StateFlow<SecurityReport?> = _securityReport

    private var backgroundedAt = 0L

    private companion object {
        const val LOCK_AFTER_MS = 60_000L
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val SESSION_CHECK_MS = 5L * 60 * 1000   // 5 phút hỏi Firebase xem phiên còn hợp lệ không
    }

    /** Ghi chú thường (không gồm ghi chú ẩn). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val notes: StateFlow<List<Note>> = _userId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList<Note>()) else notesRepo.observe(id, hidden = false)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Kho ghi chú ẩn: chỉ được giải mã khi UI đang đăng ký theo dõi (tức là khi kho đang mở). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val hiddenNotes: StateFlow<List<Note>> = _userId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList<Note>()) else notesRepo.observe(id, hidden = true)
        }
        // replayExpiration = 0: đóng kho là danh sách đã giải mã bị xóa khỏi bộ nhớ ngay
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
            emptyList()
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val logs: StateFlow<List<AuditEntity>> = _userId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList<AuditEntity>()) else audit.observe(id, 40)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Firebase tự nhớ phiên giữa các lần mở app. Có người dùng thì vào trạng thái KHÓA (phải xác thực lại).
        audit.mirror = cloud::mirrorAudit
        viewModelScope.launch {
            val user = cloud.currentUser()
            if (user != null) {
                val id = auth.linkLocalUser(user.uid, user.email, user.name, user.createdAt)
                _userId.value = id
                _locked.value = true
                launch { cloud.ensureProfile() }
            }
            _ready.value = true
        }

        // Nạp hồ sơ mỗi khi đổi người dùng; nếu phiên cũ trỏ tới tài khoản không còn thì đăng xuất.
        viewModelScope.launch {
            _userId.collect { id ->
                val loaded = id?.let { auth.profile(it) }
                if (id != null && loaded == null) {
                    cloud.signOut()
                    _userId.value = null
                }
                _profile.value = loaded
                _hasPin.value = id?.let { auth.hasPin(it) } ?: false
            }
        }

        // Kiểm tra định kỳ: tài khoản bị xóa/vô hiệu hóa hoặc đổi mật khẩu ở máy khác thì báo hết phiên
        viewModelScope.launch {
            while (true) {
                delay(SESSION_CHECK_MS)
                if (_userId.value != null && !cloud.isSessionValid()) expireSession()
            }
        }

        // Dọn ghi chú hẹn giờ đã đến hạn (UI cũng tự ẩn ngay khi hết giờ, bước này xóa hẳn khỏi DB)
        viewModelScope.launch {
            while (true) {
                delay(5_000)
                purgeExpiredNow()
            }
        }
    }

    private suspend fun purgeExpiredNow() {
        val id = _userId.value ?: return
        val n = notesRepo.purgeExpired(id)
        if (n > 0) audit.add(id, "NOTE_EXPIRED", "$n ghi chú hẹn giờ đã tự xóa")
    }

    /** Gắn tài khoản Firebase vừa đăng nhập với dữ liệu cục bộ rồi vào app. */
    private suspend fun enter(user: CloudUser): Long {
        val id = auth.linkLocalUser(user.uid, user.email, user.name, user.createdAt)
        _locked.value = false
        _userId.value = id
        viewModelScope.launch { cloud.ensureProfile() }
        return id
    }

    fun login(email: String, password: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val user = cloud.login(email, password)
                val id = enter(user)
                audit.add(id, "LOGIN_OK", "Firebase Authentication")
                purgeExpiredNow()
            }
                .onSuccess { onResult(null) }
                .onFailure {
                    auth.logFailedLogin(email, "Đăng nhập")
                    onResult((it as? AuthException)?.message ?: "Đăng nhập thất bại")
                }
        }
    }

    fun register(name: String, email: String, password: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching {
                if (name.isBlank()) throw AuthException("Vui lòng nhập tên")
                Validators.emailError(email.trim())?.let { throw AuthException(it) }
                Validators.passwordError(password)?.let { throw AuthException(it) }
                val user = cloud.register(name, email, password)
                val id = enter(user)
                audit.add(id, "ACCOUNT_CREATED", "Đã gửi thư xác minh email")
            }
                .onSuccess { onResult(null) }
                .onFailure { onResult((it as? AuthException)?.message ?: "Đăng ký thất bại") }
        }
    }

    /** Quên mật khẩu: Firebase gửi thư chứa liên kết đặt lại mật khẩu. */
    fun sendPasswordReset(email: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching {
                if (email.isBlank()) throw AuthException("Vui lòng nhập email")
                Validators.emailError(email.trim())?.let { throw AuthException(it) }
                cloud.sendPasswordReset(email)
            }
                .onSuccess { onResult(null) }
                .onFailure { onResult((it as? AuthException)?.message ?: "Không gửi được thư") }
        }
    }

    fun sendVerification(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching { cloud.sendVerification() }
                .onSuccess { onResult(null) }
                .onFailure { onResult((it as? AuthException)?.message ?: "Không gửi được thư xác minh") }
        }
    }

    fun logout() = doLogout(logIt = true)

    private fun doLogout(logIt: Boolean) {
        val id = _userId.value
        viewModelScope.launch {
            if (logIt && id != null) audit.add(id, "LOGOUT")
            cloud.signOut()
        }
        _locked.value = false
        _profile.value = null
        _userId.value = null
        _draft.value = null
        _securityReport.value = null
    }

    fun changePassword(oldPassword: String, newPassword: String, onResult: (String?) -> Unit) {
        val id = _userId.value ?: return
        viewModelScope.launch {
            runCatching {
                Validators.passwordError(newPassword)?.let { throw AuthException(it) }
                if (newPassword == oldPassword) throw AuthException("Mật khẩu mới phải khác mật khẩu cũ")
                cloud.changePassword(oldPassword, newPassword)
                audit.add(id, "PASSWORD_CHANGED", "Firebase Authentication")
            }
                .onSuccess { onResult(null) }
                .onFailure { onResult((it as? AuthException)?.message ?: "Không đổi được mật khẩu") }
        }
    }

    // ---- Khóa theo thời gian ----

    fun onAppBackground() {
        if (_userId.value != null && !_locked.value) backgroundedAt = SystemClock.elapsedRealtime()
    }

    fun onAppForeground() {
        if (_userId.value == null) return
        if (backgroundedAt != 0L &&
            SystemClock.elapsedRealtime() - backgroundedAt > LOCK_AFTER_MS
        ) {
            _locked.value = true
            _userId.value?.let { id -> viewModelScope.launch { audit.add(id, "APP_LOCKED", "Tự khóa sau khi ở nền quá 60 giây") } }
        }
        backgroundedAt = 0L
        // Phiên hết hạn hoặc bị thu hồi trong lúc app ở nền thì đăng xuất
        viewModelScope.launch {
            if (!cloud.isSessionValid()) expireSession()
            purgeExpiredNow()
        }
    }

    /** Mở khóa lại luôn bằng MẬT KHẨU tài khoản: Firebase xác thực lại (cần mạng). PIN không dùng ở bước này. */
    fun unlock(password: String, onResult: (String?) -> Unit) {
        val id = _userId.value ?: return
        val email = _profile.value?.email ?: return
        viewModelScope.launch {
            runCatching { cloud.reauthenticate(password) }
                .onSuccess {
                    _locked.value = false
                    audit.add(id, "LOGIN_OK", "Mở khóa màn hình")
                    onResult(null)
                }
                .onFailure {
                    auth.logFailedLogin(email, "Mở khóa màn hình")
                    onResult((it as? AuthException)?.message ?: "Không mở khóa được")
                }
        }
    }

    /** Phát hiện hết phiên: chỉ bật cờ để UI hiện hộp thoại. */
    private fun expireSession() {
        val id = _userId.value ?: return
        if (_sessionExpired.value) return
        _sessionExpired.value = true
        viewModelScope.launch { audit.add(id, "SESSION_EXPIRED") }
    }

    /** Người dùng bấm OK: đăng xuất và về trang đăng nhập. */
    fun confirmSessionExpired() {
        _sessionExpired.value = false
        doLogout(logIt = false)
    }

    // ---- Bản nháp ----

    /** Đọc bản nháp từ đĩa (gọi khi vào màn hình chính sau đăng nhập/mở khóa). */
    fun loadDraft(): EditorDraft? {
        val id = _userId.value ?: return null
        return drafts.load(id).also { _draft.value = it }
    }

    /** Lưu bản nháp; null nghĩa là xóa. */
    fun saveDraft(d: EditorDraft?) {
        val id = _userId.value ?: return
        _draft.value = d
        if (d == null) drafts.clear(id) else drafts.save(id, d)
    }

    fun clearDraft() = saveDraft(null)

    // ---- Ghi chú ----

    fun addNote(draft: NoteDraft) {
        val id = _userId.value ?: return
        viewModelScope.launch { notesRepo.add(id, draft) }
    }

    fun updateNote(noteId: Long, draft: NoteDraft) {
        val id = _userId.value ?: return
        viewModelScope.launch { notesRepo.update(id, noteId, draft) }
    }

    fun toggleFavorite(note: Note) {
        val id = _userId.value ?: return
        viewModelScope.launch { notesRepo.setFavorite(id, note.id, !note.isFavorite) }
    }

    fun deleteNote(note: Note) {
        val id = _userId.value ?: return
        viewModelScope.launch { notesRepo.delete(id, note.id) }
    }

    fun loadContent(noteId: Long, onResult: (String?) -> Unit) {
        val id = _userId.value ?: return
        viewModelScope.launch { onResult(notesRepo.readContent(id, noteId)) }
    }

    /** Nhập ghi chú đã được người khác chia sẻ có mã hóa. */
    fun importNote(text: String, password: String, onResult: (String?) -> Unit) {
        val id = _userId.value ?: return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.Default) { ShareCrypto.open(text, password) } }
                .onSuccess { (title, content) ->
                    notesRepo.add(id, NoteDraft(title.ifBlank { "Ghi chú được chia sẻ" }, content))
                    audit.add(id, "NOTE_IMPORTED")
                    onResult(null)
                }
                .onFailure {
                    onResult((it as? AuthException)?.message ?: "Không giải mã được ghi chú")
                }
        }
    }

    // ---- PIN ----

    fun setPin(pin: String, onResult: (String?) -> Unit) {
        val id = _userId.value ?: return
        viewModelScope.launch {
            auth.setPin(id, pin)
                .onSuccess { _hasPin.value = true; onResult(null); refreshSecurity() }
                .onFailure { onResult(it.message ?: "Không đặt được mã PIN") }
        }
    }

    fun verifyPin(pin: String, onResult: (String?) -> Unit) {
        val id = _userId.value ?: return
        viewModelScope.launch {
            auth.verifyPin(id, pin)
                .onSuccess { onResult(null) }
                .onFailure { onResult(it.message ?: "Không xác thực được") }
        }
    }

    // ---- Nhật ký & Trung tâm bảo mật ----

    fun logEvent(type: String, detail: String = "") {
        val id = _userId.value ?: return
        viewModelScope.launch { audit.add(id, type, detail) }
    }

    fun refreshSecurity() {
        val id = _userId.value ?: return
        viewModelScope.launch {
            val hardware = withContext(Dispatchers.Default) { NoteCipher.isHardwareBacked() }
            val (locked, hidden, timed) = notesRepo.counts(id)
            val user = cloud.reload()
            val info = cloud.sessionInfo()
            _securityReport.value = SecurityReport(
                hardwareKey = hardware,
                hasPin = auth.hasPin(id),
                emailVerified = user?.emailVerified ?: false,
                signedInAt = info?.signedInAt,
                tokenExpiresAt = info?.tokenExpiresAt,
                failedAuth24h = audit.failedSince(id, System.currentTimeMillis() - DAY_MS),
                lastLoginAt = audit.lastAt(id, "LOGIN_OK"),
                lastPasswordChangeAt = audit.lastAt(id, "PASSWORD_CHANGED"),
                lockedNotes = locked,
                hiddenNotes = hidden,
                timedNotes = timed
            )
        }
    }

    fun verifyIntegrity(onResult: (IntegrityResult) -> Unit) {
        val id = _userId.value ?: return
        viewModelScope.launch { onResult(audit.verify(id)) }
    }
}
