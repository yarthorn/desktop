package com.yarthorn.desktop

import com.yarthorn.messenger.ui.i18n.t
import com.yarthorn.messenger.data.db.MessageEntity
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Чтение копии .xgb, сделанной на телефоне или на компьютере. */
object PhoneBackup {
    class BackupException(text: String) : Exception(text)
    class ChatInfo(val name: String, val isGroup: Boolean, val omemo: Boolean, val pinned: Boolean, val muted: Boolean, val archived: Boolean)
    /** [password] - пароль аккаунта; [keys] - папка с распакованными ключами OMEMO, если их просили и они есть. */
    class Data(val jid: String, val password: String, val name: String, val messages: List<MessageEntity>, val chats: Map<String, ChatInfo>, val keys: File?)

    /** Чья копия: адрес лежит в заголовке открытым текстом. null - не наш файл. */
    fun owner(file: File): String? = runCatching {
        DataInputStream(file.inputStream().buffered()).use { d ->
            val magic = ByteArray(4).also { d.readFully(it) }
            if (String(magic, Charsets.US_ASCII) == "XGB1") d.readUTF() else null
        }
    }.getOrNull()

    /** [me] - чьей должна быть копия; [keysTo] - куда распаковать ключи, null - не брать их. */
    fun read(file: File, password: String, me: String?, attachments: File, stickers: File, keysTo: File? = null): Data {
        val saved = HashMap<String, File>()
        var data: JSONObject? = null
        var account = JSONObject()
        var owner = ""
        var keys: File? = null
        try {
            file.inputStream().buffered(1 shl 16).use { raw ->
                val d = DataInputStream(raw)
                val magic = ByteArray(4)
                if (runCatching { d.readFully(magic) }.isFailure || String(magic, Charsets.US_ASCII) != "XGB1") throw BackupException(t("Это не резервная копия Yarthorn. Нужен файл .xgb."))
                val jid = d.readUTF()
                owner = jid
                if (me != null && jid != me) throw BackupException(t("Это копия другого аккаунта: %s.", jid))
                d.readLong()
                val salt = ByteArray(16).also { d.readFully(it) }
                val iv = ByteArray(12).also { d.readFully(it) }
                val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, 120_000, 256)).encoded
                val cipher = Cipher.getInstance("AES/GCM/NoPadding", "SunJCE")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                ZipInputStream(CipherInputStream(d, cipher).buffered(1 shl 16)).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        if (e.name == "account.json") { account = JSONObject(String(z.readBytes(), Charsets.UTF_8)); continue }
                        if (e.name.startsWith("files/$KEYS_PATH")) { if (keysTo != null && !e.isDirectory) extractKey(z, e.name.removePrefix("files/$KEYS_PATH"), owner, keysTo)?.let { keys = it }; continue }
                        extract(z, e, attachments, stickers, saved)?.let { data = it }
                    }
                }
            }
        } catch (e: IOException) {
            if (generateSequence<Throwable>(e) { it.cause }.any { it is AEADBadTagException }) throw BackupException(t("Неверный пароль копии."))
            throw e
        }
        val o = data ?: throw BackupException(t("В копии нет переписки."))
        val chats = o.getJSONArray("chats").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .associate { it.getString("jid") to ChatInfo(it.text("name") ?: it.getString("jid").substringBefore('@'), it.optBoolean("isGroup"), it.optBoolean("omemo", true), it.optBoolean("pinned"), it.optBoolean("muted"), it.optBoolean("archived")) }
        val arr = o.getJSONArray("messages")
        val list = (0 until arr.length()).map { i ->
            val m = arr.getJSONObject(i)
            // на телефоне другой путь; файл ищем среди распакованных по хвосту «<id>/<имя>»
            val local = m.text("localPath")?.replace('\\', '/')?.substringAfter("/attachments/", "")?.let { saved[it] }
            MessageEntity(
                id = m.getLong("id"), chatJid = m.getString("chat"), body = m.text("body").orEmpty(), timestamp = m.getLong("ts"),
                // «отправляется» с телефона здесь не досылаем: это дело телефона
                outgoing = m.getBoolean("out"), status = m.optInt("status", 3).coerceIn(1, 3), stanzaId = m.text("sid"),
                replyText = m.text("replyText"), replyOutgoing = if (m.has("replyOut")) m.getBoolean("replyOut") else null,
                edited = m.optBoolean("edited"), deleted = m.optBoolean("deleted"), pinned = m.optBoolean("pinned"),
                fileUrl = m.text("fileUrl"), fileName = m.text("fileName"), fileSize = if (m.has("fileSize")) m.getLong("fileSize") else null,
                fileMime = m.text("fileMime"), localPath = local?.absolutePath, duration = if (m.has("duration")) m.getLong("duration") else null,
                encrypted = m.optBoolean("enc"), isCall = m.optBoolean("call"), reactions = m.text("reactions"), sender = m.text("sender"), replyId = m.text("replyId"),
            )
        }
        return Data(owner, account.text("password").orEmpty(), account.text("name").orEmpty(), list, chats, keys)
    }

    /** Ключ [rel] вида «<аккаунт>/<устройство>/…»: берём только свой аккаунт. Возвращает папку аккаунта. */
    private fun extractKey(z: ZipInputStream, rel: String, owner: String, to: File): File? {
        val account = rel.substringBefore('/')
        if (keysOwner(account) != owner.lowercase()) return null
        val root = File(to.canonicalFile, account).canonicalFile
        val f = File(root, rel.substringAfter('/')).canonicalFile
        if (root.parentFile != to.canonicalFile || !f.path.startsWith(root.path + File.separator)) return null
        f.parentFile.mkdirs()
        f.outputStream().use { z.copyTo(it) }
        return root
    }

    private fun JSONObject.text(k: String): String? = if (isNull(k)) null else optString(k)

    private fun extract(z: ZipInputStream, e: ZipEntry, attachments: File, stickers: File, saved: HashMap<String, File>): JSONObject? {
        if (e.name == "data.json") return JSONObject(String(z.readBytes(), Charsets.UTF_8))
        if (e.isDirectory) return null
        val (base, rel) = when {
            e.name.startsWith("files/attachments/") -> attachments to e.name.removePrefix("files/attachments/")
            e.name.startsWith("files/stickers/") -> stickers to e.name.removePrefix("files/stickers/")
            else -> return null // ключи, пароль и настройки телефона не трогаем
        }
        val root = base.canonicalFile
        // имена задавал телефон: Windows допускает не все, а «..» не должно вывести из папки
        val target = File(root, rel.split('/').joinToString("/") { Xmpp.safeName(it) }).canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) return null
        if (!target.exists()) {
            target.parentFile.mkdirs()
            target.outputStream().use { z.copyTo(it) }
        }
        if (base == attachments) saved[rel] = target
        return null
    }
}
