package com.yarthorn.messenger.data

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import org.jivesoftware.smack.packet.ExtensionElement
import org.jivesoftware.smack.packet.MessageBuilder
import org.jivesoftware.smack.packet.Stanza
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smackx.carbons.packet.CarbonExtension
import org.jivesoftware.smackx.omemo.OmemoManager
import org.jivesoftware.smackx.omemo.OmemoMessage
import org.jivesoftware.smackx.omemo.element.OmemoElement
import org.jivesoftware.smackx.omemo.exceptions.UndecidedOmemoIdentityException
import org.jivesoftware.smackx.omemo.internal.OmemoCachedDeviceList
import org.jivesoftware.smackx.omemo.element.OmemoDeviceListElement
import org.jivesoftware.smackx.omemo.element.OmemoDeviceListElement_VAxolotl
import org.jivesoftware.smackx.pubsub.AccessModel
import org.jivesoftware.smackx.pubsub.PayloadItem
import org.jivesoftware.smackx.pubsub.PubSubManager
import org.jivesoftware.smackx.omemo.internal.OmemoDevice
import org.jivesoftware.smackx.omemo.listener.OmemoMessageListener
import org.jivesoftware.smackx.omemo.listener.OmemoMucMessageListener
import org.jivesoftware.smackx.muc.MultiUserChat
import org.jivesoftware.smackx.omemo.signal.SignalCachingOmemoStore
import org.jivesoftware.smackx.omemo.signal.SignalFileBasedOmemoStore
import org.jivesoftware.smackx.omemo.signal.SignalOmemoService
import org.jivesoftware.smackx.omemo.trust.OmemoFingerprint
import org.jivesoftware.smackx.omemo.trust.OmemoTrustCallback
import org.jivesoftware.smackx.omemo.trust.TrustState
import org.jxmpp.jid.BareJid
import org.jxmpp.jid.impl.JidCreate
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.jivesoftware.smack.packet.Message as StanzaMessage

/**
 * OMEMO (XEP-0384) - сквозное шифрование, совместимое с Conversations, Gajim, Monocles.
 * Ключи хранятся в files/omemo. Доверие - «слепое» (как по умолчанию в Conversations):
 * новым устройствам собеседника доверяем сразу; отпечатки можно сверить в профиле.
 */
object Omemo {
    private const val TAG = "Omemo"
    /** Пространство имён «старого» OMEMO - его используют все популярные клиенты. */
    const val NS = "eu.siacs.conversations.axolotl"

    @Volatile private var manager: OmemoManager? = null
    private var serviceReady = false

    /** jid → поддерживает ли собеседник OMEMO (для подписи «Зашифрованное сообщение»). */
    val supported = mutableStateMapOf<String, Boolean>()

    val ready: Boolean get() = manager != null

    fun setupService(context: Context) {
        if (serviceReady) return
        try {
            SignalOmemoService.acknowledgeLicense()
            SignalOmemoService.setup()
            val service = SignalOmemoService.getInstance() as SignalOmemoService
            service.setOmemoStoreBackend(SignalCachingOmemoStore(SignalFileBasedOmemoStore(File(context.filesDir, "omemo"))))
            serviceReady = true
        } catch (e: Exception) {
            Log.w(TAG, "service setup failed", e)
        }
    }

