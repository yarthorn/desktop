package com.yarthorn.messenger.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yarthorn.messenger.ui.i18n.t
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jivesoftware.smack.XMPPException
import org.jivesoftware.smack.filter.StanzaIdFilter
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.packet.StanzaError
import org.jivesoftware.smack.packet.XmlEnvironment
import org.jivesoftware.smack.provider.IQProvider
import org.jivesoftware.smack.provider.ProviderManager
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jivesoftware.smack.util.PacketParserUtils
import org.jivesoftware.smack.xml.XmlPullParser
import org.jxmpp.jid.impl.JidCreate
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

private const val REGISTER_NS = "jabber:iq:register"

/** Запрос регистрации с готовым XML внутри. [raw] - ответ сервера целиком. */
private class RegisterIq(private val inner: String, type: Type, val raw: String = "") : IQ("query", REGISTER_NS) {
    init { this.type = type }

    override fun getIQChildElementBuilder(xml: IQChildElementXmlStringBuilder): IQChildElementXmlStringBuilder {
        xml.rightAngleBracket()
        xml.append(inner)
        return xml
    }
}

/** Ответ сервера берём как есть: Smack теряет картинку с кодом. */
private class RegisterProvider : IQProvider<IQ>() {
    override fun parse(parser: XmlPullParser, initialDepth: Int, xmlEnvironment: XmlEnvironment?): IQ =
        RegisterIq("", IQ.Type.result, PacketParserUtils.parseElement(parser, true).toString())
}

/**
 * Регистрация аккаунта в приложении (XEP-0077), в том числе с картинкой-кодом (XEP-0158, 0221, 0231).
 * Если сервер так не умеет - отправляем на его сайт. Общий файл телефона и десктопа: экраны только рисуют.
 */
object SignUp {
    private const val TAG = "SignUp"

    /** Запасной список: регистрируют прямо из приложения, категория A на providers.xmpp.net (проверено 29.12.2026). */
    private val BUILT_IN = listOf("yax.im", "jabber.fr", "xmpp.earth", "magicbroccoli.de", "jabjab.de", "hookipa.net")

    /** Что предложить в форме: список с нашего сайта, а пока его нет - запасной. */
    var servers by mutableStateOf(BUILT_IN)
        private set

    /** Эти регистрируют только на своём сайте: к ним не подключаемся, сразу показываем сайт. */
    @Volatile private var onSite: Set<String> = emptySet()
    @Volatile private var loaded = false

    /**
     * Свежий список серверов, `tools/publish/site/servers.json`. Звать, когда открыли форму: просто так на сайт не ходим.
     * Берём только адреса, ни ссылок, ни текстов: даже подменённый файл не покажет человеку ничего, кроме имени сервера.
     */
    fun loadServers() {
        if (loaded) return
        scope.launch {
            runCatching {
                val c = URI(System.getProperty("yarthorn.servers") ?: "https://yarthorn.github.io/servers.json").toURL().openConnection() as HttpURLConnection
                val text = try {
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 10_000
                    c.readTimeout = 10_000
                    c.setRequestProperty("User-Agent", "Yarthorn")
                    if (c.responseCode != 200) error("HTTP ${c.responseCode}")
                    c.inputStream.use { s ->
                        val buf = ByteArray(MAX_LIST)
                        var n = 0
                        while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                        if (n == buf.size) error("too long")
                        String(buf, 0, n)
                    }
                } finally {
                    c.disconnect()
                }
                val all = parse(text)
                if (all.isEmpty()) error("empty list")
                onSite = all.filter { it.second }.map { it.first }.toSet()
                servers = all.map { it.first }
                loaded = true
            }.onFailure { Log.w(TAG, "server list not loaded, using the built-in one", it) }
        }
    }

