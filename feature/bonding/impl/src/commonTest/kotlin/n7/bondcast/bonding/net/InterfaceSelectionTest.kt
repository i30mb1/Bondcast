package n7.bondcast.bonding.net

import n7.srtla.scheduler.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InterfaceSelectionTest {

    private fun entry(
        name: String,
        family: IpFamily?,
        address: String?,
        up: Boolean = true,
        running: Boolean = true,
        loopback: Boolean = false,
    ) = InterfaceEntry(name, up, running, loopback, family, address)

    @Test
    fun `сотовая wifi и проводной по имени интерфейса`() {
        assertEquals(Transport.CELLULAR, transportOfInterface("pdp_ip0"))
        assertEquals(Transport.CELLULAR, transportOfInterface("pdp_ip3"))
        assertEquals(Transport.WIFI, transportOfInterface("en0"))
        assertEquals(Transport.ETHERNET, transportOfInterface("en2"))
    }

    @Test
    fun `служебные интерфейсы не годятся`() {
        for (name in listOf("lo0", "utun0", "utun4", "awdl0", "llw0", "bridge100", "anpi0", "ipsec0", "ap1", "pdp_ip", "en", "enx")) {
            assertNull(transportOfInterface(name), name)
        }
    }

    @Test
    fun `локальные адреса канала отбрасываются`() {
        assertTrue(isLinkLocal(IpFamily.V4, "169.254.10.2"))
        assertTrue(isLinkLocal(IpFamily.V6, "fe80::1%en0"))
        assertTrue(isLinkLocal(IpFamily.V6, "FEBF::1"))
        assertEquals(false, isLinkLocal(IpFamily.V4, "10.0.0.5"))
        assertEquals(false, isLinkLocal(IpFamily.V6, "2a00:1450::1"))
    }

    @Test
    fun `wifi и сотовая с ipv4 дают два линка`() {
        val entries = listOf(
            entry("lo0", IpFamily.V4, "127.0.0.1", loopback = true),
            entry("en0", null, null),
            entry("en0", IpFamily.V6, "fe80::1c%en0"),
            entry("en0", IpFamily.V4, "192.168.1.20"),
            entry("pdp_ip0", IpFamily.V4, "10.44.0.7"),
            entry("utun0", IpFamily.V6, "fe80::2%utun0"),
            entry("awdl0", IpFamily.V6, "fe80::3%awdl0"),
        )
        val result = selectLinkCandidates(entries, setOf(IpFamily.V4))
        assertEquals(
            listOf(
                LinkCandidate("en0", Transport.WIFI, IpFamily.V4, "192.168.1.20"),
                LinkCandidate("pdp_ip0", Transport.CELLULAR, IpFamily.V4, "10.44.0.7"),
            ),
            result,
        )
    }

    @Test
    fun `опущенный или не запущенный интерфейс не считается`() {
        val entries = listOf(
            entry("en0", IpFamily.V4, "192.168.1.20", running = false),
            entry("pdp_ip0", IpFamily.V4, "10.44.0.7", up = false),
        )
        assertEquals(emptyList(), selectLinkCandidates(entries, setOf(IpFamily.V4)))
    }

    @Test
    fun `семейство берётся под сервер и ipv4 предпочтительнее`() {
        val entries = listOf(
            entry("pdp_ip0", IpFamily.V6, "2a02:6b8::5"),
            entry("pdp_ip0", IpFamily.V4, "192.0.0.2"),
            entry("pdp_ip1", IpFamily.V6, "2a02:6b8::9"),
        )
        val both = selectLinkCandidates(entries, setOf(IpFamily.V4, IpFamily.V6))
        assertEquals(listOf(IpFamily.V4, IpFamily.V6), both.map { it.family })
        assertEquals(listOf("pdp_ip0", "pdp_ip1"), both.map { it.name })

        val onlyV4 = selectLinkCandidates(entries, setOf(IpFamily.V4))
        assertEquals(listOf("pdp_ip0"), onlyV4.map { it.name })

        val onlyV6 = selectLinkCandidates(entries, setOf(IpFamily.V6))
        assertEquals(listOf("2a02:6b8::5", "2a02:6b8::9"), onlyV6.map { it.address })
    }

    @Test
    fun `ключ линка меняется вместе с адресом`() {
        val before = LinkCandidate("pdp_ip0", Transport.CELLULAR, IpFamily.V4, "10.44.0.7")
        val after = before.copy(address = "10.44.0.99")
        assertNotEquals(before.key, after.key)
    }
}
