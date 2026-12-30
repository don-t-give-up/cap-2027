plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// La clé de signature reste hors du dépôt : chemin et mots de passe viennent de variables d'environnement.
val ks = System.getenv("CAP_KEYSTORE")

android {
    namespace = "app.cap2027"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.cap2027"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("CAP_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("CAP_VERSION_NAME") ?: "1.0"
    }
    signingConfigs {
        if (ks != null) create("release") {
            storeFile = file(ks)
            storePassword = System.getenv("CAP_KEYSTORE_PASS")
            keyAlias = "cap2027"
            keyPassword = System.getenv("CAP_KEYSTORE_PASS")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ks != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2"); it.systemProperty("capOut", System.getenv("CAP_SHOTS") ?: "build/widget-shots"); it.maxHeapSize = "2g" } } }
}

dependencies {
    implementation("androidx.health.connect:connect-client:1.1.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-remoteviews:1.1.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
