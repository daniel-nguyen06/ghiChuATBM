package com.example.ghichu

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Trang soạn ghi chú kiểu Apple Notes, dùng cho cả TẠO MỚI (note = null) và SỬA.
 * - Tiêu đề và nội dung viết thẳng trên nền, không khung.
 * - Nút yêu thích (trái), xóa (giữa, chỉ khi sửa) và lưu (phải) nổi ngay trên thanh điều hướng.
 * - Thanh định dạng: đậm, nghiêng, gạch chân, gạch ngang, checkbox, danh sách số (có công tắc tự đánh số).
 * - Tự báo bản nháp ra ngoài (onDraftChange) để app lưu lại nếu người dùng thoát khi chưa bấm lưu.
 */
@Composable
fun NoteEditorScreen(
    note: Note?,
    onMenu: () -> Unit,
    onBack: () -> Unit,
    onSave: (NoteDraft) -> Unit,
    onDelete: (() -> Unit)? = null,
    hasPin: Boolean = false,
    onSetPin: ((String, (String?) -> Unit) -> Unit)? = null,
    onShared: (encrypted: Boolean) -> Unit = {},
    draft: EditorDraft? = null,
    onDraftChange: (EditorDraft?) -> Unit = {}
) {
    // Nội dung gốc của ghi chú (để biết người dùng đã sửa gì); bản nháp (nếu có) ghi đè lên khi mở
    val baseRaw = remember(note?.id) { RichText.decode(note?.content ?: "").let { RichText.encode(it.text, it.masks) } }
    val startDoc = remember(note?.id) { RichText.decode(draft?.content ?: note?.content ?: "") }
    var title by remember(note?.id) { mutableStateOf(draft?.title ?: note?.title ?: "") }
    var body by remember(note?.id) { mutableStateOf(TextFieldValue(startDoc.text, TextRange(startDoc.text.length))) }
    var masks by remember(note?.id) { mutableStateOf(startDoc.masks) }
    // Kiểu chữ "sẽ áp cho ký tự gõ tiếp" khi bấm B/I/U/S lúc chưa bôi đen; null = theo ký tự đứng trước
    var typing by remember(note?.id) { mutableStateOf<Int?>(null) }
    var autoNumber by remember { mutableStateOf(true) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var favorite by remember(note?.id) { mutableStateOf(draft?.favorite ?: note?.isFavorite ?: false) }
    var locked by remember(note?.id) { mutableStateOf(draft?.locked ?: note?.isLocked ?: false) }
    var hidden by remember(note?.id) { mutableStateOf(draft?.hidden ?: note?.isHidden ?: false) }
    // null = giữ nguyên hẹn giờ hiện có; 0 = tắt; > 0 = tự xóa sau từng đó mili giây kể từ lúc lưu
    var timerChoice by remember(note?.id) { mutableStateOf<Long?>(draft?.timerChoice) }
    val existingExpiry = note?.expiresAt ?: 0L
    val timerOn = (timerChoice ?: existingExpiry).let { it > 0 }

    var showSetPin by remember { mutableStateOf(false) }
    var afterPin by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showTimer by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }

    // Khóa/ẩn cần có PIN: chưa có thì bắt đặt trước rồi mới áp dụng
    fun requirePin(then: () -> Unit) {
        if (hasPin) then() else { afterPin = then; showSetPin = true }
    }

    val canSave = title.isNotBlank() || body.text.isNotBlank()

    // ---- Định dạng ----
    fun maskAt(pos: Int) = if (pos > 0 && pos <= masks.size) masks[pos - 1] else 0

    /** Kiểu chữ đang áp dụng tại con trỏ / vùng bôi đen (để tô sáng nút). */
    fun currentStyle(): Int {
        val sel = body.selection
        if (sel.collapsed) return typing ?: maskAt(sel.start)
        var all = -1
        for (i in sel.min until minOf(sel.max, masks.size)) all = all and masks[i]
        return if (all == -1) 0 else all
    }

    fun toggleStyle(bit: Int) {
        val sel = body.selection
        if (!sel.collapsed) {
            val a = sel.min
            val b = minOf(sel.max, masks.size)
            val allHave = (a until b).all { masks[it] and bit != 0 }
            masks = masks.copyOf().also { m ->
                for (i in a until b) m[i] = if (allHave) m[i] and bit.inv() else m[i] or bit
            }
        } else {
            typing = (typing ?: maskAt(sel.start)) xor bit
        }
    }

    /** Thay văn bản bằng code (đánh dấu, checkbox...) và giữ mặt nạ khớp. */
    fun applyProgrammatic(newValue: TextFieldValue) {
        masks = RichText.splice(masks, body.text, newValue.text, 0)
        body = newValue
    }

    val numberRegex = remember { Regex("^(\\d{1,6})\\. ") }

    fun lineStart(text: String, pos: Int) = text.lastIndexOf('\n', pos - 1) + 1

    fun toggleCheckbox() {
        val t = body.text
        val c = body.selection.min.coerceIn(0, t.length)
        val ls = lineStart(t, c)
        if (t.startsWith("☐ ", ls) || t.startsWith("☑ ", ls)) {
            applyProgrammatic(TextFieldValue(t.removeRange(ls, ls + 2), TextRange(maxOf(ls, c - 2))))
        } else {
            applyProgrammatic(TextFieldValue(t.substring(0, ls) + "☐ " + t.substring(ls), TextRange(c + 2)))
        }
    }

    fun toggleNumberedLine() {
        val t = body.text
        val c = body.selection.min.coerceIn(0, t.length)
        val ls = lineStart(t, c)
        val le = t.indexOf('\n', ls).let { if (it < 0) t.length else it }
        val m = numberRegex.find(t.substring(ls, le))
        if (m != null) {
            val len = m.value.length
            applyProgrammatic(TextFieldValue(t.removeRange(ls, ls + len), TextRange(maxOf(ls, c - len))))
        } else {
            // Số tiếp theo: nếu dòng trên là mục số thì +1, không thì bắt đầu từ 1
            val prevStart = if (ls > 0) lineStart(t, ls - 1) else -1
            val prev = if (prevStart >= 0) numberRegex.find(t.substring(prevStart, ls - 1)) else null
            val n = (prev?.groupValues?.get(1)?.toIntOrNull() ?: 0) + 1
            val marker = "$n. "
            applyProgrammatic(TextFieldValue(t.substring(0, ls) + marker + t.substring(ls), TextRange(c + marker.length)))
        }
    }

    /** Khi gõ Enter ở cuối một mục checkbox / mục số: tự thêm ký hiệu cho dòng mới; mục rỗng thì thoát danh sách. */
    fun smartEnter(old: TextFieldValue, new: TextFieldValue): TextFieldValue {
        val p = new.selection.start - 1
        if (!new.selection.collapsed || new.text.length != old.text.length + 1 || p < 0 ||
            new.text[p] != '\n' || new.text.removeRange(p, p + 1) != old.text
        ) return new
        val ls = lineStart(new.text, p)
        val line = new.text.substring(ls, p)
        val marker: String
        val markerLen: Int
        if (line.startsWith("☐ ") || line.startsWith("☑ ")) {
            marker = "☐ "; markerLen = 2
        } else {
            val m = if (autoNumber) numberRegex.find(line) else null
            if (m == null) return new
            marker = "${(m.groupValues[1].toIntOrNull() ?: 0) + 1}. "
            markerLen = m.value.length
        }
        return if (line.length == markerLen) {
            // Mục rỗng: xóa ký hiệu và dấu xuống dòng để thoát danh sách
            TextFieldValue(new.text.removeRange(ls, p + 1), TextRange(ls))
        } else {
            val t = new.text.substring(0, p + 1) + marker + new.text.substring(p + 1)
            TextFieldValue(t, TextRange(p + 1 + marker.length))
        }
    }

    fun onBodyChange(new: TextFieldValue) {
        val old = body
        if (new.text != old.text) {
            val v = smartEnter(old, new)
            masks = RichText.splice(masks, old.text, v.text, typing)
            body = v
        } else {
            if (new.selection != old.selection) typing = null
            body = new
        }
    }

    /** Bấm vào ô ☐/☑ ở đầu dòng thì đảo trạng thái. */
    fun onBodyTap(pos: androidx.compose.ui.geometry.Offset) {
        val lr = layout ?: return
        val t = body.text
        if (t.isEmpty()) return
        val off = lr.getOffsetForPosition(pos).coerceIn(0, t.length)
        val ls = lineStart(t, off)
        if (ls + 1 >= t.length || (t[ls] != '☐' && t[ls] != '☑') || t[ls + 1] != ' ') return
        val b0 = lr.getBoundingBox(ls)
        val b1 = lr.getBoundingBox(ls + 1)
        if (pos.x <= b1.right + 6f && pos.y >= b0.top && pos.y <= b0.bottom) {
            val flipped = if (t[ls] == '☐') '☑' else '☐'
            body = body.copy(text = t.substring(0, ls) + flipped + t.substring(ls + 1))
        }
    }

    // ---- Bản nháp ----
    fun buildDraft(): EditorDraft? {
        // Ghi chú đã khóa/ẩn đang sửa thì không ghi nháp ra đĩa
        if (note != null && (note.isLocked || note.isHidden)) return null
        val raw = RichText.encode(body.text, masks)
        val changed = if (note == null) {
            title.isNotBlank() || body.text.isNotBlank()
        } else {
            title != note.title || raw != baseRaw || favorite != note.isFavorite ||
                locked != note.isLocked || hidden != note.isHidden || timerChoice != null
        }
        return if (changed) EditorDraft(note?.id ?: 0L, title, raw, favorite, locked, hidden, timerChoice) else null
    }

    // Tự lưu nháp sau khi ngừng gõ ~0,7 giây, và lưu ngay khi app rời màn hình (thoát, khóa, chuyển app)
    LaunchedEffect(title, body.text, masks, favorite, locked, hidden, timerChoice) {
        delay(700)
        onDraftChange(buildDraft())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onDraftChange(buildDraft()) }

    val bodyVisual = remember(masks) {
        VisualTransformation { text -> TransformedText(styled(text.text, masks), OffsetMapping.Identity) }
    }
    val dateMillis = remember(note?.id) { note?.createdAt ?: Date().time }

    val titleStyle = TextStyle(
        fontSize = 30.sp, lineHeight = 36.sp,
        fontWeight = FontWeight.Bold, color = BentoColors.Ink
    )
    val bodyStyle = TextStyle(
        fontSize = 17.sp, lineHeight = 26.sp,
        color = BentoColors.Ink
    )
    val placeholderColor = BentoColors.InkSoft.copy(alpha = 0.45f)

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp)
        ) {
            Entrance(0) {
                if (note == null) {
                    ScreenHeader("Ghi chú mới", null, Icons.Default.Menu, "Mở menu", onMenu)
                } else {
                    ScreenHeader("Sửa ghi chú", null, Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", onBack)
                }
            }

            Spacer(Modifier.height(20.dp))

            // Ngày giờ ở giữa, chữ nhỏ màu xám như Apple Notes
            Text(
                SimpleDateFormat("d 'tháng' M, yyyy 'lúc' HH:mm", Locale("vi", "VN")).format(Date(dateMillis)),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                fontSize = 12.sp,
                color = BentoColors.InkSoft
            )

            Spacer(Modifier.height(12.dp))

            // Hàng công cụ: khóa / ẩn / hẹn giờ / chia sẻ
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolChip(
                    label = if (locked) "🔒 Đã khóa" else "🔓 Khóa",
                    active = locked,
                    activeColor = BentoColors.GreenDeep,
                    activeEdge = BentoColors.GreenDeepEdge,
                    onClick = { if (locked) locked = false else requirePin { locked = true } }
                )
                ToolChip(
                    label = if (hidden) "🙈 Đang ẩn" else "👁 Ẩn",
                    active = hidden,
                    activeColor = BentoColors.GreenDeep,
                    activeEdge = BentoColors.GreenDeepEdge,
                    onClick = { if (hidden) hidden = false else requirePin { hidden = true } }
                )
                ToolChip(
                    label = when {
                        (timerChoice ?: 0L) > 0 -> "⏱ ${timerLabel(timerChoice!!)}"
                        timerChoice == null && existingExpiry > 0 -> "⏱ Đang hẹn giờ"
                        else -> "⏱ Hẹn giờ"
                    },
                    active = timerOn,
                    activeColor = TimedColors.Face,
                    activeEdge = TimedColors.Edge,
                    activeTextColor = TimedColors.Accent,
                    onClick = { showTimer = true }
                )
                ToolChip(
                    label = "↗ Chia sẻ",
                    active = false,
                    activeColor = BentoColors.GreenDeep,
                    activeEdge = BentoColors.GreenDeepEdge,
                    onClick = { if (canSave) showShare = true }
                )
            }
            if (hidden) {
                Text(
                    "Ghi chú sẽ chuyển vào kho ẩn sau khi lưu, chỉ mở được bằng PIN hoặc vân tay.",
                    fontSize = 12.sp, color = BentoColors.InkSoft
                )
            }
            if (timerOn) {
                Text(
                    if ((timerChoice ?: 0L) > 0) "Ghi chú sẽ tự xóa vĩnh viễn sau ${timerLabel(timerChoice!!)} kể từ lúc lưu."
                    else "Ghi chú này đang có hẹn giờ tự xóa.",
                    fontSize = 12.sp, color = TimedColors.Accent, fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(8.dp))

            // Tiêu đề
            BasicTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth(),
                textStyle = titleStyle,
                cursorBrush = SolidColor(BentoColors.Green),
                decorationBox = { inner ->
                    Box {
                        if (title.isEmpty()) {
                            Text("Tiêu đề", style = titleStyle.copy(color = placeholderColor))
                        }
                        inner()
                    }
                }
            )

            Spacer(Modifier.height(10.dp))

            // Nội dung
            BasicTextField(
                value = body,
                onValueChange = ::onBodyChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 360.dp)
                    .pointerInput(Unit) { detectTapGestures(onTap = { onBodyTap(it) }) },
                textStyle = bodyStyle,
                cursorBrush = SolidColor(BentoColors.Green),
                visualTransformation = bodyVisual,
                onTextLayout = { layout = it },
                decorationBox = { inner ->
                    Box {
                        if (body.text.isEmpty()) {
                            Text("Bắt đầu viết...", style = bodyStyle.copy(color = placeholderColor))
                        }
                        inner()
                    }
                }
            )

            // Chừa chỗ để chữ không bị các nút nổi che
            Spacer(Modifier.height(150.dp))
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
        // Thanh định dạng, luôn nằm ngay trên các nút nổi
        val st = currentStyle()
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FormatChip("B", st and RichText.BOLD != 0) { toggleStyle(RichText.BOLD) }
            FormatChip("I", st and RichText.ITALIC != 0) { toggleStyle(RichText.ITALIC) }
            FormatChip("U", st and RichText.UNDER != 0) { toggleStyle(RichText.UNDER) }
            FormatChip("S", st and RichText.STRIKE != 0) { toggleStyle(RichText.STRIKE) }
            FormatChip("☑", false) { toggleCheckbox() }
            FormatChip("1.", false) { toggleNumberedLine() }
            FormatChip(if (autoNumber) "Tự đánh số: Bật" else "Tự đánh số: Tắt", autoNumber) { autoNumber = !autoNumber }
        }

        // Các nút nổi ngay trên thanh điều hướng: tim (trái), xóa (giữa, khi sửa), lưu (phải)
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Bento3DIconButton(
                icon = if (favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "Yêu thích",
                onClick = { favorite = !favorite },
                color = if (favorite) BentoColors.Mint else BentoColors.Surface,
                edgeColor = if (favorite) BentoColors.MintEdge else BentoColors.SurfaceEdge,
                tint = if (favorite) BentoColors.Danger else BentoColors.InkSoft
            )

            if (onDelete != null) {
                Bento3DIconButton(
                    icon = Icons.Default.Delete,
                    contentDescription = "Xóa ghi chú",
                    onClick = { confirmDelete = true },
                    color = BentoColors.Danger,
                    edgeColor = BentoColors.DangerEdge,
                    tint = Color.White
                )
            }

            Bento3DIconButton(
                icon = Icons.Default.Check,
                contentDescription = "Lưu ghi chú",
                onClick = {
                    if (canSave) {
                        // Mốc tự xóa tính từ lúc bấm lưu
                        val expiresAt = when (val c = timerChoice) {
                            null -> existingExpiry
                            0L -> 0L
                            else -> System.currentTimeMillis() + (c ?: 0L)
                        }
                        onSave(NoteDraft(title.trim(), RichText.encode(body.text, masks), favorite, locked, hidden, expiresAt))
                    }
                },
                color = if (canSave) BentoColors.Green else BentoColors.Grey,
                edgeColor = if (canSave) BentoColors.GreenEdge else BentoColors.GreyEdge,
                tint = if (canSave) Color.White else BentoColors.InkSoft
            )
        }
        }
    }

    if (confirmDelete && onDelete != null) {
        DeleteNoteDialog(
            noteTitle = note?.title.orEmpty().ifBlank { "Không có tiêu đề" },
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; onDelete() }
        )
    }

    if (showSetPin && onSetPin != null) {
        SetPinDialog(
            onDismiss = { showSetPin = false },
            onSubmit = onSetPin,
            onDone = {
                showSetPin = false
                afterPin?.invoke()
                afterPin = null
            }
        )
    }

    if (showTimer) {
        TimerDialog(
            onDismiss = { showTimer = false },
            onPick = { showTimer = false; timerChoice = it }
        )
    }

    if (showShare) {
        ShareNoteDialog(
            title = title.trim().ifBlank { "Ghi chú" },
            content = body.text.trim(),
            onDismiss = { showShare = false },
            onShared = onShared
        )
    }
}

