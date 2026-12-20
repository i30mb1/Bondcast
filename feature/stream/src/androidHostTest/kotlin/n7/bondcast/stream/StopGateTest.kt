package n7.bondcast.stream

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StopGateTest {
    private val gate = StopGate()

    @Test
    fun `закрытие ждёт начатую запись`() {
        val started = CountDownLatch(1)
        val finished = AtomicBoolean()
        val writer = thread {
            gate.pass {
                started.countDown()
                Thread.sleep(100)
                finished.set(true)
            }
        }
        started.await()
        assertTrue(gate.close(5_000))
        assertTrue(finished.get(), "закрылись посреди записи")
        writer.join()
    }

    @Test
    fun `после закрытия записи не проходят а после открытия снова идут`() {
        gate.close(1_000)
        assertFalse(gate.pass { error("запись после закрытия") })
        gate.open()
        assertTrue(gate.pass { })
    }

    @Test
    fun `зависшая запись не держит остановку вечно`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = thread {
            gate.pass {
                started.countDown()
                release.await()
            }
        }
        started.await()
        assertFalse(gate.close(50))
        release.countDown()
        writer.join()
    }
}
