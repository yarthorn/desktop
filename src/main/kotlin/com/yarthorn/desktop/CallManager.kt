package com.yarthorn.desktop

import com.yarthorn.messenger.ui.i18n.t
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.yarthorn.messenger.calls.DTLS_NS
import com.yarthorn.messenger.calls.FB_NS
import com.yarthorn.messenger.calls.GROUP_NS
import com.yarthorn.messenger.calls.HDR_NS
import com.yarthorn.messenger.calls.ICE_NS
import com.yarthorn.messenger.calls.JINGLE_NS
import com.yarthorn.messenger.calls.JMI_NS
import com.yarthorn.messenger.calls.RTP_NS
import com.yarthorn.messenger.calls.RawIq
import com.yarthorn.messenger.calls.RtpSession
import com.yarthorn.messenger.calls.SSMA_NS
import com.yarthorn.messenger.calls.parseCandidate
import com.yarthorn.messenger.calls.parseJingle
import com.yarthorn.messenger.calls.parseSdp
import com.yarthorn.messenger.calls.toJingleXml
import com.yarthorn.messenger.calls.toSdp
import com.yarthorn.messenger.calls.transportXml
import com.yarthorn.messenger.data.formatDuration
import dev.onvoid.webrtc.CreateSessionDescriptionObserver
import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCAnswerOptions
import dev.onvoid.webrtc.RTCBundlePolicy
import dev.onvoid.webrtc.RTCConfiguration
import dev.onvoid.webrtc.RTCContinualGatheringPolicy
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCIceConnectionState
import dev.onvoid.webrtc.RTCIceServer
import dev.onvoid.webrtc.RTCOfferOptions
import dev.onvoid.webrtc.RTCPeerConnection
import dev.onvoid.webrtc.RTCRtcpMuxPolicy
import dev.onvoid.webrtc.RTCRtpReceiver
import dev.onvoid.webrtc.RTCRtpSender
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.SetSessionDescriptionObserver
import dev.onvoid.webrtc.media.FourCC
import dev.onvoid.webrtc.media.MediaDevices
import dev.onvoid.webrtc.media.MediaStream
import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioDeviceModuleBase
import dev.onvoid.webrtc.media.audio.AudioOptions
import dev.onvoid.webrtc.media.audio.AudioTrack
import dev.onvoid.webrtc.media.audio.AudioTrackSource
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import dev.onvoid.webrtc.media.video.CustomVideoSource
import dev.onvoid.webrtc.media.video.VideoBufferConverter
import dev.onvoid.webrtc.media.video.VideoDesktopSource
import dev.onvoid.webrtc.media.video.VideoDeviceSource
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.VideoTrackSink
import dev.onvoid.webrtc.media.video.VideoTrackSource
import dev.onvoid.webrtc.media.video.desktop.ScreenCapturer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.packet.Message
import org.jivesoftware.smack.packet.StandardExtensionElement
import org.jivesoftware.smack.packet.Stanza
import org.jivesoftware.smack.packet.StanzaBuilder
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smackx.delay.packet.DelayInformation
import org.jxmpp.jid.Jid
import org.jxmpp.jid.impl.JidCreate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Звонки. Порядок переговоров - тот же, что на телефоне (calls/CallManager.kt): JMI → Jingle → WebRTC,
 * перевод SDP ↔ Jingle общий (calls/Jingle.kt). Вся работа в одном потоке [scope], для экрана - [call].
 */
object CallManager {
    private const val TAG = "Calls"

    enum class Status { PROPOSING, RINGING_OUT, RINGING_IN, CONNECTING, ACTIVE, ENDED }

    data class Call(
        val sid: String,
        val peer: String,
        val peerFull: String? = null,
        val outgoing: Boolean,
        val status: Status,
        /** Начало разговора по [System.nanoTime], мс. */
        val startedAt: Long = 0L,
        val muted: Boolean = false,
        val endText: String? = null,
        val accepted: Boolean = false,
        val video: Boolean = false,
        val cameraOn: Boolean = true,
        val hasCamera: Boolean = false,
        val screenSharing: Boolean = false,
    )

    var call by mutableStateOf<Call?>(null)
        private set
    var remoteFrame by mutableStateOf<ImageBitmap?>(null)
        private set
    var localFrame by mutableStateOf<ImageBitmap?>(null)
        private set

