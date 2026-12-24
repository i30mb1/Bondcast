plugins {
    id("convention.kmp-library")
    kotlin("plugin.serialization")
}

/*
 * Донаты DonationAlerts: вход, соединение и что пришло. Как их показать и сыграть — не здесь.
 */
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:logging"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.websockets)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        commonTest.dependencies {
            // живой сервер вместо DonationAlerts: и запросы, и сокет проверяются по-настоящему
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.websockets)
        }
    }
}
