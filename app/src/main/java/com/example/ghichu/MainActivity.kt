package com.example.ghichu

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.LaunchedEffect

class MainActivity : FragmentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onStart() {
        super.onStart()
        vm.onAppForeground()
    }

    override fun onStop() {
        super.onStop()
        vm.onAppBackground()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Chặn chụp màn hình và ẩn nội dung trong màn hình "ứng dụng gần đây"
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        // Nạp kiểu trang trí + bảng màu người dùng đã chọn lần trước
        Appearance.load(this)

        setContent {
            // Kiểu tối thì icon thanh trạng thái/thanh điều hướng phải sáng, ngược lại phải tối
            val isDark = Appearance.tokens.isDark
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
                    ) { isDark },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
                    ) { isDark }
                )
                onDispose { }
            }

            NotesTheme {
                NotesRoot(vm)
            }
        }
    }
}

/** Chưa đăng nhập -> màn hình đăng nhập; đã đăng nhập -> ứng dụng chính. */
@Composable
fun NotesRoot(vm: AppViewModel) {
    val ready by vm.ready.collectAsStateWithLifecycle()
    val userId by vm.userId.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val locked by vm.locked.collectAsStateWithLifecycle()
    val expired by vm.sessionExpired.collectAsStateWithLifecycle()

    when {
        !ready -> Unit
        userId == null -> AuthScreen(
            onLogin = vm::login,
            onRegister = vm::register,
            onResetPassword = vm::sendPasswordReset
        )
        profile == null -> Unit
        locked -> LockScreen(
            name = profile!!.name,
            onUnlock = vm::unlock,
            onLogout = vm::logout
        )
        else -> NotesApp(vm, profile!!)
    }

    if (expired) {
        SessionExpiredDialog(onConfirm = vm::confirmSessionExpired)
    }
    // userId có nhưng hồ sơ chưa nạp xong: hiện nền trống một nhịp ngắn
}

/** Trang đang hiển thị: một tab ở thanh dưới, hoặc đang sửa một ghi chú. */
private sealed interface Page {
    data class Tab(val screen: Screen) : Page
    data class Edit(val id: Long) : Page
    data class Sub(val extra: Extra) : Page
}

/** Các trang phụ mở từ menu bên trái. */
private enum class Extra { Security, Vault }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotesApp(vm: AppViewModel, profile: UserProfile) {
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val allNotes by vm.notes.collectAsStateWithLifecycle()

    // Mở app là vào Trang chủ (hiển thị ghi chú gần đây)
    // Nếu lần trước thoát khi đang soạn dở thì bản nháp được nạp lại và mở thẳng trình soạn thảo
    val initialDraft = remember { vm.loadDraft() }
    var screen by remember { mutableStateOf(if (initialDraft?.noteId == 0L) Screen.Create else Screen.Home) }
    var editingId by remember { mutableStateOf(initialDraft?.noteId?.takeIf { it != 0L }) }
    var restoring by remember { mutableStateOf(editingId != null) }
    var extra by remember { mutableStateOf<Extra?>(null) }
    val page: Page = editingId?.let { Page.Edit(it) }
        ?: extra?.let { Page.Sub(it) }
        ?: Page.Tab(screen)

    val hasPin by vm.hasPin.collectAsStateWithLifecycle()
    // Kho ẩn chỉ được theo dõi (và giải mã) khi đang mở; đóng kho là danh sách bị xóa khỏi bộ nhớ
    val hiddenNotes = if (extra == Extra.Vault) {
        vm.hiddenNotes.collectAsStateWithLifecycle().value
    } else emptyList()

