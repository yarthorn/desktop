package com.yarthorn.desktop

import android.util.Log
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference

/**
 * Системное хранилище паролей Linux (Secret Service: GNOME Keyring, KWallet, KeePassXC) через библиотеку libsecret.
 * Если её или самого хранилища нет, все вызовы отвечают «не вышло» - решает вызывающий.
 */
object Keyring {
    private const val SCHEMA = "com.yarthorn.Account"
    private const val ATTR = "jid"

    private class Lib {
        val glib: NativeLibrary = NativeLibrary.getInstance("libglib-2.0.so.0")
        val gio: NativeLibrary = NativeLibrary.getInstance("libgio-2.0.so.0")
        val gobject: NativeLibrary = NativeLibrary.getInstance("libgobject-2.0.so.0")
        val secret: NativeLibrary = NativeLibrary.getInstance("libsecret-1.so.0")
        private val strHash: Function = glib.getFunction("g_str_hash")
        private val strEqual: Function = glib.getFunction("g_str_equal")

        fun table(): Pointer = glib.getFunction("g_hash_table_new").invokePointer(arrayOf(strHash, strEqual))
        fun put(table: Pointer, key: Pointer, value: Pointer?) { glib.getFunction("g_hash_table_insert").invokeInt(arrayOf(table, key, value)) }
        fun drop(table: Pointer) { glib.getFunction("g_hash_table_unref").invokeVoid(arrayOf(table)) }

        fun check(error: PointerByReference) {
            val e = error.value ?: return
            // GError: домен и код по 4 байта, дальше указатель на текст
            val text = e.getPointer(8)?.getString(0, "UTF-8")
            glib.getFunction("g_error_free").invokeVoid(arrayOf(e))
            throw IllegalStateException(text)
        }

        private val attrName = text(ATTR)
        // 0 - SECRET_SCHEMA_NONE; вид поля - строка, тоже 0
        val schema: Pointer = table().let { names ->
            put(names, attrName, null)
            secret.getFunction("secret_schema_newv").invokePointer(arrayOf(SCHEMA, 0, names))
        }

        fun <T> withAttrs(jid: String, block: (Pointer) -> T): T {
            val value = text(jid)
            val t = table()
            try { put(t, attrName, value); return block(t) } finally { drop(t); value.close() }
        }
    }

    private fun text(s: String): com.sun.jna.Memory {
        val b = s.toByteArray(Charsets.UTF_8)
        return com.sun.jna.Memory(b.size + 1L).apply { write(0, b, 0, b.size); setByte(b.size.toLong(), 0) }
    }

    private val lib: Lib? by lazy {
        if (!System.getProperty("os.name").startsWith("Linux")) null
        else runCatching { Lib() }.onFailure { Log.w("Keyring", "libsecret is not available: ${it.message}") }.getOrNull()
    }

    /** Сколько ждать: система может спросить пароль от хранилища, а может и зависнуть, если спросить некому. */
    private val waitMs = (System.getProperty("yarthorn.keyringWait") ?: "60000").toLong()

    private fun <T> call(what: String, block: (Lib, Pointer) -> T): T? {
        val l = lib ?: return null
        val cancel = l.gio.getFunction("g_cancellable_new").invokePointer(arrayOf())
        var result: Result<T>? = null
        val worker = kotlin.concurrent.thread(isDaemon = true, name = "keyring") { result = runCatching { block(l, cancel) } }
        worker.join(waitMs)
        if (worker.isAlive) {
            l.gio.getFunction("g_cancellable_cancel").invokeVoid(arrayOf(cancel))
            worker.join(3_000)
        }
        if (!worker.isAlive) l.gobject.getFunction("g_object_unref").invokeVoid(arrayOf(cancel))
        val r = result ?: Result.failure(IllegalStateException("no answer"))
        return r.onFailure { Log.w("Keyring", "$what failed: ${it.message}") }.getOrNull()
    }

    fun find(jid: String): String? = call("lookup") { l, cancel ->
        l.withAttrs(jid) { attrs ->
            val error = PointerByReference()
            val p = l.secret.getFunction("secret_password_lookupv_sync").invokePointer(arrayOf(l.schema, attrs, cancel, error))
            l.check(error)
            p?.getString(0, "UTF-8").also { if (p != null) l.secret.getFunction("secret_password_free").invokeVoid(arrayOf(p)) }
        }
    }

    /** true - пароль точно лежит в хранилище: после записи читаем обратно. */
    fun store(jid: String, password: String): Boolean = call("store") { l, cancel ->
        val pass = text(password)
        try {
            l.withAttrs(jid) { attrs ->
                val error = PointerByReference()
                l.secret.getFunction("secret_password_storev_sync")
                    .invokeInt(arrayOf(l.schema, attrs, "default", text("Yarthorn: $jid"), pass, cancel, error))
                l.check(error)
            }
        } finally { pass.clear(); pass.close() }
        find(jid) == password
    } ?: false

    fun remove(jid: String) {
        call("clear") { l, cancel ->
            l.withAttrs(jid) { attrs ->
                val error = PointerByReference()
                l.secret.getFunction("secret_password_clearv_sync").invokeInt(arrayOf(l.schema, attrs, cancel, error))
                l.check(error)
            }
        }
    }
}
