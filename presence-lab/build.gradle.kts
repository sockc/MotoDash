plugins { id("com.android.application") version "8.9.2" }
android {
    namespace = "com.sockc.motodash.presence"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.sockc.motodash.presence"
        minSdk = 31
        targetSdk = 35
        versionCode = 2
        versionName = "0.2"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    val key = System.getenv("MOTODASH_KEYSTORE")
    if (!key.isNullOrBlank()) {
        signingConfigs.create("fixedRelease") {
            storeFile = file(key)
            storePassword = requireNotNull(System.getenv("MOTODASH_KEYSTORE_PASSWORD"))
            keyAlias = "motodash"
            keyPassword = storePassword
        }
    }
    buildTypes { release { if (!key.isNullOrBlank()) signingConfig = signingConfigs.getByName("fixedRelease"); isMinifyEnabled = false } }
}
dependencies { testImplementation("junit:junit:4.13.2") }
