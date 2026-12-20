plugins {
    id("convention.android-application")
    id("convention.compose")
}

android {
    namespace = "n7.bondcast"

    defaultConfig {
        targetSdk = 37
        versionCode = getVersionCode()
        versionName = getVersionName()
    }

    buildTypes {
        release {
            isDebuggable = false
            isShrinkResources = true
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // экраны с подставными данными в сборке как выпускная: отладочная рисует в разы медленнее, и замер по ней врёт
        create("demo") {
            initWith(getByName("release"))
            applicationIdSuffix = ".demo"
            matchingFallbacks += "release"
            proguardFiles("proguard-demo.pro")
        }
    }

    sourceSets {
        getByName("debug") {
            kotlin.directories.add("src/demo/kotlin")
            manifest.srcFile("src/demo/AndroidManifest.xml")
        }
        getByName("demo") {
            kotlin.directories.add("src/demo/kotlin")
            kotlin.directories.add("src/release/kotlin")
        }
    }
}

dependencies {
    implementation(project(":core:logging"))
    implementation(project(":core:ui"))
    implementation(project(":feature:bonding:impl"))
    implementation(project(":feature:home"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:thermal"))
    implementation(project(":feature:obs"))
    implementation(project(":feature:overlay"))
    implementation(project(":feature:steps"))
    implementation(project(":feature:stream"))
    implementation(project(":feature:telemetry"))
    implementation(project(":feature:chat:twitch"))
    implementation(project(":feature:chat:impl"))

    implementation(libs.activity.compose)
    implementation(libs.material)

    implementation(libs.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    for (demo in listOf("debugImplementation", "demoImplementation")) {
        add(demo, project(":feature:bonding:domain"))
        add(demo, project(":feature:chat:domain"))
        add(demo, libs.datastore.preferences)
    }
}
