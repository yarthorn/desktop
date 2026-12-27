@file:Suppress("unused", "UNUSED_PARAMETER")

package android.util

/**
 * Маленькие замены Android-классов: благодаря им Omemo.kt используется общим с телефоном файлом,
 * без второй копии кода шифрования. Только то, что ему нужно.
 */
object Log {
    @JvmStatic fun d(tag: String, msg: String): Int = 0
    @JvmStatic fun i(tag: String, msg: String): Int = print("I", tag, msg, null)
    @JvmStatic fun w(tag: String, msg: String): Int = print("W", tag, msg, null)
    @JvmStatic fun w(tag: String, msg: String, e: Throwable?): Int = print("W", tag, msg, e)
    @JvmStatic fun e(tag: String, msg: String, e: Throwable? = null): Int = print("E", tag, msg, e)

    private fun print(level: String, tag: String, msg: String, e: Throwable?): Int {
        System.err.println("${java.time.LocalTime.now().withNano(0)} $level/$tag: $msg" + if (e != null) ": $e" else "")
        if (e != null && System.getProperty("yarthorn.trace") != null) e.printStackTrace()
        return 0
    }
}

object Base64 {
    const val DEFAULT = 0
    const val NO_WRAP = 2
    // MIME-декодер терпит переводы строк - как Android с DEFAULT
    @JvmStatic fun decode(s: String, flags: Int): ByteArray = java.util.Base64.getMimeDecoder().decode(s)
    @JvmStatic fun encodeToString(b: ByteArray, flags: Int): String = java.util.Base64.getEncoder().encodeToString(b)
}
