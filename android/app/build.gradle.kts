import java.util.Properties

plugins {
    id("com.android.application")
    id("dev.flutter.flutter-gradle-plugin")
}
val releasePropertiesFile = rootProject.file("key.properties")
val releaseProperties = Properties().apply {
    if(releasePropertiesFile.isFile) releasePropertiesFile.inputStream().use { load(it) }
}
val releaseSigningReady = listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all {
    !releaseProperties.getProperty(it).isNullOrBlank()
} && rootProject.file(releaseProperties.getProperty("storeFile") ?: ".missing-release-keystore").isFile
// Explicit test-only opt-in. Ordinary release builds still require the owner's key.
val testPreview = providers.gradleProperty("flashlinkPreview").orNull == "true"

gradle.taskGraph.whenReady {
    if(allTasks.any { it.path in setOf(":app:assembleRelease", ":app:bundleRelease", ":app:packageRelease") } && !releaseSigningReady && !testPreview) {
        throw GradleException("Release signing is not configured. Supply ignored android/key.properties with storeFile, storePassword, keyAlias and keyPassword, or build a debug APK for testing. No release key is generated automatically.")
    }
}

android {
    namespace = "com.flashlink.app"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    if(releaseSigningReady) {
        signingConfigs.create("release") {
            storeFile = rootProject.file(releaseProperties.getProperty("storeFile"))
            storePassword = releaseProperties.getProperty("storePassword")
            keyAlias = releaseProperties.getProperty("keyAlias")
            keyPassword = releaseProperties.getProperty("keyPassword")
        }
    }
    buildTypes.getByName("release") {
        isDebuggable = false
        if(testPreview) {
            // Release/AOT code, signed with the Android test key, in a separate install namespace.
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview"
        } else if(releaseSigningReady) signingConfig = signingConfigs.getByName("release")
    }
    defaultConfig {
        applicationId = "com.flashlink.app"
        minSdk = 24
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }
}
kotlin {
    compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }
}
flutter { source = "../.." }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
}

// Robolectric 4.17 otherwise downloads SDKs during test execution, outside the
// Gradle dependency cache. Resolve pinned SDK jars first; no runtime HTTP fetch.
val robolectricSdkVersions = listOf(
    "9-robolectric-4913185-2-i7",   // API 28 ledger and network tests
    "16-robolectric-13921718-i7", // compile SDK 36
    "17-robolectric-15733970-i7"  // highest SDK for compile-time resources
)
val robolectricSdkConfigurations = robolectricSdkVersions.map { version ->
    configurations.detachedConfiguration(
        dependencies.create("org.robolectric:android-all-instrumented:$version")
    ).apply { isTransitive = false }
}
val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdk")
val prepareRobolectricSdk = tasks.register<Sync>("prepareRobolectricSdk") {
    from(robolectricSdkConfigurations)
    into(robolectricSdkDir)
    doLast {
        robolectricSdkVersions.forEach { version ->
            check(robolectricSdkDir.get().file("android-all-instrumented-$version.jar").asFile.length() > 0L) {
                "Missing Robolectric SDK $version"
            }
        }
    }
}
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    dependsOn(prepareRobolectricSdk)
    // Android 16 framework initialization in Robolectric 4.17 reflects into
    // SharedSecrets/JavaIOFileDescriptorAccess on Java 21. Scope the export
    // to forked unit-test JVMs only; never change Android runtime security.
    jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "--add-opens=java.base/java.io=ALL-UNNAMED")
    systemProperty("robolectric.dependency.dir", robolectricSdkDir.get().asFile.absolutePath)
    systemProperty("robolectric.usePreinstrumentedJars", "true")
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