/** Nút nhỏ trong hàng công cụ của trình soạn thảo. */
@Composable
private fun ToolChip(
    label: String,
    active: Boolean,
    activeColor: Color,
    activeEdge: Color,
    onClick: () -> Unit,
    activeTextColor: Color = Color.White
) {
    Bento3DCard(
        color = if (active) activeColor else BentoColors.Surface,
        edgeColor = if (active) activeEdge else BentoColors.SurfaceEdge,
        shape = RoundedCornerShape(16.dp),
        depth = 4.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
        onClick = onClick
    ) {
        Text(
            label, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            color = if (active) activeTextColor else BentoColors.InkSoft
        )
    }
}

/** Nút nhỏ trên thanh định dạng. */
@Composable
private fun FormatChip(label: String, active: Boolean, onClick: () -> Unit) {
    ToolChip(
        label = label,
        active = active,
        activeColor = BentoColors.GreenDeep,
        activeEdge = BentoColors.GreenDeepEdge,
        onClick = onClick
    )
}

/** Dựng chuỗi có kiểu từ văn bản + mặt nạ. Dòng checkbox đã tích được làm mờ. */
private fun styled(text: String, masks: IntArray): AnnotatedString {
    if (masks.size != text.length) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var i = 0
        while (i < text.length) {
            val k = masks[i]
            var j = i
            while (j < text.length && masks[j] == k) j++
            if (k != 0) {
                val deco = buildList {
                    if (k and RichText.UNDER != 0) add(TextDecoration.Underline)
                    if (k and RichText.STRIKE != 0) add(TextDecoration.LineThrough)
                }
                addStyle(
                    SpanStyle(
                        fontWeight = if (k and RichText.BOLD != 0) FontWeight.Bold else null,
                        fontStyle = if (k and RichText.ITALIC != 0) FontStyle.Italic else null,
                        textDecoration = if (deco.isEmpty()) null else TextDecoration.combine(deco)
                    ), i, j
                )
            }
            i = j
        }
        var ls = 0
        while (ls < text.length) {
            val le = text.indexOf('\n', ls).let { if (it < 0) text.length else it }
            if (text.startsWith("☑ ", ls)) {
                addStyle(SpanStyle(color = Color(0xFF8A8F98)), ls, le)
            }
            ls = le + 1
        }
    }
}
