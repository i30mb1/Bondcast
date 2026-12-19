package n7.srtla.scheduler

import n7.srtla.protocol.GroupId
import n7.srtla.protocol.SrtlaCodec
import kotlin.math.max

/** Что сервер знает об адресе одного линка. */
internal class JoinState {
    /** Сколько REG1 с этого сокета ещё без ответа и когда ушёл последний. */
    var reg1Pending = 0
    var reg1AtNanos = 0L

    /** Когда ушёл первый из них: ответ приходит на него, и по последнему сеть казалась бы быстрее, чем есть. */
    var reg1FirstNanos = 0L
    var reg1RetryNanos = 0L
    var reopenedAtNanos = 0L

    /** Сервер подтвердил, что линк именно в нынешней группе. */
    var joined = false

    /** За сколько сервер ответил на последний вопрос. 0 — ещё не отвечал. */
    var replyNanos = 0L

    /** С какого времени линк молчит и мы его окликаем. */
    var probingSinceNanos = 0L
}

/**
 * Группа линков на сервере: завести её, вступить, заметить, что сервер её забыл.
 *
 * Одна медленная сеть не должна держать остальные, поэтому никого не назначаем первым, а окликаем сервер по
 * всем линкам сразу: на REG2 с незнакомым номером он отвечает «нет такой группы» и ничего у себя не заводит.
 * Чей ответ пришёл первым, тот и создаёт группу.
 *
 * Адрес линка сервер закрепляет за группой, даже если та нам уже не нужна, и в другую его не пускает, пока
 * старая не умрёт сама (5–9 с). Ждать этого незачем: новый сокет — новый адрес.
 */
internal class GroupRegistration(localGroupId: ByteArray, private val params: WindowParams) {
    private var groupId: ByteArray = localGroupId.copyOf()
    private var firstLinkNanos = 0L

    /** Сервер сказал, что нынешней группы у него больше нет. */
    private var forgotten = false

    var established = false
        private set

    fun onLinkUp(link: LinkState, nowNanos: Long, sink: SchedulerActionSink) {
        if (firstLinkNanos == 0L) firstLinkNanos = nowNanos
        sendReg2(link, nowNanos, sink)
    }

    private fun needsGroup(links: Collection<LinkState>, nowNanos: Long) =
        forgotten || links.none { !it.timedOut(nowNanos) }

    fun onNoGroup(link: LinkState, links: Collection<LinkState>, nowNanos: Long, sink: SchedulerActionSink) {
        // Ожившая сеть сначала довозит старые оклики из очереди модема, и на каждый приходит «нет такой группы» — о
        // прежней. Порядок внутри линка сохраняется: раз он уже подтвердил, что в нынешней, дальше речь о ней.
        // Смотреть, слышен ли линк, тут мало: та же сеть довозит и старые пакеты сервера
        if (link.join.joined) forgotten = true
        if (!needsGroup(links, nowNanos) || waitsReg1(link, nowNanos)) return
        if (links.any { it !== link && asking(it, nowNanos) }) return
        link.join.replyNanos = nowNanos - link.lastReg2Nanos
        link.join.reg1RetryNanos = answerBy(link)
        sendReg1(link, nowNanos, sink)
    }

    /** @return true — группа наша, линк в ней. */
    fun onReg2(link: LinkState, received: ByteArray?, links: Collection<LinkState>, nowNanos: Long, sink: SchedulerActionSink): Boolean {
        val join = link.join
        if (join.reg1Pending > 0) {
            join.reg1Pending--
            join.replyNanos = nowNanos - join.reg1FirstNanos
        }
        if (received == null || !GroupId.firstHalfMatches(received, groupId) || received.contentEquals(groupId)) return false
        if (!needsGroup(links, nowNanos)) {
            // опоздавший ответ: адрес линка достался лишней группе
            if (link.reg != RegState.ACTIVE) reopen(link, nowNanos, sink) && sendReg2(link, nowNanos, sink)
            return false
        }
        groupId = received
        established = true
        forgotten = false
        for (l in links) l.join.joined = false
        // порядок внутри линка сохраняется: сервер сначала примет REG2, а потом всё, что мы пошлём следом.
        // Поэтому REG3 не ждём — на медленной сети это секунды
        link.lastRcvdNanos = nowNanos
        for (l in links) {
            if (l !== link && l.join.reg1Pending > 0) reopen(l, nowNanos, sink)
            sendReg2(l, nowNanos, sink)
        }
        return true
    }

    fun onReg3(link: LinkState) {
        link.reg = RegState.ACTIVE
        if (!forgotten) link.join.joined = true
    }

    /** Отказ. На что он, в пакете не сказано, но сервер отвечает по порядку. */
    fun onError(link: LinkState, links: Collection<LinkState>, nowNanos: Long, sink: SchedulerActionSink) {
        val join = link.join
        val aboutReg1 = join.reg1Pending > 0
        if (aboutReg1) join.reg1Pending--
        if (link.reg == RegState.ACTIVE && !link.timedOut(nowNanos)) return
        // лишний REG1 вдогонку к принятому: сервер отвечает, что адрес уже занят, — нами же
        if (aboutReg1 && !needsGroup(links, nowNanos)) return
        // так же сервер отказывает и когда переполнен: новый адрес тогда не поможет, частить незачем
        if (join.reopenedAtNanos != 0L && nowNanos - join.reopenedAtNanos < REOPEN_GAP_NANOS) return
        if (!reopen(link, nowNanos, sink)) return
        if (aboutReg1) sendReg1(link, nowNanos, sink) else sendReg2(link, nowNanos, sink)
    }

