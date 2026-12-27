package com.yarthorn.desktop

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import kotlin.concurrent.thread

val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows")

/**
 * Linux: системная libstdc++ должна загрузиться раньше Skia. Внутри Skia своя копия, и если системную потом
 * подтянет видеодрайвер (Mesa), программа падает ещё до первого окна. Вызывать самой первой.
 */
fun loadSystemCpp() {
    if (System.getProperty("os.name").startsWith("Linux")) runCatching { com.sun.jna.NativeLibrary.getInstance("libstdc++.so.6") }
}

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

/**
 * Логин и пароль. На Windows пароль шифруется системой (DPAPI): прочитать его может только этот пользователь.
 * На Linux он в системном хранилище паролей ([Keyring]), а если хранилища нет - в файле, закрытом от других пользователей.
 */
object Account {
    private val file = AppDirs.file("account")

    /** [password] = null: аккаунт есть, но хранилище паролей не открылось. */
    class Saved(val jid: String, val password: String?)

    /** Адрес без пароля - сразу, хранилище при этом не трогаем. */
    val jid: String? get() = runCatching { file.readLines(Charsets.UTF_8).takeIf { it.size >= 2 }?.first() }.getOrNull()

    /** На Linux может ждать, пока человек откроет хранилище: не вызывать в потоке окна при запуске. */
    fun load(): Saved? = runCatching {
        val (jid, kind, data) = (file.readLines(Charsets.UTF_8) + "").take(3)
        val pass = when (kind) {
            "keyring" -> return@runCatching Saved(jid, Keyring.find(jid))
            "dpapi" -> Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(data))
            else -> Base64.getDecoder().decode(data)
        }.toString(Charsets.UTF_8)
        // раньше пароль на Linux лежал в файле - переносим в фоне: система может попросить создать хранилище, вход этого не ждёт
        if (kind == "plain") thread(isDaemon = true, name = "keyring-move") {
            if (Keyring.store(jid, pass) && jid == this.jid) runCatching { write(jid, "keyring", ByteArray(0)) }
        }
        Saved(jid, pass)
    }.getOrNull()

    /** false - защитить пароль системой не вышло, он в обычном файле. */
    fun save(jid: String, password: String): Boolean {
        val raw = password.toByteArray(Charsets.UTF_8)
        when {
            isWindows -> write(jid, "dpapi", Crypt32Util.cryptProtectData(raw))
            Keyring.store(jid, password) -> write(jid, "keyring", ByteArray(0))
            else -> { write(jid, "plain", raw); return false }
        }
        return true
    }

    private fun write(jid: String, kind: String, data: ByteArray) =
        AppDirs.writeAtomic(file) { it.write((jid + "\n" + kind + "\n" + Base64.getEncoder().encodeToString(data)).toByteArray(Charsets.UTF_8)) }

    fun clear() {
        runCatching { file.readLines(Charsets.UTF_8) }.getOrNull()?.let { if (it.getOrNull(1) == "keyring") Keyring.remove(it[0]) }
        file.delete()
    }
}
