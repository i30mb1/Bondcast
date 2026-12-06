plugins {
    id("convention.kmp-compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core:logging"))
            implementation(project(":core:ui"))
            implementation(project(":feature:qr"))
            implementation(libs.datastore.preferences)
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.activity.compose)
        }
    }
}
