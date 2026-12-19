plugins {
    id("convention.kmp-compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core:logging"))
            api(project(":feature:home"))
            implementation(project(":core:ui"))
            implementation(project(":feature:qr"))
            implementation(libs.datastore.preferences)
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.activity.compose)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
