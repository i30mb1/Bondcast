plugins {
    id("convention.kmp-compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            // BackHandler для общего кода
            api(libs.cmp.navigationevent.compose)
            implementation(libs.cmp.lifecycle.runtime.compose)
        }
    }
}
