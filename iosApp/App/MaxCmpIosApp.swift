import MaxCmpApp
import SwiftUI

@main
struct MaxCmpIosApp: App {
    var body: some Scene {
        WindowGroup {
            MaxCmpContent()
        }
    }
}

private struct MaxCmpContent: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        func settings(_ key: String) -> String {
            Bundle.main.object(forInfoDictionaryKey: key) as? String ?? ""
        }
        let config = AppAdIds(
            sdkKey: settings("MaxSdkKey"),
            banner: settings("MaxBannerUnit"),
            interstitial: settings("MaxInterstitialUnit"),
            rewarded: settings("MaxRewardedUnit"),
            native: settings("MaxNativeUnit"),
            appOpen: settings("MaxAppOpenUnit"),
            testDevices: settings("MaxTestDevices"),
            umpAppId: settings("GADApplicationIdentifier"),
            umpTestDevices: settings("UmpTestDevices")
        )
        return IosHostKt.createMaxCmpViewController(config: config)
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}
