package com.yarthorn.desktop

import com.yarthorn.messenger.ui.i18n.t
import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.yarthorn.messenger.calls.JINGLE_NS
import com.yarthorn.messenger.calls.JMI_NS
import com.yarthorn.messenger.calls.RawJingleIq
import com.yarthorn.messenger.calls.RawJingleProvider
import com.yarthorn.messenger.data.Archive
import com.yarthorn.messenger.data.Blocked
import com.yarthorn.messenger.data.PIN
import com.yarthorn.messenger.data.SILENT_NS
import com.yarthorn.messenger.data.UNPIN
import com.yarthorn.messenger.data.canPin
import com.yarthorn.messenger.data.isPinCommand
import com.yarthorn.messenger.data.isPinNote
import com.yarthorn.messenger.data.notAllowedPin
import com.yarthorn.messenger.data.pinNoteText
import com.yarthorn.messenger.data.KeyWatch
import com.yarthorn.messenger.data.AppSettings
import com.yarthorn.messenger.data.Attachment
import com.yarthorn.messenger.data.Chat
import com.yarthorn.messenger.data.Contact
import com.yarthorn.messenger.data.GroupMember
import com.yarthorn.messenger.data.Message
import com.yarthorn.messenger.data.MessageStatus
import com.yarthorn.messenger.data.Omemo
import com.yarthorn.messenger.data.PubSubIq
import com.yarthorn.messenger.data.SearchHit
import com.yarthorn.messenger.data.Updates
import com.yarthorn.messenger.data.VCardIq
import com.yarthorn.messenger.data.db.AppDatabase
import com.yarthorn.messenger.data.db.ChatEntity
import com.yarthorn.messenger.data.db.MessageEntity
import com.yarthorn.messenger.data.DirectTls
import com.yarthorn.messenger.data.tellClientState
import com.yarthorn.messenger.ui.chat.isMeCommand
import com.yarthorn.messenger.ui.chat.meText
import com.yarthorn.messenger.data.decodeReactions
import com.yarthorn.messenger.data.encodeReactions
import com.yarthorn.messenger.data.xmlEscape
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jivesoftware.smack.ConnectionListener
import org.jivesoftware.smack.SmackException
import org.jivesoftware.smack.XMPPConnection
import org.jivesoftware.smack.XMPPException
import org.jivesoftware.smack.chat2.ChatManager
import org.jivesoftware.smack.filter.StanzaExtensionFilter
import org.jivesoftware.smack.iqrequest.AbstractIqRequestHandler
import org.jivesoftware.smack.iqrequest.IQRequestHandler
import org.jivesoftware.smack.packet.ExtensionElement
import org.jivesoftware.smack.packet.IQ
import org.jivesoftware.smack.packet.MessageBuilder
import org.jivesoftware.smack.packet.Presence
import org.jivesoftware.smack.packet.StandardExtensionElement
import org.jivesoftware.smack.packet.Stanza
import org.jivesoftware.smack.packet.StanzaBuilder
import org.jivesoftware.smack.packet.StanzaError
import org.jivesoftware.smack.provider.ProviderManager
import org.jivesoftware.smack.roster.Roster
import org.jivesoftware.smack.roster.RosterListener
import org.jivesoftware.smack.roster.SubscribeListener
import org.jivesoftware.smack.sasl.SASLErrorException
import org.jivesoftware.smack.tcp.XMPPTCPConnection
import org.jivesoftware.smack.tcp.XMPPTCPConnectionConfiguration
import org.jivesoftware.smackx.carbons.CarbonManager
import org.jivesoftware.smackx.carbons.packet.CarbonExtension
import org.jivesoftware.smackx.chat_markers.element.ChatMarkersElements
import org.jivesoftware.smackx.delay.packet.DelayInformation
import org.jivesoftware.smackx.disco.ServiceDiscoveryManager
import org.jivesoftware.smackx.httpfileupload.HttpFileUploadManager
import org.jivesoftware.smackx.mam.MamManager
import org.jivesoftware.smackx.muc.MultiUserChat
import org.jivesoftware.smackx.muc.MultiUserChatManager
import org.jivesoftware.smackx.muc.UserStatusListener
import org.jivesoftware.smackx.ping.PingManager
import org.jivesoftware.smackx.receipts.DeliveryReceiptManager
import org.jxmpp.jid.Jid
import org.jxmpp.jid.impl.JidCreate
import org.jxmpp.jid.parts.Resourcepart
import org.jxmpp.stringprep.XmppStringprepException
import java.io.File
import java.io.IOException
import java.net.URLConnection
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Collections
import java.util.Date
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.swing.SwingUtilities
import org.jivesoftware.smack.packet.Message as StanzaMessage

enum class ConnState { LOGGED_OUT, CONNECTING, ONLINE, OFFLINE }

/**
 * Связь и история десктопа. Поведение - как в Android-версии (data/XmppClient.kt), решения оттуда же:
 * переподключает только [checkConnection], ресурс постоянный, история догружается от «метки живой связи».
 *
 * Состояние для Compose меняем только в главном потоке ([onMain]), базу и сеть - в [io].
 */
object Xmpp {
    private const val TAG = "Xmpp"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MARKERS_NS = "urn:xmpp:chat-markers:0"
    private const val REPLY_NS = "urn:xmpp:reply:0"
    private const val CORRECT_NS = "urn:xmpp:message-correct:0"
    private const val RETRACT_NS = "urn:xmpp:message-retract:1"
    private const val RETRACT_OLD_NS = "urn:xmpp:message-retract:0"
    private const val FASTEN_NS = "urn:xmpp:fasten:0"
    private const val FALLBACK_NS = "urn:xmpp:fallback:0"
    private const val HINTS_NS = "urn:xmpp:hints"
    private const val OOB_NS = "jabber:x:oob"
    private const val AVATAR_DATA_NS = "urn:xmpp:avatar:data"
    private const val AVATAR_META_NS = "urn:xmpp:avatar:metadata"
    private const val PUBSUB_EVENT_NS = "http://jabber.org/protocol/pubsub#event"
    private const val CHATSTATES_NS = "http://jabber.org/protocol/chatstates"
    private const val REACTIONS_NS = "urn:xmpp:reactions:0"
    private const val BOOKMARKS_NS = "urn:xmpp:bookmarks:1"
    private const val CONFERENCE_NS = "jabber:x:conference"
    private const val NICK_NS = "http://jabber.org/protocol/nick"
    private const val AVATAR_SIZE = 256
    const val SAVED_NAME = "Избранное"
    const val UNDECRYPTED = "🔒 Не удалось расшифровать сообщение"
    /** Сообщения, отправленные до того, как этот компьютер стал устройством OMEMO, расшифровать нельзя в принципе. */
    const val BEFORE_DEVICE = "🔒 Зашифровано до входа с этого компьютера"

