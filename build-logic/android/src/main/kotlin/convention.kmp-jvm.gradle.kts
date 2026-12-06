import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/*
 * Чистый Kotlin без Android: протокол, планировщик, доменные модели.
 *
 * Цель jvm, а не android: модуль нужен и JVM-бенчмарку (JMH), а Android-модули
 * берут jvm-вариант сами — плагин Kotlin разрешает это правилом совместимости.
 */
plugins {
    id("convention.kmp-base")
}

extensions.configure<KotlinMultiplatformExtension> {
    jvm()
}
