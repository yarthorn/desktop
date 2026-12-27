package com.yarthorn.messenger.calls

import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.packet.XmlEnvironment
import org.jivesoftware.smack.provider.IQProvider
import org.jivesoftware.smack.util.PacketParserUtils
import org.jivesoftware.smack.xml.XmlPullParser
import org.jxmpp.jid.Jid
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory

// Пространства имён Jingle (XEP-0166/0167/0176/0320/0338/0293/0294/0339) и JMI (XEP-0353)
const val JINGLE_NS = "urn:xmpp:jingle:1"
const val RTP_NS = "urn:xmpp:jingle:apps:rtp:1"
const val ICE_NS = "urn:xmpp:jingle:transports:ice-udp:1"
const val DTLS_NS = "urn:xmpp:jingle:apps:dtls:0"
const val GROUP_NS = "urn:xmpp:jingle:apps:grouping:0"
const val FB_NS = "urn:xmpp:jingle:apps:rtp:rtcp-fb:0"
const val HDR_NS = "urn:xmpp:jingle:apps:rtp:rtp-hdrext:0"
const val SSMA_NS = "urn:xmpp:jingle:apps:rtp:ssma:0"
const val JMI_NS = "urn:xmpp:jingle-message:0"

// ================================================================== модель

data class Payload(
    val id: Int,
    val name: String,
    val clockrate: Int,
    val channels: Int,
    val params: List<Pair<String, String>>,
    val feedback: List<Pair<String, String?>>,
)

data class Candidate(
    val foundation: String,
    val component: Int,
    val protocol: String,
    val priority: Long,
    val ip: String,
    val port: Int,
    val type: String,
    val relAddr: String?,
    val relPort: Int?,
    val generation: Int,
    val network: Int?,
)

data class Content(
    val name: String,
    val media: String,
    val payloads: List<Payload>,
    val hdrexts: List<Pair<Int, String>>,
    val ssrcs: List<Pair<Long, List<Pair<String, String>>>>,
    /** Группы источников (например FID: видео + его повторная передача rtx). */
    val ssrcGroups: List<Pair<String, List<Long>>> = emptyList(),
    val rtcpMux: Boolean,
    val ufrag: String?,
    val pwd: String?,
    val fingerprint: String?,
    val hash: String?,
    val setup: String?,
    val candidates: List<Candidate>,
    val senders: String,
)

data class RtpSession(val contents: List<Content>, val bundle: List<String>)

data class JingleInfo(val action: String, val sid: String, val session: RtpSession, val reason: String?)

// ================================================================== SDP → модель

