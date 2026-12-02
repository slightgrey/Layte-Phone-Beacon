import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/*
 * Release signing key, kept OUTSIDE the repo. Looked up in this order:
 *   1. -PlayteBeaconSigning=/path/to/file.properties (or the same key in ~/.gradle/gradle.properties)
 *   2. LAYTE_BEACON_SIGNING environment variable
 *   3. ~/.keystores/layte-beacon.properties
 * The file holds storeFile, storePassword, keyAlias, keyPassword. Without it, release builds
 * are signed with the local debug key so anyone can still build and sideload the app.
 */
val releaseSigning: Properties? = run {
    val path = (findProperty("layteBeaconSigning") as String?)
        ?: System.getenv("LAYTE_BEACON_SIGNING")
        ?: "${System.getProperty("user.home")}/.keystores/layte-beacon.properties"
    file(path).takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
}

android {
    namespace = "com.family.mobilebeacon"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.family.mobilebeacon"
        minSdk = 26
        targetSdk = 36
        versionCode = (findProperty("appVersionCode") as String?)?.toInt() ?: 9 // -P overrides are for update testing
        versionName = (findProperty("appVersionName") as String?) ?: "1.7.1"
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("release") {
                storeFile = file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (releaseSigning != null) {
                signingConfigs.getByName("release")
            } else {
                logger.warn("Layte Beacon: no release key found, signing release with the debug key.")
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}