    val FEATURES = listOf(
        JINGLE_NS, RTP_NS, "urn:xmpp:jingle:apps:rtp:audio", "urn:xmpp:jingle:apps:rtp:video", ICE_NS, DTLS_NS, JMI_NS,
        GROUP_NS, FB_NS, HDR_NS, SSMA_NS,
    )

    private var connection: () -> XMPPTCPConnection? = { null }
    private val scope = CoroutineScope(
        SupervisorJob() + Executors.newSingleThreadExecutor { Thread(it, "calls").apply { isDaemon = true } }.asCoroutineDispatcher() +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "call task failed", e) },
    )

    // --- всё ниже трогаем только из scope
    private var cur: Call? = null
    private var factory: PeerConnectionFactory? = null
    private var pc: RTCPeerConnection? = null
    private var audioSource: AudioTrackSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoTrack: VideoTrack? = null
    private var videoSource: VideoTrackSource? = null
    private var videoSender: RTCRtpSender? = null
    private var screenTrack: VideoTrack? = null
    private var screenSource: VideoDesktopSource? = null
    private var remoteSet = false
    private val pendingRemote = mutableListOf<RTCIceCandidate>()
    private var canTrickle = false
    private val pendingLocal = mutableListOf<RTCIceCandidate>()
    private var localSession: RtpSession? = null
    private var remoteNames: List<String> = emptyList()
    private var sessionStarted = false
    private var timeoutJob: Job? = null
    private var disconnectJob: Job? = null

    /** Для проверок без камеры: своя картинка вместо неё. */
    @Volatile internal var testCamera: (() -> VideoTrackSource)? = null

    fun init(connectionProvider: () -> XMPPTCPConnection?) { connection = connectionProvider }

    private fun now() = System.nanoTime() / 1_000_000

    private fun publish(c: Call?) {
        cur = c
        SwingUtilities.invokeLater {
            call = c
            if (c == null) { remoteFrame = null; localFrame = null }
        }
    }

    // ================================================================ кнопки

    fun start(peer: String, video: Boolean) {
        scope.launch {
            if (cur != null) return@launch
            if (peer in com.yarthorn.messenger.data.Blocked) return@launch Xmpp.showToast(t("Вы заблокировали этого человека"))
            Xmpp.acceptRequest(peer) // звоним сами - значит, знакомы
            val conn = connection()?.takeIf { it.isAuthenticated } ?: return@launch Xmpp.showToast(t("Нет подключения к серверу"))
            Player.stopFromAnyThread()
            val sid = UUID.randomUUID().toString()
            publish(Call(sid, peer, outgoing = true, status = Status.PROPOSING, video = video))
            sendJmi(conn, JidCreate.bareFrom(peer), "propose", sid, if (video) listOf("audio", "video") else listOf("audio"))
            timeoutJob = scope.launch {
                delay(60_000)
                val c = cur
                if (c?.sid == sid && (c.status == Status.PROPOSING || c.status == Status.RINGING_OUT)) {
                    sendJmi(conn, JidCreate.bareFrom(peer), "retract", sid)
                    end("Нет ответа", "📞 Исходящий звонок · нет ответа")
                }
            }
        }
    }

    fun accept() {
        scope.launch {
            val c = cur ?: return@launch
            if (c.status != Status.RINGING_IN || c.accepted) return@launch
            val conn = connection() ?: return@launch
            Sounds.stopRing()
            Player.stopFromAnyThread()
            publish(c.copy(status = Status.CONNECTING, accepted = true))
            // своим другим устройствам - «принято здесь», звонящему - «продолжай»
            sendJmi(conn, conn.user.asBareJid(), "accept", c.sid)
            sendJmi(conn, JidCreate.from(c.peerFull ?: c.peer), "proceed", c.sid)
            timeoutJob = scope.launch {
                delay(30_000)
                if (cur?.sid == c.sid && !sessionStarted) end("Не удалось соединиться", "📞 Входящий звонок · не соединилось")
            }
        }
    }

    /** Отклонить, отменить или положить трубку - смотря что сейчас происходит. */
    fun hangup() {
        scope.launch {
            val c = cur ?: return@launch
            val conn = connection()
            when {
                c.status == Status.ENDED -> publish(null)
                c.status == Status.RINGING_IN -> {
                    conn?.let { sendJmi(it, JidCreate.from(c.peerFull ?: c.peer), "reject", c.sid) }
                    end("Звонок отклонён", "📞 Отклонённый звонок")
                }
                c.outgoing && !sessionStarted -> {
                    conn?.let { sendJmi(it, JidCreate.bareFrom(c.peer), "retract", c.sid) }
                    end("Звонок отменён", "📞 Исходящий звонок · отменён")
                }
                else -> {
                    conn?.let { sendTerminate(it, c, "success") }
                    end("Звонок завершён")
                }
            }
        }
    }

    fun toggleMute() {
        scope.launch {
            val c = cur ?: return@launch
            audioTrack?.isEnabled = c.muted
            publish(c.copy(muted = !c.muted))
        }
    }

    fun toggleCamera() {
        scope.launch {
            val c = cur ?: return@launch
            val on = !c.cameraOn
            videoTrack?.isEnabled = on
            (videoSource as? VideoDeviceSource)?.let { s -> runCatching { if (on) s.start() else s.stop() } }
            publish(c.copy(cameraOn = on))
            if (!on && !c.screenSharing) SwingUtilities.invokeLater { localFrame = null }
        }
    }

    /** Экран вместо камеры. Дорожка видео уже есть, поэтому договариваться заново не нужно. */
    fun toggleScreen() {
        scope.launch {
            val c = cur ?: return@launch
            val sender = videoSender ?: return@launch
            if (c.screenSharing) {
                stopScreen()
                publish(c.copy(screenSharing = false))
                SwingUtilities.invokeLater { localFrame = null }
                return@launch
            }
            try {
                val capturer = ScreenCapturer()
                val screen = try { capturer.desktopSources.first() } finally { capturer.dispose() }
                val source = VideoDesktopSource().apply {
                    setSourceId(screen.id, false)
                    setFrameRate(15)
                    setMaxFrameSize(1920, 1080)
                    start()
                }
                val track = factory!!.createVideoTrack("screen0", source)
                track.addSink(localSink)
                sender.replaceTrack(track)
                screenSource = source
                screenTrack = track
                publish(c.copy(screenSharing = true))
            } catch (e: Throwable) {
                Log.w(TAG, "screen share failed", e)
                stopScreen()
                Xmpp.showToast(t("Не удалось показать экран"))
            }
        }
    }

    private fun stopScreen() {
        val t = screenTrack
        if (t != null) {
            videoTrack?.let { v -> runCatching { videoSender?.replaceTrack(v) } }
            runCatching { t.removeSink(localSink) }
        }
        runCatching { screenSource?.stop() }
        runCatching { t?.dispose() }
        runCatching { screenSource?.dispose() }
        screenTrack = null
        screenSource = null
    }

    // ================================================================ JMI

    fun onJmi(stanza: Stanza) {
        val msg = stanza as? Message ?: return
        val from = msg.from?.toString() ?: return
        val xml = msg.toXML().toString()
        val delayed = DelayInformation.from(msg)?.stamp?.time
        scope.launch { handleJmi(xml, from, delayed) }
    }

    private fun handleJmi(xml: String, fromFull: String, delayedTs: Long?) {
        val conn = connection() ?: return
        val me = conn.user.asBareJid().toString()
        val fromBare = fromFull.substringBefore('/')
        val tag = Regex("""<(propose|retract|accept|proceed|reject|ringing)\b([^>]*)>""").findAll(xml)
            .firstOrNull { it.groupValues[2].contains(JMI_NS) } ?: return
        val id = Regex("""\bid=['"]([^'"]+)['"]""").find(tag.groupValues[2])?.groupValues?.get(1) ?: return
        val c = cur
        // дальше - только про текущий звонок и только от его участников
        val ours = c != null && c.sid == id && (fromBare == c.peer || fromBare == me)
        when (tag.groupValues[1]) {
            "propose" -> {
                if (fromBare == me) return // звоним сами с другого устройства
                if (fromBare in com.yarthorn.messenger.data.Blocked) return
                // незнакомым звонить нельзя: остаётся пропущенный в запросах, а звонящий об этом не узнает
                if (Xmpp.chat(fromBare)?.request != false) {
                    Xmpp.addCallNote(fromBare, "📞 Пропущенный звонок", outgoing = false, missed = true)
                    return
                }
                if (delayedTs != null && System.currentTimeMillis() - delayedTs > 45_000) {
                    Xmpp.addCallNote(fromBare, "📞 Пропущенный звонок", outgoing = false, missed = true)
                    return
                }
                if (c != null) {
                    // тот же вызов мог прийти дважды
                    if (c.sid != id) sendJmi(conn, JidCreate.from(fromFull), "reject", id)
                    return
                }
                val video = xml.contains("media='video'") || xml.contains("media=\"video\"")
                publish(Call(id, fromBare, fromFull, outgoing = false, status = Status.RINGING_IN, video = video))
                sendJmi(conn, JidCreate.from(fromFull), "ringing", id)
                Sounds.startRing(incoming = true)
                // звонящий пропал, не отменив вызов, - не звоним вечно
                timeoutJob = scope.launch {
                    delay(75_000)
                    if (cur?.sid == id && cur?.status == Status.RINGING_IN) end("Пропущенный звонок", "📞 Пропущенный звонок", missed = true)
                }
            }
            "retract" -> if (ours && !c!!.outgoing && c.status == Status.RINGING_IN) end("Звонок отменён", "📞 Пропущенный звонок", missed = true)
            "accept" -> if (ours && fromBare == me && c!!.status == Status.RINGING_IN && !c.accepted) dropSilently() // ответили на телефоне
            "reject" -> if (ours) {
                if (c!!.outgoing && fromBare != me) end("Звонок отклонён", "📞 Исходящий звонок · отклонён")
                else if (!c.outgoing && fromBare == me && !c.accepted) dropSilently()
            }
            "ringing" -> if (ours && c!!.outgoing && c.status == Status.PROPOSING) {
                publish(c.copy(status = Status.RINGING_OUT))
                Sounds.startRing(incoming = false)
            }
            "proceed" -> if (ours && fromBare == c!!.peer && c.outgoing && (c.status == Status.PROPOSING || c.status == Status.RINGING_OUT)) {
                timeoutJob?.cancel()
                Sounds.stopRing()
                publish(c.copy(peerFull = fromFull, status = Status.CONNECTING))
                scope.launch { initiateSession(conn, fromFull) }
            }
        }
    }

    private fun dropSilently() {
        timeoutJob?.cancel()
        Sounds.stopRing()
        publish(null)
    }

    private fun sendJmi(conn: XMPPTCPConnection, to: Jid, element: String, sid: String, media: List<String> = emptyList()) {
        runCatching {
            val ext = StandardExtensionElement.builder(element, JMI_NS).addAttribute("id", sid)
            media.forEach { ext.addElement(StandardExtensionElement.builder("description", RTP_NS).addAttribute("media", it).build()) }
            conn.sendStanza(
                StanzaBuilder.buildMessage().to(to).ofType(Message.Type.chat).addExtension(ext.build())
                    .addExtension(StandardExtensionElement.builder("store", "urn:xmpp:hints").build()).build(),
            )
        }.onFailure { Log.w(TAG, "JMI $element failed", it) }
    }

    // ================================================================ Jingle

    fun onJingle(xml: String, from: String) {
        scope.launch {
            runCatching { handleJingle(xml, from) }.onFailure {
                Log.w(TAG, "jingle handling failed", it)
                if (cur != null && cur?.status != Status.ENDED) end("Ошибка соединения")
            }
        }
    }

    private suspend fun handleJingle(xml: String, from: String) {
        val j = parseJingle(xml)
        val c = cur ?: return
        if (j.sid != c.sid || from.substringBefore('/') != c.peer) return
        val conn = connection() ?: return
        when (j.action) {
            "session-initiate" -> if (!c.outgoing && c.accepted && !sessionStarted) {
                publish(c.copy(peerFull = from))
                acceptSession(conn, from, j.session)
            }
            "session-accept" -> if (c.outgoing) {
                remoteNames = j.session.contents.map { it.name }
                pc?.setRemote(RTCSessionDescription(RTCSdpType.ANSWER, j.session.toSdp()))
                remoteSet = true
                drainRemoteCandidates()
            }
            "transport-info" -> addRemoteCandidates(j.session)
            "session-terminate" -> end(
                when (j.reason) {
                    "busy" -> "Абонент занят"
                    "decline" -> "Звонок отклонён"
                    "failed-application", "failed-transport", "connectivity-error" -> "Не удалось соединиться"
                    else -> "Звонок завершён"
                },
            )
        }
    }

    private suspend fun initiateSession(conn: XMPPTCPConnection, peerFull: String) {
        try {
            createPeer(fetchIceServers(conn), cur?.video == true)
            val p = pc ?: return
            p.setLocal(suspendCancellableCoroutine { k -> p.createOffer(RTCOfferOptions(), created(k::resume) { k.resumeWithException(IllegalStateException(it)) }) })
            delay(500) // первые кандидаты уйдут сразу в предложении
            val local = parseSdp(p.localDescription.sdp)
            localSession = local
            sendJingle(conn, peerFull, "session-initiate", "initiator" to conn.user.toString(), local.toJingleXml())
            sessionStarted = true
            startTrickle(conn, peerFull)
            timeoutJob = scope.launch {
                delay(30_000)
                val c = cur
                if (c?.status == Status.CONNECTING) {
                    sendTerminate(conn, c, "failed-transport")
                    end("Не удалось соединиться")
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "initiate failed", e)
            end("Не удалось начать звонок")
        }
    }

    private suspend fun acceptSession(conn: XMPPTCPConnection, peerFull: String, remote: RtpSession) {
        timeoutJob?.cancel()
        remoteNames = remote.contents.map { it.name }
        val video = remote.contents.any { it.media == "video" }
        if (cur?.video != video) cur?.let { publish(it.copy(video = video)) }
        createPeer(fetchIceServers(conn), video)
        val p = pc ?: return
        p.setRemote(RTCSessionDescription(RTCSdpType.OFFER, remote.toSdp()))
        remoteSet = true
        drainRemoteCandidates()
        p.setLocal(suspendCancellableCoroutine { k -> p.createAnswer(RTCAnswerOptions(), created(k::resume) { k.resumeWithException(IllegalStateException(it)) }) })
        delay(300)
        val local = parseSdp(p.localDescription.sdp)
        localSession = local
        sendJingle(conn, peerFull, "session-accept", "responder" to conn.user.toString(), local.toJingleXml())
        sessionStarted = true
        startTrickle(conn, peerFull)
        timeoutJob = scope.launch {
            delay(30_000)
            val c = cur
            if (c?.status == Status.CONNECTING) {
                sendTerminate(conn, c, "failed-transport")
                end("Не удалось соединиться")
            }
        }
    }

    private fun startTrickle(conn: XMPPTCPConnection, peerFull: String) {
        canTrickle = true
        val pending = pendingLocal.toList()
        pendingLocal.clear()
        pending.forEach { sendCandidate(conn, peerFull, it) }
    }

    private fun sendCandidate(conn: XMPPTCPConnection, peerFull: String, ice: RTCIceCandidate) {
        val cand = parseCandidate(ice.sdp) ?: return
        if (cand.protocol != "udp") return
        val content = localSession?.contents?.firstOrNull { it.name == ice.sdpMid } ?: localSession?.contents?.firstOrNull() ?: return
        val inner = "<content creator='initiator' name='${ice.sdpMid ?: content.name}'>" +
            content.transportXml(listOf(cand)).replace(Regex("<fingerprint[^>]*>[^<]*</fingerprint>"), "") + "</content>"
        runCatching {
            val sid = cur?.sid ?: return
            conn.sendStanza(RawIq("jingle", JINGLE_NS, mapOf("action" to "transport-info", "sid" to sid), inner, JidCreate.from(peerFull), IQ.Type.set))
        }.onFailure { Log.w(TAG, "transport-info failed", it) }
    }

    private fun addRemoteCandidates(session: RtpSession) {
        for (content in session.contents) {
            val index = remoteNames.indexOf(content.name).coerceAtLeast(0)
            for (cand in content.candidates) {
                val ice = RTCIceCandidate(content.name, index, cand.toSdp())
                if (remoteSet) pc?.addIceCandidate(ice) else pendingRemote += ice
            }
        }
    }

    private fun drainRemoteCandidates() {
        pendingRemote.forEach { pc?.addIceCandidate(it) }
        pendingRemote.clear()
    }

    private fun sendJingle(conn: XMPPTCPConnection, to: String, action: String, role: Pair<String, String>, inner: String) {
        val sid = cur?.sid ?: return
        val iq = RawIq("jingle", JINGLE_NS, linkedMapOf("action" to action, "sid" to sid, role.first to role.second), inner, JidCreate.from(to), IQ.Type.set)
        conn.createStanzaCollectorAndSend(iq).nextResultOrThrow<IQ>()
    }

    private fun sendTerminate(conn: XMPPTCPConnection, c: Call, reason: String) {
        val to = c.peerFull ?: return
        runCatching {
            conn.sendStanza(RawIq("jingle", JINGLE_NS, mapOf("action" to "session-terminate", "sid" to c.sid), "<reason><$reason/></reason>", JidCreate.from(to), IQ.Type.set))
        }
    }

    /** STUN/TURN от своего XMPP-сервера (XEP-0215), иначе публичный STUN. */
    private fun fetchIceServers(conn: XMPPTCPConnection): List<RTCIceServer> {
        val list = mutableListOf<RTCIceServer>()
        for (ns in listOf("urn:xmpp:extdisco:2", "urn:xmpp:extdisco:1")) {
            try {
                val xml = conn.createStanzaCollectorAndSend(RawIq("services", ns, emptyMap(), "", conn.xmppServiceDomain, IQ.Type.get)).nextResultOrThrow<IQ>().toXML().toString()
                for (m in Regex("""<service\b[^>]*>""").findAll(xml)) {
                    val a = Regex("""([\w-]+)=['"]([^'"]*)['"]""").findAll(m.value).associate { it.groupValues[1] to it.groupValues[2] }
                    val type = a["type"] ?: continue
                    if (type != "stun" && type != "turn" && type != "turns") continue
                    val host = a["host"] ?: continue
                    val h = if (':' in host && !host.startsWith("[")) "[$host]" else host
                    var url = "$type:$h:${a["port"] ?: if (type == "turns") "5349" else "3478"}"
                    if (type != "stun" && a["transport"] != null) url += "?transport=${a["transport"]}"
                    list += RTCIceServer().apply {
                        urls = listOf(url)
                        a["username"]?.let { username = it; password = a["password"].orEmpty() }
                    }
                }
                if (list.isNotEmpty()) break
            } catch (e: Exception) {
                Log.i(TAG, "extdisco $ns: ${e.message}")
            }
        }
        if (list.isEmpty()) list += RTCIceServer().apply { urls = listOf("stun:stun.l.google.com:19302") }
        return list
    }

    // ================================================================ WebRTC

    private var audioModule: AudioDeviceModuleBase? = null

    /** Заново на каждый звонок: так подхватываются наушники, подключённые после запуска программы. */
    private fun newFactory(): PeerConnectionFactory {
        val adm: AudioDeviceModuleBase = try {
            AudioDeviceModule().also { m ->
                val mic = MediaDevices.getDefaultAudioCaptureDevice()
                val out = MediaDevices.getDefaultAudioRenderDevice()
                if (mic == null) Xmpp.showToast(t("Микрофон не найден: собеседник вас не услышит"))
                if (mic == null && out == null) { m.dispose(); throw IllegalStateException("no audio devices") }
                mic?.let { m.setRecordingDevice(it) }
                out?.let { m.setPlayoutDevice(it) }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "audio devices unavailable: $e")
            HeadlessAudioDeviceModule()
        }
        audioModule = adm
        return PeerConnectionFactory(adm)
    }

    private fun createPeer(ice: List<RTCIceServer>, video: Boolean) {
        val f = newFactory().also { factory = it }
        val cfg = RTCConfiguration().apply {
            iceServers = ice
            bundlePolicy = RTCBundlePolicy.MAX_BUNDLE
            rtcpMuxPolicy = RTCRtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = RTCContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        val p = f.createPeerConnection(cfg, observer)
        pc = p
        audioSource = f.createAudioSource(AudioOptions().apply { echoCancellation = true; autoGainControl = true; noiseSuppression = true; highpassFilter = true })
        audioTrack = f.createAudioTrack("audio0", audioSource).also {
            it.isEnabled = cur?.muted != true
            p.addTrack(it, listOf("stream0"))
        }
        if (video) {
            val camera = testCamera?.invoke() ?: openCamera()
            // камеры нет - дорожка всё равно нужна: иначе не увидим собеседника и не сможем показать экран
            val source = camera ?: CustomVideoSource()
            val track = f.createVideoTrack("video0", source)
            track.addSink(localSink)
            videoSender = p.addTrack(track, listOf("stream0"))
            videoSource = source
            videoTrack = track
            cur?.let { publish(it.copy(hasCamera = camera != null, cameraOn = camera != null)) }
        }
    }

    private fun openCamera(): VideoDeviceSource? {
        val dev = runCatching { MediaDevices.getVideoCaptureDevices().firstOrNull() }.getOrNull() ?: return null
        val source = VideoDeviceSource()
        return try {
            source.setVideoCaptureDevice(dev)
            // 720p, если камера умеет, иначе ближайшее снизу
            MediaDevices.getVideoCaptureCapabilities(dev).filter { it.width <= 1280 && it.height <= 720 && it.frameRate in 15..30 }
                .maxByOrNull { it.width * it.height * 100 + it.frameRate }?.let { source.setVideoCaptureCapability(it) }
            source.start()
            source
        } catch (e: Throwable) {
            Log.w(TAG, "camera failed", e)
            Xmpp.showToast(t("Камера недоступна: возможно, её занимает другая программа"))
            runCatching { source.dispose() }
            null
        }
    }

    /** Кадры звонка → картинка для экрана. Пока прошлый не показан, новые пропускаем. */
    private class Screen(val show: (ImageBitmap) -> Unit) : VideoTrackSink {
        private val busy = AtomicBoolean(false)

        override fun onVideoFrame(frame: VideoFrame) {
            if (!busy.compareAndSet(false, true)) return
            try {
                val w = frame.buffer.width
                val h = frame.buffer.height
                val bytes = ByteArray(w * h * 4)
                VideoBufferConverter.convertFromI420(frame.buffer, bytes, FourCC.ARGB)
                val bmp = Bitmap().apply {
                    allocPixels(ImageInfo.makeN32(w, h, ColorAlphaType.OPAQUE))
                    installPixels(bytes)
                    setImmutable()
                }
                val img = if (frame.rotation == 0) bmp.asComposeImageBitmap() else {
                    val side = frame.rotation % 180 != 0
                    val s = Surface.makeRasterN32Premul(if (side) h else w, if (side) w else h)
                    s.canvas.translate(s.width / 2f, s.height / 2f)
                    s.canvas.rotate(frame.rotation.toFloat())
                    s.canvas.drawImage(Image.makeFromBitmap(bmp), -w / 2f, -h / 2f)
                    s.makeImageSnapshot().toComposeImageBitmap()
                }
                SwingUtilities.invokeLater { busy.set(false); if (call != null) show(img) }
            } catch (e: Throwable) {
                busy.set(false)
                Log.w(TAG, "frame failed", e)
            }
        }
    }

    private val localSink = Screen { localFrame = it }
    private val remoteSink = Screen { remoteFrame = it }

    private val observer = object : PeerConnectionObserver {
        override fun onAddTrack(receiver: RTCRtpReceiver, streams: Array<MediaStream>) {
            (receiver.track as? VideoTrack)?.addSink(remoteSink)
        }

        override fun onIceCandidate(candidate: RTCIceCandidate) {
            scope.launch {
                val c = cur ?: return@launch
                val conn = connection() ?: return@launch
                if (canTrickle && c.peerFull != null) sendCandidate(conn, c.peerFull, candidate) else pendingLocal += candidate
            }
        }

        override fun onIceConnectionChange(state: RTCIceConnectionState) {
            scope.launch {
                val c = cur ?: return@launch
                Log.i(TAG, "ICE: $state")
                when (state) {
                    RTCIceConnectionState.CONNECTED, RTCIceConnectionState.COMPLETED -> {
                        disconnectJob?.cancel()
                        timeoutJob?.cancel()
                        if (c.status == Status.CONNECTING) publish(c.copy(status = Status.ACTIVE, startedAt = now()))
                    }
                    RTCIceConnectionState.DISCONNECTED -> {
                        // сеть моргнула - ждём, вдруг восстановится
                        disconnectJob?.cancel()
                        disconnectJob = scope.launch {
                            delay(12_000)
                            connection()?.let { sendTerminate(it, cur ?: return@launch, "connectivity-error") }
                            end("Связь потеряна")
                        }
                    }
                    RTCIceConnectionState.FAILED -> if (c.status != Status.ENDED) {
                        connection()?.let { sendTerminate(it, c, "failed-transport") }
                        end(if (c.status == Status.ACTIVE) "Связь потеряна" else "Не удалось соединиться")
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun created(ok: (RTCSessionDescription) -> Unit, fail: (String) -> Unit) = object : CreateSessionDescriptionObserver {
        override fun onSuccess(d: RTCSessionDescription) = ok(d)
        override fun onFailure(error: String?) = fail(error ?: "create failed")
    }

    /** Системная часть WebRTC сообщает о сбоях через Error, а не Exception, - поэтому выше ловим Throwable. */
    private fun wasSet(k: kotlinx.coroutines.CancellableContinuation<Unit>) = object : SetSessionDescriptionObserver {
        override fun onSuccess() = k.resume(Unit)
        override fun onFailure(error: String?) = k.resumeWithException(IllegalStateException(error ?: "set failed"))
    }

    private suspend fun RTCPeerConnection.setLocal(d: RTCSessionDescription): Unit = suspendCancellableCoroutine { setLocalDescription(d, wasSet(it)) }
    private suspend fun RTCPeerConnection.setRemote(d: RTCSessionDescription): Unit = suspendCancellableCoroutine { setRemoteDescription(d, wasSet(it)) }

    /** Сколько байт звука и видео пришло - для проверок. */
    internal fun stats(done: (Map<String, Long>) -> Unit) {
        scope.launch {
            val p = pc ?: return@launch done(emptyMap())
            p.getStats { r ->
                done(r.stats.values.filter { it.type.name.contains("INBOUND_RTP") && !it.type.name.contains("REMOTE") }
                    .associate { s -> "${s.attributes["kind"]}" to ("${s.attributes["bytesReceived"]}".toLongOrNull() ?: 0L) })
            }
        }
    }

    // ================================================================ конец звонка

    private fun end(text: String, note: String? = null, missed: Boolean = false) {
        val c = cur ?: return
        if (c.status == Status.ENDED) return
        timeoutJob?.cancel()
        disconnectJob?.cancel()
        Sounds.stopRing()
        publish(c.copy(status = Status.ENDED, endText = text))

        // видимый разговор закончен; системные части закрываем в порядке, обратном созданию
        stopScreen()
        runCatching { (videoSource as? VideoDeviceSource)?.stop() }
        runCatching { videoTrack?.removeSink(localSink) }
        runCatching { pc?.close() }
        runCatching { videoTrack?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching {
            when (val s = videoSource) {
                is VideoDeviceSource -> s.dispose()
                is CustomVideoSource -> s.dispose()
            }
        }
        runCatching { audioSource?.dispose() }
        runCatching { factory?.dispose() }
        runCatching { audioModule?.dispose() }
        pc = null
        videoTrack = null
        videoSource = null
        videoSender = null
        audioTrack = null
        audioSource = null
        factory = null
        audioModule = null
        remoteSet = false
        canTrickle = false
        sessionStarted = false
        pendingRemote.clear()
        pendingLocal.clear()
        localSession = null
        remoteNames = emptyList()

        val log = (
            note ?: if (c.startedAt > 0) (if (c.outgoing) "📞 Исходящий звонок · " else "📞 Входящий звонок · ") + formatDuration(now() - c.startedAt)
            else if (c.outgoing) "📞 Исходящий звонок · не соединилось" else "📞 Входящий звонок · не соединилось"
            ).let { if (c.video) it.replace("📞", "📹").replace("звонок", "видеозвонок") else it }
        Xmpp.addCallNote(c.peer, log, outgoing = c.outgoing, missed = missed)
        scope.launch {
            delay(1_500)
            if (cur?.sid == c.sid) publish(null)
        }
    }

    /** Сколько длится разговор, мс. */
    fun elapsed(c: Call): Long = if (c.startedAt > 0) now() - c.startedAt else 0
}
