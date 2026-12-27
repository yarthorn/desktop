package com.yarthorn.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.yarthorn.messenger.data.AppSettings
import java.awt.AWTEvent
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.desktop.UserSessionEvent
import java.awt.desktop.UserSessionListener
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.concurrent.thread

/**
 * Код-пароль. Прячет переписку от того, кто сел за компьютер; файлы на диске он не шифрует.
 * Состояние меняем только в потоке интерфейса.
 */
object Lock {
    /** Варианты автоблокировки в минутах; 0 - выключена. */
    val DELAYS = listOf(0, 1, 5, 30)
    const val MIN_LENGTH = 4
    private const val FREE_TRIES = 5

    var enabled by mutableStateOf(AppSettings.get("lockHash") != null)
        private set
    var on by mutableStateOf(enabled)
        private set
    var minutes by mutableIntStateOf(AppSettings.get("lockMinutes")?.toIntOrNull() ?: 5)
        private set
    /** Блокировать вместе с Windows (Win+L). */
    var withSystem by mutableStateOf(AppSettings.get("lockWithSystem") != "false")
        private set
    var hello by mutableStateOf(AppSettings.get("lockHello") == "true")
        private set
    /** До этого времени код не принимаем: слишком много ошибок. */
    var blockedUntil by mutableLongStateOf(AppSettings.get("lockUntil")?.toLongOrNull() ?: 0L)
        private set
    /** Windows Hello уже предлагали. Сами спрашиваем при запуске и при возвращении к окну, а не сразу после Ctrl+L. */
    var offered = false

    /** Что сделать окну, когда закрылись или открылись. */
    var onChange: () -> Unit = {}

    fun lock() {
        if (!enabled || on || !Xmpp.hasAccount) return
        on = true
        offered = Xmpp.focused
        Notifier.clear(null)
        Player.stop()
        onChange()
    }

    fun unlock() {
        if (!on) return
        on = false
        fails(0)
        onChange()
    }

    fun updateMinutes(v: Int) { minutes = v; AppSettings.put("lockMinutes", "$v") }
    fun updateWithSystem(v: Boolean) { withSystem = v; AppSettings.put("lockWithSystem", "$v") }
    fun updateHello(v: Boolean) { hello = v; AppSettings.put("lockHello", "$v") }

    /** Долго считает нарочно, поэтому не в потоке интерфейса. */
    private fun hash(code: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), salt, 210_000, 256)).encoded

    /** Не в потоке интерфейса. Возвращает то, что надо передать в [apply]. */
    fun prepare(code: String): Pair<String, String> {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val b = Base64.getEncoder()
        return b.encodeToString(salt) to b.encodeToString(hash(code, salt))
    }

    fun apply(code: Pair<String, String>) {
        AppSettings.put("lockSalt", code.first)
        AppSettings.put("lockHash", code.second)
        fails(0)
        enabled = true
    }

    /** Не в потоке интерфейса. */
    fun matches(code: String): Boolean {
        val salt = Base64.getDecoder().decode(AppSettings.get("lockSalt") ?: return false)
        val want = Base64.getDecoder().decode(AppSettings.get("lockHash") ?: return false)
        return MessageDigest.isEqual(want, hash(code, salt))
    }

    /** После пятой ошибки ждём 30 секунд, дальше после каждой вдвое дольше, но не больше 15 минут. Перезапуск не помогает. */
    fun failed() {
        val n = (AppSettings.get("lockFails")?.toIntOrNull() ?: 0) + 1
        fails(n)
        if (n >= FREE_TRIES) {
            blockedUntil = System.currentTimeMillis() + minOf(30_000L shl minOf(n - FREE_TRIES, 5), 15 * 60_000L)
            AppSettings.put("lockUntil", "$blockedUntil")
        }
    }

    private fun fails(n: Int) {
        AppSettings.put("lockFails", if (n == 0) null else "$n")
        if (n == 0) { blockedUntil = 0; AppSettings.put("lockUntil", null) }
    }

    /** Код выключили или вышли из аккаунта. */
    fun clear() {
        listOf("lockSalt", "lockHash", "lockHello").forEach { AppSettings.put(it, null) }
        fails(0)
        enabled = false
        hello = false
        if (on) { on = false; onChange() }
    }

    // ------------------------------------------------ когда блокировать самим

    @Volatile private var lastInput = System.nanoTime()

    /** Подписаться на блокировку Windows и на действия в окнах программы. */
    fun watch() {
        Toolkit.getDefaultToolkit().addAWTEventListener({ lastInput = System.nanoTime() }, AWTEvent.KEY_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.MOUSE_WHEEL_EVENT_MASK)
        runCatching {
            val d = Desktop.getDesktop()
            if (d.isSupported(Desktop.Action.APP_EVENT_USER_SESSION)) d.addAppEventListener(object : UserSessionListener {
                override fun userSessionDeactivated(e: UserSessionEvent) { if (withSystem) lock() }
                override fun userSessionActivated(e: UserSessionEvent) {}
            })
        }
    }

    /** Сколько никто не трогал клавиатуру и мышь: на Windows во всей системе, иначе в окнах программы. */
    private fun idleMs(): Long {
        val own = (System.nanoTime() - lastInput) / 1_000_000
        if (!isWindows) return own
        return runCatching {
            val i = WinUser.LASTINPUTINFO()
            if (!User32.INSTANCE.GetLastInputInfo(i)) own
            else (Kernel32.INSTANCE.GetTickCount().toLong() - i.dwTime.toLong()) and 0xFFFFFFFFL
        }.getOrDefault(own)
    }

    /** Зовём раз в несколько секунд. Во время звонка и записи голосового не мешаем. */
    fun tick() {
        if (enabled && !on && minutes > 0 && CallManager.call == null && !Recorder.active && idleMs() >= minutes * 60_000L) lock()
    }
}

