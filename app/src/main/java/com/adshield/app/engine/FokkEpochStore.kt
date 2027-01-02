package com.adshield.app.engine

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import java.security.MessageDigest
import java.util.Locale

data class EpochSnapshot(
    val id: Long,
    val url: String,
    val domain: String,
    val title: String,
    val cleanText: String,
    val wordCount: Int,
    val contentHash: String,
    val capturedAt: Long,
    val updatedAt: Long,
    val imageUrls: String = ""
)

data class EpochMonitor(
    val id: Long,
    val url: String,
    val domain: String,
    val title: String,
    val selector: String,
    val targetLabel: String,
    val baselineValue: String,
    val currentValue: String,
    val previousValue: String,
    val lastCheckedAt: Long,
    val lastChangedAt: Long,
    val hasUnreadChange: Boolean,
    val createdAt: Long,
    val lastCheckError: String = ""
)

data class EpochMonitorHistoryEntry(
    val id: Long,
    val monitorId: Long,
    val value: String,
    val recordedAt: Long
)

data class EpochSnapshotRevision(
    val id: Long,
    val url: String,
    val title: String,
    val cleanText: String,
    val contentHash: String,
    val capturedAt: Long
)

/**
 * Local-first storage for Fokk Epoch:
 *  - Offline clean-text page snapshots with full-text search
 *  - Tap-to-watch DOM element monitors with change tracking
 */
class FokkEpochStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private var ftsTableName: String = "epoch_snapshots_fts"
    private var ftsEnabled: Boolean = true

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS epoch_snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL UNIQUE,
                domain TEXT NOT NULL,
                title TEXT NOT NULL,
                clean_text TEXT NOT NULL,
                word_count INTEGER NOT NULL DEFAULT 0,
                content_hash TEXT NOT NULL,
                captured_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                image_urls TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_epoch_snap_updated ON epoch_snapshots(updated_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS epoch_monitors (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                domain TEXT NOT NULL,
                title TEXT NOT NULL,
                selector TEXT NOT NULL,
                target_label TEXT NOT NULL,
                baseline_value TEXT NOT NULL,
                current_value TEXT NOT NULL,
                previous_value TEXT NOT NULL DEFAULT '',
                last_checked_at INTEGER NOT NULL,
                last_changed_at INTEGER NOT NULL DEFAULT 0,
                has_unread_change INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                last_check_error TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_epoch_mon_created ON epoch_monitors(created_at DESC)")

        ensureHistoryAndRevisionTables(db)
        createFtsTable(db)
    }

    private fun ensureHistoryAndRevisionTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS epoch_monitor_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                monitor_id INTEGER NOT NULL,
                value TEXT NOT NULL,
                recorded_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_epoch_mon_hist ON epoch_monitor_history(monitor_id, recorded_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS epoch_snapshot_revisions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                snapshot_url TEXT NOT NULL,
                title TEXT NOT NULL,
                clean_text TEXT NOT NULL,
                content_hash TEXT NOT NULL,
                captured_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_epoch_snap_rev ON epoch_snapshot_revisions(snapshot_url, captured_at DESC)")
    }

    private fun createFtsTable(db: SQLiteDatabase) {
        try {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS epoch_snapshots_fts USING fts5(title, domain, clean_text, content='epoch_snapshots', content_rowid='id')"
            )
            ftsEnabled = true
        } catch (_: Throwable) {
            try {
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS epoch_snapshots_fts USING fts4(title, domain, clean_text)"
                )
                ftsEnabled = true
            } catch (_: Throwable) {
                ftsEnabled = false
            }
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        runCatching {
            db.execSQL("ALTER TABLE epoch_snapshots ADD COLUMN image_urls TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE epoch_monitors ADD COLUMN last_check_error TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            ensureHistoryAndRevisionTables(db)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
        onOpen(db)
    }

    fun saveSnapshot(
        url: String,
        title: String,
        cleanText: String,
        isPrivateTab: Boolean,
        isPro: Boolean,
        imageUrls: String = ""
    ): Boolean {
        if (isPrivateTab || !shouldIndexUrl(url, title)) return false
        val normalizedText = cleanText
            .replace("\r\n", "\n")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        if (normalizedText.length < 120) return false

        val trimmedText = if (normalizedText.length > 40_000) normalizedText.substring(0, 40_000) else normalizedText
        val wordCount = trimmedText.split(Regex("\\s+")).count { it.isNotBlank() }
        val domain = extractDomain(url)
        val safeTitle = title.trim().ifBlank { domain }
        val hash = sha256(trimmedText)
        val now = System.currentTimeMillis()

        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingId = querySnapshotId(db, url)
            val cv = ContentValues().apply {
                put("url", url)
                put("domain", domain)
                put("title", safeTitle)
                put("clean_text", trimmedText)
                put("word_count", wordCount)
                put("content_hash", hash)
                put("updated_at", now)
                if (imageUrls.isNotBlank()) put("image_urls", imageUrls.take(1500))
            }
            val rowId: Long
            if (existingId != null) {
                var prevTitle = ""
                var prevText = ""
                var prevHash = ""
                var prevUpdatedAt = 0L
                db.rawQuery(
                    "SELECT title, clean_text, content_hash, updated_at FROM epoch_snapshots WHERE id = ?",
                    arrayOf(existingId.toString())
                ).use { prevCursor ->
                    if (prevCursor.moveToFirst()) {
                        prevTitle = prevCursor.getString(0)
                        prevText = prevCursor.getString(1)
                        prevHash = prevCursor.getString(2)
                        prevUpdatedAt = prevCursor.getLong(3)
                    }
                }
                if (prevHash.isNotBlank() && prevHash != hash && prevText.length >= 120) {
                    val revCv = ContentValues().apply {
                        put("snapshot_url", url)
                        put("title", prevTitle)
                        put("clean_text", prevText)
                        put("content_hash", prevHash)
                        put("captured_at", prevUpdatedAt.takeIf { it > 0L } ?: now)
                    }
                    db.insert("epoch_snapshot_revisions", null, revCv)
                    val maxRevs = if (isPro) PRO_REVISION_LIMIT else FREE_REVISION_LIMIT
                    db.execSQL(
                        """
                        DELETE FROM epoch_snapshot_revisions
                        WHERE snapshot_url = ? AND id NOT IN (
                            SELECT id FROM epoch_snapshot_revisions WHERE snapshot_url = ? ORDER BY captured_at DESC LIMIT ?
                        )
                        """.trimIndent(),
                        arrayOf(url, url, maxRevs.toString())
                    )
                }
                db.update("epoch_snapshots", cv, "id = ?", arrayOf(existingId.toString()))
                rowId = existingId
            } else {
                cv.put("captured_at", now)
                rowId = db.insertWithOnConflict("epoch_snapshots", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }

            if (ftsEnabled && rowId > 0) {
                runCatching {
                    db.execSQL("DELETE FROM $ftsTableName WHERE rowid = ?", arrayOf(rowId))
                    db.execSQL(
                        "INSERT INTO $ftsTableName(rowid, title, domain, clean_text) VALUES (?, ?, ?, ?)",
                        arrayOf(rowId, safeTitle, domain, trimmedText)
                    )
                }
            }

            pruneSnapshotsToLimit(db, if (isPro) PRO_SNAPSHOT_LIMIT else FREE_SNAPSHOT_LIMIT)
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    fun listSnapshots(limit: Int = 100): List<EpochSnapshot> {
        val db = readableDatabase
        val out = mutableListOf<EpochSnapshot>()
        db.rawQuery(
            "SELECT id, url, domain, title, clean_text, word_count, content_hash, captured_at, updated_at, COALESCE(image_urls, '') FROM epoch_snapshots ORDER BY updated_at DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(readSnapshotCursor(c))
            }
        }
        return out
    }

    fun searchSnapshots(query: String, limit: Int = 50): List<EpochSnapshot> {
        val clean = query.trim()
        if (clean.isBlank()) return listSnapshots(limit)
        val db = readableDatabase

        if (ftsEnabled) {
            val ftsQuery = clean.split(Regex("\\s+"))
                .map { it.replace(Regex("[^\\p{L}\\p{N}_-]"), "") }
                .filter { it.isNotBlank() }
                .joinToString(" ") { "$it*" }
            if (ftsQuery.isNotBlank()) {
                val ftsResults = runCatching {
                    val list = mutableListOf<EpochSnapshot>()
                    db.rawQuery(
                        """
                        SELECT s.id, s.url, s.domain, s.title, s.clean_text, s.word_count, s.content_hash, s.captured_at, s.updated_at, COALESCE(s.image_urls, '')
                        FROM epoch_snapshots s
                        JOIN $ftsTableName f ON s.id = f.rowid
                        WHERE $ftsTableName MATCH ?
                        ORDER BY s.updated_at DESC
                        LIMIT ?
                        """.trimIndent(),
                        arrayOf(ftsQuery, limit.toString())
                    ).use { c ->
                        while (c.moveToNext()) list.add(readSnapshotCursor(c))
                    }
                    list
                }.getOrNull()
                if (ftsResults != null) return ftsResults
            }
        }

        val like = "%$clean%"
        val out = mutableListOf<EpochSnapshot>()
        db.rawQuery(
            "SELECT id, url, domain, title, clean_text, word_count, content_hash, captured_at, updated_at, COALESCE(image_urls, '') FROM epoch_snapshots WHERE title LIKE ? OR domain LIKE ? OR clean_text LIKE ? ORDER BY updated_at DESC LIMIT ?",
            arrayOf(like, like, like, limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(readSnapshotCursor(c))
        }
        return out
    }

    fun deleteSnapshot(id: Long) {
        val db = writableDatabase
        var snapUrl = ""
        db.rawQuery("SELECT url FROM epoch_snapshots WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) snapUrl = c.getString(0)
        }
        db.delete("epoch_snapshots", "id = ?", arrayOf(id.toString()))
        if (snapUrl.isNotBlank()) {
            db.delete("epoch_snapshot_revisions", "snapshot_url = ?", arrayOf(snapUrl))
        }
        if (ftsEnabled) {
            runCatching { db.execSQL("DELETE FROM $ftsTableName WHERE rowid = ?", arrayOf(id)) }
        }
    }

    /**
     * Natural-language search across Epoch offline snapshots for Oryn AI "Ask My Memory".
     * Splits user queries into key concepts with OR matching and scores relevance + recency.
     */
    fun searchSnapshotsForMemory(query: String, limit: Int = 3): List<EpochSnapshot> {
        val metaNoise = setOf(
            "memory", "epoch", "ondwave", "fokk", "earlier", "before", "yesterday", "last",
            "week", "today", "saved", "snapshot", "snapshots", "read", "viewed", "article",
            "page", "pages", "compare", "between", "about", "what", "which", "when", "where",
            "tell", "show", "find", "remind", "previous", "previously", "remember", "did",
            "have", "that", "this", "from", "with", "into", "were", "notes"
        )
        val tokens = query.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 && !metaNoise.contains(it) && !FokkSearchAggregator.isFunctionalStopWord(it) }
            .distinct()
            .take(6)

        if (tokens.isEmpty()) return listSnapshots(limit)

        val candidates = mutableMapOf<Long, EpochSnapshot>()
        val db = readableDatabase
        if (ftsEnabled) {
            val orExpr = tokens.joinToString(" OR ") { "$it*" }
            runCatching {
                db.rawQuery(
                    """
                    SELECT s.id, s.url, s.domain, s.title, s.clean_text, s.word_count, s.content_hash, s.captured_at, s.updated_at, COALESCE(s.image_urls, '')
                    FROM epoch_snapshots s
                    JOIN $ftsTableName f ON s.id = f.rowid
                    WHERE $ftsTableName MATCH ?
                    ORDER BY s.updated_at DESC
                    LIMIT ?
                    """.trimIndent(),
                    arrayOf(orExpr, (limit * 4).coerceAtLeast(12).toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val s = readSnapshotCursor(c)
                        candidates[s.id] = s
                    }
                }
            }
        }
        if (candidates.isEmpty()) {
            for (tok in tokens.take(4)) {
                val like = "%$tok%"
                db.rawQuery(
                    "SELECT id, url, domain, title, clean_text, word_count, content_hash, captured_at, updated_at, COALESCE(image_urls, '') FROM epoch_snapshots WHERE title LIKE ? OR domain LIKE ? OR clean_text LIKE ? ORDER BY updated_at DESC LIMIT ?",
                    arrayOf(like, like, like, "10")
                ).use { c ->
                    while (c.moveToNext()) {
                        val s = readSnapshotCursor(c)
                        candidates[s.id] = s
                    }
                }
            }
        }
        return candidates.values
            .sortedWith(
                compareByDescending<EpochSnapshot> { snap ->
                    val titleLow = "${snap.title} ${snap.domain}".lowercase(Locale.ROOT)
                    val bodyLow = snap.cleanText.take(4000).lowercase(Locale.ROOT)
                    tokens.sumOf { tok ->
                        (if (titleLow.contains(tok)) 3 else 0) + (if (bodyLow.contains(tok)) 1 else 0)
                    }
                }.thenByDescending { it.updatedAt }
            )
            .take(limit)
    }

    fun getSnapshotByUrl(url: String): EpochSnapshot? {
        if (url.isBlank()) return null
        readableDatabase.rawQuery(
            "SELECT id, url, domain, title, clean_text, word_count, content_hash, captured_at, updated_at, COALESCE(image_urls, '') FROM epoch_snapshots WHERE url = ? LIMIT 1",
            arrayOf(url)
        ).use { c ->
            return if (c.moveToFirst()) readSnapshotCursor(c) else null
        }
    }

    fun getSnapshotRevisions(url: String, limit: Int = 5): List<EpochSnapshotRevision> {
        val out = mutableListOf<EpochSnapshotRevision>()
        readableDatabase.rawQuery(
            "SELECT id, snapshot_url, title, clean_text, content_hash, captured_at FROM epoch_snapshot_revisions WHERE snapshot_url = ? ORDER BY captured_at DESC LIMIT ?",
            arrayOf(url, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    EpochSnapshotRevision(
                        id = c.getLong(0),
                        url = c.getString(1),
                        title = c.getString(2),
                        cleanText = c.getString(3),
                        contentHash = c.getString(4),
                        capturedAt = c.getLong(5)
                    )
                )
            }
        }
        return out
    }

    fun computeCompactTextDiff(oldText: String, newText: String): String {
        fun chunks(raw: String): List<String> = raw
            .replace("\r\n", "\n")
            .split(Regex("""\n{2,}|(?<=[.!?])\s+"""))
            .map { it.replace(Regex("""\s+"""), " ").trim() }
            .filter { it.length >= 24 }
            .distinct()

        val oldList = chunks(oldText)
        val newList = chunks(newText)
        val oldSet = oldList.toHashSet()
        val newSet = newList.toHashSet()
        val removed = oldList.filter { it !in newSet }.take(6)
        val added = newList.filter { it !in oldSet }.take(6)
        if (removed.isEmpty() && added.isEmpty()) {
            return "No material paragraph changes detected between revisions."
        }
        return buildString {
            if (added.isNotEmpty()) {
                append("Added / Updated:\n")
                added.forEach { append("+ ").append(it.take(220)).append('\n') }
            }
            if (removed.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("Removed / Replaced:\n")
                removed.forEach { append("- ").append(it.take(220)).append('\n') }
            }
        }.trim()
    }

    fun getSnapshotCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM epoch_snapshots", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getMonitorCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM epoch_monitors", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun canAddMonitor(isPro: Boolean): Boolean {
        val limit = if (isPro) PRO_MONITOR_LIMIT else FREE_MONITOR_LIMIT
        return getMonitorCount() < limit
    }

    fun addMonitor(
        url: String,
        title: String,
        selector: String,
        targetLabel: String,
        initialValue: String
    ): Long {
        val now = System.currentTimeMillis()
        val domain = extractDomain(url)
        val cleanUrl = url.trim()
        val cleanSelector = selector.trim()
        val cleanTitle = title.trim().ifBlank { domain }
        val cleanVal = initialValue.replace(Regex("\\s+"), " ").trim().take(280)
        // Deduplicate: update existing monitor for same (url, selector) instead of creating duplicate rows.
        val existingId = writableDatabase.rawQuery(
            "SELECT id FROM epoch_monitors WHERE LOWER(TRIM(url)) = LOWER(?) AND TRIM(selector) = ? LIMIT 1",
            arrayOf(cleanUrl, cleanSelector)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
        if (existingId > 0L) {
            writableDatabase.update(
                "epoch_monitors",
                ContentValues().apply {
                    put("title", cleanTitle)
                    put("target_label", targetLabel.trim().ifBlank { "Selected element" })
                    put("current_value", cleanVal)
                    put("last_checked_at", now)
                },
                "id = ?",
                arrayOf(existingId.toString())
            )
            return existingId
        }
        val cv = ContentValues().apply {
            put("url", cleanUrl)
            put("domain", domain)
            put("title", cleanTitle)
            put("selector", cleanSelector)
            put("target_label", targetLabel.trim().ifBlank { "Selected element" })
            put("baseline_value", cleanVal)
            put("current_value", cleanVal)
            put("previous_value", "")
            put("last_checked_at", now)
            put("last_changed_at", 0L)
            put("has_unread_change", 0)
            put("created_at", now)
        }
        val id = writableDatabase.insert("epoch_monitors", null, cv)
        if (id > 0L && cleanVal.isNotBlank()) {
            writableDatabase.insert("epoch_monitor_history", null, ContentValues().apply {
                put("monitor_id", id)
                put("value", cleanVal)
                put("recorded_at", now)
            })
        }
        return id
    }

    fun listMonitors(): List<EpochMonitor> {
        val raw = mutableListOf<EpochMonitor>()
        readableDatabase.rawQuery(
            "SELECT id, url, domain, title, selector, target_label, baseline_value, current_value, previous_value, last_checked_at, last_changed_at, has_unread_change, created_at, COALESCE(last_check_error, '') FROM epoch_monitors ORDER BY has_unread_change DESC, created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                raw.add(
                    EpochMonitor(
                        id = c.getLong(0),
                        url = c.getString(1),
                        domain = c.getString(2),
                        title = c.getString(3),
                        selector = c.getString(4),
                        targetLabel = c.getString(5),
                        baselineValue = c.getString(6),
                        currentValue = c.getString(7),
                        previousValue = c.getString(8),
                        lastCheckedAt = c.getLong(9),
                        lastChangedAt = c.getLong(10),
                        hasUnreadChange = c.getInt(11) == 1,
                        createdAt = c.getLong(12),
                        lastCheckError = if (c.columnCount > 13) c.getString(13).orEmpty() else ""
                    )
                )
            }
        }
        // Collapse any pre-existing duplicate monitors for the same URL + selector (keeps freshest/changed row).
        val seen = HashSet<String>()
        val out = mutableListOf<EpochMonitor>()
        for (m in raw) {
            val key = "${m.url.trim().lowercase(Locale.ROOT)}|${m.selector.trim()}"
            if (seen.add(key)) {
                out.add(m)
            }
        }
        return out
    }

    fun getUnreadMonitorCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM epoch_monitors WHERE has_unread_change = 1", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun recordMonitorCheckError(id: Long, errorMsg: String) {
        val cv = ContentValues().apply {
            put("last_checked_at", System.currentTimeMillis())
            put("last_check_error", errorMsg.trim().take(120))
        }
        writableDatabase.update("epoch_monitors", cv, "id = ?", arrayOf(id.toString()))
    }

    fun updateMonitorValue(id: Long, newValue: String): Boolean {
        val cleanNew = newValue.replace(Regex("\\s+"), " ").trim().take(280)
        if (cleanNew.isBlank()) return false
        val now = System.currentTimeMillis()
        val db = writableDatabase
        var current = ""
        db.rawQuery("SELECT current_value FROM epoch_monitors WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) current = c.getString(0)
        }
        val changed = current.isNotBlank() && current != cleanNew
        val cv = ContentValues().apply {
            put("last_checked_at", now)
            put("last_check_error", "")
            if (changed) {
                put("previous_value", current)
                put("current_value", cleanNew)
                put("last_changed_at", now)
                put("has_unread_change", 1)
            }
        }
        db.update("epoch_monitors", cv, "id = ?", arrayOf(id.toString()))
        if (changed) {
            var histCount = 0
            db.rawQuery("SELECT COUNT(*) FROM epoch_monitor_history WHERE monitor_id = ?", arrayOf(id.toString())).use { hc ->
                if (hc.moveToFirst()) histCount = hc.getInt(0)
            }
            if (histCount == 0 && current.isNotBlank()) {
                db.insert("epoch_monitor_history", null, ContentValues().apply {
                    put("monitor_id", id)
                    put("value", current)
                    put("recorded_at", now - 1000L)
                })
            }
            db.insert("epoch_monitor_history", null, ContentValues().apply {
                put("monitor_id", id)
                put("value", cleanNew)
                put("recorded_at", now)
            })
            db.execSQL(
                """
                DELETE FROM epoch_monitor_history
                WHERE monitor_id = ? AND id NOT IN (
                    SELECT id FROM epoch_monitor_history WHERE monitor_id = ? ORDER BY recorded_at DESC LIMIT 25
                )
                """.trimIndent(),
                arrayOf(id.toString(), id.toString())
            )
        }
        return changed
    }

    fun getMonitorHistory(monitorId: Long, limit: Int = 15): List<EpochMonitorHistoryEntry> {
        val out = mutableListOf<EpochMonitorHistoryEntry>()
        readableDatabase.rawQuery(
            "SELECT id, monitor_id, value, recorded_at FROM epoch_monitor_history WHERE monitor_id = ? ORDER BY recorded_at DESC LIMIT ?",
            arrayOf(monitorId.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    EpochMonitorHistoryEntry(
                        id = c.getLong(0),
                        monitorId = c.getLong(1),
                        value = c.getString(2),
                        recordedAt = c.getLong(3)
                    )
                )
            }
        }
        return out
    }

    fun markMonitorRead(id: Long) {
        val cv = ContentValues().apply { put("has_unread_change", 0) }
        writableDatabase.update("epoch_monitors", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteMonitor(id: Long) {
        val db = writableDatabase
        db.delete("epoch_monitors", "id = ?", arrayOf(id.toString()))
        db.delete("epoch_monitor_history", "monitor_id = ?", arrayOf(id.toString()))
    }

    private fun pruneSnapshotsToLimit(db: SQLiteDatabase, maxRows: Int) {
        db.execSQL(
            """
            DELETE FROM epoch_snapshots
            WHERE id NOT IN (
                SELECT id FROM epoch_snapshots ORDER BY updated_at DESC LIMIT ?
            )
            """.trimIndent(),
            arrayOf(maxRows.toString())
        )
    }

    private fun querySnapshotId(db: SQLiteDatabase, url: String): Long? {
        db.rawQuery("SELECT id FROM epoch_snapshots WHERE url = ? LIMIT 1", arrayOf(url)).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else null
        }
    }

    private fun readSnapshotCursor(c: android.database.Cursor): EpochSnapshot = EpochSnapshot(
        id = c.getLong(0),
        url = c.getString(1),
        domain = c.getString(2),
        title = c.getString(3),
        cleanText = c.getString(4),
        wordCount = c.getInt(5),
        contentHash = c.getString(6),
        capturedAt = c.getLong(7),
        updatedAt = c.getLong(8),
        imageUrls = if (c.columnCount > 9) c.getString(9).orEmpty() else ""
    )

    private fun shouldIndexUrl(url: String, title: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (lower.contains("localhost") || lower.contains("127.0.0.1")) return false
        if (FokkAiEngine.isAdultDomainOrUrl(extractDomain(url), url)) return false
        val sensitive = listOf("/login", "/signin", "/auth", "/checkout", "/payment", "/otp", "/banking")
        if (sensitive.any { lower.contains(it) }) return false
        if (title.lowercase(Locale.ROOT).contains("sign in")) return false
        return true
    }

    private fun extractDomain(url: String): String {
        return runCatching {
            Uri.parse(url).host?.lowercase(Locale.ROOT)?.removePrefix("www.").orEmpty()
        }.getOrDefault("").ifBlank { "web" }
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }.take(16)
    }

    companion object {
        private const val DB_NAME = "fokk_epoch.db"
        private const val DB_VERSION = 2
        const val FREE_MONITOR_LIMIT = 3
        const val FREE_SNAPSHOT_LIMIT = 100
        const val FREE_REVISION_LIMIT = 1
        const val PRO_MONITOR_LIMIT = 25
        const val PRO_SNAPSHOT_LIMIT = 500
        const val PRO_REVISION_LIMIT = 5

        @Volatile
        private var instance: FokkEpochStore? = null

        fun getInstance(context: Context): FokkEpochStore {
            return instance ?: synchronized(this) {
                instance ?: FokkEpochStore(context).also { instance = it }
            }
        }
    }
}
