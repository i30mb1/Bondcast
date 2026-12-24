plugins {
    id("convention.kmp-compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:ui"))
            implementation(project(":core:logging"))
            implementation(project(":feature:bonding:impl"))
            implementation(project(":feature:bonding:domain"))
            implementation(project(":feature:settings"))
            implementation(project(":feature:thermal"))
            implementation(project(":feature:obs"))
            api(project(":feature:camera"))
            implementation(project(":feature:chat:impl"))
            api(project(":feature:overlay"))
            api(project(":feature:memes"))
            api(project(":feature:alerts"))
            api(project(":feature:rewards"))
            implementation(project(":feature:steps"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            // хранилище настроек в памяти
            implementation(libs.datastore.preferences)
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.streampack.core)
            implementation(libs.streampack.srt)
            implementation(libs.streampack.rtmp)
            implementation(libs.srtdroid.core)
            implementation(libs.srtdroid.ktx)
            implementation(libs.core.ktx)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.camera.compose)
            implementation(libs.activity.compose)
        }
    }
}