/** Разобрать SDP от WebRTC (offer/answer). */
fun parseSdp(sdp: String): RtpSession {
    class M(val media: String, val pts: List<Int>) {
        var mid: String? = null
        var ufrag: String? = null
        var pwd: String? = null
        var fp: String? = null
        var hash: String? = null
        var setup: String? = null
        var rtcpMux = false
        var direction = "sendrecv"
        val rtpmap = HashMap<Int, Triple<String, Int, Int>>()
        val fmtp = HashMap<Int, List<Pair<String, String>>>()
        val fb = HashMap<Int, MutableList<Pair<String, String?>>>()
        val hdr = mutableListOf<Pair<Int, String>>()
        val ssrc = LinkedHashMap<Long, MutableList<Pair<String, String>>>()
        val groups = mutableListOf<Pair<String, List<Long>>>()
        val candidates = mutableListOf<Candidate>()
    }

    var sUfrag: String? = null
    var sPwd: String? = null
    var sFp: String? = null
    var sHash: String? = null
    var sSetup: String? = null
    var bundle = emptyList<String>()
    val medias = mutableListOf<M>()
    var cur: M? = null

    for (raw in sdp.split("\n")) {
        val line = raw.trim()
        if (line.startsWith("m=")) {
            val p = line.substring(2).split(" ")
            cur = M(p[0], p.drop(3).mapNotNull { it.toIntOrNull() }).also { medias += it }
            continue
        }
        if (!line.startsWith("a=")) continue
        val a = line.substring(2)
        val key = a.substringBefore(':')
        val v = a.substringAfter(':', "")
        val m = cur
        when (key) {
            "group" -> if (v.startsWith("BUNDLE")) bundle = v.split(" ").drop(1).filter { it.isNotEmpty() }
            "ice-ufrag" -> if (m == null) sUfrag = v else m.ufrag = v
            "ice-pwd" -> if (m == null) sPwd = v else m.pwd = v
            "fingerprint" -> {
                val h = v.substringBefore(' ')
                val f = v.substringAfter(' ')
                if (m == null) { sHash = h; sFp = f } else { m.hash = h; m.fp = f }
            }
            "setup" -> if (m == null) sSetup = v else m.setup = v
            "mid" -> m?.mid = v
            "rtcp-mux" -> m?.rtcpMux = true
            "sendrecv", "sendonly", "recvonly", "inactive" -> m?.direction = key
            "rtpmap" -> if (m != null) {
                val pt = v.substringBefore(' ').toIntOrNull() ?: continue
                val enc = v.substringAfter(' ').split('/')
                m.rtpmap[pt] = Triple(enc[0], enc.getOrNull(1)?.toIntOrNull() ?: 0, enc.getOrNull(2)?.toIntOrNull() ?: 0)
            }
            "fmtp" -> if (m != null) {
                val pt = v.substringBefore(' ').toIntOrNull() ?: continue
                m.fmtp[pt] = v.substringAfter(' ').split(';').map { it.trim() }.filter { it.isNotEmpty() }.map {
                    if ('=' in it) it.substringBefore('=') to it.substringAfter('=') else "" to it
                }
            }
            "rtcp-fb" -> if (m != null) {
                val pt = v.substringBefore(' ').toIntOrNull() ?: continue // «*» пропускаем
                val rest = v.substringAfter(' ').split(' ')
                m.fb.getOrPut(pt) { mutableListOf() } += rest[0] to rest.getOrNull(1)
            }
            "extmap" -> if (m != null) {
                val id = v.substringBefore(' ').substringBefore('/').toIntOrNull() ?: continue
                m.hdr += id to v.substringAfter(' ').substringBefore(' ')
            }
            "ssrc" -> if (m != null) {
                val ssrc = v.substringBefore(' ').toLongOrNull() ?: continue
                val attr = v.substringAfter(' ')
                m.ssrc.getOrPut(ssrc) { mutableListOf() } += attr.substringBefore(':') to attr.substringAfter(':', "")
            }
            "ssrc-group" -> if (m != null) {
                val parts = v.split(" ").filter { it.isNotEmpty() }
                if (parts.size > 1) m.groups += parts[0] to parts.drop(1).mapNotNull { it.toLongOrNull() }
            }
            "candidate" -> m?.let { parseCandidate("candidate:$v")?.let { c -> it.candidates += c } }
        }
    }

    val contents = medias.mapIndexed { i, b ->
        Content(
            name = b.mid ?: i.toString(),
            media = b.media,
            payloads = b.pts.mapNotNull { pt ->
                b.rtpmap[pt]?.let { (n, r, ch) -> Payload(pt, n, r, ch, b.fmtp[pt] ?: emptyList(), b.fb[pt] ?: emptyList()) }
            },
            hdrexts = b.hdr,
            ssrcs = b.ssrc.map { (k, v) -> k to v.toList() },
            ssrcGroups = b.groups,
            rtcpMux = b.rtcpMux,
            ufrag = b.ufrag ?: sUfrag,
            pwd = b.pwd ?: sPwd,
            fingerprint = b.fp ?: sFp,
            hash = b.hash ?: sHash,
            setup = b.setup ?: sSetup,
            candidates = b.candidates,
            senders = if (b.direction == "inactive") "none" else "both",
        )
    }
    return RtpSession(contents, bundle)
}

