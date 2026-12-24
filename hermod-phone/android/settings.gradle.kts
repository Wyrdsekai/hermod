// The app for Android phones. It is a build of its own, so that building the library and the program needs nothing of
// Android: ./gradlew -p hermod-phone/android :app:assembleDebug, with ANDROID_HOME saying where the SDK is.
// The library is taken from this tree as it stands, not from a published one.
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "hermod-phone-android"
include(":app")
includeBuild("../..")
