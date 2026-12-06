import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/*
 * Общее для всех KMP-модулей: цели iOS, флаги компилятора и проверка имён тестов.
 *
 * Цели iOS объявлены всегда, даже пока iOS-приложения нет: без не-JVM цели commonMain
 * не компилируется отдельно и молча видит Java и Android API. На Windows код под iOS
 * компилируется до klib (kotlin.native.enableKlibsCrossCompilation) — проверка:
 * ./gradlew compileKotlinIosArm64. Линковка фреймворка и Swift — только на Маке.
 */
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("extensions")
    id("convention.test-names")
}

extensions.configure<KotlinMultiplatformExtension> {
    jvmToolchain(17)

    compilerOptions {
        freeCompilerArgs.addAll(
            // expect/actual классы в Beta, но это штатный способ KMP
            "-Xexpect-actual-classes",
            "-opt-in=kotlin.RequiresOptIn",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
            "-opt-in=kotlinx.coroutines.DelicateCoroutinesApi",
            "-opt-in=kotlin.time.ExperimentalTime",
            "-opt-in=kotlin.concurrent.atomics.ExperimentalAtomicApi",
        )
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets.commonTest.dependencies {
        implementation(kotlin("test"))
    }
}

tasks.withType<Test>().configureEach {
    testLogging.events("passed", "skipped", "failed", "standardOut", "standardError")
}
