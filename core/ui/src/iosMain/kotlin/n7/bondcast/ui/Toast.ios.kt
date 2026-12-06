package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.UIKit.NSTextAlignmentCenter
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UILabel
import platform.UIKit.UIView
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene

@Composable
public actual fun rememberToast(): (String) -> Unit = remember { { message -> showToast(message) } }

/** Плашка внизу окна на две секунды — то, что на Android делает Toast. */
@OptIn(ExperimentalForeignApi::class)
private fun showToast(message: String) {
    val window = keyWindow() ?: return
    val label = UILabel().apply {
        text = message
        textColor = UIColor.whiteColor
        backgroundColor = UIColor.blackColor.colorWithAlphaComponent(0.8)
        font = UIFont.systemFontOfSize(15.0)
        textAlignment = NSTextAlignmentCenter
        numberOfLines = 0
        layer.cornerRadius = 12.0
        clipsToBounds = true
        alpha = 0.0
    }
    val (width, height) = window.bounds.useContents { size.width to size.height }
    val maxWidth = width - 64.0
    val fitted = label.sizeThatFits(platform.CoreGraphics.CGSizeMake(maxWidth - 32.0, Double.MAX_VALUE))
    val (textW, textH) = fitted.useContents { this.width to this.height }
    val boxW = minOf(maxWidth, textW + 32.0)
    val boxH = textH + 20.0
    label.setFrame(CGRectMake((width - boxW) / 2, height - boxH - 96.0, boxW, boxH))
    window.addSubview(label)
    UIView.animateWithDuration(0.2, animations = { label.alpha = 1.0 }) { _ ->
        UIView.animateWithDuration(0.3, delay = 2.0, options = 0u, animations = { label.alpha = 0.0 }) { _ ->
            label.removeFromSuperview()
        }
    }
}

internal fun keyWindow(): UIWindow? =
    UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { scene -> scene.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }
