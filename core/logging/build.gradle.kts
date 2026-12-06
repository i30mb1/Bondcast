plugins {
    id("convention.kmp-library")
}

kotlin {
    explicitApi()

    android {
        // FileProvider для вложения лога в письмо: манифест и res/xml в androidMain
        androidResources { enable = true }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.io.core)
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.core.ktx)
        }
    }
}
