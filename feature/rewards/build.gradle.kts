plugins {
    id("convention.kmp-library")
    kotlin("plugin.serialization")
}

/*
 * Заказы за баллы канала: журнал, возврат баллов за несыгранный мем и команды панели — docs/memes.md, «Награды Bondcast».
 */
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(project(":feature:chat:twitch"))
            api(project(":feature:memes"))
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