/** «candidate:… 1 udp …» → Candidate. */
fun parseCandidate(line: String): Candidate? {
    val p = line.trim().removePrefix("a=").removePrefix("candidate:").split(" ").filter { it.isNotEmpty() }
    if (p.size < 8 || p[6] != "typ") return null
    var relAddr: String? = null
    var relPort: Int? = null
    var generation = 0
    var network: Int? = null
    var i = 8
    while (i + 1 < p.size) {
        when (p[i]) {
            "raddr" -> relAddr = p[i + 1]
            "rport" -> relPort = p[i + 1].toIntOrNull()
            "generation" -> generation = p[i + 1].toIntOrNull() ?: 0
            "network-id" -> network = p[i + 1].toIntOrNull()
        }
        i += 2
    }
    return Candidate(
        foundation = p[0],
        component = p[1].toIntOrNull() ?: 1,
        protocol = p[2].lowercase(),
        priority = p[3].toLongOrNull() ?: 0,
        ip = p[4],
        port = p[5].toIntOrNull() ?: 0,
        type = p[7],
        relAddr = relAddr,
        relPort = relPort,
        generation = generation,
        network = network,
    )
}

fun Candidate.toSdp(): String = buildString {
    append("candidate:$foundation $component $protocol $priority $ip $port typ $type")
    if (relAddr != null) append(" raddr $relAddr rport ${relPort ?: 0}")
    append(" generation $generation")
}

// ================================================================== модель → SDP

fun RtpSession.toSdp(): String {
    val sb = StringBuilder()
    fun line(s: String) = sb.append(s).append("\r\n")
    line("v=0")
    line("o=- ${System.currentTimeMillis()} 2 IN IP4 0.0.0.0")
    line("s=-")
    line("t=0 0")
    line("a=group:BUNDLE " + bundle.ifEmpty { contents.map { it.name } }.joinToString(" "))
    line("a=msid-semantic: WMS *")
    for (c in contents) {
        line("m=${c.media} 9 UDP/TLS/RTP/SAVPF " + c.payloads.joinToString(" ") { it.id.toString() })
        line("c=IN IP4 0.0.0.0")
        line("a=rtcp:9 IN IP4 0.0.0.0")
        c.ufrag?.let { line("a=ice-ufrag:$it") }
        c.pwd?.let { line("a=ice-pwd:$it") }
        line("a=ice-options:trickle")
        c.fingerprint?.let { line("a=fingerprint:${c.hash ?: "sha-256"} $it") }
        line("a=setup:${c.setup ?: "actpass"}")
        line("a=mid:${c.name}")
        c.hdrexts.forEach { (id, uri) -> line("a=extmap:$id $uri") }
        line(if (c.senders == "none") "a=inactive" else "a=sendrecv")
        if (c.rtcpMux) line("a=rtcp-mux")
        for (p in c.payloads) {
            line("a=rtpmap:${p.id} ${p.name}/${p.clockrate}" + if (p.channels > 1) "/${p.channels}" else "")
            if (p.params.isNotEmpty()) {
                line("a=fmtp:${p.id} " + p.params.joinToString(";") { (n, v) -> if (n.isEmpty()) v else "$n=$v" })
            }
            p.feedback.forEach { (type, sub) -> line("a=rtcp-fb:${p.id} $type" + if (sub != null) " $sub" else "") }
        }
        c.ssrcGroups.forEach { (sem, list) -> line("a=ssrc-group:$sem " + list.joinToString(" ")) }
        for ((ssrc, params) in c.ssrcs) {
            params.forEach { (n, v) -> line("a=ssrc:$ssrc $n" + if (v.isNotEmpty()) ":$v" else "") }
        }
        c.candidates.forEach { line("a=" + it.toSdp()) }
    }
    return sb.toString()
}

// ================================================================== модель → Jingle XML

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("'", "&apos;").replace("\"", "&quot;")

fun Candidate.toXml(): String = buildString {
    append("<candidate component='$component' foundation='${esc(foundation)}' generation='$generation'")
    append(" id='${UUID.randomUUID().toString().take(10)}' ip='${esc(ip)}' network='${network ?: 0}'")
    append(" port='$port' priority='$priority' protocol='$protocol' type='$type'")
    if (relAddr != null) append(" rel-addr='${esc(relAddr)}' rel-port='${relPort ?: 0}'")
    append("/>")
}

