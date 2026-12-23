package n7.bondcast.chat.twitch

/**
 * Отзывает доступ у самого Twitch: стереть токены только на телефоне — значит оставить приложение подключённым к аккаунту.
 * Устаревший токен Twitch отозвать не даёт, поэтому сначала берём по нему свежий.
 */
internal suspend fun TwitchApi.revokeAccess(tokens: TwitchTokens, nowMs: Long): Boolean {
    val access = if (nowMs < tokens.expiresAtMs) tokens.accessToken else (refresh(tokens.refreshToken) as? TokenResult.Success)?.access
    return access != null && revoke(access)
}
