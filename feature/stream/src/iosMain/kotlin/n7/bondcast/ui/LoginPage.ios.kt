package n7.bondcast.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import n7.bondcast.stream.LoginBrowser
import platform.Foundation.NSURL
import platform.SafariServices.SFSafariViewController
import platform.SafariServices.SFSafariViewControllerDelegateProtocol
import platform.UIKit.UIModalPresentationOverFullScreen
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@Composable
internal actual fun rememberLoginBrowser(): LoginBrowser = remember { SafariPage() }

/** Страница внутри приложения. В отдельном Safari нельзя: iOS усыпила бы приложение, и ответ на 127.0.0.1 принять было бы некому. */
private class SafariPage : LoginBrowser {

    // система держит его слабо
    private val watcher = SafariWatcher()
    private var page: SFSafariViewController? = null

    override fun open(url: String, onClosed: () -> Unit) = onMain {
        val host = topViewController() ?: return@onMain onClosed()
        watcher.onClosed = {
            page = null
            onClosed()
        }
        page = SFSafariViewController(uRL = NSURL(string = url)).also {
            it.delegate = watcher
            // экран эфира под страницей остаётся жить: полностью закрытый Compose разобрал бы
            it.modalPresentationStyle = UIModalPresentationOverFullScreen
            host.presentViewController(it, animated = true, completion = null)
        }
    }

    override fun close(isBack: Boolean) = onMain {
        page?.dismissViewControllerAnimated(true, completion = null)
        page = null
    }

    private fun onMain(block: () -> Unit) = dispatch_async(dispatch_get_main_queue(), block)
}

private class SafariWatcher : NSObject(), SFSafariViewControllerDelegateProtocol {
    var onClosed: () -> Unit = {}

    override fun safariViewControllerDidFinish(controller: SFSafariViewController) = onClosed()
}