/** Транспорт ICE: ufrag/pwd, отпечаток DTLS и кандидаты (только UDP - их понимают все клиенты). */
fun Content.transportXml(withCandidates: List<Candidate> = candidates): String = buildString {
    append("<transport xmlns='$ICE_NS'")
    ufrag?.let { append(" ufrag='${esc(it)}'") }
    pwd?.let { append(" pwd='${esc(it)}'") }
    append(">")
    if (fingerprint != null) {
        append("<fingerprint xmlns='$DTLS_NS' hash='${hash ?: "sha-256"}' setup='${setup ?: "actpass"}'>$fingerprint</fingerprint>")
    }
    withCandidates.filter { it.protocol == "udp" }.forEach { append(it.toXml()) }
    append("</transport>")
}

fun RtpSession.toJingleXml(): String = buildString {
    val group = bundle.ifEmpty { contents.map { it.name } }
    append("<group xmlns='$GROUP_NS' semantics='BUNDLE'>")
    group.forEach { append("<content name='${esc(it)}'/>") }
    append("</group>")
    for (c in contents) {
        append("<content creator='initiator' name='${esc(c.name)}' senders='${c.senders}'>")
        append("<description xmlns='$RTP_NS' media='${c.media}'>")
        for (p in c.payloads) {
            append("<payload-type id='${p.id}' name='${esc(p.name)}' clockrate='${p.clockrate}'")
            if (p.channels > 1) append(" channels='${p.channels}'")
            append(">")
            p.params.forEach { (n, v) -> append("<parameter name='${esc(n)}' value='${esc(v)}'/>") }
            p.feedback.forEach { (type, sub) ->
                append("<rtcp-fb xmlns='$FB_NS' type='${esc(type)}'")
                if (sub != null) append(" subtype='${esc(sub)}'")
                append("/>")
            }
            append("</payload-type>")
        }
        c.hdrexts.forEach { (id, uri) -> append("<rtp-hdrext xmlns='$HDR_NS' id='$id' uri='${esc(uri)}'/>") }
        if (c.rtcpMux) append("<rtcp-mux/>")
        for ((ssrc, params) in c.ssrcs) {
            append("<source xmlns='$SSMA_NS' ssrc='$ssrc'>")
            params.forEach { (n, v) -> append("<parameter name='${esc(n)}' value='${esc(v)}'/>") }
            append("</source>")
        }
        for ((sem, list) in c.ssrcGroups) {
            append("<ssrc-group xmlns='$SSMA_NS' semantics='${esc(sem)}'>")
            list.forEach { append("<source ssrc='$it'/>") }
            append("</ssrc-group>")
        }
        append("</description>")
        append(c.transportXml())
        append("</content>")
    }
}

// ================================================================== Jingle XML → модель

private fun Element.kids(name: String): List<Element> {
    val out = mutableListOf<Element>()
    val nodes = childNodes
    for (i in 0 until nodes.length) {
        val n = nodes.item(i)
        if (n is Element && (n.localName ?: n.nodeName.substringAfter(':')) == name) out += n
    }
    return out
}

private fun Element.kid(name: String): Element? = kids(name).firstOrNull()
private fun Element.attr(name: String): String? = getAttribute(name).takeIf { it.isNotEmpty() }

fun parseJingle(xml: String): JingleInfo {
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    val root = factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
    val bundle = root.kid("group")?.kids("content")?.mapNotNull { it.attr("name") } ?: emptyList()
    val contents = root.kids("content").map { parseContent(it) }
    val reason = root.kid("reason")?.let { r ->
        val nodes = r.childNodes
        (0 until nodes.length).map { nodes.item(it) }.filterIsInstance<Element>()
            .firstOrNull { (it.localName ?: it.nodeName) != "text" }?.let { it.localName ?: it.nodeName }
    }
    return JingleInfo(root.attr("action") ?: "", root.attr("sid") ?: "", RtpSession(contents, bundle), reason)
}