    /** После входа: публикуем свои ключи и начинаем принимать зашифрованные сообщения. */
    fun initialize(
        conn: XMPPTCPConnection,
        onMucMessage: (room: String, Stanza, String) -> Unit = { _, _, _ -> },
        onCarbon: (sent: Boolean, StanzaMessage, String) -> Unit = { _, _, _ -> },
        onMessage: (Stanza, String) -> Unit,
    ) {
        manager = null
        if (!serviceReady) return
        try {
            val m = OmemoManager.getInstanceFor(conn)
            m.setTrustCallback(object : OmemoTrustCallback {
                // доверяем всем, но о новых ключах говорим (KeyWatch). Smack спрашивает здесь про каждое устройство перед шифрованием
                override fun getTrust(device: OmemoDevice, fingerprint: OmemoFingerprint): TrustState {
                    watch(device, fingerprint)
                    return TrustState.trusted
                }

                override fun setTrust(device: OmemoDevice, fingerprint: OmemoFingerprint, state: TrustState) = Unit
            })
            m.addOmemoMessageListener(object : OmemoMessageListener {
                override fun onOmemoMessageReceived(stanza: Stanza, decryptedMessage: OmemoMessage.Received) {
                    watch(decryptedMessage.senderDevice, decryptedMessage.sendersFingerprint)
                    if (decryptedMessage.isKeyTransportMessage) return
                    val body = decryptedMessage.body ?: return
                    onMessage(stanza, body)
                }

                override fun onOmemoCarbonCopyReceived(
                    direction: CarbonExtension.Direction,
                    carbonCopy: StanzaMessage,
                    wrappingMessage: StanzaMessage,
                    decryptedCarbonCopy: OmemoMessage.Received,
                ) {
                    // копия зашифрованного сообщения с другого нашего устройства (или входящее, ушедшее туда)
                    if (decryptedCarbonCopy.isKeyTransportMessage) return
                    val body = decryptedCarbonCopy.body ?: return
                    onCarbon(direction == CarbonExtension.Direction.sent, carbonCopy, body)
                }
            })
            // группы: Smack сам расшифровывает сообщения от участников, которые сейчас в группе
            m.addOmemoMucMessageListener(object : OmemoMucMessageListener {
                override fun onOmemoMucMessageReceived(
                    muc: MultiUserChat,
                    stanza: Stanza,
                    decryptedOmemoMessage: OmemoMessage.Received,
                ) {
                    watch(decryptedOmemoMessage.senderDevice, decryptedOmemoMessage.sendersFingerprint)
                    if (decryptedOmemoMessage.isKeyTransportMessage) return
                    val body = decryptedOmemoMessage.body ?: return
                    onMucMessage(muc.room.toString(), stanza, body)
                }
            })
            m.initialize()
            manager = m
            Log.i(TAG, "OMEMO ready, device ${m.deviceId}")
            kotlin.concurrent.thread(name = "omemo-open", isDaemon = true) {
                openOwnKeys(conn, m.deviceId)
                // вразнобой: телефон и компьютер, вошедшие вместе, не должны снова столкнуться
                for (pause in listOf(8_000L, 40_000L)) {
                    Thread.sleep(pause + SecureRandom().nextInt(5_000))
                    if (manager !== m || !conn.isAuthenticated) return@thread
                    ensureListed(conn, m.deviceId)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "OMEMO init failed", e)
        }
    }

    /**
     * Наше устройство должно быть в списке на сервере, иначе нам перестанут шифровать. Список общий на аккаунт, и два
     * устройства, вошедшие одновременно, могут затереть друг друга: каждое читает его, дописывает себя и кладёт обратно.
     */
    private fun ensureListed(conn: XMPPTCPConnection, deviceId: Int) {
        try {
            val node = PubSubManager.getInstanceFor(conn, conn.user.asBareJid()).getLeafNode("$NS.devicelist")
            val list = node.getItems<PayloadItem<OmemoDeviceListElement>>(1).lastOrNull()?.payload ?: return
            if (deviceId in list.deviceIds) return
            Log.w(TAG, "own device is missing in the list, adding")
            node.publish(PayloadItem("current", OmemoDeviceListElement_VAxolotl(list.copyDeviceIds() + deviceId)))
        } catch (e: Exception) {
            Log.w(TAG, "own device list check failed", e)
        }
    }

    /**
     * Открыть свои открытые ключи всем, как советует XEP-0384 и делает Conversations. Smack публикует их с доступом
     * «только контактам», и участники группы не из контактов не могли зашифровать для нас.
     */
    private fun openOwnKeys(conn: XMPPTCPConnection, deviceId: Int) {
        for (name in listOf("$NS.devicelist", "$NS.bundles:$deviceId")) {
            try {
                val node = PubSubManager.getInstanceFor(conn, conn.user.asBareJid()).getLeafNode(name)
                val config = node.nodeConfiguration
                if (config.accessModel == AccessModel.open) continue
                node.sendConfigurationForm(config.fillableForm.apply { setAccessModel(AccessModel.open) })
                Log.i(TAG, "$name is open now")
            } catch (e: Exception) {
                Log.w(TAG, "can't open $name", e) // сервер не умеет настраивать узлы: останется как было
            }
        }
    }

    /** Из истории ключи не берём: там могут быть давно выброшенные устройства. */
    private fun watch(device: OmemoDevice?, fingerprint: OmemoFingerprint?) {
        val jid = device?.jid ?: return
        if (fingerprint != null && jid != manager?.ownJid) KeyWatch.seen(jid.toString(), fingerprint.toString())
    }

    fun reset() {
        manager = null
        KeyWatch.reset()
        supported.clear()
        askedDevices.clear()
    }

    fun hasOmemo(stanza: Stanza): Boolean = stanza.hasExtension("encrypted", NS)

    /** Есть ли у собеседника OMEMO-устройства. Сетевой запрос - только из фонового потока. */
    fun contactSupports(jid: String): Boolean {
        val m = manager ?: return false
        return try {
            m.contactSupportsOmemo(JidCreate.bareFrom(jid)).also { supported[jid] = it }
        } catch (e: Exception) {
            Log.w(TAG, "support check failed for $jid", e)
            supported[jid] ?: false
        }
    }

    /** Ни одно устройство собеседника сейчас не может получить зашифрованное сообщение. */
    class NoReachableDevicesException(jid: String) : Exception("no reachable OMEMO devices for $jid")

    /** Устройства, у которых сервер не отдал ключи (обычно остались от переустановки): устройство → до какого времени пропускаем. */
    private val deadDevices = java.util.concurrent.ConcurrentHashMap<OmemoDevice, Long>()

    /**
     * Зашифровать, пропуская «мёртвые» устройства, как делает Conversations. Smack из-за одного такого устройства
     * (собеседника или нашего) отказывается шифровать для всех, и сообщение навсегда остаётся неотправленным.
     */
    private fun encryptSkippingDead(m: OmemoManager, to: Set<BareJid>, text: String): OmemoMessage.Sent {
        val own = m.ownDevice
        val everyone = to + own.jid
        fun skipDead() {
            val store = (SignalOmemoService.getInstance() as SignalOmemoService).omemoStoreBackend
            val now = System.currentTimeMillis()
            for (jid in everyone) {
                val list = store.loadCachedDeviceList(own, jid)
                val dead = list.activeDevices.filter { (deadDevices[OmemoDevice(jid, it)] ?: 0L) > now }.toSet()
                if (dead.isNotEmpty()) store.storeCachedDeviceList(own, jid, OmemoCachedDeviceList(list.activeDevices - dead, list.inactiveDevices + dead))
            }
            // в личном чате должно остаться хоть одно устройство собеседника, иначе прочитать будет некому
            val peer = to.singleOrNull()?.takeIf { it != own.jid } ?: return
            if (store.loadCachedDeviceList(own, peer).activeDevices.isEmpty()) {
                deadDevices.keys.removeIf { it.jid == peer } // в следующий раз спросим ключи снова
                throw NoReachableDevicesException(peer.toString())
            }
        }
        skipDead()
        return try {
            m.encrypt(to, text)
        } catch (e: UndecidedOmemoIdentityException) {
            // доверяем всем (см. initialize), поэтому «неопределённые» здесь - только те, чьих ключей нет
            Log.w(TAG, "no keys for ${e.undecidedDevices.joinToString()}, skipping these devices")
            e.undecidedDevices.forEach { deadDevices[it] = System.currentTimeMillis() + 10 * 60_000L } // потом проверим снова
            skipDead()
            m.encrypt(to, text)
        }
    }

    /** Зашифровать текст и собрать сообщение (в [builder] уже лежат id, тип и прочие расширения, но без body). */
    fun encrypt(jid: String, text: String, builder: MessageBuilder): StanzaMessage {
        val m = manager ?: throw IllegalStateException("OMEMO не готово")
        val to = JidCreate.entityBareFrom(jid)
        return encryptSkippingDead(m, setOf(to), text).buildMessage(builder, to).also { KeyWatch.met(listOf(to.toString())) }
    }

    /** Можно ли шифровать в группе: она закрытая, участники видят адреса друг друга и у всех есть ключи. */
    fun mucSupports(muc: MultiUserChat): Boolean = try {
        manager?.multiUserChatSupportsOmemo(muc) == true
    } catch (e: Exception) {
        Log.w(TAG, "muc support check failed", e)
        false
    }

    /**
     * Зашифровать сообщение в группу - для всех устройств всех участников [members] (настоящие адреса),
     * включая тех, кого сейчас нет в сети (как делает Conversations). Свои устройства Smack добавит сам.
     * Вместе с сообщением возвращает тех, кто его не прочитает: их ключей нет. Если нет ничьих, не шифрует вовсе.
     */
    fun encryptMuc(muc: MultiUserChat, members: Set<String>, text: String, builder: MessageBuilder): Pair<StanzaMessage, Set<String>> {
        val m = manager ?: throw IllegalStateException("OMEMO не готово")
        val to = members.mapNotNull { runCatching { JidCreate.bareFrom(it) }.getOrNull() }.toSet()
        fetchDevices(members, stale = false)
        val sent = if (to.isEmpty()) m.encrypt(muc, text) else encryptSkippingDead(m, to, text)
        // судим по готовому сообщению: для каких устройств в нём правда лежит ключ
        val ids = sent.element.header.keys.map { it.id }.toSet()
        val missed = to.filter { jid -> m.getDevicesOf(jid.asBareJid()).none { it.deviceId in ids } }.map { it.toString() }.toSet()
        if (to.isNotEmpty() && missed.size == to.size) throw NoReachableDevicesException(muc.room.toString())
        KeyWatch.met(to.map { it.toString() } - missed)
        // Smack при шифровании ставит тип «chat» - а в группу нужно «groupchat»,
        // иначе сервер группы отвечает «not-acceptable» (как будто вы не в группе)
        return asGroupchat(sent.buildMessage(builder, muc.room)) to missed
    }

    /** Когда последний раз спрашивали список устройств участника группы. */
    private val askedDevices = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Узнать устройства участников группы. Списки контактов сервер присылает сам, а чужих Smack не запрашивает,
     * и сообщение молча уходило без них. [stale] - обновить и давно известные (в фоне, при открытии группы),
     * иначе только тех, про кого не знаем ничего. Сетевой запрос - только из фонового потока.
     */
    fun fetchDevices(members: Collection<String>, stale: Boolean) {
        val m = manager ?: return
        val end = System.currentTimeMillis() + if (stale) 60_000 else 10_000 // чужой сервер может молчать, отправку надолго не держим
        for (jid in members) {
            val now = System.currentTimeMillis()
            if (now > end || m !== manager) return
            val known = runCatching { m.getDevicesOf(JidCreate.bareFrom(jid)).isNotEmpty() }.getOrDefault(false)
            if (known && !stale) continue
            if (now - (askedDevices[jid] ?: 0L) < if (known) 6 * 3600_000L else 2 * 60_000L) continue
            askedDevices[jid] = now
            runCatching { m.contactSupportsOmemo(JidCreate.bareFrom(jid)) }.onFailure { Log.w(TAG, "device list of $jid unavailable", it) }
        }
    }

    @Suppress("DEPRECATION")
    private fun asGroupchat(msg: StanzaMessage): StanzaMessage {
        msg.type = StanzaMessage.Type.groupchat
        return msg
    }

    /** Расшифровать сообщение из истории (MAM). null - не получилось. Строго по одному: архивы чатов и групп читаются одновременно. */
    @Synchronized
    fun decrypt(sender: String, stanza: Stanza): String? {
        val m = manager ?: return null
        val element: ExtensionElement = stanza.getExtension("encrypted", NS) ?: return null
        val omemo = element as? OmemoElement ?: return null
        return try {
            m.decrypt(JidCreate.bareFrom(sender), omemo).body
        } catch (e: Exception) {
            Log.w(TAG, "decrypt failed", e)
            null
        }
    }

    /** Ключи OMEMO из резервной копии Conversations (строки таблиц prekeys, signed_prekeys, sessions, identities). */
    class ImportedKeys(
        val deviceId: Int,
        val identityKeyPair: String,
        val preKeys: List<Pair<Int, String>>,
        val signedPreKeys: List<Pair<Int, String>>,
        /** (jid собеседника, его устройство, сессия) */
        val sessions: List<Triple<String, Int, String>>,
    )

    /**
     * Перенести ключи Conversations: Yarthorn станет тем же устройством OMEMO, собеседникам не нужно
     * заново доверять, а сообщения, зашифрованные для этого устройства, расшифруются.
     * Вызывать до входа (OMEMO ещё не запущено). Возвращает число перенесённых сессий или -1 при ошибке.
     */
    fun importConversationsKeys(jid: String, keys: ImportedKeys): Int {
        if (!serviceReady) return -1
        return try {
            val store = (SignalOmemoService.getInstance() as SignalOmemoService).omemoStoreBackend
            val user = JidCreate.bareFrom(jid)
            val me = OmemoDevice(user, keys.deviceId)
            // старое устройство Yarthorn на этом телефоне (если было) - убираем, чтобы не было двух
            runCatching {
                store.localDeviceIdsOf(user).filter { it != keys.deviceId }.forEach { store.purgeOwnDeviceKeys(OmemoDevice(user, it)) }
            }
            store.storeOmemoIdentityKeyPair(me, org.whispersystems.libsignal.IdentityKeyPair(b64(keys.identityKeyPair)))
            keys.preKeys.forEach { (id, k) ->
                runCatching { store.storeOmemoPreKey(me, id, org.whispersystems.libsignal.state.PreKeyRecord(b64(k))) }
            }
            keys.signedPreKeys.forEach { (id, k) ->
                runCatching { store.storeOmemoSignedPreKey(me, id, org.whispersystems.libsignal.state.SignedPreKeyRecord(b64(k))) }
            }
            runCatching { store.setDateOfLastSignedPreKeyRenewal(me, java.util.Date()) }
            var n = 0
            keys.sessions.forEach { (contact, device, k) ->
                runCatching {
                    val other = OmemoDevice(JidCreate.bareFrom(contact), device)
                    val session = org.whispersystems.libsignal.state.SessionRecord(b64(k))
                    store.storeRawSession(me, other, session)
                    // ключ собеседника берём из самой сессии - так он точно соответствует устройству
                    session.sessionState.remoteIdentityKey?.let { store.storeOmemoIdentityKey(me, other, it) }
                    n++
                }.onFailure { Log.w(TAG, "session import failed for $contact/$device", it) }
            }
            Log.i(TAG, "imported OMEMO device ${keys.deviceId}: ${keys.preKeys.size} prekeys, $n sessions")
            n
        } catch (e: Exception) {
            Log.w(TAG, "OMEMO import failed", e)
            -1
        }
    }

    /** Сессия с устройством собеседника: всё в base64, отпечаток - hex. */
    class ExportedSession(val jid: String, val device: Int, val session: String, val identityKey: String, val fingerprint: String)

    class ExportedKeys(
        val deviceId: Int,
        val identityKeyPair: String,
        val ownFingerprint: String,
        val preKeys: List<Pair<Int, String>>,
        val signedPreKeys: List<Pair<Int, String>>,
        val sessions: List<ExportedSession>,
    )

    /**
     * Наши ключи для переноса в Conversations (обратное к [importConversationsKeys]).
     * [contacts] - с кем могли быть сессии; остальных находим по папкам хранилища. null - ключей нет.
     */
    fun exportConversationsKeys(context: Context, jid: String, contacts: Set<String>): ExportedKeys? {
        if (!serviceReady) return null
        val store = (SignalOmemoService.getInstance() as SignalOmemoService).omemoStoreBackend
        val user = JidCreate.bareFrom(jid)
        val deviceId = manager?.deviceId ?: store.localDeviceIdsOf(user).lastOrNull() ?: return null
        val me = OmemoDevice(user, deviceId)
        val pair = store.loadOmemoIdentityKeyPair(me) ?: return null
        // имена папок: …/<наш номер устройства>/contacts/<jid>
        val stored = File(context.filesDir, "omemo").walkTopDown()
            .filter { it.isDirectory && it.parentFile?.name == "contacts" && it.parentFile?.parentFile?.name == deviceId.toString() }
            .mapNotNull { f -> runCatching { java.net.URLDecoder.decode(f.name, "UTF-8") }.getOrNull() }
            .toList()
        val sessions = ArrayList<ExportedSession>()
        for (c in (contacts + stored + jid).map { it.lowercase() }.filter { it.contains('@') }.toSet()) {
            runCatching {
                store.loadAllRawSessionsOf(me, JidCreate.bareFrom(c)).forEach { (device, s) ->
                    val identity = s.sessionState.remoteIdentityKey ?: return@forEach
                    sessions.add(ExportedSession(c, device, enc(s.serialize()), enc(identity.serialize()), identity.serialize().toHex()))
                }
            }.onFailure { Log.w(TAG, "session export failed for $c", it) }
        }
        return ExportedKeys(
            deviceId,
            enc(pair.serialize()),
            pair.publicKey.serialize().toHex(),
            store.loadOmemoPreKeys(me).map { (id, k) -> id to enc(k.serialize()) },
            store.loadOmemoSignedPreKeys(me).map { (id, k) -> id to enc(k.serialize()) },
            sessions,
        )
    }

    private fun enc(b: ByteArray): String = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)

