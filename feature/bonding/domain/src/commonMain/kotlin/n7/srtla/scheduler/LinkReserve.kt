package n7.srtla.scheduler

import n7.srtla.protocol.SrtInspector
import n7.srtla.protocol.SrtlaCodec
import kotlin.math.max
import kotlin.math.min

/**
 * Медленная сеть не должна портить эфир, который хорошо несёт другая: пакеты с неё опаздывают, приёмник
 * считает их потерянными, и автобитрейт снижает картинку. Такой линк уходит в запас.
 *
 * Одного порога очереди мало: умрёт главная сеть — и эфир встанет. Поэтому линк уходит в запас, только
 * когда остальные обходятся без него, а как только у них самих появилась очередь — запас не действует и
 * поток делят все. Ждать тика для этого нельзя, [mainAlive] спрашивают на каждом пакете.
 *
 * Проба — копии пакетов, которые уже ушли по рабочему линку: застрянут — эфир ничего не теряет.
 */
internal class LinkReserve(private val params: ReserveParams) {
    private val demand = FlowMeter()
    private val copy = ByteArray(COPY_BYTES)

    /**
     * Сколько главный не справлялся за последние секунды; забывается впятеро медленнее, чем копится. Отдельные
     * заминки Wi-Fi до порога не дорастают. В начале эфира он взведён: чего стоит главный, ещё не известно.
     */
    private var strainNanos = params.strainNanos * STRAIN_AT_START
    private var reviewedAtNanos = 0L
    private val strained get() = strainNanos >= params.strainNanos

    /** Есть ли рабочий линк без очереди: запасные тогда не нужны. */
    fun mainAlive(links: Collection<LinkState>, nowNanos: Long): Boolean {
        for (link in links) if (alive(link, nowNanos)) return true
        return false
    }

    private fun alive(link: LinkState, nowNanos: Long): Boolean {
        if (!link.spare.working || !link.measured || !usable(link, nowNanos)) return false
        return link.queueNanos(nowNanos) < params.mainQueueNanos + min(link.spreadNanos(), params.spreadMaxNanos) &&
            link.delayNanos(nowNanos) < params.mainDelayNanos
    }

    /**
     * Главный замешкался, но отвечает. Запасному отдаём столько, сколько он довезёт быстрее: от заминки
     * Wi-Fi на 100 мс сеть на 50 кбит/с не спасёт, а каждый пакет в ней опоздает на полсекунды.
     */
    fun worth(link: LinkState, links: Collection<LinkState>, nowNanos: Long): Boolean {
        if (!link.spare.ramp.open) return false
        if (link.spare.working || link.spare.packetNanos == 0L) return true
        if (unknown(link, nowNanos)) return true
        val limit = max(mainDelay(links, nowNanos), if (strained) params.lagNanos else 0L)
        return link.spare.backlogNanos(nowNanos) + link.spare.packetNanos <= limit
    }

    /**
     * Главному плохо, а скорость запасного помним с тех пор, как он сам стоял. Обычной пробы не будет, ей нужен
     * живой главный, поэтому пробой служит сам поток: три пакета, и [onDataSent] замкнёт их keepalive. Больше
     * нельзя: свежий замер говорит, что сеть пуста, но не говорит, что быстра, а на 50 кбит/с каждый пакет — 0,2 с.
     */
    private fun unknown(link: LinkState, nowNanos: Long) =
        strained && link.drained(params.mainQueueNanos, nowNanos) && link.unanswered < params.probeSmall

    /**
     * Несёт ли линк поток при живом главном. Новому в начале эфира, пока ответ на пробу в пути, даём немного
     * авансом, если у главного уже копится очередь: первый же ключевой кадр одному линку может быть не по
     * силам. Раньше пробы нельзя — аванс встал бы в очередь перед ней, и скорость сети осталась бы неизвестной.
     */
    fun carries(link: LinkState, links: Collection<LinkState>, nowNanos: Long): Boolean {
        val spare = link.spare
        if (spare.working) return true
        if (!strained || spare.tried || spare.probeStampNanos == 0L || link.unanswered >= params.advance) return false
        return links.none { it.spare.working && it.queueNanos(nowNanos) < params.advanceQueueNanos }
    }

    private fun mainDelay(links: Collection<LinkState>, nowNanos: Long): Long {
        var best = NO_MAIN_NANOS
        for (link in links) if (link.spare.working && usable(link, nowNanos)) best = min(best, link.delayNanos(nowNanos))
        return best
    }

    private fun usable(link: LinkState, nowNanos: Long) =
        link.enabled && !link.refused && !link.timedOut(nowNanos) && !link.stalled(nowNanos)

