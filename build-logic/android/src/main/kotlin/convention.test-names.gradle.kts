/*
 * Имена тестов в обратных кавычках — проверка на символы, которых не переживает Kotlin/Native.
 *
 * Генератор тестов Kotlin/Native кладёт имя в идентификатор и падает на `Name contains illegal
 * characters`, а JVM то же имя принимает: запятая в имени собирается на Android и Windows и
 * обнаруживается только на Маке. Эта задача роняет сборку там же, где тест написан.
 * Список символов — перебором на Kotlin/Native 2.5 (перенесено из KcalAI).
 */
val forbiddenInTestNames = charArrayOf(
    ',', '.', ':', ';', '/', '?', '%', '@', '&', '*', '#', '$', '|', '~',
    '(', ')', '[', ']', '{', '}', '<', '>',
)

val checkTestNames = tasks.register("checkTestNames") {
    description = "Имена тестов не содержат символов, запрещённых в Kotlin/Native"
    group = "verification"

    // Своя ссылка на папку, а не `project` внутри задачи: тот в кеш конфигурации не ложится.
    val projectDir = project.projectDir

    // Только тестовые исходники: имя с запятой в обычном коде Kotlin/Native переживает.
    // Набор исходников узнаём по имени папки под `src` — у Gradle в шаблонах нет классов символов,
    // а наборов тут много: commonTest, iosTest, androidHostTest, test.
    val sources = project.fileTree(projectDir) {
        include("src/**/*.kt")
        exclude("**/build/**")
    }.filter { file ->
        file.relativeTo(projectDir).invariantSeparatorsPath
            .substringAfter("src/", "").substringBefore('/')
            .contains("test", ignoreCase = true)
    }
    inputs.files(sources).withPropertyName("testSources").skipWhenEmpty()
    // Задача ничего не производит — отметка о прогоне нужна, чтобы Gradle не звал её впустую.
    val stamp = layout.buildDirectory.file("checkTestNames.ok")
    outputs.file(stamp)

    val forbidden = forbiddenInTestNames
    val root = project.rootDir
    doLast {
        val names = Regex("fun\\s+`([^`]*)`")
        val bad = sources.files.flatMap { file ->
            names.findAll(file.readText()).mapNotNull { match ->
                val name = match.groupValues[1]
                val found = forbidden.filter { it in name }
                if (found.isEmpty()) null else {
                    val line = file.readText().take(match.range.first).count { it == '\n' } + 1
                    "${file.relativeTo(root)}:$line — ${found.joinToString(" ")} в «$name»"
                }
            }
        }
        check(bad.isEmpty()) {
            buildString {
                appendLine("В именах тестов символы, на которых падает сборка под iOS (${bad.size}):")
                bad.forEach { appendLine("  $it") }
                appendLine("Эти имена Kotlin/Native кладёт в идентификатор и отвергает, а JVM принимает —")
                appendLine("поэтому ошибка видна только на сборке под iOS. Перепишите имя без них:")
                appendLine("тире, «ёлочки», дефис и ✓ разрешены.")
            }
        }
        stamp.get().asFile.also { it.parentFile.mkdirs() }.writeText("ok")
    }
}

// К `check`, а не только руками: иначе о правиле узнают, когда оно уже нарушено.
// `configureEach`: задача `check` приходит с плагином, а он может примениться и позже этой строки.
tasks.matching { it.name == "check" }.configureEach { dependsOn(checkTestNames) }
