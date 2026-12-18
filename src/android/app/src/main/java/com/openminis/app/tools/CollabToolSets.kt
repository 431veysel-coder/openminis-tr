package com.openminis.app.tools

/** Katalog dosyaları için kısa ad; tek yerde tanımlı (aynı pakette görünür). */
internal typealias Role = CollabRoles.Role

/**
 * CollabRoles katalog dosyalarının ortak araç izin kümeleri.
 * (Bir rolün dokunabileceği araçlar: salt okunur / yazıcı / derleyici.)
 */
internal val T_READONLY = setOf(
    "file_read", "grep_source", "grep", "glob", "list_dir",
    "web_search", "web_fetch", "memory_get",
    "search_sessions", "read_session", "browser_use", "code_graph",
)
// file_checkpoint yazıcılarla birlikte gelir: dosya düzenleyebilen rol
// kendi değişikliğini geri alabilmelidir.
internal val T_WRITER = T_READONLY + setOf("file_write", "file_edit", "multi_edit", "memory_write", "file_checkpoint")
internal val T_BUILDER = T_WRITER + setOf("shell_execute", "shell_exec", "env_exec")
