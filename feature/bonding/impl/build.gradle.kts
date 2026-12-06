plugins {
    id("convention.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":feature:bonding:domain"))
            implementation(project(":core:logging"))
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.core.ktx)
        }
    }
}
