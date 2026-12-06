import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

/*
 * Оболочка приложения для iOS: те же цели, что у библиотек, но без Android и с фреймворком
 * на выходе. На Android оболочка своя — :app.
 *
 * На Windows компилируется до klib (./gradlew :app-ios:compileKotlinIosArm64); сам фреймворк
 * линкует Xcode на Маке задачей embedAndSignAppleFrameworkForXcode (см. iosApp).
 */
plugins {
    id("convention.kmp-base")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

extensions.configure<KotlinMultiplatformExtension> {
    targets.withType(KotlinNativeTarget::class.java).configureEach {
        binaries.framework {
            // Не Bondcast: так зовётся объект-точка входа, и в Swift имя модуля затеняло бы его
            baseName = "Shared"
            // статическим: динамический пришлось бы подписывать и вкладывать в бандл отдельно
            isStatic = true
        }
    }
    sourceSets.commonMain.dependencies {
        implementation(catalog.findLibrary("cmp-runtime").get())
        implementation(catalog.findLibrary("cmp-foundation").get())
        implementation(catalog.findLibrary("cmp-ui").get())
        implementation(catalog.findLibrary("cmp-material3").get())
        implementation(catalog.findLibrary("cmp-resources").get())
    }
}

compose.resources {
    packageOfResClass = "$applicationID.ios.generated.resources"
    generateResClass = always
}
