plugins {
    id("convention.kmp-library")
}

/*
 * Данные об эфире: запись в файл и отправка на сервер стримера. Формат — docs/telemetry.md.
 *
 * Модуль смотрит на контроллер эфира и на настройки, а они о нём не знают: контроллер видит только
 * StreamObserver, экран настроек — только TelemetryControl.
 */
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(project(":feature:settings"))
            api(project(":feature:stream"))
            api(project(":feature:thermal"))
            implementation(project(":core:logging"))
            implementation(project(":feature:bonding:impl"))
            implementation(project(":feature:bonding:domain"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            // SHA-256 и HMAC, одинаковые на обеих платформах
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
            // живой HTTP-сервер с правилами из docs/telemetry.md
            implementation(libs.ktor.server.cio)
        }
    }
}
