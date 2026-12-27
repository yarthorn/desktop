package com.yarthorn.messenger.data

import org.jivesoftware.smack.packet.IQ
import org.jxmpp.jid.Jid

/**
 * Простой запрос к PEP/PubSub с готовым XML внутри <pubsub/>.
 * Нужен для аватарок (XEP-0084) и имени (XEP-0172): так мы не зависим от
 * экспериментальных классов Smack и точно знаем, что уходит на сервер.
 */
class PubSubIq(private val inner: String, to: Jid?, type: Type) : IQ("pubsub", NS) {
    init {
        this.to = to
        this.type = type
    }

    override fun getIQChildElementBuilder(xml: IQChildElementXmlStringBuilder): IQChildElementXmlStringBuilder {
        xml.rightAngleBracket()
        xml.append(inner)
        return xml
    }

    companion object {
        const val NS = "http://jabber.org/protocol/pubsub"
    }
}

/** Экранирование текста для XML. */
fun xmlEscape(s: String): String = s
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")
    .replace("'", "&apos;")

/** Запрос vCard (vcard-temp): так хранится фото группы - его ставят Conversations, Gajim и др. */
class VCardIq(private val inner: String, to: Jid?, type: Type) : IQ("vCard", "vcard-temp") {
    init {
        this.to = to
        this.type = type
    }

    override fun getIQChildElementBuilder(xml: IQChildElementXmlStringBuilder): IQChildElementXmlStringBuilder {
        xml.rightAngleBracket()
        xml.append(inner)
        return xml
    }
}