    /** Адрес сервера и «только на сайте». Всё непонятное пропускаем. */
    internal fun parse(text: String): List<Pair<String, Boolean>> {
        if (!text.contains("\"servers\"")) return emptyList()
        return Regex("""\{[^{}]*\}""").findAll(text).mapNotNull { m ->
            val address = Regex(""""address"\s*:\s*"([^"]*)"""").find(m.value)?.groupValues?.get(1)?.lowercase() ?: return@mapNotNull null
            if (address.length > 60 || !DOMAIN.matches(address)) return@mapNotNull null
            address to Regex(""""site"\s*:\s*true""").containsMatchIn(m.value)
        }.distinctBy { it.first }.take(12).toList()
    }

    private const val MAX_LIST = 64 * 1024
    private val DOMAIN = Regex("""(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z][a-z0-9-]*[a-z0-9]""")

    /** Что ещё спрашивает сервер, кроме имени и пароля. */
    class Ask(val key: String, val label: String)

    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    /** Дополнительные вопросы сервера и картинка с кодом. null - форму ещё не получили. */
    var asks by mutableStateOf<List<Ask>?>(null)
        private set
    var picture by mutableStateOf<ByteArray?>(null)
        private set

    /** Регистрация только на сайте: адрес страницы. */
    var site by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Номер попытки: ответ на отменённую уже никому не нужен. */
    @Volatile private var turn = 0
    @Volatile private var conn: DirectTls.Connection? = null
    private var host = ""

    /** Форма XEP-0004: имя поля → значение по умолчанию. null - сервер спрашивает по-старому. */
    private var form: LinkedHashMap<String, String>? = null

    /** Стойкий пароль без похожих знаков (0 и O, 1 и l). */
    fun newPassword(): String {
        val abc = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val r = java.security.SecureRandom()
        return (1..16).map { abc[r.nextInt(abc.length)] }.joinToString("")
    }

    /** Человек передумал или сменил сервер. */
    fun reset() {
        turn++
        close()
        busy = false; error = null; site = null
    }

    /**
     * Создать аккаунт. Если сервер хочет узнать что-то ещё, появятся [asks] и [picture]: тогда вызвать снова с [answers].
     * [onDone] - готовый адрес, вызывается в фоновом потоке.
     */
    fun create(server: String, name: String, password: String, answers: Map<String, String>, onDone: (String) -> Unit) {
        if (busy) return
        val domain = server.trim().lowercase().removePrefix("@")
        val user = name.trim().lowercase()
        val jid = runCatching { JidCreate.entityBareFrom("$user@$domain").toString() }.getOrNull()
        error = when {
            '.' !in domain -> t("Введите адрес сервера, например yax.im")
            jid == null || !Regex("[a-z0-9._-]+").matches(user) -> t("Такое имя не подойдёт. Используйте латинские буквы и цифры")
            password.length < 8 -> t("Пароль слишком короткий, нужно хотя бы 8 знаков")
            else -> null
        }
        if (error != null || jid == null) return
        if (domain in onSite) {
            site = "https://$domain"
            return
        }
        busy = true
        val my = ++turn
        scope.launch {
            try {
                if (conn?.isConnected != true || host != domain || asks == null) {
                    open(domain)
                    // сервер спрашивает ещё что-то или отправляет на сайт - ждём человека
                    if (site != null || !asks.isNullOrEmpty()) return@launch
                }
                send(user, password, answers)
                if (my != turn) return@launch
                close()
                onDone(jid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "registration failed", e)
                if (my != turn) return@launch
                val coded = picture != null
                fail(e)
                // код одноразовый: сразу показываем новую картинку, причина отказа остаётся на экране
                if (coded && site == null) runCatching { open(domain) }
            } finally {
                if (my == turn) busy = false
            }
        }
    }

    private fun close() {
        val c = conn
        conn = null
        asks = null; picture = null; form = null
        if (c != null) scope.launch { runCatching { c.disconnect() } }
    }

    private fun fail(e: Exception) {
        when (val cond = (e as? XMPPException.XMPPErrorException)?.stanzaError?.condition) {
            StanzaError.Condition.conflict -> {
                error = t("Это имя уже занято, выберите другое")
                if (picture == null) return // форма ещё годится; код с картинки одноразовый
            }
            StanzaError.Condition.not_acceptable, StanzaError.Condition.bad_request ->
                error = t("Сервер не принял данные. Проверьте код с картинки или придумайте пароль сложнее")
            StanzaError.Condition.resource_constraint, StanzaError.Condition.policy_violation ->
                error = t("Сервер просит подождать: слишком много новых аккаунтов. Попробуйте позже или выберите другой")
            StanzaError.Condition.not_allowed, StanzaError.Condition.forbidden, StanzaError.Condition.feature_not_implemented, StanzaError.Condition.service_unavailable ->
                site = "https://$host"
            null -> error = t("Не удалось подключиться к серверу. Проверьте адрес и интернет.")
            else -> error = t("Сервер отказал: %s", cond.toString())
        }
        close()
    }

    private fun open(domain: String) {
        close()
        host = domain
        site = null
        DirectTls.install()
        ProviderManager.addIQProvider("query", REGISTER_NS, RegisterProvider())
        val d = JidCreate.domainBareFrom(domain)
        val sockets = DirectTls.Sockets(d.toString())
        val c = DirectTls.Connection(XMPPTCPConnectionConfiguration.builder().setXmppDomain(d).setSocketFactory(sockets).build(), sockets)
        c.replyTimeout = 20_000
        conn = c
        c.connect()
        val q = xml((ask(c, RegisterIq("", IQ.Type.get)) as RegisterIq).raw)
        val x = q.children("x").firstOrNull { it.getAttribute("xmlns") == "jabber:x:data" }
        if (x == null && q.children("username").isEmpty()) {
            // сервер может прямо сказать, где регистрироваться
            val link = q.children("x").flatMap { it.children("url") }.firstOrNull()?.textContent?.trim()
            site = link?.takeIf { it.startsWith("https://") } ?: "https://$domain"
            close()
            return
        }
        if (x == null) {
            asks = q.all().map { it.plain() }.filter { it !in OWN }.map { Ask(it, if (it == "email") t("Почта") else it) }
            return
        }
        val fields = LinkedHashMap<String, String>()
        val list = ArrayList<Ask>()
        for (f in x.children("field")) {
            val key = f.getAttribute("var")
            val type = f.getAttribute("type")
            if (key.isEmpty() || type == "fixed") continue
            fields[key] = f.children("value").firstOrNull()?.textContent.orEmpty()
            if (type == "hidden" || key == "username" || key == "password") continue
            val media = f.children("media").firstOrNull()
            if (media != null) picture = picture(q, media) ?: picture
            if (media != null || f.children("required").isNotEmpty()) list.add(Ask(key, if (media != null) t("Код с картинки") else f.getAttribute("label").ifEmpty { key }))
        }
        form = fields
        asks = list
    }

    private fun picture(q: Element, media: Element): ByteArray? {
        val uris = media.children("uri").map { it.textContent.trim() }
        val cid = uris.firstOrNull { it.startsWith("cid:") }?.removePrefix("cid:")
        q.children("data").firstOrNull { cid != null && it.getAttribute("cid") == cid }
            ?.let { return android.util.Base64.decode(it.textContent, android.util.Base64.DEFAULT) }
        val http = uris.firstOrNull { it.startsWith("https://") } ?: return null
        return runCatching {
            val h = URI(http).toURL().openConnection() as HttpURLConnection
            h.connectTimeout = 10_000
            h.readTimeout = 10_000
            h.inputStream.use { it.readBytes() }
        }.getOrNull()
    }

    private fun send(user: String, password: String, answers: Map<String, String>) {
        val c = conn ?: throw IllegalStateException("not connected")
        val f = form
        val body = if (f == null) {
            val more = asks.orEmpty().joinToString("") { "<${it.key}>${xmlEscape(answers[it.key].orEmpty().trim())}</${it.key}>" }
            "<username>${xmlEscape(user)}</username><password>${xmlEscape(password)}</password>$more"
        } else {
            val all = LinkedHashMap(f)
            answers.forEach { (k, v) -> if (k in all) all[k] = v.trim() }
            all["username"] = user
            all["password"] = password
            "<x xmlns='jabber:x:data' type='submit'>" +
                all.entries.joinToString("") { "<field var='${xmlEscape(it.key)}'><value>${xmlEscape(it.value)}</value></field>" } + "</x>"
        }
        ask(c, RegisterIq(body, IQ.Type.set))
    }

    private fun ask(c: DirectTls.Connection, iq: IQ): IQ {
        iq.to = c.xmppServiceDomain
        return c.createStanzaCollectorAndSend(StanzaIdFilter(iq.stanzaId), iq).nextResultOrThrow()
    }

    private fun xml(s: String): Element {
        val f = DocumentBuilderFactory.newInstance()
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        return f.newDocumentBuilder().parse(ByteArrayInputStream(s.toByteArray())).documentElement
    }

    private val OWN = setOf("instructions", "username", "password", "registered", "key", "x", "data")
    private fun Element.all(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
    private fun Element.plain(): String = tagName.substringAfter(':')
    private fun Element.children(name: String): List<Element> = all().filter { it.plain() == name }
}