    var vaultSetPin by remember { mutableStateOf(false) }
    var vaultAuth by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }

    // Ghi chú hẹn giờ: ẩn ngay khi hết giờ (DB được dọn sau đó vài giây)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val hasTimed = allNotes.any { it.expiresAt > 0 } || hiddenNotes.any { it.expiresAt > 0 }
    LaunchedEffect(hasTimed) {
        while (hasTimed) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val notes = allNotes.filter { it.expiresAt == 0L || it.expiresAt > now }
    val vaultNotes = hiddenNotes.filter { it.expiresAt == 0L || it.expiresAt > now }
    var pendingNote by remember { mutableStateOf<Note?>(null) }      // ghi chú khóa đang chờ xác thực
    var unlockedContent by remember { mutableStateOf<String?>(null) } // nội dung đã giải mã, chỉ giữ khi đang sửa

    // Rời trình sửa là xóa nội dung đã mở khóa khỏi bộ nhớ
    LaunchedEffect(editingId) {
        if (editingId == null) {
            unlockedContent = null
            // Rời trình sửa một ghi chú có sẵn (lưu, xóa hoặc quay lại) là bỏ bản nháp của nó
            if (vm.draft.value?.let { it.noteId != 0L } == true) vm.clearDraft()
        }
    }

    fun requestOpen(note: Note) {
        if (note.isLocked) pendingNote = note else editingId = note.id
    }

    fun openMenu() {
        scope.launch { drawerState.open() }
    }

    fun openVault() {
        scope.launch { drawerState.close() }
        if (hasPin) vaultAuth = true else vaultSetPin = true
    }

    BackHandler(enabled = drawerState.isOpen || editingId != null || extra != null || screen != Screen.Home) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            editingId != null -> editingId = null
            extra != null -> extra = null
            else -> screen = Screen.Home
        }
    }

    // Ẩn thanh dưới khi bàn phím đang mở để không bị che / chiếm chỗ
    val imeVisible = WindowInsets.isImeVisible

    ModalNavigationDrawer(
        drawerState = drawerState,
        // Chỉ mở bằng nút menu; vuốt chỉ dùng để đóng khi đang mở
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            AppDrawer(
                profile = profile,
                onChangePassword = vm::changePassword,
                onLogout = vm::logout,
                onOpenSecurity = {
                    scope.launch { drawerState.close() }
                    editingId = null
                    extra = Extra.Security
                },
                onOpenVault = ::openVault,
                onImport = {
                    scope.launch { drawerState.close() }
                    showImport = true
                }
            )
        }
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                AnimatedVisibility(
                    visible = !imeVisible,
                    enter = slideInVertically(tween(250)) { it } + fadeIn(tween(250)),
                    exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(200))
                ) {
                    BentoBottomBar(
                        selected = screen,
                        onSelect = {
                            editingId = null
                            extra = null
                            screen = it
                        }
                    )
                }
            }
        ) { innerPadding ->
            AnimatedContent(
                targetState = page,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
                transitionSpec = {
                    val from = initialState
                    val to = targetState
                    when {
                        to is Page.Edit ->
                            // Mở trình sửa: trượt từ dưới lên
                            (fadeIn(tween(300)) + slideInVertically(tween(350)) { it / 6 }) togetherWith
                                    fadeOut(tween(200))

                        from is Page.Edit ->
                            // Đóng trình sửa: trượt xuống
                            fadeIn(tween(300)) togetherWith
                                    (fadeOut(tween(200)) + slideOutVertically(tween(300)) { it / 6 })

                        to is Page.Sub || from is Page.Sub -> {
                            // Vào/ra trang phụ: trượt ngang
                            val dir = if (to is Page.Sub) 1 else -1
                            (fadeIn(tween(320)) + slideInHorizontally(tween(380)) { dir * it / 5 }) togetherWith
                                    (fadeOut(tween(220)) + slideOutHorizontally(tween(320)) { -dir * it / 5 })
                        }

                        else -> {
                            // Đổi tab: trượt theo thứ tự các tab trên thanh dưới
                            val a = (from as Page.Tab).screen.ordinal
                            val b = (to as Page.Tab).screen.ordinal
                            val dir = if (b > a) 1 else -1
                            (fadeIn(tween(320)) + slideInHorizontally(tween(380)) { dir * it / 5 }) togetherWith
                                    (fadeOut(tween(220)) + slideOutHorizontally(tween(320)) { -dir * it / 5 })
                        }
                    }
                },
                label = "pageTransition"
            ) { target ->
                when (target) {
                    is Page.Edit -> {
                        val stored = (notes + vaultNotes).firstOrNull { it.id == target.id }
                        // Ghi chú khóa: ghép nội dung đã giải mã sau xác thực vào
                        val note = stored?.let { if (it.isLocked) it.copy(content = unlockedContent.orEmpty()) else it }
                        if (note != null) {
                            LaunchedEffect(Unit) { restoring = false }
                            NoteEditorScreen(
                                note = note,
                                onMenu = ::openMenu,
                                onBack = { editingId = null },
                                draft = vm.draft.value?.takeIf { it.noteId == target.id },
                                onDraftChange = { d -> vm.saveDraft(d?.copy(noteId = target.id)) },
                                onSave = { draft ->
                                    vm.updateNote(target.id, draft.copy(title = draft.title.ifBlank { "Không có tiêu đề" }))
                                    vm.clearDraft()
                                    editingId = null
                                },
                                onDelete = {
                                    vm.deleteNote(note)
                                    vm.clearDraft()
                                    editingId = null
                                },
                                hasPin = hasPin,
                                onSetPin = vm::setPin,
                                onShared = { enc -> vm.logEvent("NOTE_SHARED", if (enc) "Có mã hóa" else "Văn bản thường") }
                            )
                        } else {
                            // Ghi chú đã biến mất (hết giờ tự xóa hoặc đã xóa): thoát trình sửa
                            // (sau khi khôi phục bản nháp, chờ danh sách ghi chú nạp xong rồi mới kết luận)
                            LaunchedEffect(Unit) {
                                if (restoring) delay(2500)
                                editingId = null
                            }
                        }
                    }

                    is Page.Sub -> when (target.extra) {
                        Extra.Security -> {
                            val report by vm.securityReport.collectAsStateWithLifecycle()
                            val logs by vm.logs.collectAsStateWithLifecycle()
                            SecurityCenterScreen(
                                report = report,
                                logs = logs,
                                onBack = { extra = null },
                                onRefresh = vm::refreshSecurity,
                                onSetPin = vm::setPin,
                                onSendVerification = vm::sendVerification,
                                onVerify = vm::verifyIntegrity
                            )
                        }

                        Extra.Vault -> NotesListScreen(
                            title = "Ghi chú ẩn",
                            subtitle = "${vaultNotes.size} ghi chú trong kho",
                            emptyText = "Kho đang trống. Khi soạn ghi chú, bấm \"Ẩn\" để chuyển ghi chú vào đây.",
                            notes = vaultNotes,
                            onMenu = { extra = null },
                            onOpen = ::requestOpen,
                            onToggleFavorite = vm::toggleFavorite,
                            onDelete = vm::deleteNote,
                            leadingIcon = Icons.AutoMirrored.Filled.ArrowBack,
                            leadingDescription = "Đóng kho"
                        )
                    }

                    is Page.Tab -> when (target.screen) {
                        Screen.Home -> HomeScreen(
                            notes = notes,
                            userName = profile.name,
                            onMenu = ::openMenu,
                            onOpen = ::requestOpen,
                            onToggleFavorite = vm::toggleFavorite,
                            onDelete = vm::deleteNote
                        )

                        Screen.List -> NotesListScreen(
                            title = "Danh sách ghi chú",
                            subtitle = "${notes.size} ghi chú",
                            emptyText = "Chưa có ghi chú nào.",
                            notes = notes,
                            onMenu = ::openMenu,
                            onOpen = ::requestOpen,
                            onToggleFavorite = vm::toggleFavorite,
                            onDelete = vm::deleteNote
                        )

                        Screen.Create -> NoteEditorScreen(
                            note = null,
                            onMenu = ::openMenu,
                            onBack = {},
                            draft = vm.draft.value?.takeIf { it.noteId == 0L },
                            onDraftChange = { d -> vm.saveDraft(d?.copy(noteId = 0L)) },
                            onSave = { draft ->
                                vm.addNote(draft.copy(title = draft.title.ifBlank { "Không có tiêu đề" }))
                                vm.clearDraft()
                                screen = Screen.Home
                            },
                            hasPin = hasPin,
                            onSetPin = vm::setPin,
                            onShared = { enc -> vm.logEvent("NOTE_SHARED", if (enc) "Có mã hóa" else "Văn bản thường") }
                        )

                        Screen.Favorites -> {
                            val favs = notes.filter { it.isFavorite }
                            NotesListScreen(
                                title = "Ghi chú yêu thích",
                                subtitle = "${favs.size} ghi chú",
                                emptyText = "Bạn chưa đánh dấu ghi chú nào là yêu thích.",
                                notes = favs,
                                onMenu = ::openMenu,
                                onOpen = ::requestOpen,
                                onToggleFavorite = vm::toggleFavorite,
                                onDelete = vm::deleteNote
                            )
                        }
                    }
                }
            }
        }
    }
    pendingNote?.let { n ->
        NoteUnlockDialog(
            noteTitle = n.title.ifBlank { "Ghi chú" },
            onDismiss = { pendingNote = null },
            onVerifyPin = vm::verifyPin,
            onUnlocked = {
                vm.logEvent("NOTE_UNLOCKED")
                vm.loadContent(n.id) { content ->
                    if (content != null) {
                        unlockedContent = content
                        editingId = n.id
                    }
                    pendingNote = null
                }
            }
        )
    }

    // Mở kho ghi chú ẩn: chưa có PIN thì đặt trước, sau đó xác thực bằng PIN/vân tay
    if (vaultSetPin) {
        SetPinDialog(
            onDismiss = { vaultSetPin = false },
            onSubmit = vm::setPin,
            onDone = { vaultSetPin = false; vaultAuth = true }
        )
    }
    if (vaultAuth) {
        NoteUnlockDialog(
            noteTitle = "Kho ghi chú ẩn",
            dialogTitle = "Mở kho ghi chú ẩn",
            onDismiss = { vaultAuth = false },
            onVerifyPin = vm::verifyPin,
            onUnlocked = {
                vaultAuth = false
                vm.logEvent("VAULT_OPENED")
                editingId = null
                extra = Extra.Vault
            }
        )
    }

    if (showImport) {
        ImportNoteDialog(
            onDismiss = { showImport = false },
            onImport = vm::importNote,
            onDone = { showImport = false }
        )
    }
}
