plugins {
    id("convention.kmp-library")
}

/*
 * Эффекты на лицах: слежение за найденными лицами, жидкость, наклейки и каталог — общий код. Платформе остаётся найти точки
 * лица в кадре камеры (FaceFinder): на обеих — MediaPipe с одной и той же моделью.
 */
kotlin {
    explicitApi()

    android {
        // модель лежит в assets
        androidResources { enable = true }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":feature:overlay"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            // litertlm — движок языковых моделей, лицу не нужен
            api(libs.mediapipe.tasks.vision.get().toString()) { exclude(group = "com.google.ai.edge.litertlm") }
        }
    }
}
