import java.util.Properties

plugins {
    id("com.android.application")
}

// Version code rule (same as Earshot): MAJOR*1,000,000 + MINOR*10,000 + PATCH*100 + n,
// n = beta number (1-98) or 99 for stable. v1.2.0-beta.1 = 1020001, v1.2.0 = 1020099.
fun versionCodeOf(tag: String): Int? {
    val m = Regex("""^v?(\d+)\.(\d+)(?:\.(\d+))?(?:-beta\.(\d+))?$""").matchEntire(tag) ?: return null
    val (major, minor, patch, beta) = m.destructured
    val n = if (beta.isEmpty()) 99 else beta.toInt()
    return major.toInt() * 1_000_000 + minor.toInt() * 10_000 + (patch.ifEmpty { "0" }).toInt() * 100 + n
}

// CI sets CHARGEWATT_VERSION_NAME/CODE from the tag. A local build is "latest tag + 1", so it installs
// over the last release, and the next release (always a higher code) installs over it.
val latestTag: String = providers.exec {
    commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "v*")
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim()
val ciName: String? = System.getenv("CHARGEWATT_VERSION_NAME")?.takeIf { it.isNotBlank() }
val ciCode: Int? = System.getenv("CHARGEWATT_VERSION_CODE")?.toIntOrNull()
val localCode: Int = (versionCodeOf(latestTag) ?: 999_999) + 1

// Release signing. CI: CHARGEWATT_KEYSTORE_FILE + passwords. On the VM: local.properties
// chargewatt.signing=<path to keystore.properties> (kept outside the repo, in C:\dev\chargewatt-keys).
// With a key, debug builds are signed with it too, so tray installs and hub updates share one signature.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val signingProps: Properties? = localProps.getProperty("chargewatt.signing")?.let { path ->
    val f = file(path)
    if (f.exists()) Properties().apply { f.inputStream().use { load(it) } } else null
}
val keystorePath: String? = System.getenv("CHARGEWATT_KEYSTORE_FILE") ?: signingProps?.getProperty("storeFile")

android {
    namespace = "com.serena.chargewatt"
    // 37 for Notification.MetricStyle (Android 17). targetSdk stays 36; new APIs are gated by SDK_INT.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.serena.chargewatt"
        minSdk = 26
        targetSdk = 36
        versionCode = ciCode ?: localCode
        versionName = ciName ?: ((latestTag.removePrefix("v").ifEmpty { "1.0" }) + "+dev")
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("CHARGEWATT_KEYSTORE_PASSWORD") ?: signingProps?.getProperty("storePassword")
                keyAlias = System.getenv("CHARGEWATT_KEY_ALIAS") ?: signingProps?.getProperty("keyAlias")
                keyPassword = System.getenv("CHARGEWATT_KEY_PASSWORD") ?: signingProps?.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        debug {
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
// No dependencies: uses only the Android platform APIs.
