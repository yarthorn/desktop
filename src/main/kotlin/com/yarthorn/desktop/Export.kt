package com.yarthorn.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.yarthorn.messenger.data.Message
import com.yarthorn.messenger.data.db.AppDatabase
import com.yarthorn.messenger.data.db.MessageEntity
import com.yarthorn.messenger.data.formatDuration
import com.yarthorn.messenger.data.formatSize
import com.yarthorn.messenger.ui.chat.codeBlock
import com.yarthorn.messenger.ui.chat.richText
import com.yarthorn.messenger.ui.chat.splitCode
import com.yarthorn.messenger.ui.chat.stripStyling
import com.yarthorn.messenger.ui.i18n.I18n
import com.yarthorn.messenger.ui.i18n.t
import com.yarthorn.messenger.ui.i18n.tDyn
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Папка ключей аккаунта внутри хранилища Smack: на телефоне и на компьютере устроена одинаково. */
internal const val KEYS_PATH = "omemo/OMEMO_Store/"

internal fun keysOwner(dir: String): String = runCatching { URLDecoder.decode(dir, "UTF-8") }.getOrDefault(dir).lowercase()

/** Копия .xgb в том же формате, что у Android-версии: её открывают обе программы. */
object BackupWriter {
    private const val PHONE_FILES = "/data/user/0/com.yarthorn.messenger/files/"

    suspend fun write(target: File, password: String, account: Account.Saved, name: String, avatar: File?, withFiles: Boolean, withKeys: Boolean, db: AppDatabase) {
        val rows = db.messages().chatIds().flatMap { db.messages().everything(it) }
        val chats = db.chats().all()
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), salt, 120_000, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding", "SunJCE")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        AppDirs.writeAtomic(target) { raw ->
            val d = DataOutputStream(raw)
            d.write("XGB1".toByteArray(Charsets.US_ASCII))
            d.writeUTF(account.jid)
            d.writeLong(System.currentTimeMillis())
            d.write(salt)
            d.write(iv)
            d.flush()
            ZipOutputStream(CipherOutputStream(raw, cipher).buffered(1 shl 16)).use { z -> fill(z, account, name, avatar, withFiles, withKeys, rows, chats) }
        }
    }

    private fun fill(
        z: ZipOutputStream, account: Account.Saved, name: String, avatar: File?, withFiles: Boolean, withKeys: Boolean,
        rows: List<MessageEntity>, chats: List<com.yarthorn.messenger.data.db.ChatEntity>,
    ) {
        fun entry(path: String, write: (OutputStream) -> Unit) { z.putNextEntry(ZipEntry(path)); write(z); z.closeEntry() }
        fun file(path: String, f: File) = entry("files/$path") { os -> f.inputStream().use { it.copyTo(os) } }
        fun folder(path: String, dir: File) = dir.walkTopDown().filter { it.isFile }.forEach { file(path + it.relativeTo(dir).invariantSeparatorsPath, it) }

        entry("account.json") { os ->
            os.write(
                JSONObject().put("jid", account.jid).put("password", account.password.orEmpty()).put("name", name)
                    .put("avatar", avatar?.takeIf { it.exists() }?.let { "avatars/" + it.name }).toString().toByteArray(),
            )
        }
        if (withKeys) AppDirs.file(KEYS_PATH).listFiles().orEmpty().filter { it.isDirectory && keysOwner(it.name) == account.jid.lowercase() }
            .forEach { folder(KEYS_PATH + it.name + "/", it) }
        folder("stickers/", AppDirs.file("stickers"))
        folder("avatars/", AppDirs.file("avatars"))
        val saved = HashMap<Long, String>()
        if (withFiles) for (m in rows) {
            val f = m.localPath?.let(::File)?.takeIf { it.isFile && !m.deleted } ?: continue
            val rel = "attachments/${m.id}/${f.name}"
            file(rel, f)
            saved[m.id] = PHONE_FILES + rel
        }
        entry("data.json") { os ->
            val w = os.writer(Charsets.UTF_8)
            fun list(items: List<JSONObject>) = items.forEachIndexed { i, o -> if (i > 0) w.write(","); w.write(o.toString()) }
            w.write("{\"chats\":[")
            list(chats.map { c ->
                JSONObject().put("jid", c.jid).put("name", c.name).put("unread", c.unread).put("avatarHash", c.avatarHash).put("omemo", c.omemo)
                    .put("pinned", c.pinned).put("muted", c.muted).put("archived", c.archived).put("draft", c.draft).put("isGroup", c.isGroup).put("nick", c.nick)
            })
            w.write("],\"messages\":[")
            var first = true
            for (m in rows) {
                // неотправленное отправит тот, у кого ключи; без ключей это по-прежнему дело этого компьютера
                val status = if (withKeys) m.status else m.status.coerceAtLeast(1)
                val o = JSONObject().put("id", m.id).put("chat", m.chatJid).put("body", m.body).put("ts", m.timestamp).put("out", m.outgoing).put("status", status)
                    .put("sid", m.stanzaId).put("replyText", m.replyText).put("replyOut", m.replyOutgoing).put("edited", m.edited).put("deleted", m.deleted)
                    .put("pinned", m.pinned).put("fileUrl", m.fileUrl).put("fileName", m.fileName).put("fileSize", m.fileSize).put("fileMime", m.fileMime)
                    .put("localPath", saved[m.id]).put("duration", m.duration).put("enc", m.encrypted).put("call", m.isCall)
                    .put("reactions", m.reactions).put("sender", m.sender).put("replyId", m.replyId)
                if (!first) w.write(",")
                first = false
                w.write(o.toString())
            }
            w.write("]}")
            w.flush()
        }
    }
}

