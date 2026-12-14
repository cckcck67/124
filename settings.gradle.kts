pluginManagement {
    // Maven Central 常被限流(429,GitHub 編譯失敗過好幾次):先用 Google 的 Maven Central 鏡像站
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral() }
}
rootProject.name = "VrWebPlayer"
include(":app")
include(":chat")
