package com.harnessmobile.app.tools

/**
 * Pure matching rules for the app switcher. Every vendor labels it differently (Pixel "Clear all", Samsung "Fechar tudo",
 * Xiaomi "Limpar todos os Recentes", ...), so nothing here depends on one language, brand or resource id.
 */
internal object RecentsHeuristics {
    private val CLEAR_ALL_TEXT = Regex(
        listOf(
            "clear all", "close all", "dismiss all", "remove all", "clear everything", "close everything",
            "limpar tudo", "limpar todos", "limpar todas", "fechar tudo", "fechar todos", "fechar todas", "encerrar tudo",
            "borrar todo", "borrar todas", "limpiar todo", "cerrar todo", "cerrar todas", "quitar todo",
            "tout effacer", "effacer tout", "tout fermer", "fermer tout", "tout supprimer", "tout effacer",
            "alle schlie(ß|ss)en", "alles schlie(ß|ss)en", "alle l(ö|oe)schen", "alles l(ö|oe)schen", "alle entfernen", "alle beenden",
            "cancella tutto", "chiudi tutto", "chiudi tutte", "elimina tutto", "rimuovi tutto",
            "alles wissen", "alles sluiten", "alles verwijderen", "sluit alles",
            "wyczy(ś|s)(ć|c) wszystko", "zamknij wszystkie", "zamknij wszystko",
            "очистить все", "закрыть все", "очистить всё", "закрыть всё",
            "t(ü|u)m(ü|u)n(ü|u) (temizle|kapat)", "hepsini (temizle|kapat)",
            "hapus semua", "tutup semua", "bersihkan semua",
            "xóa tất cả", "đóng tất cả",
            "すべて(閉じる|クリア|消去|削除)", "全部(清除|关闭|關閉|清理)", "清除全部", "关闭全部", "一键清理", "全部清除",
            "모두 (닫기|지우기|삭제|종료)",
            "مسح الكل", "إغلاق الكل", "إزالة الكل", "مسح الجميع",
            "ล้างทั้งหมด", "ปิดทั้งหมด",
            "rensa alla", "stäng alla", "ryd alle", "luk alle", "tøm alle", "tyhjennä kaikki", "sulje kaikki",
            "vymazat vše", "zavřít vše", "clear-all", "clear_all",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

    /** Resource ids used for the "clear all" control by AOSP, Samsung, Xiaomi and others. */
    private val CLEAR_ALL_ID = Regex("(clear|dismiss|close|remove)[_]?all|clearanim|clear_?recent|kill_?all|clean_?all", RegexOption.IGNORE_CASE)

    fun isClearAll(text: String, desc: String, id: String): Boolean =
        CLEAR_ALL_TEXT.containsMatchIn(text) || CLEAR_ALL_TEXT.containsMatchIn(desc) || CLEAR_ALL_ID.containsMatchIn(id.substringAfter('/'))

    /** A card's description is usually the app label alone or followed by a state, e.g. "Chrome,Unlocked" or "Chrome. Double tap to open". */
    fun cardMatches(desc: String, label: String): Boolean {
        if (label.isBlank() || desc.length < label.length) return false
        if (!desc.startsWith(label, ignoreCase = true)) return false
        val next = desc.getOrNull(label.length)
        return next == null || next in ",.:;|-–—\n"
    }

    /** The installed apps whose label shows up as a card, found from every text/description on the screen (no vendor-specific ids). */
    fun appsOnScreen(strings: Collection<String>, installedLabels: Collection<String>): List<String> {
        val found = LinkedHashSet<String>()
        for (raw in strings) {
            val s = raw.trim()
            if (s.isEmpty() || isClearAll(s, "", "")) continue
            val first = s.split(',', '\n', '.').first().trim()
            installedLabels.firstOrNull { it.equals(first, ignoreCase = true) || cardMatches(s, it) }?.let { found += it }
        }
        return found.toList()
    }
}
