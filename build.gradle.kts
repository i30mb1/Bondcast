plugins {
    // плагины Kotlin и Android — в корне, одним загрузчиком классов: иначе у соседних модулей
    // (KMP из build-logic/android и JVM из build-logic/kotlin) общие сервисы сборки не сходятся
    id("convention.kmp-compose") apply false
    id("convention.kotlin-jvm") apply false
    // выпуск в Google Play; тоже в корне — ему нужны классы Android-плагина
    alias(libs.plugins.play.publisher) apply false
    id("bump-version-plugin")
    id("measure-build-plugin")
    id("convention.spotless")
    id("convention.detekt")
}

bumpVersionConfig {
    isEnabled = true
}
