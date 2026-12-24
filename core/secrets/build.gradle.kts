plugins {
    id("convention.kmp-library")
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:logging"))
        }
    }
}
