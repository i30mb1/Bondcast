package n7.bondcast.telemetry

import n7.bondcast.bonding.LinkInfo

internal class LinkChange(val event: String, val link: LinkInfo)

/** Из списков линков делает события: сеть появилась, пропала, зависла, ожила, ушла в запас и вернулась. */
internal class LinkWatcher {
    private var previous = emptyMap<Int, LinkInfo>()

    /** Кто уже отвечал: новый линк молчит, пока регистрируется, и это ещё не зависание. */
    private val answered = HashSet<Int>()

    fun update(links: List<LinkInfo>): List<LinkChange> {
        val before = previous
        val now = links.associateBy { it.id }
        previous = now
        answered.retainAll(now.keys)
        return buildList {
            for ((id, link) in before) if (id !in now) add(LinkChange("link_down", link))
            for (link in links) {
                val old = before[link.id]
                when {
                    old == null -> add(LinkChange("link_up", link))
                    old.alive && !link.alive -> add(LinkChange("link_dead", link))
                    !old.alive && link.alive && link.id in answered -> add(LinkChange("link_back", link))
                    !old.spare && link.spare -> add(LinkChange("link_spare", link))
                    old.spare && !link.spare -> add(LinkChange("link_work", link))
                }
                if (link.alive) answered += link.id
            }
        }
    }
}
