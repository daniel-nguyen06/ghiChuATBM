package com.example.ghichu

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Lock

/** Dùng chung cho "Danh sách ghi chú" và "Ghi chú yêu thích". */
@Composable
fun NotesListScreen(
    title: String,
    subtitle: String,
    emptyText: String,
    notes: List<Note>,
    onMenu: () -> Unit,
    onOpen: (Note) -> Unit,
    onToggleFavorite: (Note) -> Unit,
    onDelete: (Note) -> Unit,
    leadingIcon: ImageVector = Icons.Default.Menu,
    leadingDescription: String = "Mở menu",
    searchable: Boolean = true
) {
    var query by remember { mutableStateOf("") }

    // Tìm trên dữ liệu đã giải mã sẵn trong bộ nhớ; bỏ dấu để gõ "gio" vẫn ra "giờ".
    // Ghi chú khóa không được giải mã nên chỉ tìm theo tiêu đề.
    val q = remember(query) { query.trim().fold() }
    val shown = remember(notes, q) {
        if (q.isEmpty()) notes
        else notes.filter {
            it.title.fold().contains(q) || (!it.isLocked && it.content.fold().contains(q))
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
    ) {
        Entrance(0) {
            ScreenHeader(
                title,
                if (q.isEmpty()) subtitle else "${shown.size}/${notes.size} kết quả",
                leadingIcon, leadingDescription, onMenu
            )
        }
        Spacer(Modifier.height(12.dp))

        if (searchable && notes.isNotEmpty()) {
            Entrance(1, Modifier.fillMaxWidth()) {
                Column {
                    BentoTextField(query, { query = it }, "Tìm theo tiêu đề hoặc nội dung")
                    if (q.isNotEmpty() && notes.any { it.isLocked }) {
                        Text(
                            "Ghi chú đã khóa chỉ được tìm theo tiêu đề.",
                            fontSize = 11.sp, color = BentoColors.InkSoft,
                            modifier = Modifier.padding(start = 8.dp, top = 4.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        if (shown.isEmpty()) {
            Entrance(1, Modifier.fillMaxWidth()) {
                Bento3DCard(Modifier.fillMaxWidth(), color = BentoColors.Grey, edgeColor = BentoColors.GreyEdge) {
                    Text(
                        if (q.isNotEmpty()) "Không có ghi chú nào khớp \"${query.trim()}\"." else emptyText,
                        color = BentoColors.InkSoft, fontSize = 14.sp
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                itemsIndexed(shown, key = { _, n -> n.id }) { index, note ->
                    Entrance(index.coerceAtMost(8) + 1, Modifier.fillMaxWidth()) {
                        NoteCard(
                            note = note,
                            onOpen = { onOpen(note) },
                            onToggleFavorite = { onToggleFavorite(note) },
                            onDelete = { onDelete(note) }
                        )
                    }
                }
            }
        }
    }
}

/** Bấm vào thẻ để sửa; tim để yêu thích; thùng rác để xóa (có hỏi xác nhận). */
@Composable
fun NoteCard(
    note: Note,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val heartScale by animateFloatAsState(
        targetValue = if (note.isFavorite) 1.15f else 1f,
        animationSpec = spring(Spring.DampingRatioHighBouncy, Spring.StiffnessMedium),
        label = "heart"
    )

    val timed = note.expiresAt > 0
    val remaining = rememberRemaining(note.expiresAt)

    Bento3DCard(
        Modifier.fillMaxWidth(),
        // Ghi chú hẹn giờ dùng màu hổ phách riêng, không lẫn với ghi chú thường/yêu thích
        color = when {
            timed -> TimedColors.Face
            note.isFavorite -> BentoColors.Mint
            else -> BentoColors.Surface
        },
        edgeColor = when {
            timed -> TimedColors.Edge
            note.isFavorite -> BentoColors.MintEdge
            else -> BentoColors.SurfaceEdge
        },
        onClick = onOpen
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (note.isLocked) {
                        Icon(
                            Icons.Default.Lock, "Đã khóa",
                            tint = BentoColors.GreenDeep, modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        note.title, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        color = BentoColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (note.isLocked) "Ghi chú đã khóa. Bấm để xác thực." else note.content,
                    fontSize = 14.sp, color = BentoColors.InkSoft,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(10.dp))
                if (timed) {
                    Text(
                        "⏱ Tự xóa sau ${formatRemaining(remaining)}",
                        fontSize = 12.sp, color = TimedColors.Accent, fontWeight = FontWeight.Bold
                    )
                } else {
                    Text(
                        formatDate(note.createdAt), fontSize = 12.sp,
                        color = BentoColors.GreenEdge, fontWeight = FontWeight.Medium
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (note.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Yêu thích",
                        tint = if (note.isFavorite) BentoColors.Danger else BentoColors.InkSoft,
                        modifier = Modifier.graphicsLayer { scaleX = heartScale; scaleY = heartScale }
                    )
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { confirmDelete = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Delete, "Xóa ghi chú", tint = BentoColors.InkSoft)
                }
            }
        }
    }

    if (confirmDelete) {
        DeleteNoteDialog(
            noteTitle = note.title,
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; onDelete() }
        )
    }
}