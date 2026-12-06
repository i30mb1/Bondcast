package n7.bondcast.ui

/**
 * Число с [decimals] знаками после запятой в языке телефона: «36,5» по-русски, «36.5» по-английски.
 * Замена `"%.1f".format(x)`, которого нет в общем коде.
 */
public expect fun formatDecimal(value: Double, decimals: Int): String

public fun formatDecimal(value: Float, decimals: Int): String = formatDecimal(value.toDouble(), decimals)
