plugins {
    id("convention.kmp-library")
    kotlin("plugin.serialization")
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            // домен — часть публичного API (TwitchChat.source: ChatSource)
            api(project(":feature:chat:domain"))
            implementation(project(":core:logging"))
            implementation(project(":core:secrets"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.websockets)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            // фабрики Android принимают OkHttpClient, как до переезда на Ktor
            implementation(libs.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        commonTest.dependencies {
            // Helix и id.twitch.tv без сети: ответы подставляет MockEngine
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
            // живой WebSocket-сервер вместо EventSub: сокет проверяется по-настоящему, и на iOS тоже
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.websockets)
            // путь целиком — до списка сообщений, который рисует экран
            implementation(project(":feature:chat:impl"))
            implementation(project(":feature:settings"))
            implementation(libs.datastore.preferences)
        }
    }
}