    /** Пересматривает роли линков. Звать перед каждым пакетом с данными. */
    fun review(links: Collection<LinkState>, nowNanos: Long) {
        val step = if (reviewedAtNanos == 0L) 0L else min(nowNanos - reviewedAtNanos, MAX_STEP_NANOS)
        reviewedAtNanos = nowNanos
        strainNanos = (if (mainAlive(links, nowNanos)) strainNanos - step / STRAIN_DECAY else strainNanos + step)
            .coerceIn(0L, params.strainNanos * STRAIN_MAX)
        if (links.none { it.spare.working && !it.timedOut(nowNanos) }) promote(links, nowNanos)
        for (link in links) {
            val spare = link.spare
            if (spare.working) {
                if (lagging(link, links, nowNanos)) retire(link, nowNanos)
            } else {
                if (helping(link, links, nowNanos)) work(link, nowNanos)
                if (spare.probeStampNanos != 0L && nowNanos - spare.probeStampNanos > params.probeTimeoutNanos) fail(link, nowNanos)
            }
        }
    }

    /** Рабочих нет: старт эфира или последний пропал. Берём самый быстрый из тех, что отвечают. */
    private fun promote(links: Collection<LinkState>, nowNanos: Long) {
        val best = links.filter { usable(it, nowNanos) && it.measured }.minByOrNull { it.delayNanos(nowNanos) } ?: return
        work(best, nowNanos)
    }

    private fun lagging(link: LinkState, links: Collection<LinkState>, nowNanos: Long): Boolean {
        if (!link.measured) return false
        // сам линк судим по сглаженной: одного быстрого ответа мало, чтобы не считать его отставшим
        val limit = link.steadyDelayNanos(nowNanos) - params.lagNanos
        var faster = false
        var proven = 0.0
        for (other in links) {
            if (other === link || other.delayNanos(nowNanos) >= limit || !alive(other, nowNanos)) continue
            faster = true
            proven += other.flow.proven(nowNanos)
        }
        val spare = link.spare
        if (!faster) {
            spare.lagSinceNanos = 0L
            return false
        }
        if (spare.lagSinceNanos == 0L) spare.lagSinceNanos = nowNanos
        // живой свой потолок ещё не показал, но и очереди у него всё это время нет
        if (nowNanos - spare.lagSinceNanos >= params.lagHoldNanos) return true
        return !strained && proven >= demand.perSecond(nowNanos) * params.provenShare
    }

    /** Запасной выручает главного и справляется: потоку нужны обе сети, делить их надо по-старому. */
    private fun helping(link: LinkState, links: Collection<LinkState>, nowNanos: Long): Boolean {
        val enough = demand.perSecond(nowNanos) * params.helpShare
        if (enough == 0.0) return false
        val carries = link.flow.perSecond(nowNanos) > enough
        if (!strained) return carries && link.drained(params.probeQueueNanos, nowNanos)
        val packet = link.spare.packetNanos
        val able = packet != 0L && 1e9 / packet > enough && !mainAlive(links, nowNanos)
        // главный сам в очереди: своя запасному не упрёк, пока она не намного длиннее
        return (carries || able) && link.delayNanos(nowNanos) < params.lagNanos + mainDelay(links, nowNanos)
    }

    private fun work(link: LinkState, nowNanos: Long) {
        link.spare.stopProbe()
        link.spare.working = true
        link.spare.tried = true
        link.spare.workSinceNanos = nowNanos
        link.spare.lagSinceNanos = 0L
    }

    private fun retire(link: LinkState, nowNanos: Long) {
        val spare = link.spare
        spare.working = false
        spare.ramp.restart()
        spare.onQueue(link.steadyDelayNanos(nowNanos) - link.normNanos(), link.unanswered, nowNanos)
        if (nowNanos - spare.workSinceNanos > params.forgiveNanos) spare.holdNanos = 0L
        fail(link, nowNanos)
    }

    private fun fail(link: LinkState, nowNanos: Long) {
        val spare = link.spare
        spare.stopProbe()
        spare.tried = true
        spare.holdNanos = if (spare.holdNanos == 0L) params.holdNanos else min(spare.holdNanos * 2, params.holdMaxNanos)
        spare.holdUntilNanos = nowNanos + spare.holdNanos
    }

