package com.example.ghichu

import android.content.Context
import org.json.JSONObject

/** Bản nháp của trình soạn thảo: noteId = 0 là ghi chú mới chưa lưu. */
data class EditorDraft(
    val noteId: Long,
    val title: String,
    val content: String,          // chuỗi RichText đã đóng gói
    val favorite: Boolean,
    val locked: Boolean,
    val hidden: Boolean,
    val timerChoice: Long?        // null = giữ nguyên
)

/**
 * Lưu bản nháp trên máy. Cả bản nháp được mã hóa AES-GCM bằng khóa Keystore (AAD gắn với người dùng)
 * trước khi ghi vào SharedPreferences, nên không có chữ rõ nào nằm trên đĩa.
 */
class DraftStore(context: Context) {
    private val prefs = context.getSharedPreferences("note_drafts", Context.MODE_PRIVATE)

    private fun key(userId: Long) = "d_$userId"
    private fun aad(userId: Long) = "draft:$userId"

    fun save(userId: Long, d: EditorDraft) {
        val json = JSONObject()
            .put("id", d.noteId)
            .put("title", d.title)
            .put("content", d.content)
            .put("fav", d.favorite)
            .put("lock", d.locked)
            .put("hid", d.hidden)
            .put("timer", d.timerChoice ?: -1L)
            .toString()
        prefs.edit().putString(key(userId), NoteCipher.encrypt(json, aad(userId))).apply()
    }

    fun load(userId: Long): EditorDraft? {
        val payload = prefs.getString(key(userId), null) ?: return null
        return try {
            val o = JSONObject(NoteCipher.decrypt(payload, aad(userId)))
            EditorDraft(
                noteId = o.getLong("id"),
                title = o.getString("title"),
                content = o.getString("content"),
                favorite = o.getBoolean("fav"),
                locked = o.getBoolean("lock"),
                hidden = o.getBoolean("hid"),
                timerChoice = o.getLong("timer").takeIf { it >= 0 }
            )
        } catch (e: Exception) {
            clear(userId)
            null
        }
    }

    fun clear(userId: Long) {
        prefs.edit().remove(key(userId)).apply()
    }
}
