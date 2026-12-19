plugins {
    id("convention.kmp-library")
}

/*
 * Свой сервер в домашней сети: найти его и убедиться, что это он. Протокол — docs/telemetry.md, «Домашний адрес».
 *
 * Нужен всем, кто ходит на сервер (бондинг, SRT, данные об эфире), поэтому сам ни о ком из них не знает.
 */
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:logging"))
            implementation(libs.kotlinx.coroutines.core)
            // SHA-256 и HMAC, одинаковые на обеих платформах
            implementation(libs.okio)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
