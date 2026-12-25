package n7.bondcast.faces

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** То, что видно в переводе на Metal без самого Metal: на Windows iOS-тесты не запустить, а поправить шейдер и забыть про iPhone легко. */
class MetalTextsTest {

    @Test
    fun `перевод на Metal не отстал`() {
        for (isLight in listOf(false, true)) for ((kit, specs) in allPrograms(isLight)) {
            val made = programs(code(kit), isLight).mapValues { (_, program) -> program.fingerprint }
            assertEquals(specs.associate { it.name to it.fingerprint() }, made, "$kit, простой $isLight: запустить feature/faces/metal.py")
        }
    }

    /** Числа вершины программа читает с начала записи. Сами записи с [ProgramSpec.vertices] сверяет [AllArtsTest]. */
    @Test
    fun `атрибуты вершин совпадают с потоками`() {
        for (isLight in listOf(false, true)) for ((kit, specs) in allPrograms(isLight)) {
            val code = code(kit)
            for (spec in specs) {
                val stage = code.substringAfter("private val ${programs(code, isLight).getValue(spec.name).vertex} = MetalStage(").substringBefore("\n    )")
                val attributes = Regex("MetalAttribute\\(\"\\w+\", (\\d+), (\\d+)\\)").findAll(stage).map { it.groupValues }.toList()
                val where = "$kit ${spec.name}, простой $isLight"
                assertEquals(attributes.indices.toList(), attributes.map { it[1].toInt() }, where)
                assertEquals(spec.vertices.take(attributes.size), attributes.map { it[2].toInt() }, where)
                assertTrue(spec.vertices.isEmpty() == attributes.isEmpty(), where)
            }
        }
    }

    private class Made(val vertex: String, val fingerprint: ULong)

    private fun code(kit: ArtKit): String {
        val name = kit.name.lowercase().replaceFirstChar { it.uppercase() }
        return File("src/iosMain/kotlin/n7/bondcast/faces/${name}MetalShaders.kt").readText()
    }

    private fun programs(code: String, isLight: Boolean): Map<String, Made> {
        val table = code.substringAfter("private val ${if (isLight) "light" else "full"} = mapOf(").substringBefore("\n    )")
        return Regex("\"(\\w+)\" to MetalProgram\\((\\w+), \\w+, 0x([0-9a-f]+)uL\\)").findAll(table)
            .associate { found -> val (name, vertex, mark) = found.destructured; name to Made(vertex, mark.toULong(16)) }
    }
}
