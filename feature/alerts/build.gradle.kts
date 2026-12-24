plugins {
    id("convention.kmp-library")
    kotlin("plugin.serialization")
}

/*
 * Донаты в эфире: очередь, карточка в кадре, звук и список последних — docs/donations.md.
 *
 * Откуда донаты берутся, знает feature/donations, а на какой сцене играют — feature/memes.
 */
kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            api(project(":feature:donations"))
            api(project(":feature:memes"))
            api(project(":feature:overlay"))
            api(project(":feature:settings"))
            api(project(":feature:voice"))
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
