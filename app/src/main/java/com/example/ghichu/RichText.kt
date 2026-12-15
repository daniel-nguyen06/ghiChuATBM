package com.example.ghichu

import org.json.JSONArray
import org.json.JSONObject

/**
 * Ghi chú có định dạng. Mỗi ký tự có một "mặt nạ" kiểu chữ (bit: đậm, nghiêng, gạch chân, gạch ngang).
 * Khi lưu, mặt nạ được nén thành các đoạn [bắt đầu, kết thúc, kiểu] và đóng gói cùng văn bản vào một
 * chuỗi JSON; chuỗi này được mã hóa AES-GCM như nội dung thường. Ghi chú không định dạng vẫn lưu
 * dạng văn bản thuần nên ghi chú cũ đọc được bình thường.
 */
object RichText {
    const val BOLD = 1
    const val ITALIC = 2
    const val UNDER = 4
    const val STRIKE = 8

    private const val TAG = "{\"v\":1,"

    class Doc(val text: String, val masks: IntArray)

    fun decode(raw: String): Doc {
        if (raw.startsWith(TAG)) {
            try {
                val o = JSONObject(raw)
                val t = o.getString("t")
                val m = IntArray(t.length)
                val s = o.optJSONArray("s")
                if (s != null) {
                    for (i in 0 until s.length()) {
                        val r = s.getJSONArray(i)
                        val a = r.getInt(0).coerceIn(0, t.length)
                        val b = r.getInt(1).coerceIn(a, t.length)
                        val k = r.getInt(2)
                        for (j in a until b) m[j] = k
                    }
                }
                return Doc(t, m)
            } catch (_: Exception) {
                // Không phải JSON hợp lệ: coi như văn bản thường
            }
        }
        return Doc(raw, IntArray(raw.length))
    }

    /** Chỉ lấy phần chữ (dùng cho xem trước, tìm kiếm, chia sẻ). */
    fun plain(raw: String): String = if (raw.startsWith(TAG)) decode(raw).text else raw

    /** Đóng gói để lưu. Cắt khoảng trắng đầu/cuối và giữ mặt nạ khớp với chữ. */
    fun encode(text: String, masks: IntArray): String {
        val fit = if (masks.size == text.length) masks else masks.copyOf(text.length)
        var a = 0
        var b = text.length
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        val t = text.substring(a, b)
        val m = fit.copyOfRange(a, b)
        if (m.all { it == 0 } && !t.startsWith(TAG)) return t
        val runs = JSONArray()
        var i = 0
        while (i < m.size) {
            if (m[i] == 0) { i++; continue }
            var j = i
            while (j < m.size && m[j] == m[i]) j++
            runs.put(JSONArray().put(i).put(j).put(m[i]))
            i = j
        }
        return JSONObject().put("v", 1).put("t", t).put("s", runs).toString()
    }

    /** Cập nhật mặt nạ sau khi văn bản đổi từ [oldText] sang [newText]. Phần chèn mới nhận kiểu [inherit]. */
    fun splice(oldMasks: IntArray, oldText: String, newText: String, inherit: Int?): IntArray {
        val old = if (oldMasks.size == oldText.length) oldMasks else oldMasks.copyOf(oldText.length)
        val lim = minOf(oldText.length, newText.length)
        var p = 0
        while (p < lim && oldText[p] == newText[p]) p++
        var s = 0
        val limS = lim - p
        while (s < limS && oldText[oldText.length - 1 - s] == newText[newText.length - 1 - s]) s++
        val ins = newText.length - p - s
        val fill = inherit ?: if (p > 0) old[p - 1] else 0
        val out = IntArray(newText.length)
        System.arraycopy(old, 0, out, 0, p)
        for (k in 0 until ins) out[p + k] = fill
        System.arraycopy(old, oldText.length - s, out, newText.length - s, s)
        return out
    }
}
