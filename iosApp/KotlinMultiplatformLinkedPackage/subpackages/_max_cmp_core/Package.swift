// swift-tools-version: 5.9
import PackageDescription
let package = Package(
  name: "_max_cmp_core",
  platforms: [
    .iOS("15.0")
  ],
  products: [
    .library(
      name: "_max_cmp_core",
      type: .none,
      targets: ["_max_cmp_core"]
    )
  ],
  dependencies: [
    .package(
      url: "https://github.com/AppLovin/AppLovin-MAX-Swift-Package.git",
      exact: "13.7.0"
    ),
    .package(
      url: "https://github.com/googleads/swift-package-manager-google-user-messaging-platform.git",
      exact: "3.1.0"
    )
  ],
  targets: [
    .target(
      name: "_max_cmp_core",
      dependencies: [
        .product(
          name: "AppLovinSDK",
          package: "AppLovin-MAX-Swift-Package"
        ),
        .product(
          name: "GoogleUserMessagingPlatform",
          package: "swift-package-manager-google-user-messaging-platform"
        )
      ]
    )
  ]
)
