plugins {
    id("convention.kmp-library")
}

/*
 * Чтение вслух: текст → звук для динамика телефона. Голос делает компьютер стримера (docs/voice.md), нет его — сам телефон.
 *
 * Что и когда читать, модуль не решает.
 */
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(project(":feature:home"))
            api(project(":feature:settings"))
            implementation(project(":feature:memes"))
            implementation(project(":core:logging"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.okio)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