    private val io = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.e(TAG, "background task failed", e) },
    )
    private val storeLock = Mutex()
    private val idGen = AtomicLong(System.currentTimeMillis() * 1000)
    private val db by lazy { AppDatabase.create(AppDirs.file("yarthorn.db")) }

    @Volatile private var connection: XMPPTCPConnection? = null
    @Volatile private var stopped = true
    private var connectJob: Job? = null

    var state by mutableStateOf(ConnState.LOGGED_OUT)
        private set
    var lastError by mutableStateOf<String?>(null)
    var myJid by mutableStateOf("")
        private set
    var hasAccount by mutableStateOf(false)
        private set
    var myAvatar by mutableStateOf<String?>(null)
        private set

    val chats: SnapshotStateList<Chat> = mutableStateListOf()
    private val messages = HashMap<String, SnapshotStateList<Message>>()
    val typing = mutableStateMapOf<String, Boolean>()
    private val typingExpiry = HashMap<String, Job>()
    private val lastComposingSent = HashMap<String, Long>()
    private val displayedSent = HashMap<String, String>()

    /** «группа/имя» → адрес: у вышедшего из сети сервер имени уже не называет, а фото рядом с сообщением нужно. */
    val nickOwners = mutableStateMapOf<String, String>()

    /** Открытый чат; окно на экране и активно - тогда входящие сразу прочитаны. */
    var openChat by mutableStateOf<String?>(null)
        private set
    /** Окно в фокусе. */
    var focused by mutableStateOf(false)
        private set
    fun updateFocused(v: Boolean) { focused = v; updateActive() }
    /** Под блокировкой чат не виден, значит и «прочитано» не отправляем. */
    /** Окно открыто или идёт звонок. Свёрнуто либо в трее - сервер придерживает мелочи (XEP-0352). */
    private var clientActive = true

    fun updateClientState(active: Boolean) {
        clientActive = active
        val conn = connection ?: return
        io.launch { tellClientState(conn, active) }
    }

    fun updateActive() { windowActive = focused && !Lock.on && chatShown }

    /** Открыта вкладка с чатами. На других вкладках переписки не видно, и читать её рано. */
    var chatShown = true
        set(v) { field = v; updateActive() }

    var windowActive = false
        private set(value) {
            field = value
            if (value) {
                openChat?.let(::markRead)
                wakeConnection("window active")
            }
        }

    /** Показать уведомление. Задаёт окно. */
    @Volatile var onNotify: ((title: String, text: String, chatId: String, silent: Boolean) -> Unit)? = null

    /** Имя, под которым вас видят в группах и контактах. */
    var myName by mutableStateOf(AppSettings.get("myName").orEmpty())
        private set

    /** Короткое сообщение внизу окна. */
    var toast by mutableStateOf<String?>(null)

    private val chatOrder = compareByDescending<Chat> { it.pinned }
        .thenByDescending { it.sortKey }
        .thenBy { it.contact.name.lowercase() }

    // ================================================================ запуск

    fun init() {
        // Smack: ответ-ошибка группы на OMEMO-сообщение роняет его поток (NPE) - только записываем в журнал
        Thread.setDefaultUncaughtExceptionHandler { t, e -> Log.e(TAG, "thread ${t.name} failed", e) }
        // в конец списка: всё, что умеет стандартная Java, делает она; BouncyCastle нужен только для OMEMO в Smack
        java.security.Security.addProvider(org.bouncycastle.jce.provider.BouncyCastleProvider())
        Omemo.setupService(Context(AppDirs.home))
        KeyWatch.init(AppSettings::get, AppSettings::put)
        Blocked.init(AppSettings::get, AppSettings::put)
        ProviderManager.addIQProvider("jingle", JINGLE_NS, RawJingleProvider())
        CallManager.init { connection }
        AppDirs.file("tmp").deleteRecursively()
        val savedJid = Account.jid
        if (savedJid != null) {
            myJid = savedJid
            hasAccount = true
            state = ConnState.CONNECTING
        }
        myAvatar = AppSettings.get("myAvatar")?.takeIf { File(it).exists() }
        io.launch {
            val restored = loadChatsFromDb()
            onMain {
                chats.addAll(restored)
            }
            if (savedJid == null) return@launch
            val password = Account.load()?.password
            onMain {
                when {
                    !hasAccount || myJid != savedJid -> Unit // пока ждали хранилище, вышли из аккаунта
                    password != null -> start(savedJid, password, firstLogin = false)
                    else -> { // хранилище паролей Linux не открыли - показываем вход, переписка на месте
                        hasAccount = false
                        state = ConnState.LOGGED_OUT
                        lastError = t("Хранилище паролей системы не открылось. Введите пароль ещё раз.")
                    }
                }
            }
        }
        watchSleep()
        Updates.init(VERSION, "yarthorn/desktop", AppSettings::get, AppSettings::put) { onMain(it) }
        io.launch {
            while (true) { // программа может работать неделями
                delay(20_000)
                onMain { if (hasAccount) Updates.checkDaily() }
                delay(3_600_000)
            }
        }
    }

    /** Что забрать из Gajim при входе. */
    class GajimTransfer(val source: GajimImport.Source, val history: Boolean, val keys: Boolean)

    @Volatile private var transfer: GajimTransfer? = null

    /** Итог переноса при входе - показать один раз. */
    var transferResult by mutableStateOf<String?>(null)

    fun login(jid: String, password: String, from: GajimTransfer? = null) {
        lastError = null
        transfer = from
        start(jid.trim(), password, firstLogin = true)
    }

    fun cancelLogin() {
        connectJob?.cancel()
        stopped = true
        state = ConnState.LOGGED_OUT
    }

    /** Выйти и стереть переписку с компьютера. Ключи OMEMO оставляем: при повторном входе будет то же устройство. */
    fun logout() {
        CallManager.hangup()
        Player.stop()
        stopped = true
        connectJob?.cancel()
        val conn = connection
        connection = null
        io.launch {
            runCatching { conn?.disconnect() }
            db.messages().clear()
            db.chats().clear()
            AppDirs.file("attachments").deleteRecursively()
        }
        Account.clear()
        Lock.clear()
        AppSettings.put("myName", null)
        myName = ""
        AppSettings.put("syncMark", null)
        AppSettings.forgetAccount()
        AppSettings.put("blocked", null)
        AppSettings.put("blockedLater", null)
        Blocked.reset()
        rosterJids = emptySet()
        waitingKeys.clear()
        unreachable.clear()
        askedForKeys.clear()
        AppSettings.put("myAvatar", null)
        chats.clear()
        messages.clear()
        typing.clear()
        groupIds.clear()
        groupNicks.clear()
        groupAffiliates.clear()
        groupMembers.clear()
        synchronized(displayedSent) { displayedSent.clear() }
        Omemo.reset()
        openChat = null
        myJid = ""
        myAvatar = null
        lastError = null
        hasAccount = false
        state = ConnState.LOGGED_OUT
    }

    /** Закрытие программы: вежливо выходим, чтобы сервер сразу показал «не в сети». */
    fun shutdown() {
        stopped = true
        val conn = connection ?: return
        connection = null
        val t = Thread { runCatching { conn.disconnect() } }
        t.isDaemon = true
        t.start()
        t.join(3_000)
    }

    private fun start(jid: String, password: String, firstLogin: Boolean) {
        connectJob?.cancel()
        stopped = false
        state = ConnState.CONNECTING
        connectJob = io.launch {
            var backoff = 3_000L
            while (true) {
                try {
                    connect(jid, password) { isActive }
                    if (firstLogin && !Account.save(connection!!.user.asBareJid().toString(), password)) {
                        onMain { showToast(t("В системе нет хранилища паролей, поэтому пароль сохранён в файле без шифрования")) }
                    }
                    return@launch
                } catch (e: Exception) {
                    if (!isActive) return@launch // начали новый вход
                    if (stopped) return@launch
                    Log.w(TAG, "connect failed", e)
                    if (firstLogin || e is SASLErrorException || e is XmppStringprepException) {
                        onMain {
                            lastError = humanize(e)
                            hasAccount = false
                            stopped = true
                            state = ConnState.LOGGED_OUT
                        }
                        return@launch
                    }
                    onMain { if (!stopped) state = ConnState.OFFLINE }
                    pauseBeforeRetry(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000L)
                    onMain { if (!stopped) state = ConnState.CONNECTING }
                }
            }
        }
    }

    /** Постоянное имя устройства: с ним сервер заменяет старую сессию новой, а не копит «призраков». */
    private fun deviceResource(): String {
        val id = AppSettings.get("resource") ?: UUID.randomUUID().toString().take(6).also { AppSettings.put("resource", it) }
        return "Yarthorn-PC-$id"
    }

    private fun connect(jid: String, password: String, wanted: () -> Boolean) {
        DirectTls.install()
        val sockets = DirectTls.Sockets(JidCreate.bareFrom(jid).domain.toString())
        val config = XMPPTCPConnectionConfiguration.builder()
            .setXmppAddressAndPassword(jid, password)
            .setResource(deviceResource())
            .setSendPresence(true)
            .setSocketFactory(sockets)
            .build()
        val conn = DirectTls.Connection(config, sockets)
        conn.setUseStreamManagement(true)
        conn.setUseStreamManagementResumption(true)
        conn.replyTimeout = 15_000
        setupCarbons(conn)

        val roster = Roster.getInstanceFor(conn)
        roster.subscriptionMode = Roster.SubscriptionMode.manual
        roster.addSubscribeListener { from, _ -> onSubscribe(from.asBareJid().toString()) }
        Blocked.listen(conn) { jid -> onMain { if (chat(jid)?.request == true) declineRequest(jid) } }
        roster.addRosterListener(object : RosterListener {
            override fun entriesAdded(addresses: Collection<Jid>) = publishRoster(roster)
            override fun entriesUpdated(addresses: Collection<Jid>) {
                publishRoster(roster)
                // подписку подтвердили - ключи собеседника стали видны, досылаем то, что ждало
                if (connection === conn) io.launch {
                    delay(1_500)
                    flushPending(conn)
                }
            }
            override fun entriesDeleted(addresses: Collection<Jid>) = publishRoster(roster)
            override fun presenceChanged(presence: Presence) {
                val bare = presence.from.asBareJid()
                val online = roster.getPresence(bare).isAvailable
                onMain {
                    if (!online && chat(bare.toString())?.contact?.online == true) lastSeen[bare.toString()] = System.currentTimeMillis()
                    setOnline(bare.toString(), online)
                }
            }
        })

        ChatManager.getInstanceFor(conn).addIncomingListener { from, message, _ ->
            val ts = arrivals.of(message)
            if (from.toString() in Blocked) return@addIncomingListener
            if (Omemo.hasOmemo(message)) {
                // зашифрованные отдаёт Omemo; если он ещё не готов - сообщение догрузится из архива (syncArchive после запуска)
                return@addIncomingListener
            }
            if (isGroup(from.toString())) return@addIncomingListener
            io.launch { handleChatMessage(from.toString(), message, outgoing = from.toString() == myJid, ts = ts, fallbackId = null) }
        }
        conn.addAsyncStanzaListener({}, { arrivals.note(it); false })
        conn.addAsyncStanzaListener({ handleChatState(it) }, StanzaExtensionFilter(CHATSTATES_NS))
        conn.addAsyncStanzaListener({ handleReactions(it, conn) }, StanzaExtensionFilter("reactions", REACTIONS_NS))
        conn.addAsyncStanzaListener({ handleDisplayed(it, conn) }, StanzaExtensionFilter("displayed", MARKERS_NS))
        conn.addAsyncStanzaListener({ handlePepEvent(it, conn) }, StanzaExtensionFilter("event", PUBSUB_EVENT_NS))
        ServiceDiscoveryManager.getInstanceFor(conn).apply {
            addFeature(MARKERS_NS)
            CallManager.FEATURES.forEach(::addFeature)
            addFeature("$AVATAR_META_NS+notify")
            addFeature("$BOOKMARKS_NS+notify") // группы с других своих устройств
        }
        DeliveryReceiptManager.getInstanceFor(conn).apply {
            autoReceiptMode = DeliveryReceiptManager.AutoReceiptMode.ifIsSubscribed // незнакомым не выдаём, что мы здесь
            autoAddDeliveryReceiptRequests()
            addReceiptReceivedListener { from, _, receiptId, _ ->
                io.launch { markDelivered(from.asBareJid().toString(), receiptId) }
            }
        }
        setupGroups(conn)
        // звонки: договариваемся сообщениями (JMI), соединяемся запросами Jingle
        conn.addAsyncStanzaListener({ CallManager.onJmi(it) }, { it is StanzaMessage && it.toXML().toString().contains(JMI_NS) })
        conn.registerIQRequestHandler(object : AbstractIqRequestHandler("jingle", JINGLE_NS, IQ.Type.set, IQRequestHandler.Mode.async) {
            override fun handleIQRequest(iq: IQ): IQ {
                (iq as? RawJingleIq)?.let { CallManager.onJingle(it.xml, iq.from.toString()) }
                return IQ.createResultIQ(iq)
            }
        })

        conn.addConnectionListener(object : ConnectionListener {
            override fun authenticated(c: XMPPConnection, resumed: Boolean) {
                if (connection !== conn) return // первый вход - ниже, здесь только переподключения
                onMain { if (!stopped) state = ConnState.ONLINE }
                io.launch {
                    tellClientState(conn, clientActive)
                    if (!resumed) {
                        synced = false
                        staleRooms.addAll(groupIds)
                        enableCarbons(conn)
                        Blocked.sync(conn)
                    }
                    syncArchive(conn) // если уже догружено - ничего не делает
                    flushPending(conn)
                    startGroups(conn)
                }
            }

            override fun connectionClosedOnError(e: Exception) {
                Log.w(TAG, "connection closed on error: ${e.message}")
                if (connection !== conn) return
                onMain { if (!stopped) state = ConnState.OFFLINE }
                checkConnection("closed on error")
            }

            override fun connectionClosed() {
                if (connection === conn) checkConnection("closed by server")
            }
        })

        synced = false
        try {
            conn.connect().login()
        } catch (e: Exception) {
            runCatching { conn.disconnect() }
            throw e
        }
        // пока входили, начали новый вход: две связи с одними ключами OMEMO крадут друг у друга сообщения
        if (!wanted()) {
            runCatching { conn.disconnect() }
            throw kotlinx.coroutines.CancellationException("replaced")
        }
        if (stopped) {
            runCatching { conn.disconnect() }
            throw IOException("cancelled")
        }
        PingManager.getInstanceFor(conn).apply {
            pingInterval = 60
            registerPingFailedListener { checkConnection("ping failed") }
        }
        val me = conn.user.asBareJid().toString()
        connection = conn
        onMain {
            myJid = me
            hasAccount = true
            state = ConnState.ONLINE
        }
        io.launch { tellClientState(conn, clientActive); enableCarbons(conn) }
        if (!roster.isLoaded) runCatching { roster.reloadAndWait() }.onFailure { Log.w(TAG, "roster load failed", it) }
        publishRoster(roster)
        io.launch {
            // ключи - строго до запуска OMEMO: он возьмёт готовое устройство вместо создания нового
            val moving = transfer
            transfer = null
            val copy = restored
            restored = null
            onMain { copyReady = false }
            val mine = copy?.takeIf { it.jid.equals(me, ignoreCase = true) }
            val keysNote = moving?.takeIf { it.keys }?.let { takeGajimKeys(conn, it.source, me) } ?: mine?.let { takeCopyKeys(conn, it, me) }
            if (copy != null) AppDirs.file("tmp/restore").deleteRecursively()
            loadBookmarks(conn)
            Omemo.initialize(
                conn,
                onMucMessage = { room, stanza, body ->
                    val msg = stanza as? StanzaMessage
                    if (msg != null && isGroup(room)) onGroupMessage(room, mucOf(conn, room), msg, decrypted = body)
                },
                onCarbon = { sent, copy, body -> onCarbon(conn, sent, copy, body) },
            ) { stanza, body ->
                val msg = stanza as? StanzaMessage ?: return@initialize
                val from = msg.from?.asBareJid()?.toString() ?: return@initialize
                val ts = arrivals.of(msg)
                // от самого себя - это «Избранное» с другого своего устройства
                io.launch { handleChatMessage(from, msg, outgoing = from == me, ts = ts, fallbackId = null, decrypted = body) }
            }
            omemoTried = true
            Blocked.sync(conn)
            if (Omemo.ready && AppSettings.get("omemoSince") == null) {
                AppSettings.put("omemoSince", System.currentTimeMillis().toString())
            }
            // история - до загрузки архива: тексты, которые здесь не расшифровать, уже будут на месте
            val historyNote = moving?.takeIf { it.history }?.let { takeGajimHistory(it.source, me) } ?: mine?.let { t("Восстановлено сообщений: %s", storePhone(it, settings = true)) + "." }
            listOfNotNull(historyNote, keysNote).takeIf { it.isNotEmpty() }?.let { n -> onMain { transferResult = n.joinToString("\n\n") } }
            // в группы входим после запуска OMEMO, иначе их зашифрованная история пришла бы раньше ключей
            io.launch { joinGroups(conn) }
            syncArchive(conn)
            flushPending(conn)
        }
    }

    /** Сделать этот компьютер тем же устройством OMEMO, каким был Gajim. Возвращает пояснение для пользователя. */
    private fun takeGajimKeys(conn: XMPPTCPConnection, source: GajimImport.Source, me: String): String {
        val fail = t("Ключи OMEMO перенести не удалось, компьютер стал новым устройством.")
        return try {
            val keys = source.keys(me)?.let { GajimImport.readKeys(it) } ?: return t("Ключей OMEMO для %s в Gajim нет, компьютер стал новым устройством.", me)
            val old = Omemo.localDevices(me) - keys.deviceId
            if (Omemo.importConversationsKeys(me, keys) < 0) return fail
            if (old.isNotEmpty()) retireDevices(conn, old)
            t("Ключи OMEMO перенесены. Больше не запускайте Gajim с этим аккаунтом: одни ключи в двух программах ломают шифрование.")
        } catch (e: Exception) {
            Log.w(TAG, "gajim keys import failed", e)
            fail
        }
    }

    // ------------------------------------------------ вход из копии .xgb

    /** Прочитанная копия ждёт входа; если пароль аккаунта с тех пор сменился, его можно ввести вручную, и копия не пропадёт. */
    @Volatile private var restored: PhoneBackup.Data? = null
    @Volatile private var restoredWantsKeys = false
    /** Копия прочитана и ждёт входа. */
    var copyReady by mutableStateOf(false)
        private set

    /** На экране входа: прочитать копию и войти в её аккаунт. [keys] - стать тем же устройством OMEMO. */
    fun restoreCopy(file: File, password: String, keys: Boolean) {
        lastError = null
        transfer = null
        restored = null
        restoredWantsKeys = keys
        copyReady = false
        stopped = false
        connectJob?.cancel()
        state = ConnState.CONNECTING
        connectJob = io.launch {
            val to = AppDirs.file("tmp/restore")
            val error = try {
                to.deleteRecursively()
                to.mkdirs()
                val r = PhoneBackup.read(file, password, null, AppDirs.file("attachments"), AppDirs.file("stickers"), to.takeIf { keys })
                onMain {
                    if (stopped) return@onMain
                    Stickers.reload()
                    restored = r
                    copyReady = true
                    if (r.name.isNotBlank() && myName.isEmpty()) { myName = r.name; AppSettings.put("myName", r.name) }
                    if (r.password.isEmpty()) { state = ConnState.LOGGED_OUT; lastError = t("Копия прочитана. Введите пароль аккаунта и нажмите «Войти».") }
                    else start(r.jid, r.password, firstLogin = true)
                }
                return@launch
            } catch (e: PhoneBackup.BackupException) {
                e.message!!
            } catch (e: OutOfMemoryError) {
                t("Копия слишком большая. Сделайте копию без файлов.")
            } catch (e: Exception) {
                Log.w(TAG, "restore failed", e)
                t("Не удалось прочитать копию: %s", e.message ?: e.javaClass.simpleName)
            }
            to.deleteRecursively()
            onMain { if (!stopped) { stopped = true; state = ConnState.LOGGED_OUT; lastError = error } }
        }
    }

    /** Ключи из копии вместо своих. Вызывать до запуска OMEMO. null - ключи не просили. */
    private fun takeCopyKeys(conn: XMPPTCPConnection, copy: PhoneBackup.Data, me: String): String? {
        if (!restoredWantsKeys) return null
        val dir = copy.keys?.takeIf { d -> d.listFiles().orEmpty().any { File(it, "identityKeyPair").isFile } }
            ?: return t("Ключей OMEMO в копии нет, компьютер стал новым устройством.")
        return try {
            val old = Omemo.localDevices(me)
            val store = (org.jivesoftware.smackx.omemo.signal.SignalOmemoService.getInstance() as org.jivesoftware.smackx.omemo.signal.SignalOmemoService).omemoStoreBackend
            old.forEach { store.purgeOwnDeviceKeys(org.jivesoftware.smackx.omemo.internal.OmemoDevice(JidCreate.bareFrom(me), it)) }
            val target = AppDirs.file(KEYS_PATH + dir.name)
            target.deleteRecursively()
            dir.copyRecursively(target, overwrite = true)
            val now = Omemo.localDevices(me)
            (old - now).takeIf { it.isNotEmpty() }?.let { retireDevices(conn, it) }
            t("Ключи OMEMO восстановлены. Больше не входите в этот аккаунт на устройстве, где сделана копия: одни ключи на двух устройствах ломают шифрование.")
        } catch (e: Exception) {
            Log.w(TAG, "copy keys failed", e)
            t("Ключи OMEMO перенести не удалось, компьютер стал новым устройством.")
        }
    }

    // ------------------------------------------------ сохранить копию и чат

    /** Идёт сохранение: что показать в окошке; null - не идёт. */
    var exporting by mutableStateOf<String?>(null)
        private set
    private var exportJob: Job? = null

    fun cancelExport() { exportJob?.cancel() }

    private fun export(first: String, onDone: (String) -> Unit, work: suspend () -> String) {
        if (exporting != null) return
        exporting = first
        exportJob = io.launch {
            val text = try {
                work()
            } catch (e: kotlinx.coroutines.CancellationException) {
                t("Сохранение отменено.")
            } catch (e: Exception) {
                Log.w(TAG, "export failed", e)
                t("Не удалось сохранить: %s", e.message ?: e.javaClass.simpleName)
            }
            onMain { exporting = null; onDone(text) }
        }
    }

    fun exportCopy(target: File, password: String, withFiles: Boolean, withKeys: Boolean, onDone: (String) -> Unit) {
        val account = Account.load() ?: return onDone(t("Не удалось сохранить: %s", t("Сначала войдите в аккаунт")))
        val name = myName
        val avatar = myAvatar?.let(::File)
        export(t("Сохраняю копию…"), onDone) {
            BackupWriter.write(target, password, account, name, avatar, withFiles, withKeys, db)
            t("Копия сохранена: %s", target.path)
        }
    }

    /** Чат в HTML. [withFiles] - вложения рядом; чего нет на диске, пробуем скачать. */
    fun exportChat(chatId: String, target: File, withFiles: Boolean, onDone: (String) -> Unit) {
        val chat = chat(chatId) ?: return
        val title = if (chatId == myJid) t(SAVED_NAME) else chat.contact.name
        export(t("Сохраняю чат…"), onDone) {
            val list = db.messages().forChat(chatId).map { it.toModel() }
            val files = HashMap<Long, String>()
            var missing = 0
            if (withFiles) {
                val dir = HtmlExport.filesDir(target)
                val all = list.filter { it.file != null }
                all.forEachIndexed { i, m ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    onMain { exporting = t("Файлы: %s из %s", i + 1, all.size) }
                    val f = localFile(chatId, m, EXPORT_LIMIT)
                    if (f == null) { missing++; return@forEachIndexed }
                    dir.mkdirs()
                    val name = "${m.id}_" + safeName(m.file!!.name)
                    f.copyTo(File(dir, name), overwrite = true)
                    files[m.id] = name
                }
            }
            HtmlExport.write(target, title, chatId, chat.contact.name, chat.isGroup, list, files)
            t("Чат сохранён: %s", target.path) + if (missing > 0) "\n" + t("Не удалось скачать файлов: %s.", missing) else ""
        }
    }

    private const val EXPORT_LIMIT = 500L * 1024 * 1024

    /** Убрать из списка на сервере наши устройства, ключей которых больше нет: иначе собеседники шифровали бы и для них. */
    private fun retireDevices(conn: XMPPTCPConnection, ids: Set<Int>) {
        val ns = Omemo.NS
        runCatching {
            val xml = conn.createStanzaCollectorAndSend(PubSubIq("<items node='$ns.devicelist'/>", null, IQ.Type.get)).nextResultOrThrow<IQ>().toXML().toString()
            val now = Regex("""<device\b[^>]*\bid=['"](\d+)['"]""").findAll(xml).map { it.groupValues[1].toInt() }.toList()
            if (now.none { it in ids }) return
            val list = (now - ids).joinToString("") { "<device id='$it'/>" }
            conn.createStanzaCollectorAndSend(
                PubSubIq("<publish node='$ns.devicelist'><item id='current'><list xmlns='$ns'>$list</list></item></publish>", null, IQ.Type.set),
            ).nextResultOrThrow<IQ>()
        }.onFailure { Log.w(TAG, "old devices not removed: ${it.message}") }
    }

    private suspend fun takeGajimHistory(source: GajimImport.Source, me: String): String {
        onMain { importing = true }
        return try {
            source.logs?.let { readGajim(it, me) } ?: t("Истории в Gajim нет.")
        } finally {
            onMain { importing = false }
        }
    }

    /** Запуск OMEMO уже пробовали (удачно или нет): до этого сообщения ждут, а не уходят открытым текстом. */
    @Volatile private var omemoTried = false

    // ============================================================ чаты и контакты

    fun chat(id: String): Chat? = chats.firstOrNull { it.id == id }

    fun messages(chatId: String): SnapshotStateList<Message> = messages.getOrPut(chatId) {
        val list = mutableStateListOf<Message>()
        io.launch {
            val fromDb = db.messages().forChat(chatId).map { it.toModel() }
            onMain {
                val merged = (fromDb + list).distinctBy { it.id }.sortedBy { it.timestamp }
                list.clear()
                list.addAll(merged)
            }
        }
        list
    }

    fun open(chatId: String?) {
        openChat = chatId
        if (chatId == null) return
        markRead(chatId)
        requestLastSeen(chatId)
        io.launch {
            if (!Omemo.ready || chat(chatId)?.request == true) return@launch
            if (!isGroup(chatId)) {
                if (Omemo.contactSupports(chatId) && waitingKeys[chatId] == true) connection?.let { flushPending(it, only = chatId) }
                return@launch
            }
            val conn = connection?.takeIf { groupJoined(it, chatId) } ?: return@launch
            runCatching { Omemo.mucSupports(mucOf(conn, chatId)) }.onSuccess { r -> onMain { Omemo.supported[chatId] = r } }
        }
    }

    private fun markRead(chatId: String) {
        if (windowActive) markReadNow(chatId)
    }

    /** Прочитано, даже если окно не на виду: ответили прямо из уведомления. */
    fun markReadNow(chatId: String) {
        val i = chats.indexOfFirst { it.id == chatId }
        if (i >= 0 && chats[i].unread > 0) {
            chats[i] = chats[i].copy(unread = 0)
            saveChat(chats[i])
        }
        io.launch { sendDisplayed(chatId) }
    }

    private fun publishRoster(roster: Roster) {
        val contacts = roster.entries.map { e ->
            Contact(
                jid = e.jid.toString(),
                name = e.name?.takeIf { it.isNotBlank() } ?: e.jid.localpartOrNull?.toString() ?: e.jid.toString(),
                online = roster.getPresence(e.jid).isAvailable,
            )
        }
        rosterJids = contacts.map { it.jid }.toSet()
        val whole = roster.isLoaded
        onMain { mergeRoster(contacts, whole) }
    }

    /** [whole] - список полный: кого в нём нет, тот больше не контакт (удалили на другом устройстве). */
    private fun mergeRoster(contacts: List<Contact>, whole: Boolean) {
        if (whole) {
            val here = contacts.map { it.jid }.toSet()
            for (c in chats.filter { it.isContact && !it.isGroup && it.id != myJid && it.id !in here }) {
                if (c.lastMessage.isEmpty() && c.draft.isEmpty()) {
                    chats.removeAll { it.id == c.id }
                    io.launch { chatWrites.withLock { db.chats().delete(c.id) } }
                } else {
                    val k = chats.indexOfFirst { it.id == c.id }
                    chats[k] = c.copy(isContact = false, contact = c.contact.copy(online = false))
                    saveChat(chats[k])
                }
            }
        }
        for (c in contacts) {
            val i = chats.indexOfFirst { it.id == c.jid }
            val updated = if (i >= 0) chats[i].copy(request = false, isContact = true, contact = c.copy(avatar = chats[i].contact.avatar)) else Chat(c.jid, c, "")
            if (i >= 0) chats[i] = updated else chats.add(updated)
            saveChat(updated)
        }
        val sorted = chats.sortedWith(chatOrder)
        chats.clear()
        chats.addAll(sorted)
    }

    private fun setOnline(jid: String, online: Boolean) {
        val i = chats.indexOfFirst { it.id == jid }
        if (i >= 0 && chats[i].contact.online != online) {
            chats[i] = chats[i].copy(contact = chats[i].contact.copy(online = online))
        }
    }

    /** Начать чат по адресу. */
    fun openChatWith(input: String): Result<String> {
        val bare = try {
            JidCreate.entityBareFrom(input.trim().removePrefix("xmpp:").substringBefore('?'))
        } catch (e: Exception) {
            return Result.failure(IllegalArgumentException(t("Некорректный адрес. Пример: friend@jabber.de")))
        }
        val id = bare.toString()
        if (id == myJid) return Result.success(openSaved())
        if (id in Blocked) setBlocked(id, false)
        if (chat(id)?.request == true) { acceptRequest(id); return Result.success(id) }
        if (chat(id) == null) {
            val c = Chat(id, Contact(id, bare.localpart.toString()), "", sortKey = System.currentTimeMillis(), isContact = false)
            chats.add(chats.count { it.pinned }, c)
            saveChat(c)
        }
        val conn = connection
        if (conn != null) io.launch {
            runCatching {
                val roster = Roster.getInstanceFor(conn)
                if (roster.getEntry(bare) == null) roster.createItemAndRequestSubscription(bare, null, null)
            }.onFailure { Log.w(TAG, "add contact failed", it) }
        }
        return Result.success(id)
    }

    fun openSaved(): String {
        val id = myJid
        if (chat(id) == null) {
            val c = Chat(id, Contact(id, SAVED_NAME), "", sortKey = System.currentTimeMillis())
            chats.add(chats.count { it.pinned }, c)
            saveChat(c)
        }
        return id
    }

    fun setChatPinned(id: String, v: Boolean) = updateChat(id) { it.copy(pinned = v) }
    fun setChatArchived(id: String, v: Boolean) = updateChat(id) { it.copy(archived = v, pinned = it.pinned && !v) }
    fun setChatMuted(id: String, v: Boolean) = updateChat(id) { it.copy(muted = v) }
    fun setChatOmemo(id: String, v: Boolean) {
        updateChat(id) { it.copy(omemo = v) }
        AppSettings.setPlainOk(id, false)
        connection?.let { conn -> io.launch { flushPending(conn, groups = isGroup(id)) } }
    }

    fun saveDraft(chatId: String, text: String) {
        val i = chats.indexOfFirst { it.id == chatId }
        if (i < 0 || chats[i].draft == text) return
        chats[i] = chats[i].copy(draft = text)
        saveChat(chats[i])
    }

    private fun updateChat(chatId: String, f: (Chat) -> Chat) {
        val i = chats.indexOfFirst { it.id == chatId }
        if (i < 0) return
        val updated = f(chats[i])
        chats.removeAt(i)
        insertSorted(updated)
        saveChat(updated)
    }

    private fun insertSorted(c: Chat) {
        val pos = chats.indexOfFirst { chatOrder.compare(c, it) <= 0 }
        if (pos < 0) chats.add(c) else chats.add(pos, c)
    }

    // =========================================================== отправка

    fun send(chatId: String, text: String, replyTo: Message? = null, silent: Boolean = false) {
        // набрали «!pin» в ответ на сообщение
        if (replyTo != null && isPinCommand(text)) return pinMessage(chatId, replyTo, text.trim().lowercase() == PIN)
        post(chatId, text, replyTo, silent)
    }

    private fun post(chatId: String, text: String, replyTo: Message?, silent: Boolean) {
        val m = Message(
            id = idGen.incrementAndGet(),
            text = text,
            timestamp = System.currentTimeMillis(),
            outgoing = true,
            status = MessageStatus.SENDING,
            stanzaId = UUID.randomUUID().toString(),
            replyText = replyTo?.preview,
            replyOutgoing = replyTo?.outgoing,
            replyId = replyTo?.stanzaId,
            silent = silent,
        )
        lastComposingSent.remove(chatId)
        showMessage(chatId, m, notify = false)
        // место в очереди занимаем сразу, до переключения потоков, - порядок как набрано
        io.launch(start = CoroutineStart.UNDISPATCHED) {
            queueOf(chatId).withLock {
                storeLock.withLock { db.messages().upsert(m.toEntity(chatId)) }
                connection?.let { transmitNow(it, chatId, m.id, m.stanzaId!!, m.text, m.replyText, replyTo, false) }
            }
        }
    }

    private enum class Crypto { ENCRYPT, PLAIN, WAIT, REFUSE }

    /** Чаты, где сообщения стоят: ключей нет, а писать открыто человек не разрешал. В чате про это плашка. */
    val waitingKeys = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()

    /** Устройства в списке есть, а ключей сервер не отдал ни к одному: чат → до какого времени так считаем. */
    private val unreachable = ConcurrentHashMap<String, Long>()

    /**
     * Как отправлять (правила те же, что на телефоне). Открытым текстом - только если шифрование в чате выключено,
     * человек сам разрешил писать без ключей или это группа, где шифрования никогда не было (открытая).
     */
    private suspend fun cryptoFor(conn: XMPPTCPConnection, chatId: String): Crypto {
        // «Избранное» шифруем всегда: для других своих устройств (телефона)
        if (chatId == myJid) return if (Omemo.ready) Crypto.ENCRYPT else Crypto.WAIT
        if (chat(chatId)?.omemo == false) return Crypto.PLAIN
        if (!omemoTried) return Crypto.WAIT
        val plainOk = AppSettings.plainOk(chatId)
        val dead = (unreachable[chatId] ?: 0L) > System.currentTimeMillis()
        val ok = Omemo.ready && !(dead && plainOk) && if (isGroup(chatId)) {
            runCatching { Omemo.mucSupports(mucOf(conn, chatId)) }.getOrDefault(false).also { r -> onMain { Omemo.supported[chatId] = r } }
        } else {
            Omemo.contactSupports(chatId) || (!plainOk && awaitKeys(conn, chatId))
        }
        return when {
            ok -> Crypto.ENCRYPT
            plainOk -> Crypto.PLAIN
            isGroup(chatId) && db.messages().countEncrypted(chatId) == 0 -> Crypto.PLAIN
            else -> Crypto.REFUSE
        }
    }

    /**
     * Можно ли отправлять сейчас: true - зашифровать, false - открытым текстом, null - сообщение остаётся в очереди.
     * [quiet] - досылаем очередь: не беспокоим человека и не запускаем её ещё раз.
     */
    private suspend fun encryptNow(conn: XMPPTCPConnection, chatId: String, quiet: Boolean): Boolean? {
        val crypto = cryptoFor(conn, chatId)
        if (crypto == Crypto.WAIT) return null
        if (crypto == Crypto.REFUSE) {
            holdForKeys(chatId, quiet)
            return null
        }
        if (waitingKeys.remove(chatId) != null && !quiet) {
            // раньше здесь ждали другие сообщения: отправим всё по порядку вместе с этим
            io.launch { flushPending(conn, groups = isGroup(chatId), only = chatId) }
            return null
        }
        return crypto == Crypto.ENCRYPT
    }

    private val retrying: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Ключи могут появиться и сами по себе: собеседник только что вошёл, сервер не ответил. Пробуем ещё несколько раз. */
    private fun retryLater(chatId: String) {
        if (!retrying.add(chatId)) return
        io.launch {
            try {
                for (pause in listOf(10_000L, 30_000L, 120_000L, 600_000L)) {
                    delay(pause)
                    if (waitingKeys[chatId] != true) break
                    connection?.let { flushPending(it, groups = isGroup(chatId), only = chatId) }
                }
            } finally {
                retrying.remove(chatId)
            }
        }
    }

    private fun holdForKeys(chatId: String, quiet: Boolean) {
        waitingKeys[chatId] = true
        retryLater(chatId)
        if (!quiet && openChat != chatId) showToast(t("Не отправлено: нет ключей шифрования. Откройте чат, чтобы решить, что делать"))
    }

    /** Человек разрешил писать в этот чат без шифрования, пока ключей нет. Появятся - шифрование включится само. */
    fun allowPlain(chatId: String) {
        AppSettings.setPlainOk(chatId, true)
        connection?.let { conn -> io.launch { flushPending(conn, groups = isGroup(chatId), only = chatId) } }
    }

    /** Ключи OMEMO сервер показывает только взаимным контактам. true - подписки не было, запрос отправлен. */
    private val askedForKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Нас добавили первыми, а мы собеседника ещё нет - его ключи нам не видны, и первый ответ ушёл бы открыто.
     * Просим подписку и недолго ждём: программы собеседников обычно подтверждают её сразу. Один раз на чат.
     */
    private suspend fun awaitKeys(conn: XMPPTCPConnection, chatId: String): Boolean {
        if (!Omemo.ready || !askedForKeys.add(chatId) || !ensureSubscribed(conn, chatId)) return false
        repeat(8) {
            delay(500)
            val seen = runCatching { Roster.getInstanceFor(conn).getEntry(JidCreate.bareFrom(chatId))?.canSeeHisPresence() }.getOrNull() == true
            if (seen && Omemo.contactSupports(chatId)) return true
        }
        return false
    }

    private fun ensureSubscribed(conn: XMPPTCPConnection, jid: String): Boolean = runCatching {
        val roster = Roster.getInstanceFor(conn)
        val bare = JidCreate.bareFrom(jid)
        val entry = roster.getEntry(bare)
        when {
            entry?.canSeeHisPresence() == true -> return false
            entry == null -> roster.createItemAndRequestSubscription(bare, null, null)
            !entry.isSubscriptionPending -> roster.sendSubscriptionRequest(bare)
        }
        true
    }.onFailure { Log.w(TAG, "subscription request failed", it) }.getOrDefault(false)

    private fun encryptFor(conn: XMPPTCPConnection, chatId: String, body: String, builder: MessageBuilder): Pair<StanzaMessage, String?> =
        if (isGroup(chatId)) {
            val muc = mucOf(conn, chatId)
            val members = groupPeople(chatId, muc)
            val (stanza, missed) = Omemo.encryptMuc(muc, members.keys, body, builder)
            stanza to missed.map { members[it] ?: it }.sorted().joinToString("\n").ifEmpty { null }
        } else {
            Omemo.encrypt(chatId, body, builder) to null
        }

    /** Группу открыли: заранее узнаём ключи участников, чтобы первое сообщение не ждало. */
    fun prepareKeys(chatId: String) {
        val conn = connection ?: return
        if (chat(chatId)?.omemo == false) return
        io.launch { runCatching { Omemo.fetchDevices(groupPeople(chatId, mucOf(conn, chatId)).keys, stale = true) } }
    }

    /** Участники группы, кроме нас: адрес → ник. И те, кого сейчас нет в сети. */
    private fun groupPeople(chatId: String, muc: MultiUserChat): Map<String, String> {
        val people = HashMap<String, String>()
        groupAffiliates[chatId]?.forEach { a -> a.jid?.let { people[it] = chat(it)?.contact?.name ?: a.nick } }
        runCatching { muc.occupants.forEach { o -> muc.getOccupant(o)?.jid?.asBareJid()?.toString()?.let { people[it] = o.resourcepart.toString() } } }
        people.remove(myJid)
        return people
    }

    /** Записать, кто не прочитает сообщение (или что прочитают все). */
    private suspend fun noteMissed(chatId: String, localId: Long, missed: String?) {
        db.messages().setMissed(localId, missed)
        onMain { updateInList(chatId, localId) { it.copy(missed = missed) } }
    }

    private val sending: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Отправка в один чат - строго по очереди: иначе быстро набранные сообщения обгоняют друг друга, пока первое шифруется. */
    private val sendQueue = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private fun queueOf(chatId: String) = sendQueue.getOrPut(chatId) { Mutex() }

    private val arrivals = com.yarthorn.messenger.data.Arrivals()

    private suspend fun transmit(
        conn: XMPPTCPConnection, chatId: String, localId: Long, stanzaId: String,
        text: String, replyText: String? = null, replyTo: Message? = null, isFile: Boolean = false, quiet: Boolean = false,
    ) = queueOf(chatId).withLock { transmitNow(conn, chatId, localId, stanzaId, text, replyText, replyTo, isFile, quiet) }

    private suspend fun transmitNow(
        conn: XMPPTCPConnection, chatId: String, localId: Long, stanzaId: String,
        text: String, replyText: String?, replyTo: Message?, isFile: Boolean, quiet: Boolean = false,
    ) {
        if (!conn.isAuthenticated) return
        if (isGroup(chatId) && !groupJoined(conn, chatId)) return
        if (!sending.add(localId)) return // уже отправляется (например, из очереди после переподключения)
        try {
            // пока ждали очереди, его уже могли отправить или удалить
            if (db.messages().byId(localId)?.status != MessageStatus.SENDING.ordinal) return
            val encrypt = encryptNow(conn, chatId, quiet) ?: return
            if (isFile && !encrypt && Omemo.isAesgcm(text)) {
                // файл загрузили зашифрованным, а шифрование тем временем выключили: в ссылке ключ, открыто её не шлём
                // загрузим заново
                db.messages().setFileUrl(localId, null)
                io.launch { flushPending(conn, groups = isGroup(chatId), only = chatId) }
                return
            }
            val body = withQuote(text, replyText)
            val builder = StanzaBuilder.buildMessage(stanzaId)
                .to(JidCreate.entityBareFrom(chatId))
                .ofType(typeFor(chatId))
                .addExtension(StandardExtensionElement.builder("markable", MARKERS_NS).build())
                .addExtension(StandardExtensionElement.builder("active", CHATSTATES_NS).build())
            if (!encrypt) builder.setBody(body)
            if (db.messages().silentOf(localId) == true) builder.addExtension(StandardExtensionElement.builder("silent", SILENT_NS).build())
            // ссылка на файл открыто - только в незашифрованном чате: по ней клиенты показывают картинку
            if (isFile && !encrypt) builder.addExtension(StandardExtensionElement.builder("x", OOB_NS).addElement("url", text).build())
            val replyId = replyTo?.stanzaId
            if (replyText != null && replyTo != null && replyId != null) {
                val author = when {
                    isGroup(chatId) -> "$chatId/" + (if (replyTo.outgoing) myNick(chatId) else replyTo.sender.orEmpty())
                    replyTo.outgoing -> conn.user.asBareJid().toString()
                    else -> chatId
                }
                val quoteLen = body.codePointCount(0, body.length) - text.codePointCount(0, text.length)
                builder.addExtension(
                    StandardExtensionElement.builder("reply", REPLY_NS).addAttribute("to", author).addAttribute("id", replyId).build(),
                )
                builder.addExtension(
                    StandardExtensionElement.builder("fallback", FALLBACK_NS).addAttribute("for", REPLY_NS)
                        .addElement(
                            StandardExtensionElement.builder("body", FALLBACK_NS)
                                .addAttribute("start", "0").addAttribute("end", quoteLen.toString()).build(),
                        ).build(),
                )
            }
            val (stanza, missed) = if (encrypt) encryptFor(conn, chatId, body, builder) else builder.build() to null
            conn.sendStanza(stanza)
            if (encrypt) {
                unreachable.remove(chatId)
                AppSettings.setPlainOk(chatId, false) // ключи появились: дальше снова только зашифрованным
                noteMissed(chatId, localId, missed)
                db.messages().setEncrypted(localId)
                onMain { updateInList(chatId, localId) { it.copy(encrypted = true) } }
            }
            raiseStatus(chatId, localId, MessageStatus.SENT)
        } catch (e: Omemo.NoReachableDevicesException) {
            Log.w(TAG, "not sent: ${e.message}")
            unreachable[chatId] = System.currentTimeMillis() + 10 * 60_000L
            if (AppSettings.plainOk(chatId)) io.launch { flushPending(conn, groups = isGroup(chatId), only = chatId) }
            else holdForKeys(chatId, quiet)
        } catch (e: Exception) {
            Log.w(TAG, "send failed, will retry after reconnect", e)
        } finally {
            sending.remove(localId)
        }
    }

    /** Отправить всё, что застряло, пока не было связи. Личные и группы - раздельно: в группы сначала надо войти. */
    private suspend fun flushPending(conn: XMPPTCPConnection, groups: Boolean = false, only: String? = null) {
        val stopped = HashSet<String>()
        for (p in db.messages().pending()) {
            if (isGroup(p.chatJid) != groups || only != null && p.chatJid != only) continue
            // ключей нет - остальные в этом чате тоже ждут, незачем спрашивать сервер о каждом
            if (p.chatJid in stopped) continue
            if (p.fileName != null) {
                uploadAndSend(conn, p, quiet = true)
                if (waitingKeys[p.chatJid] == true) stopped.add(p.chatJid)
                continue
            }
            val replyTo = p.replyId?.let { db.messages().byStanza(p.chatJid, it)?.toModel() }
            transmit(conn, p.chatJid, p.id, p.stanzaId ?: continue, p.body, p.replyText, replyTo, quiet = true)
            if (waitingKeys[p.chatJid] == true) stopped.add(p.chatJid)
        }
    }

    fun editMessage(chatId: String, m: Message, newText: String) {
        if (!m.outgoing || newText == m.text || newText.isBlank() || isPinCommand(newText)) return
        updateInList(chatId, m.id) { it.copy(text = newText, edited = true) }
        io.launch {
            db.messages().updateBody(m.id, newText)
            refreshChatPreview(chatId)
            val conn = connection ?: return@launch
            val original = m.stanzaId ?: return@launch
            if (db.messages().byId(m.id)?.status == MessageStatus.SENDING.ordinal) return@launch // ещё не ушло: уйдёт сразу исправленным
            runCatching {
                val body = withQuote(newText, m.replyText)
                val builder = StanzaBuilder.buildMessage(UUID.randomUUID().toString())
                    .to(JidCreate.entityBareFrom(chatId))
                    .ofType(typeFor(chatId))
                    .addExtension(StandardExtensionElement.builder("replace", CORRECT_NS).addAttribute("id", original).build())
                // старое открытое сообщение в чате, где шифрование уже есть, правим тоже зашифрованным
                val crypto = if (m.encrypted) Crypto.ENCRYPT else cryptoFor(conn, chatId)
                if (crypto == Crypto.WAIT || crypto == Crypto.REFUSE || crypto == Crypto.ENCRYPT && !Omemo.ready) {
                    showToast(t("Правка не отправлена: нет ключей шифрования"))
                    return@launch
                }
                val (stanza, missed) = if (crypto == Crypto.ENCRYPT) encryptFor(conn, chatId, body, builder) else builder.setBody(body).build() to null
                conn.sendStanza(stanza)
                noteMissed(chatId, m.id, missed)
            }.onFailure {
                Log.w(TAG, "edit failed", it)
                showToast(if (it is Omemo.NoReachableDevicesException) t("Правка не отправлена: нет ключей шифрования") else t("Правка не отправлена: нет связи"))
            }
        }
    }

    fun deleteMessage(chatId: String, m: Message, forEveryone: Boolean) {
        messages[chatId]?.removeAll { it.id == m.id }
        if (Player.id == m.id) Player.stop()
        io.launch {
            val sent = db.messages().byId(m.id)?.status != MessageStatus.SENDING.ordinal
            db.messages().markDeleted(m.id)
            attachmentDir(m.id).deleteRecursively()
            refreshChatPreview(chatId)
            if (!forEveryone || !m.outgoing || !sent) return@launch
            val conn = connection ?: return@launch
            val sid = m.stanzaId ?: return@launch
            runCatching {
                conn.sendStanza(
                    StanzaBuilder.buildMessage(UUID.randomUUID().toString())
                        .to(JidCreate.entityBareFrom(chatId))
                        .ofType(typeFor(chatId))
                        .setBody("Сообщение удалено")
                        .addExtension(StandardExtensionElement.builder("retract", RETRACT_NS).addAttribute("id", sid).build())
                        .addExtension(
                            StandardExtensionElement.builder("apply-to", FASTEN_NS).addAttribute("id", sid)
                                .addElement(StandardExtensionElement.builder("retract", RETRACT_OLD_NS).build()).build(),
                        )
                        .addExtension(StandardExtensionElement.builder("fallback", FALLBACK_NS).addAttribute("for", RETRACT_NS).build())
                        .addExtension(StandardExtensionElement.builder("store", HINTS_NS).build())
                        .build(),
                )
            }.onFailure { Log.w(TAG, "retract failed", it) }
        }
    }

    // ================================================ «печатает…», реакции, «прочитано»

    fun notifyTyping(chatId: String) {
        val now = System.currentTimeMillis()
        if (now - (lastComposingSent[chatId] ?: 0) < 4_000) return
        lastComposingSent[chatId] = now
        sendChatState(chatId, "composing")
    }

    fun notifyPaused(chatId: String) {
        if (lastComposingSent.remove(chatId) != null) sendChatState(chatId, "paused")
    }

    private fun sendChatState(chatId: String, state: String) {
        if (chatId == myJid) return
        val conn = connection ?: return
        io.launch {
            runCatching {
                if (!conn.isAuthenticated) return@launch
                conn.sendStanza(
                    StanzaBuilder.buildMessage()
                        .to(JidCreate.entityBareFrom(chatId))
                        .ofType(typeFor(chatId))
                        .addExtension(StandardExtensionElement.builder(state, CHATSTATES_NS).build())
                        .addExtension(StandardExtensionElement.builder("no-store", HINTS_NS).build())
                        .build(),
                )
            }
        }
    }

    private fun handleChatState(stanza: Stanza) {
        val from = stanza.from?.asBareJid()?.toString() ?: return
        if (from == myJid) return
        if (isGroup(from) && stanza.from?.resourceOrNull?.toString() == myNick(from)) return
        val composing = stanza.hasExtension("composing", CHATSTATES_NS)
        onMain {
            typingExpiry.remove(from)?.cancel()
            if (composing) {
                typing[from] = true
                typingExpiry[from] = io.launch {
                    delay(30_000)
                    onMain { typing.remove(from) }
                }
            } else {
                typing.remove(from)
            }
        }
    }

    fun toggleReaction(chatId: String, m: Message, emoji: String) {
        if (chat(chatId)?.request == true) return
        val targetId = m.stanzaId ?: return
        val mine = m.reactions.filterValues { "me" in it }.keys
        val newMine = if (emoji in mine) mine - emoji else (mine + emoji).toList().takeLast(3).toSet()
        val result = mergeReactions(m.reactions, "me", newMine)
        updateInList(chatId, m.id) { it.copy(reactions = result) }
        val conn = connection
        io.launch {
            db.messages().setReactions(m.id, encodeReactions(result))
            runCatching {
                val ext = StandardExtensionElement.builder("reactions", REACTIONS_NS).addAttribute("id", targetId)
                newMine.forEach { ext.addElement("reaction", it) }
                conn?.sendStanza(
                    StanzaBuilder.buildMessage()
                        .to(JidCreate.entityBareFrom(chatId))
                        .ofType(typeFor(chatId))
                        .addExtension(ext.build())
                        .addExtension(StandardExtensionElement.builder("store", HINTS_NS).build())
                        .build(),
                )
            }.onFailure { Log.w(TAG, "reaction failed", it) }
        }
    }

    private fun handleReactions(stanza: Stanza, conn: XMPPTCPConnection) {
        io.launch { applyReactions(stanza, conn) }
    }

    private suspend fun applyReactions(stanza: Stanza, conn: XMPPTCPConnection) {
        val xml = extXml(stanza, "reactions", REACTIONS_NS)
        if (xml.isEmpty()) return
        val targetId = Regex("""\bid=['"]([^'"]+)['"]""").find(xml)?.groupValues?.get(1) ?: return
        val emojis = Regex("""<reaction[^>]*>([^<]+)</reaction>""").findAll(xml).map { it.groupValues[1].trim() }.toSet()
        val fromBare = stanza.from?.asBareJid()?.toString() ?: return
        val me = conn.user.asBareJid().toString()
        val peer: String
        val who: String
        if (isGroup(fromBare)) {
            val nick = stanza.from?.resourceOrNull?.toString() ?: return
            peer = fromBare
            who = if (nick == myNick(fromBare)) "me" else nick
        } else if (fromBare == me) {
            peer = stanza.to?.asBareJid()?.toString() ?: me
            who = "me"
        } else {
            peer = fromBare
            who = "peer"
        }
        val target = db.messages().byStanza(peer, targetId) ?: return
        val updated = mergeReactions(decodeReactions(target.reactions), who, emojis)
        db.messages().setReactions(target.id, encodeReactions(updated))
        onMain { updateInList(peer, target.id) { it.copy(reactions = updated) } }
    }

    private fun mergeReactions(current: Map<String, Set<String>>, who: String, emojis: Set<String>): Map<String, Set<String>> {
        val out = LinkedHashMap<String, Set<String>>()
        current.forEach { (e, w) -> out[e] = w - who }
        emojis.forEach { e -> out[e] = (out[e] ?: emptySet()) + who }
        return out.filterValues { it.isNotEmpty() }
    }

    private suspend fun markDelivered(chatId: String, receiptId: String) {
        db.messages().byStanza(chatId, receiptId)?.let { raiseStatus(chatId, it.id, MessageStatus.DELIVERED) }
    }

    private fun handleDisplayed(stanza: Stanza, conn: XMPPTCPConnection) {
        val at = (stanza as? StanzaMessage)?.let { DelayInformation.from(it)?.stamp?.time } ?: System.currentTimeMillis()
        io.launch { applyDisplayed(stanza, conn, at) }
    }

    private suspend fun applyDisplayed(stanza: Stanza, conn: XMPPTCPConnection, at: Long) {
        val from = stanza.from?.asBareJid() ?: return
        val ext: ExtensionElement? = stanza.getExtension("displayed", MARKERS_NS)
        val id = when (ext) {
            is ChatMarkersElements.DisplayedExtension -> ext.id
            is StandardExtensionElement -> ext.getAttributeValue("id")
            else -> null
        } ?: return
        if (from == conn.user.asBareJid()) {
            // прочитали на телефоне - гасим счётчик и здесь
            val peer = stanza.to?.asBareJid()?.toString() ?: return
            val m = db.messages().byStanza(peer, id) ?: return
            if (db.messages().lastIncoming(peer)?.id == m.id) onMain { updateUnread(peer, 0) }
            return
        }
        markReadByPeer(from.toString(), id, at)
    }

    private fun updateUnread(chatId: String, n: Int) {
        val i = chats.indexOfFirst { it.id == chatId }
        if (i >= 0 && chats[i].unread != n) {
            chats[i] = chats[i].copy(unread = n)
            saveChat(chats[i])
        }
    }

    private suspend fun markReadByPeer(chatId: String, stanzaId: String, at: Long) {
        val m = db.messages().byStanza(chatId, stanzaId) ?: return
        db.messages().markReadUpTo(chatId, m.timestamp, at)
        onMain {
            messages[chatId]?.let { list ->
                for (k in list.indices) {
                    val x = list[k]
                    if (x.outgoing && x.timestamp <= m.timestamp && x.status != MessageStatus.SENDING && x.status < MessageStatus.READ) {
                        list[k] = x.copy(status = MessageStatus.READ, readAt = x.readAt ?: at)
                    }
                }
            }
            val i = chats.indexOfFirst { it.id == chatId }
            if (i >= 0 && chats[i].lastOutgoing && chats[i].sortKey <= m.timestamp) chats[i] = chats[i].copy(lastRead = true)
        }
    }

    private suspend fun sendDisplayed(chatId: String) {
        if (chat(chatId)?.request == true || isGroup(chatId) || chatId == myJid) return
        val conn = connection ?: return
        if (!conn.isAuthenticated) return
        val id = db.messages().lastIncoming(chatId)?.stanzaId ?: return
        synchronized(displayedSent) {
            if (displayedSent[chatId] == id) return
            displayedSent[chatId] = id
        }
        try {
            conn.sendStanza(
                StanzaBuilder.buildMessage()
                    .to(JidCreate.entityBareFrom(chatId))
                    .ofType(typeFor(chatId))
                    .addExtension(StandardExtensionElement.builder("displayed", MARKERS_NS).addAttribute("id", id).build())
                    .build(),
            )
        } catch (e: Exception) {
            synchronized(displayedSent) { displayedSent.remove(chatId) }
            Log.w(TAG, "displayed marker failed", e)
        }
    }

    private suspend fun raiseStatus(chatId: String, localId: Long, status: MessageStatus) {
        db.messages().raiseStatus(localId, status.ordinal)
        onMain { updateInList(chatId, localId) { if (it.status < status) it.copy(status = status) else it } }
    }

    val lastSeen = mutableStateMapOf<String, Long>()

    private fun requestLastSeen(jid: String) {
        if (isGroup(jid) || jid == myJid || chat(jid)?.let { it.contact.online || it.request } == true) return
        val conn = connection?.takeIf { it.isAuthenticated } ?: return
        io.launch {
            runCatching {
                val idle = org.jivesoftware.smackx.iqlast.LastActivityManager.getInstanceFor(conn)
                    .getLastActivity(JidCreate.bareFrom(jid)).idleTime
                if (idle >= 0) onMain { lastSeen[jid] = System.currentTimeMillis() - idle * 1000 }
            }
        }
    }

    // ===================================================== приём и история

    private suspend fun store(
        peer: String, body: String, ts: Long, outgoing: Boolean, stanzaId: String?,
        replyText: String? = null, replyOutgoing: Boolean? = null, file: Attachment? = null,
        encrypted: Boolean = false, notify: Boolean = true, sender: String? = null, replyId: String? = null, isCall: Boolean = false, silent: Boolean = false,
    ) {
        val m = storeLock.withLock {
            if (stanzaId != null && db.messages().countStanza(peer, stanzaId) > 0) {
                // живое сообщение и его копия из архива приходят вместе, а расшифровать можно один раз: оставляем удачную
                val failed = db.messages().byStanza(peer, stanzaId)?.takeIf { body != UNDECRYPTED && body != BEFORE_DEVICE && (it.body == UNDECRYPTED || it.body == BEFORE_DEVICE) } ?: return
                db.messages().markDeleted(failed.id)
                onMain { messages[peer]?.removeAll { it.id == failed.id } }
            }
            Message(
                idGen.incrementAndGet(), body, ts, outgoing, if (outgoing && !isCall) MessageStatus.SENT else MessageStatus.READ,
                stanzaId, replyText, replyOutgoing, file = file, encrypted = encrypted, sender = sender, replyId = replyId, isCall = isCall, silent = silent,
            ).also { db.messages().upsert(it.toEntity(peer)) }
        }
        onMain { showMessage(peer, m, notify) }
    }

    /** История с прошлого раза прочитана до конца. Пока нет - метку [syncMark] вперёд не двигаем, иначе пропуск останется навсегда. */
    @Volatile private var synced = false
    private val syncLock = Mutex()

    /** Сообщения старше этого - найденные пропуски: без уведомлений и счётчиков. */
    @Volatile private var quietBefore = 0L

    /** Догрузить с сервера (XEP-0313 MAM) всё, что было без нас. Не вышло - повторим сейчас и при следующих проверках связи. */
    private suspend fun syncArchive(conn: XMPPTCPConnection) {
        if (synced || !omemoTried || !syncLock.tryLock()) return
        try {
            for (n in 0 until 3) {
                if (n > 0) delay(5_000L * n)
                if (connection !== conn || !conn.isAuthenticated) return
                try {
                    pullArchive(conn)
                    synced = true
                    return
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "MAM sync failed", e)
                }
            }
        } finally {
            syncLock.unlock()
        }
    }

    /** Первый вход - история за 90 дней; дальше - с момента, когда связь точно была живой (минус запас 15 минут). */
    private suspend fun pullArchive(conn: XMPPTCPConnection) {
        val mam = MamManager.getInstanceFor(conn)
        if (!mam.isSupported) return
        val me = conn.user.asBareJid()
        val started = System.currentTimeMillis()
        val mark = (syncMark() ?: db.messages().lastTimestamp())?.minus(15 * 60 * 1000)
        val fresh = mark == null
        // до 1.2 при сбое оставались пропуски: один раз перечитываем последние 30 дней, повторы отсеются по id
        val repair = !fresh && AppSettings.get("archiveFix") == null
        if (mark != null && repair) quietBefore = mark
        val since = if (mark == null) started - 90 * DAY_MS else if (repair) minOf(mark, started - 30 * DAY_MS) else mark
        var count = 0
        Archive.read(mam, since) { page ->
            for (e in page) {
                val msg = e.msg
                if (msg.type == StanzaMessage.Type.groupchat || msg.type == StanzaMessage.Type.error) continue
                if (msg.body == null && !Omemo.hasOmemo(msg)) {
                    // в архиве лежат и отметки «прочитано», и реакции - применяем по порядку
                    applyDisplayed(msg, conn, e.ts)
                    applyReactions(msg, conn)
                    continue
                }
                val from = msg.from?.asBareJid()
                val outgoing = from == me
                val peer = (if (outgoing) msg.to?.asBareJid() ?: me else from) ?: continue
                handleChatMessage(peer.toString(), msg, outgoing, e.ts, fallbackId = e.id, notify = !fresh && e.ts > quietBefore)
            }
            count += page.size
            // оборвётся - в следующий раз продолжим отсюда
            if (!repair) page.lastOrNull()?.let { setSyncMark(it.ts) }
        }
        Log.i(TAG, "archive: $count entries" + if (repair) ", repaired" else "")
        setSyncMark(started)
        AppSettings.put("archiveFix", "1")
    }

    /** Архив группы, если сервер его ведёт. Обычная история при входе короткая: на многих серверах всего 20 сообщений. */
    private fun roomArchive(muc: MultiUserChat): MamManager? =
        runCatching { MamManager.getInstanceFor(muc).takeIf { it.isSupported } }.getOrNull()

    /**
     * Догрузить группу из её архива. Начало пропуска помним, пока не дочитаем до конца: иначе свежее сообщение,
     * пришедшее раньше, чем закончилась догрузка, скрыло бы пропуск.
     */
    private suspend fun syncRoom(conn: XMPPTCPConnection, room: String, muc: MultiUserChat, mam: MamManager, since: Long, first: Boolean) {
        // без списка участников не узнать настоящие адреса авторов, а без них не расшифровать
        for (n in 0 until 20) if (groupAffiliates[room] == null) delay(250)
        try {
            Archive.read(mam, since) { page -> for (e in page) storeArchived(conn, room, muc, e, first) }
            AppSettings.put("gap_$room", null)
            AppSettings.put("roomFix_$room", "1")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "archive of $room failed", e)
        }
    }

    private suspend fun storeArchived(conn: XMPPTCPConnection, room: String, muc: MultiUserChat, e: Archive.Entry, first: Boolean) {
        val msg = e.msg
        if (msg.type == StanzaMessage.Type.error) return
        val omemo = Omemo.hasOmemo(msg)
        if (msg.body == null && !omemo) {
            applyReactions(msg, conn)
            return
        }
        val nick = msg.from?.resourceOrNull?.toString() ?: return
        val id = msg.stanzaId ?: e.id
        val real = Regex("""<item\b[^>]*\bjid=['"]([^'"/]+)""").find(msg.toXML().toString())?.groupValues?.get(1)
            ?: groupAffiliates[room]?.firstOrNull { it.nick == nick }?.jid
            ?: groupMembers[room]?.firstOrNull { it.nick == nick }?.jid
            ?: if (nick == muc.nickname?.toString()) myJid else null
        val mine = if (real != null) real == myJid else nick == muc.nickname?.toString()
        if (id != null && db.messages().countStanza(room, id) > 0) {
            if (mine) db.messages().byStanza(room, id)?.let { raiseStatus(room, it.id, MessageStatus.DELIVERED) }
            return
        }
        val text = if (!omemo) null else real?.let { Omemo.decrypt(it, msg) } ?: if (msg.body == null || first) return else if (e.ts < (AppSettings.get("omemoSince")?.toLongOrNull() ?: 0)) BEFORE_DEVICE else UNDECRYPTED
        handleChatMessage(room, msg, outgoing = mine, ts = e.ts, fallbackId = e.id, decrypted = text, sender = nick, notify = false)
    }

    private suspend fun handleChatMessage(
        peer: String, msg: StanzaMessage, outgoing: Boolean, ts: Long, fallbackId: String?,
        decrypted: String? = null, sender: String? = null, notify: Boolean = true,
    ) {
        // приглашение в группу - не сообщение. Живое разбирают слушатели, а пришедшее, пока нас не было, приходит из архива
        val invite = Regex("<invite[^>]*\\bfrom=['\"]([^'\"/]+)").find(extXml(msg, "x", "http://jabber.org/protocol/muc#user"))?.groupValues?.get(1)
        val direct = extAttr(msg, "x", CONFERENCE_NS, "jid")?.lowercase()
        if (invite != null || direct != null) {
            val conn = connection
            if (fallbackId != null && notify && !outgoing && !isGroup(peer) && conn != null) io.launch { joinInvited(conn, direct ?: peer, invite ?: peer) }
            return
        }
        // заблокирован: новое не берём; из архива - только переписку до блокировки с теми, кого знали
        if (!outgoing && !isGroup(peer) && peer in Blocked && (fallbackId == null || peer !in rosterJids && chat(peer) == null)) return
        val stanzaId = msg.stanzaId ?: fallbackId
        val omemo = decrypted == null && Omemo.hasOmemo(msg)
        var encrypted = decrypted != null
        var body = decrypted ?: if (omemo) "" else msg.body ?: return
        if (omemo) {
            // повторно расшифровать нельзя - сначала проверяем дубль
            if (stanzaId != null && db.messages().countStanza(peer, stanzaId) > 0) return
            val since = AppSettings.get("omemoSince")?.toLongOrNull() ?: 0
            body = Omemo.decrypt(if (outgoing) myJid else peer, msg) ?: when {
                msg.body == null -> return // служебное (обмен ключами) - показывать нечего
                ts < since -> BEFORE_DEVICE
                else -> UNDECRYPTED
            }
            encrypted = true
        }

        val retractId = extAttr(msg, "retract", RETRACT_NS)
            ?: extAttr(msg, "apply-to", FASTEN_NS)?.takeIf { extXml(msg, "apply-to", FASTEN_NS).contains("retract") }
        if (retractId != null) {
            applyRetract(peer, retractId, outgoing, sender)
            return
        }
        extAttr(msg, "replace", CORRECT_NS)?.let { originalId ->
            // правка пришла из архива повторно, второй раз её не расшифровать - готовый текст не затираем
            if ((body == UNDECRYPTED || body == BEFORE_DEVICE) && db.messages().countStanza(peer, originalId) > 0) return
            if (applyEdit(peer, originalId, outgoing, body, sender)) return
        }

        val text = body.trim()
        val oobUrl = Regex("""<url\b[^>]*>([^<]+)</url>""").find(extXml(msg, "x", OOB_NS))?.groupValues?.get(1)?.trim()?.let(::xmlUnescape)
        val isFile = (encrypted && Omemo.isAesgcm(text)) ||
            (text.startsWith("http") && text.none { it.isWhitespace() } && (text == oobUrl || looksLikeMedia(text)))
        if (isFile) {
            store(peer, "", ts, outgoing, stanzaId, file = attachmentFromUrl(text), encrypted = encrypted, notify = notify, sender = sender)
            return
        }

        val (quote, rest) = splitQuote(body)
        var replyText = quote
        var replyOutgoing: Boolean? = null
        val replyId = extAttr(msg, "reply", REPLY_NS)
        replyId?.let { rid ->
            db.messages().byStanza(peer, rid)?.let { q ->
                replyText = q.toModel().preview
                replyOutgoing = q.outgoing
            }
        }
        val rt = replyText
        val silent = msg.hasExtension("silent", SILENT_NS)
        var said = if (quote != null) rest else body
        if (replyId != null && isPinCommand(said)) {
            if (isGroup(peer) && !outgoing && !pinAllowed(peer, sender, msg)) said = notAllowedPin(said)
            else said = said.trim().lowercase()
        }
        if (rt != null && replyOutgoing == null) replyOutgoing = db.messages().findByBody(peer, rt)?.outgoing ?: false
        store(
            peer, said, ts, outgoing, stanzaId,
            replyText = rt, replyOutgoing = replyOutgoing, encrypted = encrypted, notify = notify, sender = sender, replyId = replyId, silent = silent,
        )
        if (replyId != null && (said == PIN || said == UNPIN)) applyPin(peer, replyId)
    }

    private suspend fun applyEdit(peer: String, originalId: String, outgoing: Boolean, newBody: String, sender: String?): Boolean {
        val m = db.messages().byStanza(peer, originalId) ?: return false
        if (m.outgoing != outgoing) return false // чужое править нельзя
        if (!outgoing && sender != null && m.sender != sender) return false
        val text = if (m.replyText != null) splitQuote(newBody).second.ifEmpty { newBody } else newBody
        if (isPinCommand(text)) return true // правкой не закрепляют
        db.messages().updateBody(m.id, text)
        onMain { updateInList(peer, m.id) { it.copy(text = text, edited = true) } }
        refreshChatPreview(peer)
        return true
    }

    private suspend fun applyRetract(peer: String, stanzaId: String, outgoing: Boolean, sender: String?) {
        val m = db.messages().byStanza(peer, stanzaId) ?: return
        if (m.outgoing != outgoing) return
        if (!outgoing && sender != null && m.sender != sender) return
        db.messages().markDeleted(m.id)
        onMain { messages[peer]?.removeAll { it.id == m.id } }
        refreshChatPreview(peer)
    }

    /** Показать сообщение и обновить строку чата. Только главный поток. */
    private fun showMessage(peer: String, m: Message, notify: Boolean) {
        messages[peer]?.let { list ->
            if (list.none { it.id == m.id }) {
                val idx = list.indexOfFirst { it.timestamp > m.timestamp }
                if (idx < 0) list.add(m) else list.add(idx, m)
            }
        }
        if (!m.outgoing) typing.remove(peer)
        val i = chats.indexOfFirst { it.id == peer }
        var base = if (i >= 0) chats[i] else Chat(peer, Contact(peer, if (peer == myJid) SAVED_NAME else peer.substringBefore('@')), "").let {
            val own = peer == myJid || peer in rosterJids
            it.copy(isContact = own, request = !own && !m.outgoing && '@' in peer && !isGroup(peer))
        }
        // ответили с другого устройства - значит, приняли
        if (base.request && m.outgoing) base = base.copy(request = false)
        if (!m.outgoing && base.archived && !base.muted && m.timestamp > quietBefore) base = base.copy(archived = false)
        val onScreen = windowActive && openChat == peer
        val countUnread = !m.outgoing && !onScreen && notify && !m.isPinNote
        var updated = base.copy(unread = if (m.outgoing && m.timestamp >= base.sortKey) 0 else if (countUnread) base.unread + 1 else base.unread)
        if (m.timestamp >= base.sortKey) {
            updated = updated.copy(
                lastMessage = chatPreview(m, base.isGroup, base.contact.name),
                lastOutgoing = m.outgoing,
                lastRead = m.status == MessageStatus.READ,
                sortKey = m.timestamp,
            )
        }
        if (i >= 0) chats.removeAt(i)
        insertSorted(updated)
        saveChat(updated)
        if (!m.outgoing && onScreen) io.launch { sendDisplayed(peer) }
        if (updated.request) {
            if (i < 0 && countUnread) notifyRequest(updated)
            return
        }
        // упоминание по имени слышно и в группе без звука
        val mention = updated.isGroup && !m.outgoing && mentionsMe(peer, m.text)
        if (countUnread && (!updated.muted || mention) && AppSettings.notifications) {
            if (AppSettings.notificationText && !Lock.on) onNotify?.invoke(updated.contact.name, chatPreview(m, updated.isGroup, updated.contact.name), peer, m.silent)
            else onNotify?.invoke("Yarthorn", t("Новое сообщение"), peer, m.silent)
        }
    }

    /** Как назвать себя в «/me». */
    val selfName: String get() = myName.ifBlank { myJid.substringBefore('@') }

    private fun chatPreview(m: Message, group: Boolean, peerName: String): String {
        if (m.isPinNote) return pinNoteText(m, m.sender ?: peerName)
        val p = m.preview.replace('\n', ' ')
        // «/me ушёл» (XEP-0245): имя уже внутри текста
        if (m.file == null && !m.isCall && isMeCommand(p)) return meText(p, if (m.outgoing) selfName else m.sender ?: peerName)
        return if (group && !m.outgoing && !m.sender.isNullOrEmpty()) "${m.sender}: $p" else p
    }

    private suspend fun refreshChatPreview(chatId: String) {
        val last = db.messages().lastForChat(chatId)?.toModel()
        onMain {
            val i = chats.indexOfFirst { it.id == chatId }
            if (i >= 0) chats[i] = chats[i].copy(
                lastMessage = last?.let { chatPreview(it, chats[i].isGroup, chats[i].contact.name) } ?: "",
                lastOutgoing = last?.outgoing ?: false,
                lastRead = last?.status == MessageStatus.READ,
            )
        }
    }

    // ============================================================ перенос из Gajim

    var importing by mutableStateOf(false)
        private set

    /** Добавить историю из Gajim. Повторный перенос безопасен: дубли отсеиваются. [onDone] - итог для показа. */
    fun importGajim(file: File, onDone: (String) -> Unit) {
        if (importing) return
        importing = true
        val me = myJid
        io.launch {
            val text = readGajim(file, me)
            onMain { importing = false; onDone(text) }
        }
    }

    private suspend fun readGajim(file: File, me: String): String = try {
        val (rows, names) = GajimImport.read(file, me)
        val (added, opened, skipped) = storeImported(rows, names)
        buildString {
            append(t("Перенесено сообщений: %s.", added))
            if (opened > 0) append(t(" Прочитано ранее недоступных: %s.", opened))
            if (skipped > 0) append(t(" Пропущено групп, которых нет в вашем списке: %s.", skipped))
            if (added == 0 && opened == 0 && rows.isNotEmpty()) append(t(" Похоже, всё уже перенесено."))
        }
    } catch (e: GajimImport.NoAccountException) {
        t("В Gajim нет переписки аккаунта %s.", me) + if (e.accounts.isEmpty()) "" else t(" Есть: %s.", e.accounts.joinToString())
    } catch (e: GajimImport.NotGajimException) {
        t("Это не файл истории Gajim. Нужен logs.db.")
    } catch (e: Exception) {
        Log.w(TAG, "gajim import failed", e)
        t("Не удалось перенести историю: %s", e.message ?: e.javaClass.simpleName)
    }

    private suspend fun storeImported(rows: List<GajimImport.Row>, names: Map<String, String>): Triple<Int, Int, Int> {
        var added = 0
        var opened = 0
        var skipped = 0
        for ((jid, list) in rows.groupBy { it.chat }) {
            // группу, из которой вы вышли, не добавляем: иначе программа сама вошла бы в неё снова
            if (list.any { it.group } && !isGroup(jid)) { skipped++; continue }
            val texts = HashMap<String, GajimImport.Row>()
            list.forEach { r -> r.id?.let { texts[it] = r } }
            val out = ArrayList<MessageEntity>()
            storeLock.withLock {
                val have = db.messages().everything(jid)
                val byId = have.filter { it.stanzaId != null }.associateBy { it.stanzaId!! }
                val same = have.map { Triple(it.timestamp / 1000, it.outgoing, it.body) }.toHashSet()
                val seen = HashSet<String>()
                for (r in list) {
                    if (r.id != null && !seen.add(r.id)) continue
                    val old = r.id?.let { byId[it] }
                    val aes = Omemo.isAesgcm(r.text)
                    val file = if (aes || (r.text.startsWith("http") && r.text.none { it.isWhitespace() } && looksLikeMedia(r.text))) attachmentFromUrl(r.text.trim()) else null
                    val (quote, rest) = if (file == null) splitQuote(r.text) else null to ""
                    val ref = r.replyTo?.let { texts[it] }
                    val body = if (file != null) "" else if (quote != null) rest else r.text
                    if (old != null) {
                        // сообщение уже есть, но расшифровать его здесь не вышло - берём текст из Gajim
                        if (old.deleted || (old.body != BEFORE_DEVICE && old.body != UNDECRYPTED)) continue
                        out += old.copy(
                            body = body, replyId = r.replyTo ?: old.replyId, replyText = quote ?: ref?.text, replyOutgoing = ref?.outgoing, edited = r.edited,
                            fileUrl = file?.url, fileName = file?.name, fileSize = file?.size, fileMime = file?.mime,
                        )
                        opened++
                        continue
                    }
                    if (!same.add(Triple(r.ts / 1000, r.outgoing, body))) continue
                    out += Message(
                        idGen.incrementAndGet(), body, r.ts, r.outgoing, r.status, r.id,
                        replyText = quote ?: ref?.text, replyOutgoing = ref?.outgoing, edited = r.edited, file = file,
                        encrypted = r.encrypted, reactions = r.reactions, sender = r.sender, replyId = r.replyTo,
                    ).toEntity(jid)
                    added++
                }
                out.chunked(500).forEach { db.messages().insertAll(it) }
            }
            if (out.isEmpty()) continue
            refreshAfterImport(jid, names[jid])
        }
        return Triple(added, opened, skipped)
    }

    // ============================================================ файлы

    /** Загрузка на сервер и скачивание: id сообщения → доля от 0 до 1. */
    val progress = mutableStateMapOf<Long, Float>()

    private fun attachmentDir(id: Long) = File(AppDirs.file("attachments"), id.toString())

    /** Отправить файлы. [compress] - картинки уменьшаем, как на телефоне; иначе уходят как есть. */
    fun sendFiles(chatId: String, files: List<File>, compress: Boolean) {
        io.launch {
            for (f in files) {
                if (!f.isFile) { showToast(t("Папки отправлять нельзя: %s", f.name)); continue }
                if (f.length() == 0L) { showToast(t("Файл пустой: %s", f.name)); continue }
                postFile(chatId, f, f.name, compress)
            }
        }
    }

    fun sendVoice(chatId: String, f: File, duration: Long) {
        io.launch { postFile(chatId, f, f.name, compress = false, duration = duration); f.delete() }
    }

    fun sendSticker(chatId: String, f: File) {
        io.launch { postFile(chatId, f, "sticker_" + f.name, compress = false) }
    }

    private suspend fun postFile(chatId: String, src: File, name: String, compress: Boolean, duration: Long = 0) {
        val id = idGen.incrementAndGet()
        var file = attachmentNamed(safeName(name))
        val dir = attachmentDir(id).apply { mkdirs() }
        try {
            val jpeg = if (compress && file.isImage && file.mime != "image/gif") Images.forSending(src.readBytes()) else null
            if (jpeg != null) file = attachmentNamed(file.name.substringBeforeLast('.') + ".jpg")
            val copy = File(dir, file.name)
            if (jpeg != null) copy.writeBytes(jpeg) else src.copyTo(copy, overwrite = true)
            val length = if (duration > 0) duration else if (file.isVideo || file.isAudio) Media.duration(copy) else 0
            file = file.copy(url = null, size = copy.length(), localPath = copy.absolutePath, duration = length)
        } catch (e: Exception) {
            Log.w(TAG, "cannot prepare file", e)
            dir.deleteRecursively()
            showToast(t("Не удалось прочитать файл"))
            return
        }
        val m = Message(
            id, "", System.currentTimeMillis(), true, MessageStatus.SENDING, UUID.randomUUID().toString(), file = file,
        )
        storeLock.withLock { db.messages().upsert(m.toEntity(chatId)) }
        onMain { showMessage(chatId, m, notify = false) }
        connection?.let { uploadAndSend(it, m.toEntity(chatId)) }
    }

    /** Нажали на неотправленный файл - пробуем ещё раз, не дожидаясь переподключения. */
    fun retry(chatId: String, m: Message) {
        val conn = connection ?: return
        io.launch { db.messages().byId(m.id)?.takeIf { it.status == 0 && it.chatJid == chatId }?.let { uploadAndSend(conn, it) } }
    }

    private val uploading: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    private suspend fun uploadAndSend(conn: XMPPTCPConnection, m: MessageEntity, quiet: Boolean = false) {
        if (!conn.isAuthenticated || !uploading.add(m.id)) return
        val sid = m.stanzaId ?: return
        try {
            m.fileUrl?.let { return transmit(conn, m.chatJid, m.id, sid, it, isFile = true, quiet = quiet) }
            val local = m.localPath?.let(::File)?.takeIf { it.exists() } ?: return
            // шифровать ли - решаем до загрузки: открытый файл не должен попасть на сервер из зашифрованного чата
            val encrypt = encryptNow(conn, m.chatJid, quiet) ?: return
            val mgr = HttpFileUploadManager.getInstanceFor(conn)
            if (!mgr.isUploadServiceDiscovered && !mgr.discoverUploadService()) {
                showToast(t("Ваш сервер не поддерживает отправку файлов"))
                return
            }
            if (!mgr.defaultUploadService.acceptsFileOfSize(local.length() + 16)) {
                showToast(t("Файл слишком большой: сервер принимает до %s", com.yarthorn.messenger.data.formatSize(mgr.defaultUploadService.maxFileSize)))
                return
            }
            onMain { progress[m.id] = 0f }
            var fragment: String? = null
            val source = if (encrypt) {
                File(File(AppDirs.file("tmp"), m.id.toString()), local.name).also { fragment = Omemo.encryptFile(local, it) }
            } else local
            val url = try {
                mgr.uploadFile(source) { done, total -> if (total > 0) onMain { if (m.id in uploading) progress[m.id] = done.toFloat() / total } }.toString()
            } finally {
                if (source !== local) source.parentFile.deleteRecursively()
            }
            if (db.messages().byId(m.id) == null) return // пока загружали, сообщение удалили
            val link = fragment?.let { Omemo.toAesgcm(url, it) } ?: url
            db.messages().setFileUrl(m.id, link)
            onMain { updateInList(m.chatJid, m.id) { it.copy(file = it.file?.copy(url = link)) } }
            transmit(conn, m.chatJid, m.id, sid, link, isFile = true, quiet = quiet)
        } catch (e: Exception) {
            Log.w(TAG, "upload failed", e)
            showToast(t("Файл не загрузился, повторю после переподключения"))
        } finally {
            uploading.remove(m.id)
            onMain { progress.remove(m.id) }
        }
    }

    private val fetches = ConcurrentHashMap<Long, Deferred<File?>>()

    /** Локальная копия вложения; при необходимости скачиваем и расшифровываем. [limit] - не больше стольких байт. */
    suspend fun localFile(chatId: String, m: Message, limit: Long = Long.MAX_VALUE): File? {
        m.file?.localPath?.let(::File)?.takeIf { it.exists() }?.let { return it }
        return fetches.computeIfAbsent(m.id) { io.async { try { fetch(chatId, m, limit) } finally { fetches.remove(m.id) } } }.await()
    }

    private suspend fun fetch(chatId: String, m: Message, limit: Long): File? {
        val url = m.file?.url ?: return null
        try {
            val aes = Omemo.isAesgcm(url)
            val conn = java.net.URI(if (aes) Omemo.httpsOf(url) else url).toURL().openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            val total = conn.contentLengthLong
            if (total > limit) { conn.disconnect(); return null }
            onMain { progress[m.id] = 0f }
            val dir = attachmentDir(m.id).apply { mkdirs() }
            val part = File(dir, "part")
            var done = 0L
            conn.inputStream.use { i ->
                part.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var shown = 0L
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (done > limit) { part.delete(); return null }
                        if (total > 0 && done - shown > total / 50) { shown = done; val p = done.toFloat() / total; onMain { progress[m.id] = p } }
                    }
                }
            }
            val f = File(dir, safeName(m.file.name))
            if (aes) { f.writeBytes(Omemo.decryptFile(part.readBytes(), url)); part.delete() } else java.nio.file.Files.move(part.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            val length = if (m.file.duration > 0) m.file.duration else if (m.file.isAudio || m.file.isVideo) Media.duration(f) else 0
            db.messages().setLocal(m.id, f.absolutePath, f.length(), length)
            onMain { updateInList(chatId, m.id) { it.copy(file = it.file?.copy(localPath = f.absolutePath, size = f.length(), duration = length)) } }
            return f
        } catch (e: Exception) {
            Log.w(TAG, "download failed", e)
            if (limit == Long.MAX_VALUE) showToast(t("Не удалось скачать файл"))
            return null
        } finally {
            onMain { progress.remove(m.id) }
        }
    }

    /** Сохранить в «Загрузки/Yarthorn» и показать в папке. Сам файл не запускаем: он пришёл от другого человека. */
    fun download(chatId: String, m: Message) {
        val name = safeName(m.file?.name ?: return)
        io.launch {
            val src = localFile(chatId, m) ?: return@launch
            runCatching {
                val dir = File(System.getProperty("user.home"), "Downloads/Yarthorn").apply { mkdirs() }
                var f = File(dir, name)
                var n = 1
                while (f.exists() && f.length() != src.length()) f = File(dir, name.substringBeforeLast('.') + " (${n++})" + name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" })
                if (!f.exists()) src.copyTo(f)
                revealInFolder(f)
            }.onFailure { Log.w(TAG, "save failed", it); showToast("Не удалось сохранить файл") }
        }
    }

    fun addSticker(chatId: String, m: Message) {
        io.launch {
            val f = localFile(chatId, m) ?: return@launch
            onMain { toast = if (Stickers.add(f)) t("Стикер добавлен") else t("Не удалось добавить стикер") }
        }
    }

    /** Переслать. Файл загружаем заново: ссылка на чужой зашифрованный файл в другом чате не годится. */
    fun forward(target: String, from: String, list: List<Message>) {
        io.launch {
            for (m in list.sortedBy { it.timestamp }) {
                if (m.isCall) continue
                if (m.file == null) { withContext(MainThread) { send(target, m.text) }; continue }
                val f = localFile(from, m) ?: continue
                postFile(target, f, m.file.name, compress = false, duration = m.file.duration)
            }
        }
    }

    private val MainThread get() = kotlinx.coroutines.Dispatchers.Main

    /** Закрепить или открепить. В личном чате - у обоих и на всех устройствах, в группе для всех - только владелец и админы. */
    fun pinMessage(chatId: String, m: Message, pin: Boolean) {
        val c = chat(chatId)
        // нет ссылки на сообщение или писать сюда нельзя - только у себя
        val shared = m.stanzaId != null && c?.request != true && chatId !in Blocked
        if (shared && (!isGroup(chatId) || canPin(myAffiliation(chatId)))) return post(chatId, if (pin) PIN else UNPIN, m, silent = true).also { setPinned(chatId, m.id, pin) }
        setPinned(chatId, m.id, pin)
        if (pin && isGroup(chatId)) showToast(t("Закреплено только у вас: для всех закрепляют владелец и админы"))
    }

    private fun setPinned(chatId: String, id: Long, pin: Boolean) {
        updateInList(chatId, id) { it.copy(pinned = pin) }
        io.launch { db.messages().setPinned(id, pin) }
    }

    private fun myAffiliation(room: String): String? =
        groupMembers[room]?.let { l -> (l.firstOrNull { it.jid == myJid } ?: l.firstOrNull { it.jid == null && it.nick == myNick(room) })?.affiliation }

    /** Можно ли верить «!pin» из группы: смотрим права того, кто прислал. Список прав после входа приходит не сразу. */
    private suspend fun pinAllowed(room: String, nick: String?, msg: StanzaMessage): Boolean {
        repeat(20) { if (groupAffiliates[room] == null) delay(500) }
        val jid = Regex("""<item\b[^>]*\bjid=['"]([^'"/]+)""").find(msg.toXML().toString())?.groupValues?.get(1)
        val aff = if (jid != null) groupAffiliates[room]?.firstOrNull { it.jid == jid }?.affiliation
        else withContext(Dispatchers.Main) { groupMembers[room]?.firstOrNull { it.nick == nick }?.affiliation }
        return canPin(aff)
    }

    /** Пришло «!pin» или «!unpin»: решает последняя команда, а не порядок, в котором они дошли. */
    private suspend fun applyPin(chatId: String, stanzaId: String) {
        val target = db.messages().byStanza(chatId, stanzaId) ?: return
        val pin = db.messages().lastPin(chatId, stanzaId) == PIN
        db.messages().setPinned(target.id, pin)
        onMain { updateInList(chatId, target.id) { it.copy(pinned = pin) } }
    }

    /** Поиск по всем перепискам. SQLite не умеет искать кириллицу без учёта регистра, поэтому сравниваем сами. */
    suspend fun searchMessages(query: String): List<SearchHit> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        val ids = db.messages().bodies().asSequence().filter { it.body.contains(q, ignoreCase = true) }.take(100).map { it.id }.toList()
        db.messages().byIds(ids).map { e ->
            val name = if (e.chatJid == myJid) SAVED_NAME else chats.toList().firstOrNull { it.id == e.chatJid }?.contact?.name
            SearchHit(e.chatJid, name ?: e.chatJid.substringBefore('@'), e.toModel())
        }
    }

    /** Запись о звонке. Текст - как на телефоне: по нему её узнают. */
    fun addCallNote(peer: String, text: String, outgoing: Boolean, missed: Boolean = false) {
        io.launch {
            store(peer, text, System.currentTimeMillis(), outgoing, stanzaId = null, isCall = true, notify = missed)
            onMain { callsChanged++ }
        }
    }

    class CallRecord(val chatId: String, val message: Message)

    /** Растёт с каждым новым звонком: вкладка «Звонки» перечитывает список. */
    var callsChanged by mutableIntStateOf(0)
        private set

    suspend fun callLog(): List<CallRecord> = withContext(Dispatchers.IO) { db.messages().calls().map { CallRecord(it.chatJid, it.toModel()) } }

    private fun revealInFolder(f: File) {
        runCatching {
            if (isWindows) ProcessBuilder("explorer.exe", "/select,", f.absolutePath).start()
            else java.awt.Desktop.getDesktop().open(f.parentFile)
        }
        showToast(t("Сохранено: %s", f.name))
    }

    /** Имя приходит от собеседника: убираем всё, чем можно выйти из папки или сломать имя в Windows. */
    internal fun safeName(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim('.', ' ').takeLast(120).ifEmpty { "file" }

    private fun looksLikeMedia(url: String): Boolean =
        url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase() in
            setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "mp4", "webm", "mov", "3gp", "m4a", "ogg", "oga", "opus", "mp3", "aac")

    private fun attachmentFromUrl(url: String): Attachment {
        val raw = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return attachmentNamed(safeName(runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw))).copy(url = url)
    }

    private fun attachmentNamed(name: String): Attachment {
        val mime = when (name.substringAfterLast('.', "").lowercase()) {
            "m4a" -> "audio/mp4"
            "oga", "ogg", "opus" -> "audio/ogg"
            "aac" -> "audio/aac"
            "mp3" -> "audio/mpeg"
            "webp" -> "image/webp"
            "mp4", "mov", "3gp", "webm" -> "video/mp4"
            else -> URLConnection.guessContentTypeFromName(name) ?: "application/octet-stream"
        }
        return Attachment(null, name, 0, mime)
    }

    // ============================================================ группы

    val groupMembers = mutableStateMapOf<String, List<GroupMember>>()
    private val groupIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val groupNicks = ConcurrentHashMap<String, String>()
    private val groupAffiliates = ConcurrentHashMap<String, List<GroupMember>>()
    private val mucWithListeners: MutableSet<MultiUserChat> = Collections.newSetFromMap(WeakHashMap())
    private val retriedGroupMessages: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun isGroup(chatId: String): Boolean = chatId in groupIds
    fun myNick(room: String): String = groupNicks[room] ?: defaultNick()
    private fun defaultNick() = myName.ifBlank { myJid.substringBefore('@') }.ifBlank { "user" }
    private fun typeFor(chatId: String) = if (isGroup(chatId)) StanzaMessage.Type.groupchat else StanzaMessage.Type.chat

    // ================================================ незнакомые, контакты, блокировка

    /** Кто в списке контактов на сервере. Обновляется сразу, до перерисовки экранов. */
    @Volatile private var rosterJids: Set<String> = emptySet()

    /** Просится в контакты. null - решит человек, ответим серверу позже. */
    private fun onSubscribe(from: String): SubscribeListener.SubscribeAnswer? {
        if (from in Blocked) return SubscribeListener.SubscribeAnswer.Deny
        // мы сами его добавили или уже переписываемся
        if (from in rosterJids || chat(from)?.let { !it.request && it.isContact } == true) return SubscribeListener.SubscribeAnswer.ApproveAndAlsoRequestIfRequired
        onMain { if (chat(from) == null) addRequest(Chat(from, Contact(from, from.substringBefore('@')), "", sortKey = System.currentTimeMillis(), request = true, isContact = false)) }
        return null
    }

    /** О запросе говорим один раз и без текста: его пишет незнакомый. */
    private fun notifyRequest(c: Chat) {
        if (AppSettings.notifications) onNotify?.invoke(t(if (c.isGroup) "Приглашение в группу" else "Запрос на переписку"), if (Lock.on) "" else c.id, c.id, false)
    }

    private fun addRequest(c: Chat) {
        val pos = chats.indexOfFirst { chatOrder.compare(c, it) <= 0 }
        if (pos < 0) chats.add(c) else chats.add(pos, c)
        saveChat(c)
        notifyRequest(c)
    }

    /** Принять запрос: дальше обычный чат. */
    fun acceptRequest(jid: String) {
        val i = chats.indexOfFirst { it.id == jid }
        if (i < 0 || !chats[i].request) return
        val group = chats[i].isGroup
        chats[i] = chats[i].copy(request = false, isContact = !group)
        saveChat(chats[i])
        val conn = connection ?: return
        io.launch {
            if (group) return@launch joinInvited(conn, jid, null, accepted = true)
            addToRoster(conn, jid)
            sendDisplayed(jid)
        }
    }

    /** Разрешить видеть нас и попросить то же в ответ. */
    private fun addToRoster(conn: XMPPTCPConnection, jid: String) {
        runCatching {
            val bare = JidCreate.bareFrom(jid)
            conn.sendStanza(StanzaBuilder.buildPresence().ofType(Presence.Type.subscribed).to(bare).build())
            val roster = Roster.getInstanceFor(conn)
            if (roster.getEntry(bare)?.canSeeHisPresence() != true) roster.createItemAndRequestSubscription(bare, chat(jid)?.contact?.name, null)
        }.onFailure { Log.w(TAG, "add contact failed", it) }
    }

    /** Отклонить запрос. Человек об этом не узнает: просто не увидит нас в сети. */
    fun declineRequest(jid: String) {
        val group = chat(jid)?.isGroup == true
        chats.removeAll { it.id == jid }
        messages.remove(jid)
        io.launch {
            db.messages().clearChat(jid)
            chatWrites.withLock { db.chats().delete(jid) }
        }
        val conn = connection ?: return
        if (!group) io.launch {
            runCatching { conn.sendStanza(StanzaBuilder.buildPresence().ofType(Presence.Type.unsubscribed).to(JidCreate.bareFrom(jid)).build()) }
        }
    }

    fun setBlocked(jid: String, on: Boolean) {
        val conn = connection
        if (on && chat(jid)?.request == true) declineRequest(jid)
        io.launch { Blocked.set(conn, jid, on) }
    }

    /** Добавить в контакты того, с кем уже переписываемся. */
    fun addContact(jid: String) {
        val conn = connection ?: return showToast(t("Нет подключения к серверу"))
        io.launch { addToRoster(conn, jid) }
    }

    /** Убрать из контактов, а переписку оставить. Вместе с перепиской - [deleteChat]. */
    fun removeContact(jid: String) {
        val i = chats.indexOfFirst { it.id == jid }
        if (i >= 0) {
            chats[i] = chats[i].copy(isContact = false, contact = chats[i].contact.copy(online = false))
            saveChat(chats[i])
        }
        val conn = connection ?: return
        io.launch {
            runCatching {
                val roster = Roster.getInstanceFor(conn)
                roster.getEntry(JidCreate.bareFrom(jid))?.let { roster.removeEntry(it) }
            }.onFailure { Log.w(TAG, "remove contact failed", it) }
        }
    }

    private fun setupGroups(conn: XMPPTCPConnection) {
        val mgr = MultiUserChatManager.getInstanceFor(conn)
        mgr.addInvitationListener { _, muc, inviter, _, _, _, _ ->
            io.launch { joinInvited(conn, muc.room.toString(), inviter?.asBareJid()?.toString()) }
        }
        conn.addAsyncStanzaListener(
            { stanza ->
                val from = stanza.from?.asBareJid()?.toString()
                // «от самой группы» - копия обычного приглашения, его разобрали выше
                extAttr(stanza, "x", CONFERENCE_NS, "jid")?.lowercase()?.takeIf { it != from }?.let { room ->
                    io.launch { joinInvited(conn, room, from) }
                }
            },
            StanzaExtensionFilter("x", CONFERENCE_NS),
        )
        conn.addAsyncStanzaListener(
            { stanza ->
                val msg = stanza as? StanzaMessage ?: return@addAsyncStanzaListener
                val room = msg.from?.asBareJid()?.toString()?.takeIf(::isGroup) ?: return@addAsyncStanzaListener
                val cond = msg.error?.condition
                Log.w(TAG, "group $room rejected ${msg.stanzaId}: ${msg.error}")
                val sid = msg.stanzaId
                if (cond == StanzaError.Condition.not_acceptable && sid != null && retriedGroupMessages.add(sid)) {
                    // нас выкинуло из группы - заходим заново и досылаем один раз
                    io.launch {
                        runCatching { mucOf(conn, room).leave() }
                        if (joinRoom(conn, room)) {
                            db.messages().byStanza(room, sid)?.takeIf { it.outgoing }?.let { own ->
                                db.messages().markPending(own.id)
                                onMain { updateInList(room, own.id) { it.copy(status = MessageStatus.SENDING) } }
                            }
                            flushPending(conn, groups = true)
                        }
                    }
                } else {
                    showToast(t("Группа не приняла сообщение") + if (cond == StanzaError.Condition.forbidden) t(": у вас нет права писать") else "")
                }
            },
            { stanza -> stanza is StanzaMessage && stanza.type == StanzaMessage.Type.error },
        )
    }

    private suspend fun startGroups(conn: XMPPTCPConnection) {
        loadBookmarks(conn)
        joinGroups(conn)
    }

    private fun loadBookmarks(conn: XMPPTCPConnection) {
        val marks = runCatching { fetchBookmarks(conn) }.onFailure { Log.w(TAG, "bookmarks fetch failed", it) }.getOrDefault(emptyList())
        for (b in marks) {
            if (!b.autojoin) continue
            b.nick?.takeIf { it.isNotBlank() }?.let { groupNicks.putIfAbsent(b.jid, it) }
            ensureGroupChat(b.jid, b.name)
        }
    }

    private suspend fun joinGroups(conn: XMPPTCPConnection) {
        for (room in groupIds.toList()) joinRoom(conn, room)
        flushPending(conn, groups = true)
    }

    private fun ensureGroupChat(room: String, name: String?) {
        groupIds.add(room)
        onMain {
            val i = chats.indexOfFirst { it.id == room }
            if (i >= 0) {
                val cur = chats[i]
                val newName = name?.takeIf { it.isNotBlank() } ?: cur.contact.name
                if (!cur.isGroup || cur.request || cur.contact.name != newName) {
                    chats[i] = cur.copy(isGroup = true, request = false, contact = cur.contact.copy(name = newName))
                    saveChat(chats[i])
                }
            } else {
                val c = Chat(room, Contact(room, name?.takeIf { it.isNotBlank() } ?: room.substringBefore('@')), "", sortKey = 0, isGroup = true)
                insertSorted(c)
                saveChat(c)
            }
        }
    }

    private fun mucOf(conn: XMPPTCPConnection, room: String): MultiUserChat =
        MultiUserChatManager.getInstanceFor(conn).getMultiUserChat(JidCreate.entityBareFrom(room))

    private fun groupJoined(conn: XMPPTCPConnection, room: String) = room !in staleRooms && runCatching { mucOf(conn, room).isJoined }.getOrDefault(false)

    /**
     * После переподключения с новой сессией сервер нас в группах уже не числит, а Smack считает, что мы внутри.
     * Его автовход сначала ждёт ответа на «выход», не дожидается и сдаётся - группа молчит до перезапуска.
     * Поэтому сбрасываем его состояние сами и входим заново в [joinRoom].
     */
    private val staleRooms: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun forgetJoined(muc: MultiUserChat) {
        runCatching {
            MultiUserChat::class.java.getDeclaredMethod("userHasLeft").apply { isAccessible = true }.invoke(muc)
        }.onFailure {
            Log.w(TAG, "cannot reset group state, leaving instead", it)
            runCatching { muc.leave() }
        }
    }

    private val joinLock = Mutex()

    private fun listenGroup(room: String, muc: MultiUserChat) {
        if (synchronized(mucWithListeners) { mucWithListeners.add(muc) }) {
            muc.addMessageListener { onGroupMessage(room, muc, it) }
            muc.addParticipantListener { publishMembers(room, muc) }
            muc.addUserStatusListener(object : UserStatusListener {
                private fun out(what: String) {
                    showToast("${t(what)} «${chat(room)?.contact?.name ?: room}»")
                    onMain { groupMembers.remove(room) }
                }
                override fun kicked(actor: Jid?, reason: String?) = out("Вас исключили из группы")
                override fun banned(actor: Jid?, reason: String?) = out("Вас исключили из группы")
                override fun membershipRevoked() = out("Вас исключили из группы")
                override fun roomDestroyed(alternateMUC: MultiUserChat?, reason: String?) = out("Владелец удалил группу")
            })
        }
    }

    private suspend fun joinRoom(conn: XMPPTCPConnection, room: String): Boolean = joinLock.withLock {
        val muc = runCatching { mucOf(conn, room) }.getOrNull() ?: return false
        listenGroup(room, muc)
        if (staleRooms.remove(room) && muc.isJoined) forgetJoined(muc)
        if (muc.isJoined) return true
        // с последнего входящего (минус запас) или с начала пропуска, который в прошлый раз не дочитали
        val last = db.messages().lastIncoming(room)?.timestamp ?: db.messages().lastForChat(room)?.timestamp
        var since = AppSettings.get("gap_$room")?.toLongOrNull() ?: listOfNotNull(last, syncMark().takeIf { last != null }).minOrNull()?.minus(15 * 60 * 1000)
        val mam = roomArchive(muc)
        // группу могли создать на другом нашем устройстве: при первом входе тоже читаем архив, но без нерасшифрованного
        val first = since == null
        if (mam != null) {
            if (since == null) since = System.currentTimeMillis() - 30 * DAY_MS
            if (AppSettings.get("roomFix_$room") == null) since = minOf(since, System.currentTimeMillis() - 30 * DAY_MS)
            AppSettings.put("gap_$room", since.toString())
        }
        var nick = myNick(room)
        repeat(3) {
            try {
                val b = muc.getEnterConfigurationBuilder(Resourcepart.from(nick))
                if (mam != null) b.requestNoHistory() else if (since != null) b.requestHistorySince(Date(since)) else b.requestMaxStanzasHistory(50)
                muc.join(b.build())
                groupNicks[room] = nick
                publishMembers(room, muc)
                loadAffiliates(room, muc)
                io.launch { loadGroupAvatar(conn, room) }
                if (mam != null && since != null) io.launch { syncRoom(conn, room, muc, mam, since, first) }
                return true
            } catch (e: Exception) {
                if (e is XMPPException.XMPPErrorException && e.stanzaError?.condition == StanzaError.Condition.conflict) {
                    nick += "_"
                } else {
                    Log.w(TAG, "join $room failed", e)
                    return false
                }
            }
        }
        return false
    }

    private fun onGroupMessage(room: String, muc: MultiUserChat, msg: StanzaMessage, decrypted: String? = null) {
        if (msg.type == StanzaMessage.Type.error) return
        if (msg.body == null && Regex("""<status\b[^>]*code=['"]104['"]""").containsMatchIn(msg.toXML().toString())) {
            // владелец поменял настройки группы - возможно, название или фото
            val conn = connection ?: return
            io.launch {
                val name = runCatching { MultiUserChatManager.getInstanceFor(conn).getRoomInfo(muc.room).name }.getOrNull()
                ensureGroupChat(room, name)
                loadGroupAvatar(conn, room)
            }
            return
        }
        val omemo = Omemo.hasOmemo(msg)
        if (msg.body == null && decrypted == null && !omemo) return
        val nick = msg.from?.resourceOrNull?.toString()
        val mine = nick != null && nick == muc.nickname?.toString()
        val delay = DelayInformation.from(msg)
        val ts = arrivals.of(msg)
        io.launch {
            val sid = msg.stanzaId
            if (mine && sid != null) {
                db.messages().byStanza(room, sid)?.let {
                    raiseStatus(room, it.id, MessageStatus.DELIVERED)
                    return@launch
                }
            }
            val xml = msg.toXML().toString()
            val serverId = Regex("""<stanza-id\b[^>]*\bid=['"]([^'"]+)['"]""").find(xml)?.groupValues?.get(1)
            var text = decrypted
            if (text == null && omemo) {
                if ((sid ?: serverId)?.let { db.messages().countStanza(room, it) > 0 } == true) return@launch
                val occupant = runCatching { muc.getOccupant(msg.from.asEntityFullJidIfPossible()) }.getOrNull()
                // участник сейчас в группе - сообщение расшифрует Smack и вернёт сюда же
                if (Omemo.ready && occupant?.jid != null) return@launch
                val real = Regex("""<item\b[^>]*\bjid=['"]([^'"/]+)""").find(xml)?.groupValues?.get(1)
                    ?: groupAffiliates[room]?.firstOrNull { it.nick == nick }?.jid
                    ?: if (mine) myJid else null
                val since = AppSettings.get("omemoSince")?.toLongOrNull() ?: Long.MAX_VALUE
                text = real?.let { Omemo.decrypt(it, msg) } ?: if (ts < since) BEFORE_DEVICE else UNDECRYPTED
            }
            handleChatMessage(room, msg, outgoing = mine, ts = ts, fallbackId = serverId, decrypted = text, sender = nick, notify = delay == null)
        }
    }

    private fun publishMembers(room: String, muc: MultiUserChat) {
        val online = runCatching {
            muc.occupants.mapNotNull { occ ->
                val o = muc.getOccupant(occ) ?: return@mapNotNull null
                GroupMember(occ.resourcepart.toString(), o.jid?.asBareJid()?.toString(), true, o.affiliation?.name ?: "none")
            }
        }.getOrDefault(emptyList())
        val jids = online.mapNotNull { it.jid }.toSet()
        val nicks = online.map { it.nick }.toSet()
        val offline = groupAffiliates[room].orEmpty().filter { (it.jid == null || it.jid !in jids) && it.nick !in nicks }
        val rank = mapOf("owner" to 0, "admin" to 1, "member" to 2)
        val all = (online + offline).sortedWith(
            compareByDescending<GroupMember> { it.online }.thenBy { rank[it.affiliation] ?: 3 }.thenBy { it.nick.lowercase() },
        )
        onMain {
            groupMembers[room] = all
            all.forEach { m -> m.jid?.let { nickOwners["$room/${m.nick}"] = it } }
        }
    }

    private fun loadAffiliates(room: String, muc: MultiUserChat) {
        io.launch {
            val out = ArrayList<GroupMember>()
            fun add(list: List<org.jivesoftware.smackx.muc.Affiliate>, aff: String) = list.forEach { a ->
                val jid = a.jid?.asBareJid()?.toString()
                val nick = a.nick?.toString() ?: jid?.substringBefore('@')
                if (nick != null) out.add(GroupMember(nick, jid, false, aff))
            }
            runCatching { add(muc.owners, "owner") }
            runCatching { add(muc.admins, "admin") }
            runCatching { add(muc.members, "member") }
            if (out.isNotEmpty()) {
                groupAffiliates[room] = out.distinctBy { it.jid ?: it.nick }
                publishMembers(room, muc)
            }
        }
    }

    /** Создать закрытую группу; участники видят адреса друг друга - иначе в ней не работает шифрование. */
    suspend fun createGroup(name: String, members: List<String>): Result<String> = withContext(Dispatchers.IO) {
        val conn = connection?.takeIf { it.isAuthenticated } ?: return@withContext Result.failure(Exception(t("Нет подключения к серверу")))
        val mgr = MultiUserChatManager.getInstanceFor(conn)
        val service = runCatching { mgr.mucServiceDomains.firstOrNull() }.getOrNull()
            ?: return@withContext Result.failure(Exception(t("Ваш сервер не поддерживает группы")))
        val slug = name.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(20).ifEmpty { "group" }
        val abc = "abcdefghijklmnopqrstuvwxyz0123456789"
        val rnd = java.security.SecureRandom()
        val jid = JidCreate.entityBareFrom(slug + "-" + (1..6).map { abc[rnd.nextInt(abc.length)] }.joinToString("") + "@" + service)
        val room = jid.toString()
        val nick = defaultNick()
        try {
            val muc = mgr.getMultiUserChat(jid)
            groupNicks[room] = nick
            groupIds.add(room)
            listenGroup(room, muc)
            joinLock.withLock { muc.create(Resourcepart.from(nick)) }
            val form = muc.configurationForm.fillableForm
            runCatching { form.setAnswer("muc#roomconfig_roomname", name) }
            for ((k, v) in listOf("persistentroom" to true, "membersonly" to true, "publicroom" to false)) runCatching { form.setAnswer("muc#roomconfig_$k", v) }
            runCatching { form.setAnswer("muc#roomconfig_whois", "anyone") }
            muc.sendConfigurationForm(form)
            ensureGroupChat(room, name)
            invite(conn, muc, members, name)
            runCatching { publishBookmark(conn, room, name, nick) }.onFailure { Log.w(TAG, "bookmark failed", it) }
            publishMembers(room, muc)
            loadAffiliates(room, muc)
            onMain { updateChat(room) { it.copy(sortKey = System.currentTimeMillis()) } }
            Result.success(room)
        } catch (e: Exception) {
            Log.w(TAG, "create group failed", e)
            forgetGroup(room)
            Result.failure(Exception(t("Не удалось создать группу: ") + (e.message ?: e.javaClass.simpleName)))
        }
    }

    suspend fun joinByAddress(address: String): Result<String> = withContext(Dispatchers.IO) {
        val conn = connection?.takeIf { it.isAuthenticated } ?: return@withContext Result.failure(Exception(t("Нет подключения к серверу")))
        val jid = runCatching { JidCreate.entityBareFrom(address.trim().removePrefix("xmpp:").substringBefore('?').lowercase()) }.getOrNull()
            ?: return@withContext Result.failure(Exception(t("Некорректный адрес. Пример: chat@conference.jabber.de")))
        val room = jid.toString()
        val name = try {
            MultiUserChatManager.getInstanceFor(conn).getRoomInfo(jid).name?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            return@withContext Result.failure(Exception(t("Группа не найдена")))
        }
        val existed = isGroup(room)
        ensureGroupChat(room, name)
        if (!joinRoom(conn, room)) {
            if (!existed) forgetGroup(room)
            return@withContext Result.failure(Exception(t("Не удалось войти: группа закрытая, нужно приглашение")))
        }
        runCatching { publishBookmark(conn, room, name ?: jid.localpart.toString(), myNick(room)) }
        Result.success(room)
    }

    private suspend fun forgetGroup(room: String) {
        groupIds.remove(room)
        onMain { chats.removeAll { it.id == room }; messages.remove(room); groupMembers.remove(room) }
        chatWrites.withLock { db.chats().delete(room) }
    }

    fun inviteToGroup(room: String, jids: List<String>) {
        val conn = connection ?: return
        io.launch {
            try {
                val muc = mucOf(conn, room)
                invite(conn, muc, jids, chat(room)?.contact?.name.orEmpty())
                loadAffiliates(room, muc)
                showToast(if (jids.size == 1) t("Приглашение отправлено") else t("Приглашения отправлены"))
            } catch (e: Exception) {
                showToast(t("Не удалось пригласить: ") + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun invite(conn: XMPPTCPConnection, muc: MultiUserChat, jids: List<String>, reason: String) {
        val bare = jids.mapNotNull { runCatching { JidCreate.entityBareFrom(it) }.getOrNull() }
        if (bare.isEmpty()) return
        // в закрытую группу пускают только участников - сначала даём членство
        runCatching { muc.grantMembership(bare) }.onFailure { Log.w(TAG, "grant membership failed", it) }
        for (j in bare) {
            runCatching { muc.invite(j, reason) }.onFailure { Log.w(TAG, "invite failed", it) }
            runCatching { // прямое приглашение - его надёжно понимает Conversations
                val x = StandardExtensionElement.builder("x", CONFERENCE_NS).addAttribute("jid", muc.room.toString()).addAttribute("reason", reason).build()
                conn.sendStanza(StanzaBuilder.buildMessage().to(j).addExtension(x).build())
            }
        }
    }

    /** Исключить участника: забираем членство, сервер сам выведет его из закрытой группы. */
    fun removeFromGroup(room: String, member: GroupMember) {
        val conn = connection ?: return
        io.launch {
            try {
                val muc = mucOf(conn, room)
                member.jid?.let { muc.revokeMembership(JidCreate.entityBareFrom(it)) }
                if (muc.occupants.any { it.resourceOrNull?.toString() == member.nick }) runCatching { muc.kickParticipant(Resourcepart.from(member.nick), "") }
                loadAffiliates(room, muc)
                showToast(t("%s больше не в группе", member.nick))
            } catch (e: Exception) {
                Log.w(TAG, "remove member failed", e)
                showToast(t("Не удалось исключить: нужны права владельца или админа"))
            }
        }
    }

    fun renameGroup(room: String, name: String) {
        val n = name.trim().ifEmpty { return }
        val conn = connection ?: return
        io.launch {
            try {
                val muc = mucOf(conn, room)
                val form = muc.configurationForm.fillableForm
                form.setAnswer("muc#roomconfig_roomname", n)
                muc.sendConfigurationForm(form)
                ensureGroupChat(room, n)
                runCatching { publishBookmark(conn, room, n, myNick(room)) }
            } catch (e: Exception) {
                Log.w(TAG, "rename group failed", e)
                showToast(t("Переименовать группу может только владелец"))
            }
        }
    }

    /** Удалить чат с перепиской; группу при этом покидаем. На телефоне и сервере история остаётся. */
    fun deleteChat(id: String) {
        if (chat(id)?.request == true) return declineRequest(id)
        val group = isGroup(id)
        if (openChat == id) openChat = null
        chats.removeAll { it.id == id }
        messages.remove(id)
        groupMembers.remove(id)
        groupIds.remove(id)
        waitingKeys.remove(id)
        AppSettings.setPlainOk(id, false)
        val conn = connection
        io.launch {
            db.messages().clearChat(id)
            chatWrites.withLock { db.chats().delete(id) }
            if (conn == null) return@launch
            if (group) {
                runCatching { mucOf(conn, id).leave() }
                runCatching { pubsubSet(conn, "<retract node='$BOOKMARKS_NS' notify='true'><item id='${xmlEscape(id)}'/></retract>") }
            } else runCatching {
                val roster = Roster.getInstanceFor(conn)
                roster.getEntry(JidCreate.bareFrom(id))?.let { roster.removeEntry(it) }
            }.onFailure { Log.w(TAG, "remove contact failed", it) }
        }
    }

    fun renameContact(jid: String, name: String) {
        val n = name.trim().ifEmpty { return }
        updateChat(jid) { it.copy(contact = it.contact.copy(name = n)) }
        val conn = connection ?: return
        io.launch { runCatching { Roster.getInstanceFor(conn).getEntry(JidCreate.bareFrom(jid))?.setName(n) }.onFailure { Log.w(TAG, "rename failed", it) } }
    }

    fun mentionsMe(room: String, text: String): Boolean {
        val names = listOf(myNick(room), myName).filter { it.isNotBlank() }.distinct()
        val s = text.trimStart()
        return names.any { n ->
            Regex("@" + Regex.escape(n) + "(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE).containsMatchIn(text) ||
                (s.startsWith(n, ignoreCase = true) && s.length > n.length && s[n.length] in ":,")
        }
    }

    // ============================================================ профиль

    private fun pubsubSet(conn: XMPPTCPConnection, inner: String) {
        conn.createStanzaCollectorAndSend(PubSubIq(inner, null, IQ.Type.set)).nextResultOrThrow<IQ>()
    }

    fun updateMyName(name: String) {
        val n = name.trim().ifEmpty { return }
        myName = n
        AppSettings.put("myName", n)
        val conn = connection ?: return
        io.launch {
            runCatching { pubsubSet(conn, "<publish node='$NICK_NS'><item><nick xmlns='$NICK_NS'>${xmlEscape(n)}</nick></item></publish>") }
                .onSuccess { showToast(t("Имя обновлено")) }
                .onFailure { Log.w(TAG, "nick publish failed", it); showToast("Не удалось сохранить имя на сервере") }
        }
    }

    fun setMyAvatar(f: File) {
        val conn = connection ?: return showToast(t("Нет подключения к серверу"))
        io.launch {
            val jpg = Images.square(f, AVATAR_SIZE) ?: return@launch showToast(t("Это не картинка"))
            runCatching {
                val sha = sha1Hex(jpg)
                val b64 = Base64.encodeToString(jpg, Base64.NO_WRAP)
                // сначала сами данные, потом сведения о них - по ним контакты узнают о новом фото
                pubsubSet(conn, "<publish node='$AVATAR_DATA_NS'><item id='$sha'><data xmlns='$AVATAR_DATA_NS'>$b64</data></item></publish>")
                pubsubSet(
                    conn,
                    "<publish node='$AVATAR_META_NS'><item id='$sha'><metadata xmlns='$AVATAR_META_NS'>" +
                        "<info bytes='${jpg.size}' id='$sha' height='$AVATAR_SIZE' width='$AVATAR_SIZE' type='image/jpeg'/></metadata></item></publish>",
                )
                val path = saveAvatar(jpg)
                onMain { setAvatar(myJid, path) }
                showToast(t("Фото профиля обновлено"))
            }.onFailure { Log.w(TAG, "avatar publish failed", it); showToast("Не удалось обновить фото") }
        }
    }

    fun setGroupAvatar(room: String, f: File) {
        val conn = connection ?: return showToast(t("Нет подключения к серверу"))
        io.launch {
            val jpg = Images.square(f, AVATAR_SIZE) ?: return@launch showToast(t("Это не картинка"))
            runCatching {
                val b64 = Base64.encodeToString(jpg, Base64.NO_WRAP)
                conn.createStanzaCollectorAndSend(
                    VCardIq("<PHOTO><TYPE>image/jpeg</TYPE><BINVAL>$b64</BINVAL></PHOTO>", JidCreate.entityBareFrom(room), IQ.Type.set),
                ).nextResultOrThrow<IQ>()
                val path = saveAvatar(jpg)
                onMain { setAvatar(room, path) }
                showToast(t("Фото группы обновлено"))
            }.onFailure {
                Log.w(TAG, "group avatar failed", it)
                val cond = (it as? XMPPException.XMPPErrorException)?.stanzaError?.condition
                showToast(
                    when (cond) {
                        StanzaError.Condition.forbidden, StanzaError.Condition.not_allowed -> t("Менять фото может только владелец или админ")
                        StanzaError.Condition.service_unavailable, StanzaError.Condition.feature_not_implemented -> t("Сервер не поддерживает фото групп")
                        else -> t("Не удалось обновить фото группы")
                    },
                )
            }
        }
    }

    // ============================================================ добавить переписку из копии (.xgb)

    /** Ключи OMEMO из копии здесь не берём: у компьютера уже есть свои. */
    fun importPhone(file: File, password: String, onDone: (String) -> Unit) {
        if (importing) return
        importing = true
        val me = myJid
        io.launch {
            val text = try {
                val r = PhoneBackup.read(file, password, me, AppDirs.file("attachments"), AppDirs.file("stickers"))
                val n = storePhone(r)
                onMain { Stickers.reload() }
                t("Перенесено сообщений: %s.", n) + if (n == 0 && r.messages.isNotEmpty()) t(" Похоже, всё уже перенесено.") else ""
            } catch (e: PhoneBackup.BackupException) {
                e.message!!
            } catch (e: OutOfMemoryError) {
                t("Копия слишком большая. Сделайте копию без файлов.")
            } catch (e: Exception) {
                Log.w(TAG, "phone import failed", e)
                t("Не удалось прочитать копию: %s", e.message ?: e.javaClass.simpleName)
            }
            onMain { importing = false; onDone(text) }
        }
    }

    /** [settings] - вернуть чатам и настройки: закреплён, в архиве, без звука, шифрование. */
    private suspend fun storePhone(r: PhoneBackup.Data, settings: Boolean = false): Int {
        var added = 0
        for ((jid, list) in r.messages.groupBy { it.chatJid }) {
            val info = r.chats[jid]
            // из групп, где вас здесь нет, историю не берём: программа сама вошла бы в них
            if (info?.isGroup == true && !isGroup(jid)) continue
            val out = ArrayList<MessageEntity>()
            storeLock.withLock {
                val have = db.messages().everything(jid)
                val byId = have.filter { it.stanzaId != null }.associateBy { it.stanzaId!! }
                val same = have.map { Triple(it.timestamp / 1000, it.outgoing, it.body) }.toHashSet()
                for (m in list) {
                    val old = m.stanzaId?.let { byId[it] }
                    if (old != null) {
                        if (old.deleted || m.deleted || (old.body != BEFORE_DEVICE && old.body != UNDECRYPTED)) continue
                        if (m.body == UNDECRYPTED) continue
                        out += m.copy(id = old.id)
                    } else {
                        if (!same.add(Triple(m.timestamp / 1000, m.outgoing, m.body)) && m.fileName == null) continue
                        out += m.copy(id = idGen.incrementAndGet())
                    }
                    if (!m.deleted) added++
                }
                out.chunked(500).forEach { db.messages().insertAll(it) }
            }
            if (out.isNotEmpty()) refreshAfterImport(jid, info?.name, info.takeIf { settings })
        }
        return added
    }

    private suspend fun refreshAfterImport(jid: String, name: String?, keep: PhoneBackup.ChatInfo? = null) {
        val fresh = db.messages().forChat(jid).map { it.toModel() }
        val last = fresh.lastOrNull()
        onMain {
            messages[jid]?.let { l -> l.clear(); l.addAll(fresh) }
            val i = chats.indexOfFirst { it.id == jid }
            val base = if (i >= 0) chats.removeAt(i) else Chat(jid, Contact(jid, if (jid == myJid) SAVED_NAME else name ?: jid.substringBefore('@')), "")
            val kept = if (keep == null) base else base.copy(omemo = keep.omemo, pinned = keep.pinned, muted = keep.muted, archived = keep.archived)
            val c = if (last == null) kept else kept.copy(
                lastMessage = chatPreview(last, base.isGroup, base.contact.name), lastOutgoing = last.outgoing,
                lastRead = last.status == MessageStatus.READ, sortKey = maxOf(base.sortKey, last.timestamp),
            )
            insertSorted(c)
            saveChat(c)
        }
    }

    private suspend fun joinInvited(conn: XMPPTCPConnection, room: String, inviter: String?, accepted: Boolean = false) {
        if (isGroup(room) && groupJoined(conn, room)) return
        if (inviter != null && inviter in Blocked) return
        // к своим заходим сразу, а приглашение от незнакомого ждёт решения
        if (!accepted && inviter != myJid && inviter?.let { chat(it) }?.request != false) {
            // приглашение могло прийти раньше чёрного списка
            repeat(40) { if (!Blocked.synced) delay(250) }
            if (chat(room) != null || inviter != null && inviter in Blocked) return
            val who = inviter?.takeIf { it != room }
            val text = if (who != null) com.yarthorn.messenger.ui.i18n.t("Вас приглашает %s", who) else com.yarthorn.messenger.ui.i18n.t("Приглашение в группу")
            // одно приглашение приходит в двух видах сразу
            storeLock.withLock {
                if (db.messages().forChat(room).isNotEmpty()) return
                db.messages().upsert(Message(idGen.incrementAndGet(), text, System.currentTimeMillis(), outgoing = false).toEntity(room))
            }
            onMain { if (chat(room) == null) addRequest(Chat(room, Contact(room, room.substringBefore('@')), text, sortKey = System.currentTimeMillis(), isGroup = true, request = true, isContact = false)) }
            return
        }
        val name = runCatching { MultiUserChatManager.getInstanceFor(conn).getRoomInfo(JidCreate.entityBareFrom(room)).name }
            .getOrNull()?.takeIf { it.isNotBlank() }
        ensureGroupChat(room, name)
        if (joinRoom(conn, room)) {
            runCatching { publishBookmark(conn, room, name ?: room.substringBefore('@'), myNick(room)) }
            showToast(t("Вас добавили в группу «%s»", name ?: room.substringBefore('@')))
        }
    }

    private class Bookmark(val jid: String, val name: String?, val nick: String?, val autojoin: Boolean)

    private fun fetchBookmarks(conn: XMPPTCPConnection): List<Bookmark> {
        val xml = try {
            conn.createStanzaCollectorAndSend(PubSubIq("<items node='$BOOKMARKS_NS'/>", null, IQ.Type.get)).nextResultOrThrow<IQ>().toXML().toString()
        } catch (e: XMPPException.XMPPErrorException) {
            if (e.stanzaError?.condition == StanzaError.Condition.item_not_found) return emptyList() // закладок ещё нет
            throw e
        }
        return Regex("""<item\b[^>]*\bid=['"]([^'"]+)['"][^>]*>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).mapNotNull { m ->
            val body = m.groupValues[2]
            if (!body.contains("conference")) return@mapNotNull null
            val conf = Regex("""<conference\b[^>]*>""").find(body)?.value ?: body
            Bookmark(
                jid = xmlUnescape(m.groupValues[1]).lowercase(),
                name = Regex("""\bname=['"]([^'"]*)['"]""").find(conf)?.groupValues?.get(1)?.let(::xmlUnescape),
                nick = Regex("""<nick>([^<]*)</nick>""").find(body)?.groupValues?.get(1)?.let(::xmlUnescape),
                autojoin = Regex("""\bautojoin=['"](true|1)['"]""").containsMatchIn(conf),
            )
        }.toList()
    }

    private fun publishBookmark(conn: XMPPTCPConnection, room: String, name: String, nick: String) {
        fun field(k: String, v: String) = "<field var='pubsub#$k'><value>$v</value></field>"
        val inner = "<publish node='$BOOKMARKS_NS'><item id='${xmlEscape(room)}'>" +
            "<conference xmlns='$BOOKMARKS_NS' name='${xmlEscape(name)}' autojoin='true'><nick>${xmlEscape(nick)}</nick></conference>" +
            "</item></publish><publish-options><x xmlns='jabber:x:data' type='submit'>" +
            "<field var='FORM_TYPE' type='hidden'><value>http://jabber.org/protocol/pubsub#publish-options</value></field>" +
            field("persist_items", "true") + field("max_items", "max") + field("send_last_published_item", "never") +
            field("access_model", "whitelist") + "</x></publish-options>"
        conn.createStanzaCollectorAndSend(PubSubIq(inner, null, IQ.Type.set)).nextResultOrThrow<IQ>()
    }

    // ============================================================ аватарки

    private val avatarDir = AppDirs.file("avatars")

    private fun sha1Hex(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

    private fun saveAvatar(bytes: ByteArray): String {
        val f = File(avatarDir.apply { mkdirs() }, sha1Hex(bytes) + ".jpg")
        if (!f.exists()) f.writeBytes(bytes)
        return f.absolutePath
    }

    /** Вступили в группу на другом своём устройстве - появляется и здесь. */
    private suspend fun joinFromBookmarks(conn: XMPPTCPConnection) {
        delay(2_000)
        if (connection !== conn || !conn.isAuthenticated) return
        for (b in runCatching { fetchBookmarks(conn) }.getOrDefault(emptyList())) {
            if (!b.autojoin || isGroup(b.jid)) continue
            b.nick?.takeIf { it.isNotBlank() }?.let { groupNicks.putIfAbsent(b.jid, it) }
            ensureGroupChat(b.jid, b.name)
            joinRoom(conn, b.jid)
        }
    }

    private fun handlePepEvent(stanza: Stanza, conn: XMPPTCPConnection) {
        val xml = stanza.toXML().toString()
        val from = stanza.from?.asBareJid()?.toString() ?: conn.user.asBareJid().toString()
        if (from == myJid && Regex("""<items[^>]*node=['"]urn:xmpp:bookmarks:1['"]""").containsMatchIn(xml) && xml.contains("autojoin")) {
            io.launch { joinFromBookmarks(conn) }
            return
        }
        if (!xml.contains(AVATAR_META_NS)) return
        val items = Regex("""<items[^>]*node=['"]urn:xmpp:avatar:metadata['"][^>]*>(.*?)</items>""", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1) ?: return
        val info = Regex("""<info\b[^>]*>""").find(items)?.value
        if (info == null) {
            onMain { setAvatar(from, null) }
            return
        }
        // id - это SHA-1 картинки. Он приходит от собеседника и становится именем файла, поэтому проверяем формат и сумму
        val sha = Regex("""\bid=['"]([0-9a-fA-F]{40})['"]""").find(info)?.groupValues?.get(1)?.lowercase() ?: return
        io.launch {
            val cached = File(avatarDir, "$sha.jpg")
            val path = if (cached.exists()) cached.absolutePath else runCatching {
                val iq = PubSubIq("<items node='$AVATAR_DATA_NS'><item id='$sha'/></items>", JidCreate.bareFrom(from), IQ.Type.get)
                val resp = conn.createStanzaCollectorAndSend(iq).nextResultOrThrow<IQ>().toXML().toString()
                val b64 = Regex("""<data[^>]*>([^<]+)</data>""").find(resp)?.groupValues?.get(1) ?: return@launch
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                if (sha1Hex(bytes) != sha) return@launch
                saveAvatar(bytes)
            }.onFailure { Log.w(TAG, "avatar fetch failed for $from", it) }.getOrNull() ?: return@launch
            onMain { setAvatar(from, path) }
        }
    }

    private fun loadGroupAvatar(conn: XMPPTCPConnection, room: String) {
        runCatching {
            val resp = conn.createStanzaCollectorAndSend(VCardIq("", JidCreate.entityBareFrom(room), IQ.Type.get)).nextResultOrThrow<IQ>()
            val b64 = Regex("""<BINVAL>([^<]+)</BINVAL>""").find(resp.toXML().toString())?.groupValues?.get(1)
            if (b64.isNullOrBlank()) return
            val path = saveAvatar(Base64.decode(b64, Base64.DEFAULT))
            onMain { setAvatar(room, path) }
        }
    }

    private fun setAvatar(jid: String, path: String?) {
        if (jid == myJid) {
            myAvatar = path
            AppSettings.put("myAvatar", path)
            return
        }
        val i = chats.indexOfFirst { it.id == jid }
        if (i >= 0 && chats[i].contact.avatar != path) {
            chats[i] = chats[i].copy(contact = chats[i].contact.copy(avatar = path))
            saveChat(chats[i])
        }
    }

    // ============================================================ надёжность соединения

    private fun syncMark(): Long? = AppSettings.get("syncMark")?.toLongOrNull()

    private fun setSyncMark(t: Long) {
        if (t > (syncMark() ?: 0L)) AppSettings.put("syncMark", t.toString())
    }

    private val checking = AtomicBoolean(false)
    private val retryNow = Channel<Unit>(Channel.CONFLATED)

    private suspend fun pauseBeforeRetry(ms: Long) {
        withTimeoutOrNull(ms) { retryNow.receive() }
    }

    /** Внешний повод: окно открыли, компьютер проснулся. Прерывает паузу между попытками. */
    fun wakeConnection(reason: String) {
        if (stopped) return
        retryNow.trySend(Unit)
        checkConnection(reason)
    }

    /** Пинг сервера; не отвечает - подключаемся заново. Единственное место, где переподключаемся. */
    private fun checkConnection(reason: String) {
        if (stopped) return
        val conn = connection ?: return
        if (!checking.compareAndSet(false, true)) return
        io.launch {
            try {
                val started = System.currentTimeMillis()
                val alive = conn.isAuthenticated &&
                    runCatching { PingManager.getInstanceFor(conn).pingMyServer(false, 15_000) }.getOrDefault(false)
                if (alive) {
                    // пока история не догружена, метка стоит, а догрузку пробуем снова
                    if (synced) setSyncMark(started) else io.launch { syncArchive(conn) }
                    onMain { if (connection === conn && !stopped) state = ConnState.ONLINE }
                    return@launch
                }
                Log.w(TAG, "connection is dead ($reason), reconnecting")
                onMain { if (!stopped) state = ConnState.CONNECTING }
                var backoff = 2_000L
                while (connection === conn && !stopped) {
                    val ok = runCatching {
                        // isConnected проверять нельзя: после сорвавшейся попытки Smack 4.4 врёт. Каждый раз - с нуля.
                        conn.instantShutdown()
                        conn.connect()
                        conn.login()
                        conn.isAuthenticated
                    }.onFailure { Log.w(TAG, "reconnect failed: $it") }.getOrDefault(false)
                    if (ok) {
                        Log.i(TAG, "reconnected ($reason)")
                        break
                    }
                    onMain { if (!stopped) state = ConnState.OFFLINE }
                    pauseBeforeRetry(backoff)
                    backoff = (backoff * 2).coerceAtMost(60_000L)
                }
            } finally {
                checking.set(false)
            }
            if (connection === conn && !conn.isAuthenticated) checkConnection("lost again")
        }
    }

    /** Компьютер спал - часы прыгнули вперёд. Сразу проверяем связь, не дожидаясь пинга. */
    private fun watchSleep() {
        io.launch {
            var last = System.currentTimeMillis()
            while (true) {
                delay(10_000)
                val now = System.currentTimeMillis()
                if (now - last > 40_000) wakeConnection("woke up")
                last = now
            }
        }
    }

    private fun setupCarbons(conn: XMPPTCPConnection) {
        CarbonManager.getInstanceFor(conn).addCarbonCopyReceivedListener { direction, copy, _ ->
            if (Omemo.hasOmemo(copy) || copy.type == StanzaMessage.Type.groupchat || copy.type == StanzaMessage.Type.error) {
                return@addCarbonCopyReceivedListener
            }
            onCarbon(conn, direction == CarbonExtension.Direction.sent, copy, null)
        }
    }

    private fun onCarbon(conn: XMPPTCPConnection, sent: Boolean, copy: StanzaMessage, decrypted: String?) {
        // копию сообщения самому себе («Избранное») сервер присылает без «to»
        val peer = (if (sent) copy.to ?: copy.from else copy.from)?.asBareJid()?.toString() ?: return
        if (isGroup(peer)) return
        if (copy.body == null && decrypted == null) {
            handleDisplayed(copy, conn)
            handleReactions(copy, conn)
            return
        }
        val ts = arrivals.of(copy)
        io.launch { handleChatMessage(peer, copy, outgoing = sent, ts = ts, fallbackId = null, decrypted = decrypted) }
    }

    private fun enableCarbons(conn: XMPPTCPConnection) {
        runCatching { CarbonManager.getInstanceFor(conn).enableCarbons() }.onFailure { Log.w(TAG, "carbons not enabled: ${it.message}") }
    }

    // ============================================================ разное

    private suspend fun loadChatsFromDb(): List<Chat> {
        val saved = db.chats().all().associateBy { it.jid }
        val last = db.messages().lastPerChat().associateBy { it.chatJid }
        saved.values.filter { it.isGroup && !it.request }.forEach { e ->
            groupIds.add(e.jid)
            e.nick?.let { groupNicks[e.jid] = it }
        }
        return (saved.keys + last.keys).map { jid ->
            val s = saved[jid]
            val m = last[jid]?.toModel()
            Chat(
                id = jid,
                contact = Contact(
                    jid, s?.name ?: jid.substringBefore('@'),
                    avatar = s?.avatarHash?.let { File(avatarDir, "$it.jpg") }?.takeIf { it.exists() }?.absolutePath,
                ),
                lastMessage = m?.let { chatPreview(it, s?.isGroup == true, s?.name ?: jid.substringBefore('@')) } ?: "",
                unread = s?.unread ?: 0,
                lastOutgoing = m?.outgoing ?: false,
                lastRead = m?.status == MessageStatus.READ,
                sortKey = m?.timestamp ?: 0,
                request = s?.request ?: false,
                isContact = s?.isContact ?: false,
                omemo = s?.omemo ?: true,
                pinned = s?.pinned ?: false,
                muted = s?.muted ?: false,
                archived = s?.archived ?: false,
                draft = s?.draft.orEmpty(),
                isGroup = s?.isGroup ?: false,
            )
        }.sortedWith(chatOrder)
    }

    private val chatWrites = Mutex()

    private fun saveChat(c: Chat) {
        // пишем то, что в списке на момент записи: иначе параллельные записи могут оставить старое состояние
        io.launch {
            chatWrites.withLock {
                val now = chats.toList().firstOrNull { it.id == c.id } ?: c
                if (stopped && !hasAccount) return@withLock
                db.chats().upsert(
                    ChatEntity(
                        now.id, now.contact.name, now.unread,
                        avatarHash = now.contact.avatar?.let { File(it).nameWithoutExtension },
                        omemo = now.omemo, pinned = now.pinned, muted = now.muted, archived = now.archived,
                        draft = now.draft.ifEmpty { null }, isGroup = now.isGroup,
                        nick = if (now.isGroup) groupNicks[now.id] else null, request = now.request, isContact = now.isContact,
                    ),
                )
            }
        }
    }

    private fun updateInList(chatId: String, localId: Long, f: (Message) -> Message) {
        val list = messages[chatId] ?: return
        val i = list.indexOfFirst { it.id == localId }
        if (i >= 0) list[i] = f(list[i])
    }

    private fun Message.toEntity(chatJid: String) = MessageEntity(
        id, chatJid, text, timestamp, outgoing, status.ordinal, stanzaId, replyText, replyOutgoing, edited, pinned = pinned,
        fileUrl = file?.url, fileName = file?.name, fileSize = file?.size, fileMime = file?.mime, localPath = file?.localPath,
        duration = file?.duration, encrypted = encrypted, isCall = isCall, reactions = encodeReactions(reactions), sender = sender, replyId = replyId, missed = missed, readAt = readAt, silent = silent,
    )

    private fun MessageEntity.toModel() = Message(
        id, body, timestamp, outgoing, MessageStatus.entries[status], stanzaId, replyText, replyOutgoing, edited, pinned,
        file = fileName?.let { Attachment(fileUrl, it, fileSize ?: 0, fileMime ?: "application/octet-stream", localPath, duration ?: 0) },
        encrypted = encrypted, isCall = isCall, reactions = decodeReactions(reactions), sender = sender, replyId = replyId, missed = missed, readAt = readAt, silent = silent,
    )

    private fun splitQuote(body: String): Pair<String?, String> {
        val lines = body.split('\n')
        val n = lines.takeWhile { it.startsWith(">") }.size
        if (n == 0 || n == lines.size) return null to body
        return lines.take(n).joinToString("\n") { it.removePrefix(">").removePrefix(" ") } to lines.drop(n).joinToString("\n").trimStart('\n')
    }

    private fun withQuote(text: String, replyText: String?): String =
        if (replyText == null) text else replyText.lines().take(3).joinToString("\n") { "> $it" } + "\n" + text

    private fun extXml(stanza: Stanza, element: String, ns: String): String {
        val ext: ExtensionElement = stanza.getExtension(element, ns) ?: return ""
        return ext.toXML().toString()
    }

    private fun extAttr(stanza: Stanza, element: String, ns: String, attr: String = "id"): String? {
        val ext: ExtensionElement = stanza.getExtension(element, ns) ?: return null
        if (ext is StandardExtensionElement) return ext.getAttributeValue(attr)
        return Regex("""\b$attr=['"]([^'"]+)['"]""").find(ext.toXML().toString())?.groupValues?.get(1)
    }

    private fun xmlUnescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private fun humanize(e: Exception): String = when (e) {
        is SASLErrorException -> t("Неверный адрес или пароль")
        is XmppStringprepException, is IllegalArgumentException -> t("Некорректный адрес. Пример: user@jabber.de")
        is SmackException, is IOException -> t("Не удалось подключиться к серверу. Проверьте адрес и интернет.")
        else -> e.message ?: e.javaClass.simpleName
    }

    fun showToast(text: String) = onMain { toast = text }

    private fun onMain(block: () -> Unit) {
        SwingUtilities.invokeLater(block)
    }
}
