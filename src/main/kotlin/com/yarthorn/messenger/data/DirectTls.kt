package com.yarthorn.messenger.data

import org.jivesoftware.smack.ConnectionConfiguration.DnssecMode
import org.jivesoftware.smack.SmackConfiguration
import org.jivesoftware.smack.XMPPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jivesoftware.smack.util.DNSUtil
import org.jivesoftware.smack.util.dns.DNSResolver
import org.jivesoftware.smack.util.rce.RemoteConnectionEndpointLookupFailure
import org.jivesoftware.smackx.csi.ClientStateIndicationManager
import org.minidns.dnsname.DnsName
import org.minidns.record.SRV
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentHashMap
import javax.net.SocketFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Прямой TLS (XEP-0368): шифрование с первого байта, без открытого «STARTTLS» в начале. Общий файл телефона и десктопа.
 *
 * Smack 4.4 сам ищет только обычные адреса (_xmpp-client). Добавляем к ним _xmpps-client: дальше Smack перебирает
 * все адреса по приоритету, а сокет, увидев адрес прямого TLS, сразу поднимает шифрование. Не вышло - Smack идёт
 * к следующему адресу, в том числе обычному.
 */
object DirectTls {
    private const val PLAIN = "_xmpp-client._tcp."
    private const val DIRECT = "_xmpps-client._tcp."
    private const val HANDSHAKE_MS = 15_000

    /** Имя сервера из SRV → порты прямого TLS. */
    private val ports = ConcurrentHashMap<String, Set<Int>>()

    /** Адреса прямого TLS: «ip:порт». */
    private val direct: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Один раз при запуске, до первого входа. */
    fun install() {
        SmackConfiguration.getVersion() // запускает Smack: до этого своего DNS у него ещё нет
        val now = DNSUtil.getDNSResolver() ?: return
        if (now !is Resolver) DNSUtil.setDNSResolver(Resolver(now))
    }

    private fun key(host: Any) = host.toString().trimEnd('.').lowercase()

    private class Resolver(private val real: DNSResolver) : DNSResolver(true) {
        override fun lookupSrvRecords0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: DnssecMode): Collection<SRV>? {
            val usual = real.lookupSrvRecords(name, failures, mode)
            val asked = key(name)
            if (!asked.startsWith(PLAIN)) return usual
            // у большинства серверов этой записи нет - это не ошибка, поэтому свой список неудач
            val tls = runCatching { real.lookupSrvRecords(DnsName.from(DIRECT + asked.removePrefix(PLAIN)), ArrayList(), mode) }
                .getOrNull().orEmpty().filter { it.port != 0 && key(it.target).isNotEmpty() }
            if (tls.isEmpty()) return usual
            tls.groupBy { key(it.target) }.forEach { (host, r) -> ports[host] = r.map { it.port }.toSet() }
            return usual.orEmpty() + tls
        }

        override fun lookupHostAddress0(name: DnsName, failures: MutableList<RemoteConnectionEndpointLookupFailure>, mode: DnssecMode): List<InetAddress>? {
            val found = real.lookupHostAddress(name, failures, mode)
            ports[key(name)]?.forEach { p -> found?.forEach { direct.add("${it.hostAddress}:$p") } }
            return found
        }
    }

    /** Соединение, которое считает прямой TLS таким же защищённым, как STARTTLS (иначе Smack его разорвёт). */
    class Connection(config: XMPPTCPConnectionConfiguration, private val sockets: Sockets) : XMPPTCPConnection(config) {
        override fun isSecureConnection(): Boolean = super.isSecureConnection() || sockets.last?.secured == true
    }

    class Sockets(private val domain: String) : SocketFactory() {
        @Volatile internal var last: TlsSocket? = null

        override fun createSocket(): Socket = TlsSocket(domain) { last = it }
        override fun createSocket(host: String, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: InetAddress, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket =
            createSocket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket =
            createSocket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port)) }
    }

    /** Обычный сокет; для адресов прямого TLS отдаёт наружу уже зашифрованные потоки. */
    internal class TlsSocket(private val domain: String, private val onConnected: (TlsSocket) -> Unit) : Socket() {
        @Volatile private var ssl: SSLSocket? = null
        @Volatile private var closing = false
        val secured: Boolean get() = ssl != null && !isClosed

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            super.connect(endpoint, timeout)
            val at = endpoint as? InetSocketAddress
            if (at != null && "${at.address?.hostAddress}:${at.port}" in direct) {
                try {
                    secure()
                } catch (e: Exception) {
                    runCatching { close() }
                    throw e as? IOException ?: IOException(e)
                }
            }
            onConnected(this)
        }

        private fun secure() {
            // потоки TLS берёт у этого же сокета, поэтому ssl запоминаем только после рукопожатия
            val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(this, domain, port, true) as SSLSocket
            soTimeout = HANDSHAKE_MS
            s.sslParameters = s.sslParameters.apply {
                serverNames = listOf(SNIHostName(domain))
                // сертификат обязан быть выписан на домен адреса, а не на имя сервера из DNS
                endpointIdentificationAlgorithm = "HTTPS"
                alpn(this)
            }
            s.startHandshake()
            soTimeout = 0
            ssl = s
        }

        /** «xmpp-client» - чтобы сервер на общем 443 порту понял, что это не браузер. На Android до 10 метода нет. */
        private fun alpn(p: SSLParameters) {
            runCatching { SSLParameters::class.java.getMethod("setApplicationProtocols", Array<String>::class.java).invoke(p, arrayOf("xmpp-client")) }
        }

        override fun getInputStream(): InputStream = ssl?.inputStream ?: super.getInputStream()
        override fun getOutputStream(): OutputStream = ssl?.outputStream ?: super.getOutputStream()

        override fun close() {
            val s = ssl
            if (s != null && !closing) {
                closing = true
                runCatching { s.close() }
            }
            super.close()
        }
    }
}

/**
 * «Приложение не на экране» (XEP-0352): сервер придерживает мелочи вроде «в сети» и «печатает», батарея целее.
 * Сами сообщения и звонки приходят сразу. После каждого входа сервер считает нас активными, поэтому повторяем.
 */
fun tellClientState(conn: XMPPConnection, active: Boolean) {
    runCatching {
        if (!conn.isAuthenticated || !ClientStateIndicationManager.isSupported(conn)) return
        if (active) ClientStateIndicationManager.active(conn) else ClientStateIndicationManager.inactive(conn)
    }
}
