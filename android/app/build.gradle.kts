plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.halley.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.halley.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "0.6.2-beta"
    }

    // Fixed debug signing key (0.6.2): with the same key every CI APK installs over the previous one and keeps
    // the app's data. CI writes the keystore from the HALLEY_DEBUG_KEYSTORE_B64 repository secret and passes its
    // password in HALLEY_DEBUG_KEYSTORE_PASSWORD; neither is stored in Git. Without them the default debug key
    // is used (then an update needs an uninstall, as before).
    val fixedDebugKey = rootProject.file("halley-debug.p12")
    val fixedDebugPassword = System.getenv("HALLEY_DEBUG_KEYSTORE_PASSWORD").orEmpty()
    if (fixedDebugKey.exists() && fixedDebugPassword.isNotEmpty()) {
        signingConfigs {
            create("fixedDebug") {
                storeFile = fixedDebugKey
                storePassword = fixedDebugPassword
                keyAlias = "halleydebug"
                keyPassword = fixedDebugPassword
                storeType = "pkcs12"
            }
        }
        buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("fixedDebug") } }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
                test.testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
            }
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("androidx.sqlite:sqlite-framework:2.4.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
