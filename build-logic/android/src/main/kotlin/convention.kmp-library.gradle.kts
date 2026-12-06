import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/*
 * KMP-модуль с Android-частью: общий код в commonMain, платформенный — в androidMain и iosMain.
 */
plugins {
    id("convention.kmp-base")
    id("com.android.kotlin.multiplatform.library")
}

extensions.configure<KotlinMultiplatformExtension> {
    extensions.configure<KotlinMultiplatformAndroidLibraryTarget>("android") {
        val projectNameFormatted = project.path.drop(1).replace(Regex("[-:]"), ".")
        namespace = "$applicationID.$projectNameFormatted"
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        minSdk = 29
        withHostTest {
            // общий код пишет в журнал, а в заглушках android.jar Log.i бросает
            isReturnDefaultValues = true
        }
        packaging {
            resources.excludes.add("META-INF/*")
        }
    }
}