    /** Пакет [data] ушёл по [carrier]: считаем поток и копируем пакет линкам, у которых идёт проба. */
    fun onDataSent(carrier: LinkState, links: Collection<LinkState>, data: ByteArray, length: Int, nowNanos: Long, sink: SchedulerActionSink) {
        if (SrtInspector.isRetransmit(data, length)) return
        demand.add(1, nowNanos)
        if (!carrier.spare.working) onSpareSent(carrier, nowNanos, sink)
        for (link in links) {
            val spare = link.spare
            if (spare.working || link === carrier || length > copy.size || !usable(link, nowNanos)) continue
            if (spare.probeLeft == 0 && spare.probeStampNanos == 0L) {
                // проба поверх старой очереди покажет её, а не скорость сети
                if (nowNanos < spare.holdUntilNanos || !link.drained(params.mainQueueNanos, nowNanos)) continue
                // главному и так тяжело, запасной сейчас несёт сам поток
                if (!alive(carrier, nowNanos)) continue
                spare.probeLeft = params.probeSmall
            }
            // пока главному тяжело, двенадцать лишних пакетов отняли бы место у потока
            if (spare.probeBig && strained) continue
            if (spare.probeLeft > 0) sendCopy(link, data, length, nowNanos, sink)
        }
    }

    private fun sendCopy(link: LinkState, data: ByteArray, length: Int, nowNanos: Long, sink: SchedulerActionSink) {
        data.copyInto(copy, endIndex = length)
        // это и есть повтор: без пометки приёмник решил бы, что в сети перепутался порядок
        SrtInspector.markRetransmit(copy)
        if (!sink.sendOnLink(link.id, copy, length)) return fail(link, nowNanos)
        link.lastSentNanos = nowNanos
        if (--link.spare.probeLeft == 0) closeProbe(link, nowNanos, sink)
    }

    private fun onSpareSent(link: LinkState, nowNanos: Long, sink: SchedulerActionSink) {
        val spare = link.spare
        spare.onPacket(nowNanos)
        spare.ramp.onSpareSent(demand.perSecond(nowNanos), link.normNanos(), nowNanos)
        if (strained && link.measured && spare.probeLeft == 0 && spare.probeStampNanos == 0L && link.unanswered == params.probeSmall) {
            closeProbe(link, nowNanos, sink)
        }
    }

    private fun closeProbe(link: LinkState, nowNanos: Long, sink: SchedulerActionSink) {
        link.spare.probeStampNanos = nowNanos
        if (!sink.sendOnLink(link.id, SrtlaCodec.keepalive(nowNanos))) fail(link, nowNanos)
    }

    /** Линк вернул keepalive, отправленный в [sentAtNanos]: возможно, тот, что замыкал пробу. */
    fun onEcho(link: LinkState, sentAtNanos: Long, nowNanos: Long) {
        val spare = link.spare
        if (spare.probeStampNanos == 0L || sentAtNanos != spare.probeStampNanos) return
        spare.probeStampNanos = 0L
        val queue = (nowNanos - sentAtNanos - link.normNanos()).coerceAtLeast(0L)
        // не 0: он значит «скорость неизвестна»
        spare.packetNanos = max(1L, queue / (if (spare.probeBig) params.probeBig else params.probeSmall))
        when {
            queue > params.probeQueueNanos -> fail(link, nowNanos)
            spare.probeBig -> work(link, nowNanos)
            else -> {
                spare.probeBig = true
                spare.probeLeft = params.probeBig
            }
        }
    }

    /**
     * Линк для повтора: ждать пакету уже некогда, поэтому самый быстрый, а не самый свободный. Но не больше
     * его окна — иначе пачка повторов сама устроит очередь. null — выбирать как обычно.
     */
    fun fastest(links: Collection<LinkState>, nowNanos: Long, windowMult: Int): LinkState? {
        val sparesToo = !mainAlive(links, nowNanos)
        var best: LinkState? = null
        var bestDelay = Long.MAX_VALUE
        for (link in links) {
            if (!usable(link, nowNanos) || !link.measured || !(link.spare.working || sparesToo)) continue
            if (!worth(link, links, nowNanos)) continue
            if (link.inFlight * windowMult > link.window) continue
            val delay = link.delayNanos(nowNanos)
            if (delay < bestDelay) {
                best = link
                bestDelay = delay
            }
        }
        return best
    }

    private companion object {
        const val COPY_BYTES = 2_048

        /** Рабочие молчат: час — заведомо дольше любой очереди. */
        const val NO_MAIN_NANOS = 3_600_000_000_000L
        const val STRAIN_DECAY = 5
        const val STRAIN_AT_START = 2
        const val STRAIN_MAX = 3

        /** Пакетов не было дольше — это пауза потока, а не беда главного. */
        const val MAX_STEP_NANOS = 200_000_000L
    }
}
