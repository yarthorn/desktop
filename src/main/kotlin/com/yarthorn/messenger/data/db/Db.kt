package com.yarthorn.messenger.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import java.io.File

/** Таблицы - те же, что в Android-версии (схема 11): так проще будет перенести историю с телефона. */
@Entity(tableName = "messages", indices = [Index("chatJid"), Index("stanzaId")])
data class MessageEntity(
    @PrimaryKey val id: Long,
    val chatJid: String,
    val body: String,
    val timestamp: Long,
    val outgoing: Boolean,
    val status: Int,
    val stanzaId: String?,
    val replyText: String? = null,
    val replyOutgoing: Boolean? = null,
    @ColumnInfo(defaultValue = "0") val edited: Boolean = false,
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    val fileUrl: String? = null,
    val fileName: String? = null,
    val fileSize: Long? = null,
    val fileMime: String? = null,
    val localPath: String? = null,
    val duration: Long? = null,
    @ColumnInfo(defaultValue = "0") val encrypted: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isCall: Boolean = false,
    val reactions: String? = null,
    val sender: String? = null,
    /** id станзы, на которую отвечаем. */
    val replyId: String? = null,
    /** Кто в группе не прочитает (ники по одному в строке). */
    val missed: String? = null,
    /** Когда собеседник прочитал; null - не прочитал или время неизвестно (прочитано до версии 1.2). */
    val readAt: Long? = null,
    /** Отправлено без звука. */
    @ColumnInfo(defaultValue = "0") val silent: Boolean = false,
)

/** Для поиска: без остальных полей, чтобы не читать всю базу. */
data class BodyRow(val id: Long, val body: String)

@Entity(tableName = "chats")
data class ChatEntity(
    @PrimaryKey val jid: String,
    val name: String,
    val unread: Int,
    val pinnedMessageId: Long? = null,
    val avatarHash: String? = null,
    @ColumnInfo(defaultValue = "1") val omemo: Boolean = true,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "0") val muted: Boolean = false,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    val draft: String? = null,
    @ColumnInfo(defaultValue = "0") val isGroup: Boolean = false,
    val nick: String? = null,
    /** Запрос от незнакомого или приглашение в группу: ждёт решения. */
    @ColumnInfo(defaultValue = "0") val request: Boolean = false,
    /** Есть в списке контактов на сервере. */
    @ColumnInfo(defaultValue = "1") val isContact: Boolean = true,
)

