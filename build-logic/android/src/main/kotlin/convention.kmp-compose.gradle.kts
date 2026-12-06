import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/*
 * KMP-модуль с экранами на Compose Multiplatform.
 *
 * Строки и картинки — в src/commonMain/composeResources (формат тот же, что у Android res),
 * в коде — Res.string.* и Res.drawable.* из пакета <namespace>.generated.resources.
 */
plugins {
    id("convention.kmp-library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

extensions.configure<KotlinMultiplatformExtension> {
    // Без этого composeResources модуля не попадают в APK: сборка зелёная, а приложение падает
    // с MissingResourceException на первой же картинке или строке (у плагина KMP-библиотеки
    // Android-ресурсы по умолчанию выключены)
    extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") {
        androidResources { enable = true }
    }
    sourceSets.commonMain.dependencies {
        implementation(catalog.findLibrary("cmp-runtime").get())
        implementation(catalog.findLibrary("cmp-foundation").get())
        implementation(catalog.findLibrary("cmp-ui").get())
        implementation(catalog.findLibrary("cmp-material3").get())
        implementation(catalog.findLibrary("cmp-resources").get())
    }
}

configure<ComposeCompilerGradlePluginExtension> {
    includeSourceInformation = true
    val file = layout.projectDirectory.file("stability_config.conf")
    if (file.asFile.exists()) {
        stabilityConfigurationFiles.add(file)
    }
}

// пакет Res — от namespace модуля, а не от имени проекта: имя у всех модулей разное, а коллизий быть не должно
compose.resources {
    val projectNameFormatted = project.path.drop(1).replace(Regex("[-:]"), ".")
    packageOfResClass = "$applicationID.$projectNameFormatted.generated.resources"
    generateResClass = always
}
