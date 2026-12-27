package com.yarthorn.desktop

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.yarthorn.messenger.data.MessageStatus
import com.yarthorn.messenger.data.Omemo
import java.io.File
import java.nio.file.Files

/**
 * Перенос из Gajim: история и, при входе, ключи OMEMO.
 *
 * История. Она лежит в logs.db: до версии 1.9 - таблицы jids и logs, дальше - message, remote и другие.
 * Тексты там уже расшифрованы, поэтому переносится и то, что этот компьютер сам расшифровать не может.
 *
 * Ключи лежат в omemo_<адрес>.db; записи внутри - в том же формате Signal, что у нас. С ними Yarthorn становится тем же
 * устройством OMEMO, что и Gajim, поэтому Gajim с этим аккаунтом больше запускать нельзя: одни ключи в двух программах
 * ломают шифрование. Файлы Gajim только читаем.
 */
object GajimImport {
    class Row(
        val chat: String,
        val group: Boolean,
        val text: String,
        val ts: Long,
        val outgoing: Boolean,
        val status: MessageStatus,
        val id: String?,
        val sender: String?,
        val encrypted: Boolean,
        val edited: Boolean = false,
        val replyTo: String? = null,
        val reactions: Map<String, Set<String>> = emptyMap(),
    )

    class NoAccountException(val accounts: List<String>) : Exception()
    class NotGajimException : Exception()

    /** Папка с данными Gajim (в ней logs.db и omemo_*.db). */
    class Source(val dir: File) {
        val logs: File? get() = File(dir, "logs.db").takeIf { it.isFile }
        fun keys(jid: String): File? = dir.listFiles().orEmpty().firstOrNull { it.isFile && it.name.equals("omemo_$jid.db", true) }

        /** Аккаунты, для которых здесь есть ключи или история. */
        val accounts: List<String> by lazy {
            val byKeys = dir.listFiles().orEmpty().map { it.name.lowercase() }
                .filter { it.startsWith("omemo_") && it.endsWith(".db") }.map { it.removePrefix("omemo_").removeSuffix(".db") }
            val byLogs = logs?.let { f -> runCatching { withCopy(f) { db -> accountsIn(db) } }.getOrNull() }.orEmpty()
            (byKeys + byLogs).filter { it.contains('@') }.distinct()
        }
    }

    fun find(): Source? = defaultFile()?.let { Source(it.parentFile) }

    /** Открыт ли Gajim сейчас: пока он работает, забирать у него ключи нельзя. */
    fun isRunning(): Boolean = runCatching {
        ProcessHandle.allProcesses().anyMatch { p ->
            val exe = p.info().command().orElse("").substringAfterLast('/').substringAfterLast('\\').lowercase()
            exe.startsWith("gajim") || (exe.startsWith("python") && p.info().arguments().orElse(emptyArray()).any { it.substringAfterLast('/') == "gajim" })
        }
    }.getOrDefault(false)

    private fun accountsIn(db: SQLiteConnection): List<String> {
        val tables = db.list("SELECT name FROM sqlite_master WHERE type = 'table'") { it.getText(0) }.toSet()
        return when {
            "account" in tables -> db.list("SELECT jid FROM account") { it.getText(0).lowercase() }
            "logs" in tables -> runCatching {
                db.list("SELECT DISTINCT j.jid FROM logs l JOIN jids j ON j.jid_id = l.account_id") { it.getText(0).lowercase() }
            }.getOrDefault(emptyList())
            else -> emptyList()
        }
    }

    /** Ключи устройства OMEMO из omemo_<адрес>.db. null - ключей там нет. */
    fun readKeys(source: File): Omemo.ImportedKeys? = withCopy(source) { db ->
        fun b64(b: ByteArray) = java.util.Base64.getEncoder().encodeToString(b)
        // если файл пережил старые версии Gajim, действует последняя запись
        val (device, public, private) = db.list("SELECT device_id, public_key, private_key FROM secret ORDER BY rowid DESC LIMIT 1") {
            Triple(it.getLong(0).toInt(), it.getBlob(1), it.getBlob(2))
        }.firstOrNull() ?: return@withCopy null
        if (public.size != 33 || private.size != 32) throw NotGajimException()
        // IdentityKeyPairStructure из Signal: поле 1 - открытый ключ, поле 2 - закрытый
        val pair = byteArrayOf(0x0A, 33) + public + byteArrayOf(0x12, 32) + private
        Omemo.ImportedKeys(
            deviceId = device,
            identityKeyPair = b64(pair),
            preKeys = db.list("SELECT prekey_id, record FROM prekeys") { it.getLong(0).toInt() to b64(it.getBlob(1)) },
            signedPreKeys = db.list("SELECT prekey_id, record FROM signed_prekeys") { it.getLong(0).toInt() to b64(it.getBlob(1)) },
            sessions = db.list("SELECT recipient_id, device_id, record FROM sessions") { Triple(it.getText(0).lowercase(), it.getLong(1).toInt(), b64(it.getBlob(2))) },
        )
    }

