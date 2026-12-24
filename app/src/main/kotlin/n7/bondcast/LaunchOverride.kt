package n7.bondcast

import n7.bondcast.settings.StreamSettings

/**
 * Что попросили параметры запуска. Есть только в отладочной сборке: экран приложения открыт всем, и любое другое приложение
 * на телефоне подменило бы адрес и пароль сервера, а заодно включило бы эфир без спроса. Поэтому launchOverride(intent) в
 * src/release ничего не читает, а разбор параметров лежит в src/debug.
 *
 * @param change новые настройки; null — настройки не трогать.
 * @param face вид эффекта на лице: показать его без эфира и награды, как только в кадре найдётся лицо.
 */
internal class LaunchOverride(
    val autostart: Boolean,
    val change: ((StreamSettings) -> StreamSettings)?,
    val face: String? = null,
)
