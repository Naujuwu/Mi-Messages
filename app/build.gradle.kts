plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.mio.mensajes"
    compileSdk = 34
    defaultConfig { applicationId = "com.mio.mensajes"; minSdk = 29; targetSdk = 34; versionCode = 1; versionName = "5.0" }
    signingConfigs { getByName("debug") {
        storeFile = file("debug.keystore"); storeType = "PKCS12"
        storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
    } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    implementation("com.google.firebase:firebase-auth:22.3.1")
    implementation("com.google.firebase:firebase-firestore:24.10.3")
}
