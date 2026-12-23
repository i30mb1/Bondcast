import SwiftUI
import Shared

/// Оболочка: всё содержательное — в общем коде, вместе с Android.
///
/// Здесь нет ни состояния, ни логики намеренно: появись они тут, их пришлось бы держать в
/// согласии с андроидной половиной вручную. Своё у iOS только видеотракт — HaishinMediaBridge.
@main
struct BondcastIosApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    var body: some Scene {
        WindowGroup {
            RootView()
                // превью и рейл рисуются во весь экран, вместе с «чёлкой»: на Android ровно это
                // делает enableEdgeToEdge, а отступы от вырезов общий экран берёт сам
                .ignoresSafeArea(.all)
                // поля ввода в настройках следят за клавиатурой сами, как на Android
                .ignoresSafeArea(.keyboard)
                .statusBarHidden(false)
        }
    }
}

private final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        BondcastApp.shared.onLaunch(bridge: HaishinMediaBridge())
        return true
    }

    /// Сильнее Info.plist: там айфону разрешён только ландшафт, чтобы запуск сразу шёл в экран эфира,
    /// а настройкам нужен портрет.
    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        UIInterfaceOrientationMask(rawValue: UInt(BondcastApp.shared.supportedOrientations()))
    }

    func applicationWillTerminate(_ application: UIApplication) {
        BondcastApp.shared.onTerminate()
    }
}

private struct RootView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        BondcastApp.shared.viewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
