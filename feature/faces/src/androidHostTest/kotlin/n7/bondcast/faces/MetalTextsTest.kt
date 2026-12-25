package n7.bondcast.faces

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Перевод на Metal сделан из нынешних шейдеров: на Windows iOS-тесты не запустить, а поправить шейдер и забыть про iPhone легко. */
class MetalTextsTest {

    @Test
    fun `перевод на Metal не отстал`() {
        for (isLight in listOf(false, true)) for ((kit, specs) in allPrograms(isLight)) {
            val name = kit.name.lowercase().replaceFirstChar { it.uppercase() }
            val code = File("src/iosMain/kotlin/n7/bondcast/faces/${name}MetalShaders.kt").readText()
            val table = code.substringAfter("private val ${if (isLight) "light" else "full"} = mapOf(").substringBefore("\n    )")
            val made = Regex("\"(\\w+)\" to MetalProgram\\(\\w+, \\w+, 0x([0-9a-f]+)uL\\)").findAll(table)
                .associate { it.groupValues[1] to it.groupValues[2].toULong(16) }
            assertEquals(specs.associate { it.name to it.fingerprint() }, made, "$kit, простой $isLight: запустить feature/faces/metal.py")
        }
    }
}
