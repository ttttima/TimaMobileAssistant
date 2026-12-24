import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The release key, from the git-ignored keystore.properties. Practice builds use it too, so that the
// real app installs over them. Without the file, everything is signed with the debug key.
val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.tima.mobileassistant"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "com.tima.mobileassistant"
        minSdk = 35
        targetSdk = 36
        // scripts/release.sh passes these from the tag (v1.2.3 -> 10203).
        versionCode = providers.environmentVariable("VERSION_CODE").orNull?.toInt() ?: 1
        versionName = providers.environmentVariable("VERSION_NAME").orNull ?: "1.0.0-dev"
        buildConfigField("String", "UPDATE_REPO", "\"ttttima/TimaMobileAssistant\"")
    }
    val key = if (keystoreProps.isEmpty) signingConfigs.getByName("debug") else signingConfigs.create("release") {
        storeFile = file(keystoreProps.getProperty("storeFile"))
        storePassword = keystoreProps.getProperty("storePassword")
        keyAlias = keystoreProps.getProperty("keyAlias")
        keyPassword = keystoreProps.getProperty("keyPassword")
    }
    buildTypes {
        // Debug builds are practice mode: they never send a message or place a call.
        debug { signingConfig = key }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = key
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