private fun parseContent(e: Element): Content {
    val d = e.kid("description")
    val t = e.kid("transport")
    val fp = t?.kid("fingerprint")
    return Content(
        name = e.attr("name") ?: "0",
        media = d?.attr("media") ?: "audio",
        payloads = d?.kids("payload-type")?.map { p ->
            Payload(
                id = p.attr("id")?.toIntOrNull() ?: 0,
                name = p.attr("name") ?: "",
                clockrate = p.attr("clockrate")?.toIntOrNull() ?: 0,
                channels = p.attr("channels")?.toIntOrNull() ?: 1,
                params = p.kids("parameter").map { (it.attr("name") ?: "") to (it.attr("value") ?: "") },
                feedback = p.kids("rtcp-fb").map { (it.attr("type") ?: "") to it.attr("subtype") },
            )
        } ?: emptyList(),
        hdrexts = d?.kids("rtp-hdrext")?.mapNotNull { h ->
            val id = h.attr("id")?.toIntOrNull() ?: return@mapNotNull null
            id to (h.attr("uri") ?: return@mapNotNull null)
        } ?: emptyList(),
        ssrcs = d?.kids("source")?.mapNotNull { s ->
            val ssrc = s.attr("ssrc")?.toLongOrNull() ?: return@mapNotNull null
            ssrc to s.kids("parameter").map { (it.attr("name") ?: "") to (it.attr("value") ?: "") }
        } ?: emptyList(),
        ssrcGroups = d?.kids("ssrc-group")?.map { g ->
            (g.attr("semantics") ?: "FID") to g.kids("source").mapNotNull { it.attr("ssrc")?.toLongOrNull() }
        } ?: emptyList(),
        rtcpMux = d?.kid("rtcp-mux") != null,
        ufrag = t?.attr("ufrag"),
        pwd = t?.attr("pwd"),
        fingerprint = fp?.textContent?.trim()?.takeIf { it.isNotEmpty() },
        hash = fp?.attr("hash"),
        setup = fp?.attr("setup"),
        candidates = t?.kids("candidate")?.map { c ->
            Candidate(
                foundation = c.attr("foundation") ?: "1",
                component = c.attr("component")?.toIntOrNull() ?: 1,
                protocol = (c.attr("protocol") ?: "udp").lowercase(),
                priority = c.attr("priority")?.toLongOrNull() ?: 0,
                ip = c.attr("ip") ?: "",
                port = c.attr("port")?.toIntOrNull() ?: 0,
                type = c.attr("type") ?: "host",
                relAddr = c.attr("rel-addr"),
                relPort = c.attr("rel-port")?.toIntOrNull(),
                generation = c.attr("generation")?.toIntOrNull() ?: 0,
                network = c.attr("network")?.toIntOrNull(),
            )
        } ?: emptyList(),
        senders = e.attr("senders") ?: "both",
    )
}

// ================================================================== Smack: сырые IQ

/** Отправка любого IQ с готовым содержимым: <element xmlns=ns attrs…>inner</element>. */
class RawIq(
    element: String,
    namespace: String,
    private val attrs: Map<String, String>,
    private val inner: String,
    to: Jid?,
    type: Type,
) : IQ(element, namespace) {
    init {
        this.to = to
        this.type = type
    }

    override fun getIQChildElementBuilder(xml: IQChildElementXmlStringBuilder): IQChildElementXmlStringBuilder {
        attrs.forEach { (k, v) -> xml.attribute(k, v) }
        if (inner.isEmpty()) {
            xml.setEmptyElement()
        } else {
            xml.rightAngleBracket()
            xml.append(inner)
        }
        return xml
    }
}

/** Входящий Jingle-запрос: храним XML как есть - разбираем сами. */
class RawJingleIq(val xml: String) : IQ("jingle", JINGLE_NS) {
    override fun getIQChildElementBuilder(xml: IQChildElementXmlStringBuilder): IQChildElementXmlStringBuilder {
        xml.setEmptyElement()
        return xml
    }
}

/** Вместо разбора Smack - получаем исходный XML <jingle>. */
class RawJingleProvider : IQProvider<RawJingleIq>() {
    override fun parse(parser: XmlPullParser, initialDepth: Int, xmlEnvironment: XmlEnvironment?): RawJingleIq =
        RawJingleIq(PacketParserUtils.parseElement(parser, true).toString())
}