/**
 * Windows Hello: лицо, отпечаток или PIN Windows. Это WinRT-класс UserConsentVerifier;
 * готовой обёртки для Java нет, поэтому зовём методы по их номеру в таблице интерфейса.
 */
object Hello {
    enum class Result { OK, CANCELED, UNAVAILABLE }

    /** Есть ли смысл предлагать. Для проверок не на Windows: -Dyarthorn.hello=1 и заглушка combase. */
    val offered: Boolean = isWindows || System.getProperty("yarthorn.hello") != null

    private const val CLASS = "Windows.Security.Credentials.UI.UserConsentVerifier"
    private const val STATICS = "{AF4F3F91-564C-4DDC-B8B5-973447627C65}"
    private const val INTEROP = "{39E050C3-4E74-441A-8DC0-B81104DF949C}"
    private const val RESULT_OP = "{FD596FFD-2318-558F-9DBE-D21DF43764A5}" // IAsyncOperation<UserConsentVerificationResult>
    private const val ASYNC_INFO = "{00000036-0000-0000-C000-000000000046}"

    private class Failed(what: String, hr: Int) : Exception("$what: 0x%08X".format(hr))

    private val lib by lazy { NativeLibrary.getInstance("combase") }
    private fun api(name: String, vararg args: Any?): Int = lib.getFunction(name).invokeInt(args)
    private fun ok(what: String, hr: Int) { if (hr < 0) throw Failed(what, hr) }

    private fun iid(s: String): Pointer = Guid.GUID(s).run { write(); pointer }.also { keep.add(it) }
    private val keep = java.util.Collections.synchronizedList(ArrayList<Pointer>())

    /** Метод COM-объекта по номеру: 0..2 - IUnknown, 3..5 - IInspectable, дальше свои. */
    private fun Pointer.call(n: Int, vararg args: Any?): Int =
        Function.getFunction(getPointer(0).getPointer(n.toLong() * Native.POINTER_SIZE)).invokeInt(arrayOf(this, *args))
    private fun Pointer.release() { call(2) }

    private fun <T> hstring(s: String, use: (Pointer) -> T): T {
        val h = PointerByReference()
        ok("WindowsCreateString", api("WindowsCreateString", WString(s), s.length, h))
        try { return use(h.value) } finally { api("WindowsDeleteString", h.value) }
    }

    private fun factory(iid: String): Pointer = hstring(CLASS) { name ->
        val p = PointerByReference()
        ok("RoGetActivationFactory", api("RoGetActivationFactory", name, iid(iid), p))
        p.value
    }

    /** Дождаться операции и взять число-результат. */
    private fun await(op: Pointer, timeoutMs: Long): Int {
        val p = PointerByReference()
        ok("IAsyncInfo", op.call(0, iid(ASYNC_INFO), p))
        val info = p.value
        try {
            val end = System.nanoTime() + timeoutMs * 1_000_000
            val status = IntByReference()
            while (true) {
                ok("get_Status", info.call(7, status))
                if (status.value != 0) break
                if (System.nanoTime() > end) { info.call(9); throw Failed("timeout", 0) }
                Thread.sleep(60)
            }
            if (status.value != 1) throw Failed("status ${status.value}", 0)
            val r = IntByReference()
            ok("GetResults", op.call(8, r))
            return r.value
        } finally {
            info.release()
            op.release()
        }
    }

    private fun check(): Boolean {
        val f = factory(STATICS)
        try {
            val op = PointerByReference()
            ok("CheckAvailabilityAsync", f.call(6, op))
            return await(op.value, 10_000) == 0
        } finally { f.release() }
    }

    private fun verify(hwnd: Long, message: String): Int {
        val f = factory(INTEROP)
        try {
            return hstring(message) { text ->
                val op = PointerByReference()
                ok("RequestVerificationForWindowAsync", f.call(6, Pointer(hwnd), text, iid(RESULT_OP), op))
                await(op.value, 120_000)
            }
        } finally { f.release() }
    }

    /** Открыт запрос Windows: он сам забирает фокус у нашего окна. */
    var busy = false
        private set

    /** Из потока интерфейса; ответ приходит туда же. Второй запрос, пока открыт первый, не показываем. */
    fun ask(hwnd: Long, message: String, onResult: (Result) -> Unit) {
        if (busy) return
        busy = true
        thread(isDaemon = true, name = "hello") {
            val r = try {
                val init = api("RoInitialize", 1)
                try {
                    if (!check()) Result.UNAVAILABLE
                    else when (verify(hwnd, message)) { 0 -> Result.OK; 1, 2, 3, 4 -> Result.UNAVAILABLE; else -> Result.CANCELED }
                } finally { if (init >= 0) api("RoUninitialize") }
            } catch (e: Throwable) {
                System.err.println("Windows Hello: $e")
                Result.UNAVAILABLE
            }
            java.awt.EventQueue.invokeLater { busy = false; onResult(r) }
        }
    }
}
