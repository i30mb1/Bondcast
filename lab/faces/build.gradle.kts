plugins {
    id("convention.android-application")
}

/*
 * Проба эффектов на лицах: сравнить модели на своих кадрах, прогнать эффект по ролику и посмотреть его на живой камере
 * вместе с кодером. Отдельное приложение со своим id: основное на телефоне не задевает, в магазин не идёт.
 */
android {
    namespace = "n7.bondcast.faces.lab"

    defaultConfig {
        applicationId = "n7.bondcast.faces"
        targetSdk = 37
        versionCode = 1
        versionName = "1"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        // замер по отладочной сборке врёт в разы: считаем в сборке как выпускная, но без сжатия кода
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(project(":feature:camera"))
    implementation(project(":feature:faces"))
    implementation(libs.mlkit.face.detection)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.core.ktx)
    implementation(libs.activity.asProvider())
    implementation(libs.kotlinx.coroutines.android)
}
