import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    id("convention.kmp-library")
}

/*
 * Эффекты на лицах: слежение за найденными лицами, жидкость, наклейки и каталог — общий код. Платформе остаётся найти точки
 * лица в кадре камеры (FaceFinder): на обеих — MediaPipe с одной и той же моделью.
 */
kotlin {
    explicitApi()

    android {
        // модель лежит в assets
        androidResources { enable = true }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":feature:overlay"))
            implementation(project(":core:logging"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            // litertlm — движок языковых моделей, лицу не нужен
            api(libs.mediapipe.tasks.vision.get().toString()) { exclude(group = "com.google.ai.edge.litertlm") }
        }
    }
}

// Metal есть только у загруженного симулятора, а Gradle запускает тесты без загрузки, и проверки рисунка пропускаются.
// BOOTED_SIMULATOR — чей-нибудь udid или booted; FACES_OUT — папка, куда сложить картинки.
val booted = providers.environmentVariable("BOOTED_SIMULATOR")
val picturesDir = providers.environmentVariable("FACES_OUT")
tasks.withType<KotlinNativeSimulatorTest>().configureEach {
    // файлов приложения у тестов нет, см. appFile
    environment("SIMCTL_CHILD_FACES_FILES", layout.projectDirectory.dir("src/commonMain/resources/faces").asFile.path)
    if (!booted.isPresent) return@configureEach
    standalone = false
    device = booted
    picturesDir.orNull?.let { environment("SIMCTL_CHILD_FACES_OUT", it) }
}

// запись показа для lab/faces/shader/replay.mjs, см. README
val record = providers.gradleProperty("faces.record").orNull
if (record != null) tasks.withType<Test>().configureEach {
    systemProperty("faces.record", record)
    systemProperty("faces.clips", providers.gradleProperty("faces.clips").get())
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("пишет в build/record") { true }
}
