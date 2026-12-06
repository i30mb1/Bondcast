plugins {
    id("convention.kmp-compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:ui"))
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}