    /** Номера наших устройств, чьи ключи лежат на этом устройстве (обычно одно). */
    fun localDevices(jid: String): Set<Int> = runCatching {
        (SignalOmemoService.getInstance() as SignalOmemoService).omemoStoreBackend.localDeviceIdsOf(JidCreate.bareFrom(jid)).toSet()
    }.getOrDefault(emptySet())

    private fun b64(s: String): ByteArray = android.util.Base64.decode(s, android.util.Base64.DEFAULT)

    fun ownFingerprint(): String? = try {
        manager?.ownFingerprint?.toString()?.let(::pretty)
    } catch (e: Exception) {
        null
    }

    fun fingerprints(jid: String): List<String> = try {
        // по одному: устройство без ключей не должно скрывать остальные
        manager?.let { m ->
            m.getDevicesOf(JidCreate.bareFrom(jid)).mapNotNull { d -> runCatching { pretty(m.getFingerprint(d).toString()) }.getOrNull() }
        } ?: emptyList()
    } catch (e: Exception) {
        Log.w(TAG, "fingerprints failed", e)
        emptyList()
    }

    /** «05a1b2c3d4…» → «05a1b2c3 d4e5f6a7 …» - так удобнее сверять глазами. */
    private fun pretty(hex: String): String = hex.lowercase().chunked(8).joinToString(" ")