    /**
     * Сервер отверг или закрыл соединение до первого подтверждения. Группу он при этом удаляет и нам не говорит,
     * поэтому спрашиваем сами, а не ждём таймаута.
     */
    fun verify(links: Collection<LinkState>, nowNanos: Long, sink: SchedulerActionSink) {
        for (link in links) if (!link.timedOut(nowNanos)) ask(link, nowNanos, sink)
    }

    fun onTick(links: Collection<LinkState>, nowNanos: Long, sink: SchedulerActionSink) {
        // оклик или ответ на него мог потеряться, а с одной медленной сетью ждать его — лишний круг
        if (established || links.isEmpty() || nowNanos - firstLinkNanos < BLIND_AFTER_NANOS) return
        if (links.any { asking(it, nowNanos) }) return
        val link = links.filterNot { waitsReg1(it, nowNanos) }
            .minWithOrNull(compareBy({ it.join.reg1AtNanos }, { it.transport == Transport.CELLULAR })) ?: return
        link.join.reg1RetryNanos = (link.join.reg1RetryNanos * 2).coerceIn(REG1_RETRY_BLIND_NANOS, ANSWER_MAX_NANOS)
        sendReg1(link, nowNanos, sink)
    }

    /**
     * Линк молчит — окликаем, пора ли. Мёртвая сеть копит оклики и, ожив, сперва везёт их, а эфир ждёт за ними,
     * поэтому после первых секунд они реже.
     */
    fun probe(link: LinkState, nowNanos: Long, sink: SchedulerActionSink) {
        val join = link.join
        if (waitsReg1(link, nowNanos)) return
        if (join.probingSinceNanos == 0L) join.probingSinceNanos = nowNanos
        val longSilent = nowNanos - join.probingSinceNanos > PROBE_OFTEN_NANOS
        val gap = if (longSilent) params.reg2ResendNanos * 2 else answerBy(link)
        if (link.lastReg2Nanos + gap < nowNanos) sendReg2(link, nowNanos, sink)
    }

    /** Линк отвечает, но REG3 так и не пришёл. */
    fun retryJoin(link: LinkState, nowNanos: Long, sink: SchedulerActionSink): Boolean {
        if (!established || link.reg != RegState.WAIT_REG3 || link.lastReg2Nanos + answerBy(link) >= nowNanos) return false
        return sendReg2(link, nowNanos, sink)
    }

    /** Сколько ждать ответа. На медленной сети повтор раз в секунду только забивал бы очередь. */
    private fun answerBy(link: LinkState): Long =
        (link.join.replyNanos * 2).coerceIn(params.reg2ResendNanos, max(params.reg2ResendNanos, ANSWER_MAX_NANOS))

    /** REG2: и «пусти в группу», и «жива ли она». */
    fun sendReg2(link: LinkState, nowNanos: Long, sink: SchedulerActionSink): Boolean {
        link.reg = RegState.WAIT_REG3
        return ask(link, nowNanos, sink)
    }

    private fun ask(link: LinkState, nowNanos: Long, sink: SchedulerActionSink): Boolean {
        link.lastReg2Nanos = nowNanos
        link.lastSentNanos = nowNanos
        return sink.sendOnLink(link.id, SrtlaCodec.reg2(groupId))
    }

    private fun sendReg1(link: LinkState, nowNanos: Long, sink: SchedulerActionSink) {
        link.reg = RegState.WAIT_REG2
        if (link.join.reg1Pending++ == 0) link.join.reg1FirstNanos = nowNanos
        link.join.reg1AtNanos = nowNanos
        link.lastSentNanos = nowNanos
        sink.sendOnLink(link.id, SrtlaCodec.reg1(groupId))
    }

    private fun reopen(link: LinkState, nowNanos: Long, sink: SchedulerActionSink): Boolean {
        link.join.reopenedAtNanos = nowNanos
        if (!sink.reopenLink(link.id)) return false
        link.join.reg1Pending = 0
        return true
    }

    private fun waitsReg1(link: LinkState, nowNanos: Long) =
        link.join.reg1Pending > 0 && nowNanos - link.join.reg1AtNanos < link.join.reg1RetryNanos

    /** Линк только что попросил группу: другим дать ему фору, чтобы не плодить лишних. */
    private fun asking(link: LinkState, nowNanos: Long) =
        link.join.reg1Pending > 0 && nowNanos - link.join.reg1AtNanos < HEAD_START_NANOS

    private companion object {
        const val HEAD_START_NANOS = 500_000_000L
        const val BLIND_AFTER_NANOS = 350_000_000L
        const val REG1_RETRY_BLIND_NANOS = 2_000_000_000L
        const val ANSWER_MAX_NANOS = 4_000_000_000L
        const val REOPEN_GAP_NANOS = 2_000_000_000L
        const val PROBE_OFTEN_NANOS = 10_000_000_000L
    }
}
