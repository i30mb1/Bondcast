package n7.bondcast.ui

public actual fun formatDecimal(value: Double, decimals: Int): String = "%.${decimals}f".format(value)
