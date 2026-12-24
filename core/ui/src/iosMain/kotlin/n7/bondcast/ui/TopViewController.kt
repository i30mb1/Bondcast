package n7.bondcast.ui

import platform.UIKit.UIViewController

/** Поверх чего показывать системное окно. */
public fun topViewController(): UIViewController? {
    var top = keyWindow()?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    return top
}
