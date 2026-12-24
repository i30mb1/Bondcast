plugins {
    id("convention.kmp-library")
}

/*
 * Мемы за баллы канала: библиотека на телефоне, очередь, звук из динамика и картинка в кадре. Формат — docs/memes.md.
 *
 * О Twitch и об эфире модуль не знает: заказы и состояние эфира ему сообщает приложение.
 */
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(project(":feature:settings"))
            api(project(":feature:home"))
            api(project(":feature:overlay"))
            implementation(project(":core:logging"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            // файлы, SHA-256 и HMAC, одинаковые на обеих платформах
            implementation(libs.okio)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
        getByName("androidHostTest").dependencies {
            // живой HTTP-сервер: докачка и обрыв проверяются на настоящем сокете
            implementation(libs.ktor.server.cio)
        }
    }
}
