package n7.bondcast.stream

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import n7.bondcast.bonding.LinkInfo

/** Событие на каждый линк бондинга, который заработал: появился или ожил после зависания. */
internal fun Flow<List<LinkInfo>>.linkArrivals(): Flow<Unit> = flow {
    var working = emptySet<Int>()
    collect { links ->
        val now = links.filter(LinkInfo::alive).mapTo(HashSet(), LinkInfo::id)
        if (!working.containsAll(now)) emit(Unit)
        working = now
    }
}
