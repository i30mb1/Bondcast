plugins {
    id("convention.ios-app")
}

/*
 * Приложение для iOS: собирает граф зависимостей и отдаёт Swift одну точку входа — BondcastApp.
 *
 * Отдельным модулем, а не частью :app: тот — Android-приложение со своим манифестом, сервисом и
 * Play. Всё содержательное у них общее и лежит в core и feature; здесь только то, что у iOS своё:
 * мост к видеотракту на Swift (HaishinKit) и корневой экран.
 */
kotlin {
    sourceSets {
        iosMain.dependencies {
            implementation(project(":core:logging"))
            implementation(project(":core:ui"))
            implementation(project(":feature:bonding:impl"))
            implementation(project(":feature:home"))
            implementation(project(":feature:settings"))
            implementation(project(":feature:thermal"))
            implementation(project(":feature:obs"))
            implementation(project(":feature:overlay"))
            implementation(project(":feature:steps"))
            implementation(project(":feature:camera"))
            implementation(project(":feature:faces"))
            implementation(project(":feature:stream"))
            implementation(project(":feature:telemetry"))
            implementation(project(":feature:chat:twitch"))
            implementation(project(":feature:chat:impl"))
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}
