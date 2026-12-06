plugins {
    id("convention.kmp-jvm")
}

kotlin {
    explicitApi()

    sourceSets.commonMain.dependencies {
        api(libs.kotlinx.coroutines.core)
    }
}
