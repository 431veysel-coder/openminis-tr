package com.openminis.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * [T-oturum-baglam-01] Oturum bağlamı Faz 1 — `compact_markers` v2 sütunları.
 *
 * Sözleşme (`oturum-baglam-atolye/02-sozlesme/02-marker-veri-semasi.md` §1):
 *   token_before / token_after — sıkıştırma öncesi/sonrası token çapası
 *   active INTEGER NOT NULL DEFAULT 1 — undo için; budama satırı SİLMEZ
 *   actor TEXT DEFAULT 'system' — user | agent | system
 *   invalidated_at INTEGER — pasifleştirme zamanı (reason arşiv dosyasında)
 *
 * Geriye uyum: eski satırlar `active=1, actor='system'`, yeni sütunlar null.
 * Yalnız sütun ekler — tablo/indeks değişmez, veri kopyalama yok.
 */
internal object ContextPersistenceMigrations {
    val MIGRATION_35_36 = object : Migration(35, 36) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.addColumnIfMissing("compact_markers", "token_before", "INTEGER")
            db.addColumnIfMissing("compact_markers", "token_after", "INTEGER")
            db.addColumnIfMissing("compact_markers", "active", "INTEGER NOT NULL DEFAULT 1")
            db.addColumnIfMissing("compact_markers", "actor", "TEXT DEFAULT 'system'")
            db.addColumnIfMissing("compact_markers", "invalidated_at", "INTEGER")
        }
    }
}