/** Чат одной страницей для браузера; вложения лежат рядом в папке «имя_files». Скриптов на странице нет. */
object HtmlExport {
    fun filesDir(target: File) = File(target.absoluteFile.parentFile, target.nameWithoutExtension + "_files")

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Оформление берём у самого приложения: на странице всё выглядит так же, как в чате. */
    internal fun styled(text: String): String = splitCode(text).joinToString("") { (code, part) ->
        if (code) codeBlock(part).let { (lang, body) -> "<pre>" + (if (lang.isEmpty()) "" else "<i>${esc(lang)}</i>\n") + esc(body) + "</pre>" }
        else "<div class=\"t\">" + inline(part) + "</div>"
    }

    private fun inline(text: String): String {
        val a = richText(text, Color.Black, Color.Blue, revealed = (0 until text.length).toSet())
        val links = a.getLinkAnnotations(0, a.length)
        val cuts = (listOf(0, a.length) + a.spanStyles.flatMap { listOf(it.start, it.end) } + links.flatMap { listOf(it.start, it.end) }).distinct().sorted()
        return cuts.zipWithNext().joinToString("") { (from, to) ->
            var s = esc(a.text.substring(from, to))
            for (r in a.spanStyles) if (r.start <= from && r.end >= to) {
                if (r.item.fontFamily == FontFamily.Monospace) s = "<code>$s</code>"
                if (r.item.fontWeight == FontWeight.Bold) s = "<b>$s</b>"
                if (r.item.fontStyle == FontStyle.Italic) s = "<i>$s</i>"
                if (r.item.textDecoration == TextDecoration.LineThrough) s = "<s>$s</s>"
            }
            (links.firstOrNull { it.start <= from && it.end >= to }?.item as? LinkAnnotation.Url)?.let { s = "<a href=\"${esc(it.url)}\" rel=\"noreferrer\">$s</a>" }
            s
        }
    }

