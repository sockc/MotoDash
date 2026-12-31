plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
    namespace = "com.sockc.motodash"
    compileSdk = 35
    defaultConfig { applicationId = "com.sockc.motodash"; minSdk = 26; targetSdk = 35; versionCode = 130; versionName = "0.35-asset-smart-rc8.31"; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    val keyPath = System.getenv("MOTODASH_KEYSTORE")
    if (!keyPath.isNullOrBlank()) {
        signingConfigs.create("fixedRelease") {
            storeFile = file(keyPath); storePassword = requireNotNull(System.getenv("MOTODASH_KEYSTORE_PASSWORD")); keyAlias = "motodash"; keyPassword = storePassword
        }
    }
    buildTypes { release { if (!keyPath.isNullOrBlank()) signingConfig = signingConfigs.getByName("fixedRelease"); isMinifyEnabled = false } }
}
dependencies {
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.16.0")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2025.04.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}












