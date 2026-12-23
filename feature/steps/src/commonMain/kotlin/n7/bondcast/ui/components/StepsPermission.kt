package n7.bondcast.ui.components

import androidx.compose.runtime.Composable

/** Разрешение читать шагомер: на Android — ACTIVITY_RECOGNITION, на iOS — Motion & Fitness. */
public interface StepsPermission {
    public val granted: Boolean

    /** Человек уже отказал. */
    public val denied: Boolean

    /** Показать системный запрос; итог придёт в onResult из [rememberStepsPermission]. */
    public fun request()
}

@Composable
internal expect fun rememberStepsPermission(onResult: (Boolean) -> Unit): StepsPermission