    // ========================================================= файлы (aesgcm://)

    /** Ссылка на зашифрованный файл: aesgcm://сервер/путь#iv+ключ (hex), так делают Conversations и др. */
    fun isAesgcm(url: String): Boolean = AESGCM.matches(url.trim())

    private val AESGCM = Regex("""^aesgcm://\S+#[0-9a-fA-F]{88,96}$""")

    /** Зашифровать файл для загрузки. Возвращает фрагмент «#…» (iv + ключ). */
    fun encryptFile(src: File, out: File): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        out.parentFile?.mkdirs()
        out.writeBytes(cipher.doFinal(src.readBytes())) // тег GCM дописывается в конец - как ждут клиенты
        return (iv + key).toHex()
    }

    fun toAesgcm(httpsUrl: String, fragment: String): String =
        "aesgcm" + httpsUrl.removePrefix("https") + "#" + fragment

    /** aesgcm://… → (https://…, расшифрованные байты) */
    fun httpsOf(aesgcmUrl: String): String = "https" + aesgcmUrl.substringBefore('#').removePrefix("aesgcm")

    fun decryptFile(data: ByteArray, aesgcmUrl: String): ByteArray {
        val fragment = aesgcmUrl.substringAfter('#').fromHex()
        val ivLen = if (fragment.size == 48) 16 else 12
        val iv = fragment.copyOfRange(0, ivLen)
        val key = fragment.copyOfRange(ivLen, ivLen + 32)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return cipher.doFinal(data)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