@Dao
interface MessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: MessageEntity)

    @Query("SELECT * FROM messages WHERE chatJid = :jid AND deleted = 0 ORDER BY timestamp ASC")
    suspend fun forChat(jid: String): List<MessageEntity>

    /** Для отсева дублей учитываем и удалённые. */
    @Query("SELECT COUNT(*) FROM messages WHERE chatJid = :jid AND stanzaId = :stanzaId")
    suspend fun countStanza(jid: String, stanzaId: String): Int

    @Query("SELECT * FROM messages WHERE chatJid = :jid AND stanzaId = :stanzaId AND deleted = 0 LIMIT 1")
    suspend fun byStanza(jid: String, stanzaId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE chatJid = :jid AND body = :body AND deleted = 0 ORDER BY timestamp DESC LIMIT 1")
    suspend fun findByBody(jid: String, body: String): MessageEntity?

    @Query("UPDATE messages SET status = :status WHERE id = :id AND status < :status")
    suspend fun raiseStatus(id: Long, status: Int)

    @Query("UPDATE messages SET status = 0 WHERE id = :id")
    suspend fun markPending(id: Long)

    @Query("UPDATE messages SET status = 3, readAt = COALESCE(readAt, :at) WHERE chatJid = :jid AND outgoing = 1 AND timestamp <= :upTo AND status BETWEEN 1 AND 2")
    suspend fun markReadUpTo(jid: String, upTo: Long, at: Long)

    @Query("UPDATE messages SET body = :body, edited = 1 WHERE id = :id")
    suspend fun updateBody(id: Long, body: String)

    @Query("UPDATE messages SET reactions = :reactions WHERE id = :id")
    suspend fun setReactions(id: Long, reactions: String?)

    @Query("UPDATE messages SET missed = :missed WHERE id = :id")
    suspend fun setMissed(id: Long, missed: String?)

    @Query("UPDATE messages SET encrypted = 1 WHERE id = :id")
    suspend fun setEncrypted(id: Long)

    /** Весь чат вместе с удалёнными - для отсева дублей при импорте. */
    @Query("SELECT * FROM messages WHERE chatJid = :jid")
    suspend fun everything(jid: String): List<MessageEntity>

    @Query("SELECT DISTINCT chatJid FROM messages")
    suspend fun chatIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<MessageEntity>)

    /** Была ли переписка зашифрованной - тогда открытым текстом молча не отправляем. */
    @Query("SELECT COUNT(*) FROM messages WHERE chatJid = :jid AND encrypted = 1")
    suspend fun countEncrypted(jid: String): Int

    @Query("UPDATE messages SET deleted = 1, pinned = 0 WHERE chatJid = :jid")
    suspend fun clearChat(jid: String)

    @Query("UPDATE messages SET deleted = 1, pinned = 0 WHERE id = :id")
    suspend fun markDeleted(id: Long)

    @Query("SELECT * FROM messages WHERE chatJid = :jid AND outgoing = 0 AND stanzaId IS NOT NULL AND deleted = 0 ORDER BY timestamp DESC LIMIT 1")
    suspend fun lastIncoming(jid: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE chatJid = :jid AND deleted = 0 ORDER BY timestamp DESC LIMIT 1")
    suspend fun lastForChat(jid: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE outgoing = 1 AND status = 0 AND deleted = 0 ORDER BY timestamp ASC")
    suspend fun pending(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id AND deleted = 0")
    suspend fun byId(id: Long): MessageEntity?

    /** Последняя команда закрепления этого сообщения: она и решает, закреплено ли оно. */
    @Query("SELECT body FROM messages WHERE chatJid = :chat AND replyId = :stanza AND body IN ('!pin', '!unpin') ORDER BY timestamp DESC, id DESC LIMIT 1")
    suspend fun lastPin(chat: String, stanza: String): String?

    @Query("SELECT silent FROM messages WHERE id = :id")
    suspend fun silentOf(id: Long): Boolean?

    @Query("UPDATE messages SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("UPDATE messages SET fileUrl = :url WHERE id = :id")
    suspend fun setFileUrl(id: Long, url: String?)

    @Query("UPDATE messages SET localPath = :path, fileSize = :size, duration = :duration WHERE id = :id")
    suspend fun setLocal(id: Long, path: String, size: Long, duration: Long)

    @Query("SELECT id, body FROM messages WHERE deleted = 0 AND isCall = 0 AND body != '' ORDER BY timestamp DESC")
    suspend fun bodies(): List<BodyRow>

    @Query("SELECT * FROM messages WHERE isCall = 1 AND deleted = 0 ORDER BY timestamp DESC LIMIT 300")
    suspend fun calls(): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id IN (:ids) ORDER BY timestamp DESC")
    suspend fun byIds(ids: List<Long>): List<MessageEntity>

    @Query("SELECT MAX(timestamp) FROM messages")
    suspend fun lastTimestamp(): Long?

    @Query(
        "SELECT * FROM messages m WHERE deleted = 0 AND timestamp = " +
            "(SELECT MAX(timestamp) FROM messages WHERE chatJid = m.chatJid AND deleted = 0) GROUP BY chatJid"
    )
    suspend fun lastPerChat(): List<MessageEntity>

    @Query("DELETE FROM messages")
    suspend fun clear()
}

@Dao
interface ChatDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(c: ChatEntity)

    @Query("SELECT * FROM chats")
    suspend fun all(): List<ChatEntity>

    @Query("DELETE FROM chats WHERE jid = :jid")
    suspend fun delete(jid: String)

    @Query("DELETE FROM chats")
    suspend fun clear()
}

private val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE messages ADD COLUMN replyId TEXT")
    }
}

private val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE messages ADD COLUMN missed TEXT")
    }
}

/** Версия 13: когда прочитали. */
private val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE messages ADD COLUMN readAt INTEGER")
    }
}

/** Версия 14: запросы от незнакомых и кто на самом деле в контактах. */
private val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE chats ADD COLUMN request INTEGER NOT NULL DEFAULT 0")
        connection.execSQL("ALTER TABLE chats ADD COLUMN isContact INTEGER NOT NULL DEFAULT 1")
    }
}

/** Версия 15: сообщения без звука. */
private val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE messages ADD COLUMN silent INTEGER NOT NULL DEFAULT 0")
    }
}

@Database(entities = [MessageEntity::class, ChatEntity::class], version = 15, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao
    abstract fun chats(): ChatDao

    companion object {
        fun create(file: File): AppDatabase =
            Room.databaseBuilder<AppDatabase>(name = file.absolutePath)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15)
                .build()
    }
}
