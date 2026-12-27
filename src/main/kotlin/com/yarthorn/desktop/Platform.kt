package com.yarthorn.desktop

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64

val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows")

/** Папка с данными: %APPDATA%\Yarthorn (в других системах: ~/.yarthorn). Для проверок: -Dyarthorn.home=… */
object AppDirs {
    val home: File = run {
        val custom = System.getProperty("yarthorn.home")
        val dir = when {
            custom != null -> File(custom)
            isWindows -> File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "Yarthorn")
            else -> File(System.getProperty("user.home"), ".yarthorn")
        }
        dir.mkdirs()
        // там ключи шифрования: на Linux и macOS закрываем от других пользователей
        if (!isWindows) runCatching { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) }
        dir
    }

    fun file(name: String) = File(home, name)

    /** Сначала во временный файл, потом подмена: при сбое посреди записи старый файл останется целым. */
    fun writeAtomic(target: File, write: (OutputStream) -> Unit) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        try { tmp.outputStream().use(write) } catch (e: Throwable) { tmp.delete(); throw e }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** Журнал для разбора сбоев: yarthorn.log в папке с данными, заново при каждом запуске. Текстов сообщений в нём нет. */
    fun logToFile() {
        runCatching {
            val log = file("yarthorn.log")
            if (log.exists()) log.copyTo(file("yarthorn-prev.log"), overwrite = true)
            System.setErr(java.io.PrintStream(log.outputStream(), true, Charsets.UTF_8))
        }
        // своё же сообщение, вернувшееся от сервера, Smack считает сбоем расшифровки и пишет об этом каждый раз
        java.util.logging.Logger.getLogger("org.jivesoftware.smackx.omemo").level = java.util.logging.Level.SEVERE
    }

    private var lockFile: RandomAccessFile? = null

    /** Две копии программы с одними ключами OMEMO ломают шифрование - вторую не запускаем. */
    fun lockSingleInstance(): Boolean = try {
        val f = RandomAccessFile(file("lock"), "rw")
        if (f.channel.tryLock() != null) { lockFile = f; true } else { f.close(); false }
    } catch (e: Exception) {
        false
    }
}

/** Логин и пароль. На Windows пароль шифруется системой (DPAPI): прочитать его может только этот пользователь. */
object Account {
    private val file = AppDirs.file("account")

    class Saved(val jid: String, val password: String)

    fun load(): Saved? = runCatching {
        val (jid, kind, data) = file.readLines(Charsets.UTF_8)
        val raw = Base64.getDecoder().decode(data)
        val pass = if (kind == "dpapi") Crypt32Util.cryptUnprotectData(raw) else raw
        Saved(jid, String(pass, Charsets.UTF_8))
    }.getOrNull()

    fun save(jid: String, password: String) {
        val raw = password.toByteArray(Charsets.UTF_8)
        val (kind, data) = if (isWindows) "dpapi" to Crypt32Util.cryptProtectData(raw) else "plain" to raw
        AppDirs.writeAtomic(file) { it.write((jid + "\n" + kind + "\n" + Base64.getEncoder().encodeToString(data)).toByteArray(Charsets.UTF_8)) }
    }

    fun clear() { file.delete() }
}
