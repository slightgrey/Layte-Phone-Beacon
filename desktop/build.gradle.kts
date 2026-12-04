import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.desktop.material3)
    implementation(libs.kotlinx.coroutines.swing)
}

val appVersion = (findProperty("appVersion") as String?) ?: "1.10.1" // -PappVersion=x.y.z overrides (for testing)

compose.desktop {
    application {
        mainClass = "com.family.mobilebeacon.desktop.MainKt"
        jvmArgs("-Dlayte.version=$appVersion") // shown in the app and used by the update check
        // Keep the always-running tray app light. The heap holds only a short device list, so a
        // small cap, the single-threaded Serial collector and the C1-only JIT are plenty.
        jvmArgs(
            "-Xms16m",
            "-Xmx160m",
            "-XX:+UseSerialGC",
            "-XX:MinHeapFreeRatio=10", // shrink the heap and return memory to Windows after a GC
            "-XX:MaxHeapFreeRatio=30",
            "-XX:TieredStopAtLevel=1",
            "-XX:ReservedCodeCacheSize=32m",
            "-XX:MaxMetaspaceSize=96m",
            "-Xss512k",
        )

        // Building the installer needs jpackage, which Android Studio's bundled JDK lacks.
        // Only when packaging: use the JDK given with -PpackagingJdk=<path> (or the
        // LAYTE_PACKAGING_JDK environment variable), else let Gradle download JDK 21 once.
        val packaging = gradle.startParameter.taskNames.any {
            it.contains("package", ignoreCase = true) || it.contains("Distributable", ignoreCase = true)
        }
        if (packaging) {
            val explicitJdk = (findProperty("packagingJdk") as String?) ?: System.getenv("LAYTE_PACKAGING_JDK")
            javaHome = explicitJdk ?: javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(21))
                vendor.set(JvmVendorSpec.ADOPTIUM)
            }.get().metadata.installationPath.asFile.absolutePath
        }

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Layte Beacon"
            packageVersion = appVersion
            description = "Find and ring your family's phones over Wi-Fi"
            vendor = "Vincent Layte"
            copyright = "Copyright (c) 2026 Vincent Layte. MIT License."
            modules("java.prefs")

            windows {
                iconFile.set(project.file("icons/layte-beacon.ico"))
                menuGroup = "Layte Beacon"
                shortcut = true
                perUserInstall = true // no admin rights needed
                dirChooser = false
                // Fixed forever, so new versions upgrade the installed one instead of installing twice.
                upgradeUuid = "4c7d0a8e-3b52-4f1e-9d6a-7a0c2f5e81b3"
            }
        }
    }
}
