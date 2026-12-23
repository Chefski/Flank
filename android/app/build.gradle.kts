plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.chefski.flank"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.chefski.flank"
        minSdk = 28
        targetSdk = 37
        // CI numbers builds by commit, so that a newer download installs over an older one.
        versionCode = providers.gradleProperty("flank.versionCode").orNull?.toInt() ?: 1
        versionName = "1.0.0"
    }

    signingConfigs {
        // Only where the key is, which is CI. See "Android" in the README.
        System.getenv("FLANK_KEYSTORE")?.takeIf(String::isNotEmpty)?.let { keystore ->
            create("release") {
                storeFile = file(keystore)
                storePassword = System.getenv("FLANK_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FLANK_KEY_ALIAS")
                keyPassword = System.getenv("FLANK_KEY_PASSWORD")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "3g"
                // Screen tests save what they drew, to look at. They don't compare it: text is
                // drawn a little differently on every system.
                it.systemProperty("roborazzi.test.record", "true")
                // Robolectric downloads Android itself, past Gradle and its repositories.
                if (System.getenv("CI") != null) {
                    it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
                    it.systemProperty("robolectric.dependency.repo.id", "google-maven-central")
                }
            }
        }
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin")
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.addAll(
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "androidx.compose.material3.ExperimentalMaterial3Api",
        )
    }
}

composeCompiler {
    // The data layer doesn't know Compose, so it says here that its values never change.
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("data/compose-stability.conf"))
}

baselineProfile {
    // Recorded by hand and kept in `src/release/generated`; see "Android" in the README.
    automaticGenerationDuringBuild = false
    saveInSrc = true
    dexLayoutOptimization = true
}

dependencies {
    implementation(project(":data"))
    baselineProfile(project(":benchmark"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.navigation3)
    implementation(libs.lifecycle.process)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.core.splashscreen)
    implementation(libs.browser)
    implementation(libs.window)
    implementation(libs.work.runtime)
    implementation(libs.glance.appwidget)
    implementation(libs.profileinstaller)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.svg)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.test.core)
    testImplementation(libs.test.junit)
    testImplementation(libs.work.testing)
    testImplementation(libs.coil.test)
}
