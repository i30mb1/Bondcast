plugins {
    id("convention.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":feature:bonding:domain"))
            api(project(":feature:home"))
            implementation(project(":core:logging"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
            // подпись ответа «я твой сервер»
            implementation(libs.okio)
        }
        androidMain.dependencies {
            implementation(libs.core.ktx)
        }
    }
}
