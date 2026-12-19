plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.example.localvpn"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.localvpn"
        minSdk = 24
        targetSdk = 28   // wajib 28: boleh eksekusi binary & proot (seperti Termux)
        versionCode = 1; versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        jniLibs { useLegacyPackaging = true }   // .so di-extract ke nativeLibraryDir (wajib buat proot)
        resources { excludes += listOf("META-INF/versions/**", "META-INF/MANIFEST.MF", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    }
}
dependencies {
    implementation("com.github.mwiede:jsch:0.2.17")
    implementation("org.apache.commons:commons-compress:1.26.1")
}
