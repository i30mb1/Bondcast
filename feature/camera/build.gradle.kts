plugins {
    id("convention.kmp-compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":core:ui"))
            api(project(":feature:overlay"))
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(project(":feature:camera:libuvccamera"))
            api(libs.streampack.core)
            implementation(libs.core.ktx)
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.camera.core)
            implementation(libs.camera.camera2)
            implementation(libs.camera.lifecycle)
            implementation(libs.camera.effects)
            implementation(libs.camera.compose)
            implementation(libs.cmp.lifecycle.runtime.compose)
            // нужен только ради PiP: composition-режим двух камер CameraX включает лишь для Preview + VideoCapture
            implementation(libs.camera.video)
        }
    }
}
