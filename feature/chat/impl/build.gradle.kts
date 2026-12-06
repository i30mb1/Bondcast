plugins {
    id("convention.kmp-compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:ui"))
            implementation(project(":core:logging"))
            // домен — часть публичного API (ChatController.messages: StateFlow<ChatEvent.Message>)
            api(project(":feature:chat:domain"))
            implementation(project(":feature:settings"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
    }
}
