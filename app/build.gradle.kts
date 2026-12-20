plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.example.localvpn"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.localvpn"
        minSdk = 24
        targetSdk = 28   // wajib 28: boleh eksekusi binary & proot (seperti Termux)
        // CI ngasih nomor build lewat -Pvc=<run_number>; repo lewat -Prepo=<owner/repo>
        versionCode = (project.findProperty("vc") as String?)?.toIntOrNull() ?: 1
        versionName = "b${versionCode}"
        buildConfigField("String", "REPO", "\"${project.findProperty("repo") ?: "manz4vps/game-vpn"}\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    buildFeatures { buildConfig = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
    // Tanda tangan TETAP supaya APK baru bisa menimpa (update) APK lama tanpa uninstall
    signingConfigs {
        create("fixed") {
            storeFile = file("fixed.keystore")
            storeType = "pkcs12"
            storePassword = "localvpn123"
            keyAlias = "localvpn"
            keyPassword = "localvpn123"
        }
    }
    buildTypes { getByName("debug") { signingConfig = signingConfigs.getByName("fixed"); isDebuggable = false } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += listOf("META-INF/versions/**", "META-INF/MANIFEST.MF", "META-INF/LICENSE*", "META-INF/NOTICE*") }
    }
}
dependencies {
    implementation("com.github.mwiede:jsch:0.2.17")
    implementation("org.apache.commons:commons-compress:1.26.1")
}
