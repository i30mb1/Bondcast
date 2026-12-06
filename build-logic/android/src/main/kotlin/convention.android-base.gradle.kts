import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.LibraryExtension

pluginManager.withPlugin("com.android.application") {
    extensions.configure(ApplicationExtension::class.java) {
        // 37.2: Compose Multiplatform 1.13 (androidx compose 1.13) требует не ниже 37.1
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        defaultConfig {
            minSdk = 29
            testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        testOptions {
            unitTests {
                isIncludeAndroidResources = true
            }
        }
        lint {
            disable += setOf(
                "CoroutineCreationDuringComposition",
                "RestrictedApi",
                "UnknownNullness",
            )
            abortOnError = false
            warningsAsErrors = false
        }
    }
}

pluginManager.withPlugin("com.android.library") {
    extensions.configure(LibraryExtension::class.java) {
        // 37.2: Compose Multiplatform 1.13 (androidx compose 1.13) требует не ниже 37.1
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        defaultConfig {
            minSdk = 29
            testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        compileOptions {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
        testOptions {
            unitTests {
                isIncludeAndroidResources = true
            }
        }
        lint {
            disable += setOf(
                "CoroutineCreationDuringComposition",
                "RestrictedApi",
                "UnknownNullness",
            )
            abortOnError = false
            warningsAsErrors = false
        }
    }
}

tasks.withType<Test> {
    testLogging.events("passed", "skipped", "failed", "standardOut", "standardError")
    systemProperty("junit.platform.output.capture.stdout", "true")
    systemProperty("junit.platform.output.capture.stderr", "true")
}
