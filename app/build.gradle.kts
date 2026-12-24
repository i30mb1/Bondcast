import com.github.triplet.gradle.androidpublisher.ReleaseStatus

plugins {
    id("convention.android-application")
    id("convention.compose")
    alias(libs.plugins.play.publisher)
}

// Выпуск одной командой: ./gradlew :app:publishReleaseBundle. «Что нового» — src/main/play/release-notes.
// Описание и картинки магазина туда не класть: плагин перезапишет ими то, что настроено в Play Console.
play {
    serviceAccountCredentials.set(rootProject.file("play-service-account.json"))
    defaultToAppBundles.set(true)
    track.set("production")
    releaseStatus.set(ReleaseStatus.COMPLETED)
}

// Ключ загрузки — из ~/.gradle/gradle.properties (n7.upload.* или общий kcal.upload.*). Без него выпускная сборка
// подписывается отладочным ключом, чтобы свежая копия проекта собиралась.
fun uploadProp(name: String): String? = listOf("n7", "kcal")
    .firstNotNullOfOrNull { owner -> providers.gradleProperty("$owner.upload.$name").orNull?.ifBlank { null } }
val uploadStore = uploadProp("storeFile")

android {
    namespace = "n7.bondcast"

    defaultConfig {
        targetSdk = 37
        versionCode = getVersionCode()
        versionName = getVersionName()
    }

    signingConfigs {
        if (uploadStore != null) {
            create("upload") {
                storeFile = file(uploadStore)
                storePassword = uploadProp("storePassword")
                keyAlias = uploadProp("keyAlias")
                keyPassword = uploadProp("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isShrinkResources = true
            isMinifyEnabled = true
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // экраны с подставными данными в сборке как выпускная: отладочная рисует в разы медленнее, и замер по ней врёт
        create("demo") {
            initWith(getByName("release"))
            applicationIdSuffix = ".demo"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
            proguardFiles("proguard-demo.pro")
        }
    }

    playConfigs {
        // проверочная сборка: такого пакета в Play нет
        register("demo") { enabled.set(false) }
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

// С отладочной подписью в Play не отправляем: отказ сразу, а не после сборки
val checkUploadKey = tasks.register("checkUploadKey") {
    description = "Ключ загрузки в Google Play на месте"
    val present = uploadStore != null
    doLast {
        check(present) { "Нет ключа загрузки: задай n7.upload.* или kcal.upload.* в ~/.gradle/gradle.properties" }
    }
}
tasks.matching { it.name.startsWith("publish") || it.name.startsWith("upload") }.configureEach { dependsOn(checkUploadKey) }
tasks.matching { it.name == "preReleaseBuild" }.configureEach { mustRunAfter(checkUploadKey) }

dependencies {
    implementation(project(":core:logging"))
    implementation(project(":core:ui"))
    implementation(project(":feature:bonding:impl"))
    implementation(project(":feature:home"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:thermal"))
    implementation(project(":feature:obs"))
    implementation(project(":feature:overlay"))
    implementation(project(":feature:faces"))
    implementation(project(":feature:memes"))
    implementation(project(":feature:donations"))
    implementation(project(":feature:alerts"))
    implementation(project(":feature:rewards"))
    implementation(project(":feature:voice"))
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