    /** [files] - id сообщения → имя файла в папке вложений. */
    fun write(target: File, title: String, jid: String, peer: String, isGroup: Boolean, list: List<Message>, files: Map<Long, String>) {
        val zone = ZoneId.systemDefault()
        val day = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.of(I18n.current))
        val time = DateTimeFormatter.ofPattern("HH:mm")
        val dir = URLEncoder.encode(filesDir(target).name, "UTF-8").replace("+", "%20")
        AppDirs.writeAtomic(target) { out ->
            val w = out.bufferedWriter(Charsets.UTF_8)
            w.write(
                "<!doctype html><html lang=\"${I18n.current}\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">" +
                    "<meta http-equiv=\"Content-Security-Policy\" content=\"script-src 'none'; object-src 'none'; frame-src 'none'\">" +
                    "<title>${esc(title)}</title><style>$CSS</style></head><body><header><b>${esc(title)}</b><span>${esc(jid)} · ${esc(t("сообщений: %s", list.size))}</span></header><main>\n",
            )
            var shown = ""
            for (m in list) {
                val at = Instant.ofEpochMilli(m.timestamp).atZone(zone)
                at.format(day).let { if (it != shown) { shown = it; w.write("<div class=\"d\"><span>${esc(it)}</span></div>\n") } }
                w.write("<div class=\"m${if (m.outgoing) " o" else ""}\" id=\"m${m.id}\">")
                if (isGroup && !m.outgoing && m.sender != null) w.write("<b class=\"n\">${esc(m.sender!!)}</b>")
                m.replyText?.let {
                    val who = when (m.replyOutgoing) { true -> t("Вы"); false -> if (isGroup) "" else peer; null -> "" }
                    val target2 = m.replyId?.let { id -> list.firstOrNull { x -> x.stanzaId == id } }?.id
                    w.write("<a class=\"q\"${if (target2 != null) " href=\"#m$target2\"" else ""}>${if (who.isEmpty()) "" else "<b>${esc(who)}</b>"}${esc(stripStyling(it).take(200))}</a>")
                }
                m.file?.let { f ->
                    val info = esc(f.name) + (formatSize(f.size).let { if (it.isEmpty()) "" else " · " + esc(it) }) + if (f.duration > 0) " · " + formatDuration(f.duration) else ""
                    val src = files[m.id]?.let { dir + "/" + URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                    w.write(
                        when {
                            src == null -> "<div class=\"f\">📎 $info<small>${esc(t("файла нет в экспорте"))}</small></div>"
                            f.isImage -> "<a href=\"$src\"><img loading=\"lazy\" alt=\"${esc(f.name)}\" src=\"$src\"${if (f.isSticker) " class=\"s\"" else ""}></a>"
                            f.isVideo -> "<video controls preload=\"metadata\" src=\"$src\"></video>"
                            f.isAudio -> "<audio controls preload=\"none\" src=\"$src\"></audio>"
                            else -> "<a class=\"f\" href=\"$src\">📎 $info</a>"
                        },
                    )
                }
                if (m.text.isNotEmpty()) w.write(if (m.isCall) "<div class=\"t\">${esc(tDyn(m.text))}</div>" else if (m.text == Xmpp.UNDECRYPTED || m.text == Xmpp.BEFORE_DEVICE) "<div class=\"t\">${esc(t(m.text))}</div>" else styled(m.text))
                w.write("<div class=\"i\">")
                if (m.reactions.isNotEmpty()) w.write("<span class=\"r\">" + m.reactions.entries.joinToString(" ") { (e, who) -> esc(e) + if (who.size > 1) " ${who.size}" else "" } + "</span>")
                w.write((if (m.edited) esc(t("изменено")) + " " else "") + at.format(time) + "</div></div>\n")
            }
            w.write("</main></body></html>\n")
            w.flush()
        }
    }

    private const val CSS =
        ":root{color-scheme:light dark;--bg:#dfe6ec;--in:#fff;--out:#e3f5d4;--tx:#17212b;--sub:#70808d;--ac:#2a7ab8;--soft:#0000000d}" +
            "@media(prefers-color-scheme:dark){:root{--bg:#0e1621;--in:#182533;--out:#2b5278;--tx:#f1f4f6;--sub:#8fa3b3;--ac:#6ab7f5;--soft:#ffffff14}}" +
            "*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--tx);font:15px/1.4 'Segoe UI',system-ui,sans-serif}" +
            "header{position:sticky;top:0;background:var(--in);padding:10px 20px;display:flex;flex-direction:column;box-shadow:0 1px 3px #0003;z-index:1}header span{color:var(--sub);font-size:13px}" +
            "main{max-width:760px;margin:0 auto;padding:16px;display:flex;flex-direction:column;gap:6px;align-items:flex-start}" +
            ".d{align-self:center;margin:10px 0}.d span{background:var(--in);color:var(--sub);border-radius:12px;padding:3px 12px;font-size:13px}" +
            ".m{background:var(--in);border-radius:12px;padding:7px 11px;max-width:80%;overflow-wrap:anywhere;scroll-margin-top:70px}.m.o{background:var(--out);align-self:flex-end}.m:target{outline:2px solid var(--ac)}" +
            ".t{white-space:pre-wrap}.n{color:var(--ac);font-size:13px;display:block}.i{color:var(--sub);font-size:12px;text-align:right}.r{float:left;margin-right:10px;font-size:14px}" +
            ".q{display:block;border-left:3px solid var(--ac);background:var(--soft);border-radius:4px;padding:3px 8px;margin-bottom:4px;font-size:13px;color:inherit;text-decoration:none;white-space:pre-wrap}.q b{display:block;color:var(--ac)}" +
            "a{color:var(--ac)}img,video{max-width:100%;max-height:420px;border-radius:8px;display:block}img.s{max-height:180px}audio{max-width:100%}.f small{display:block;color:var(--sub)}" +
            "pre{background:var(--soft);border-radius:8px;padding:8px 10px;overflow-x:auto;margin:4px 0;font:13px/1.45 Consolas,monospace}pre i{color:var(--sub)}code{background:var(--soft);border-radius:4px;padding:0 3px;font-family:Consolas,monospace}"
}