    /** Где Gajim держит историю на этом компьютере. */
    private fun defaultFile(): File? {
        val home = System.getProperty("user.home")
        val places = if (isWindows) listOf(File(System.getenv("APPDATA") ?: home, "Gajim"))
        else listOf(File(home, ".local/share/gajim"), File(home, ".var/app/org.gajim.Gajim/data/gajim"), File(home, "Library/Application Support/Gajim"))
        return places.map { File(it, "logs.db") }.firstOrNull { it.isFile }
    }

    /** Прочитать переписку аккаунта [jid]; names - имена контактов, если Gajim их сохранил. */
    fun read(source: File, jid: String): Pair<List<Row>, Map<String, String>> = withCopy(source) { db ->
        val tables = db.list("SELECT name FROM sqlite_master WHERE type = 'table'") { it.getText(0) }.toSet()
        when {
            "message" in tables && "remote" in tables -> readNew(db, jid, tables)
            "logs" in tables && "jids" in tables -> readOld(db, jid)
            else -> throw NotGajimException()
        }
    }

    /** Работаем с копией: Gajim может быть открыт, а его файл менять нельзя. Копия (в ней могут быть ключи) сразу стирается. */
    private fun <T> withCopy(source: File, f: (SQLiteConnection) -> T): T {
        val dir = Files.createTempDirectory("yarthorn-gajim").toFile()
        try {
            val copy = File(dir, "copy.db")
            source.copyTo(copy)
            for (ext in listOf("-wal", "-shm")) File(source.path + ext).takeIf { it.isFile }?.copyTo(File(copy.path + ext))
            val db = try {
                BundledSQLiteDriver().open(copy.path)
            } catch (e: Exception) {
                throw NotGajimException()
            }
            try {
                try {
                    db.list("SELECT count(*) FROM sqlite_master") { it.getLong(0) }
                } catch (e: Exception) {
                    throw NotGajimException() // не база SQLite
                }
                return f(db)
            } finally {
                db.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun readNew(db: SQLiteConnection, jid: String, tables: Set<String>): Pair<List<Row>, Map<String, String>> {
        val accounts = db.list("SELECT pk, jid FROM account") { it.getLong(0) to it.getText(1) }
        val acc = accounts.firstOrNull { it.second.equals(jid, true) }?.first ?: throw NoAccountException(accounts.map { it.second })

        // последняя правка: (чат, направление, автор, исходный id) → текст
        val edits = HashMap<List<Any?>, String>()
        db.each("SELECT fk_remote_pk, direction, fk_occupant_pk, correction_id, text FROM message WHERE fk_account_pk = $acc AND correction_id IS NOT NULL AND text IS NOT NULL ORDER BY timestamp") {
            edits[listOf(it.getLong(0), it.getLong(1), it.longOrNull(2), it.getText(3))] = it.getText(4)
        }
        val removed = HashSet<Pair<Long, String>>()
        if ("retraction" in tables) db.each("SELECT fk_remote_pk, id FROM retraction WHERE fk_account_pk = $acc") { removed.add(it.getLong(0) to it.getText(1)) }
        if ("moderation" in tables) db.each("SELECT fk_remote_pk, stanza_id FROM moderation WHERE fk_account_pk = $acc") { removed.add(it.getLong(0) to it.getText(1)) }
        val received = HashSet<Pair<Long, String>>()
        if ("receipt" in tables) db.each("SELECT fk_remote_pk, id FROM receipt WHERE fk_account_pk = $acc") { received.add(it.getLong(0) to it.getText(1)) }
        val displayed = HashSet<Pair<Long, String>>()
        if ("displayed_marker" in tables) db.each("SELECT fk_remote_pk, id FROM displayed_marker WHERE fk_account_pk = $acc") { displayed.add(it.getLong(0) to it.getText(1)) }
        val replies = HashMap<Long, String>()
        if ("reply" in tables) db.each("SELECT fk_message_pk, id FROM reply") { replies[it.getLong(0)] = it.getText(1) }
        val reactions = HashMap<Pair<Long, String>, HashMap<String, Set<String>>>()
        if ("reaction" in tables) db.each(
            "SELECT x.fk_remote_pk, x.id, x.direction, x.emojis, o.nickname FROM reaction x LEFT JOIN occupant o ON o.pk = x.fk_occupant_pk WHERE x.fk_account_pk = $acc",
        ) {
            val who = if (it.getLong(2) == OUT) "me" else it.textOrNull(4) ?: "peer"
            val m = reactions.getOrPut(it.getLong(0) to it.getText(1)) { HashMap() }
            it.getText(3).split(';').filter { e -> e.isNotBlank() }.forEach { e -> m[e] = m[e].orEmpty() + who }
        }

        // «прочитано» действует на всё до отмеченного сообщения
        val readUpTo = HashMap<Long, Double>()
        db.each("SELECT fk_remote_pk, id, timestamp FROM message WHERE fk_account_pk = $acc AND type = 1 AND direction = $OUT AND id IS NOT NULL") {
            val r = it.getLong(0)
            if (r to it.getText(1) in displayed) readUpTo[r] = maxOf(readUpTo[r] ?: 0.0, it.getDouble(2))
        }

        val rows = ArrayList<Row>()
        db.each(
            "SELECT m.pk, m.fk_remote_pk, r.jid, m.type, m.direction, m.timestamp, m.id, m.stanza_id, m.text, m.fk_encryption_pk, " +
                "m.fk_occupant_pk, COALESCE(o.nickname, m.resource) FROM message m JOIN remote r ON r.pk = m.fk_remote_pk " +
                "LEFT JOIN occupant o ON o.pk = m.fk_occupant_pk " +
                "WHERE m.fk_account_pk = $acc AND m.type IN (1, 2) AND m.correction_id IS NULL AND m.text IS NOT NULL ORDER BY m.timestamp",
        ) {
            val remote = it.getLong(1)
            val group = it.getLong(3) == 2L
            val out = it.getLong(4) == OUT
            val ts = it.getDouble(5)
            val id = it.textOrNull(6)
            val serverId = it.textOrNull(7)
            // в группах Gajim ссылается на сообщение по серверному номеру, в личных - по обычному
            val ref = remote to ((if (group) serverId else id) ?: "")
            if (ref in removed) return@each
            val edit = id?.let { i -> edits[listOf(remote, it.getLong(4), it.longOrNull(10), i)] }
            rows += Row(
                chat = bare(it.getText(2)), group = group, text = edit ?: it.getText(8), ts = (ts * 1000).toLong(), outgoing = out,
                status = when {
                    !out -> MessageStatus.READ
                    ts <= (readUpTo[remote] ?: 0.0) -> MessageStatus.READ
                    ref in received || group -> MessageStatus.DELIVERED
                    else -> MessageStatus.SENT
                },
                id = id ?: serverId, sender = if (group && !out) it.textOrNull(11) else null, encrypted = it.longOrNull(9) != null,
                edited = edit != null, replyTo = replies[it.getLong(0)], reactions = reactions[ref].orEmpty(),
            )
        }
        val names = HashMap<String, String>()
        if ("contact" in tables) runCatching {
            db.each("SELECT r.jid, COALESCE(c.custom_name, c.remote_name, c.fallback_name) FROM contact c JOIN remote r ON r.pk = c.fk_remote_pk WHERE c.fk_account_pk = $acc") {
                it.textOrNull(1)?.takeIf { n -> n.isNotBlank() }?.let { n -> names[bare(it.getText(0))] = n }
            }
        }
        return rows to names
    }

    private fun readOld(db: SQLiteConnection, jid: String): Pair<List<Row>, Map<String, String>> {
        val cols = db.list("PRAGMA table_info(logs)") { it.getText(1) }.toSet()
        fun col(name: String) = if (name in cols) "l.$name" else "NULL"
        if ("account_id" !in cols) throw NotGajimException() // совсем старый Gajim (0.x): не ясно, чья это переписка
        val accounts = db.list("SELECT DISTINCT j.jid_id, j.jid FROM logs l JOIN jids j ON j.jid_id = l.account_id") { it.getLong(0) to it.getText(1) }
        val acc = accounts.firstOrNull { it.second.equals(jid, true) }?.first ?: throw NoAccountException(accounts.map { it.second })
        val rows = ArrayList<Row>()
        // 2 - группа, 4 - входящее, 6 - исходящее
        db.each(
            "SELECT j.jid, l.kind, l.time, l.message, ${col("message_id")}, ${col("stanza_id")}, l.contact_name, ${col("encryption")}, ${col("additional_data")} " +
                "FROM logs l JOIN jids j ON j.jid_id = l.jid_id WHERE l.account_id = $acc AND l.kind IN (2, 4, 6) AND l.message IS NOT NULL ORDER BY l.time",
        ) {
            val kind = it.getLong(1)
            val data = it.textOrNull(8).orEmpty()
            if (data.contains("\"retracted\"")) return@each
            rows += Row(
                chat = bare(it.getText(0)), group = kind == 2L, text = it.getText(3), ts = (it.getDouble(2) * 1000).toLong(), outgoing = kind == 6L,
                status = if (kind == 6L) MessageStatus.SENT else MessageStatus.READ,
                id = it.textOrNull(4) ?: it.textOrNull(5), sender = if (kind == 2L) it.textOrNull(6) else null,
                encrypted = it.textOrNull(7) != null || data.contains("\"encrypted\""),
            )
        }
        return rows to emptyMap()
    }

    private const val OUT = 2L

    private fun bare(jid: String) = jid.substringBefore('/').lowercase()

    private fun SQLiteStatement.textOrNull(i: Int): String? = if (isNull(i)) null else getText(i)
    private fun SQLiteStatement.longOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)

    private fun SQLiteConnection.each(sql: String, f: (SQLiteStatement) -> Unit) {
        val s = prepare(sql)
        try {
            while (s.step()) f(s)
        } finally {
            s.close()
        }
    }

    private fun <T> SQLiteConnection.list(sql: String, f: (SQLiteStatement) -> T): List<T> = ArrayList<T>().also { out -> each(sql) { out.add(f(it)) } }
}
