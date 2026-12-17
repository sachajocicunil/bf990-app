plugins { id("com.android.application") }

// GitHub Actions passes the signing key through environment variables (never stored in the repository).
// Without them, Gradle signs with the standard Android debug key of the machine that builds.
val ciKeystore: String? = System.getenv("SIGNING_KEYSTORE")
val runNumber: Int = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "org.beurer.bf990"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.beurer.bf990"
        minSdk = 26
        targetSdk = 36
        versionCode = runNumber
        versionName = "0.2.$runNumber"
    }
    if (ciKeystore != null) {
        signingConfigs {
            create("ci") {
                storeFile = file(ciKeystore)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        getByName("debug") {
            if (ciKeystore != null) signingConfig = signingConfigs.getByName("ci")
        }
    }
}
