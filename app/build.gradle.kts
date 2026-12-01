import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

// Bump this (and only this) to release a new version. Builds for testing are betas: "1.10.0-beta.1",
// and every new build of it bumps the beta number; the full release drops the suffix ("1.10.0").
// CI tags the release v<appVersion>, and versionCode follows automatically so every build installs
// as an update: 1.2.3-beta.4 -> 1020304, 1.2.3 -> 1020399 (a release comes after its betas).
val appVersion = "1.10.0-beta.1"
val appVersionCode = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-beta\.(\d+))?$""").matchEntire(appVersion)
    ?.destructured?.let { (major, minor, patch, beta) ->
        val b = beta.toIntOrNull()
        require(b == null || b in 1..98) { "Beta numbers go from 1 to 98" }
        (major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt()) * 100 + (b ?: 99)
    } ?: error("appVersion must look like 1.2.3 or 1.2.3-beta.4")

// The release key is never committed. Locally it sits in app/signing/ (gitignored); CI unpacks the
// SIGNING_BUNDLE secret there before building. Without it the release APK comes out unsigned
// (fresh clones, pull requests from forks), and CI refuses to publish it.
val signingProps = Properties().apply {
    val f = file("signing/release.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseKeystore = signingProps.getProperty("storeFile")?.let { file(it) }?.takeIf { it.exists() }

// The commit a build comes from, for the update check: fixes to an untested version rebuild that
// same version on a newer commit, and the app offers that build (see update/Releases.kt).
fun git(vararg args: String): String = runCatching {
    providers.exec { commandLine("git", *args); isIgnoreExitValue = true }.standardOutput.asText.get().trim()
}.getOrDefault("")
val buildCommit = git("rev-parse", "HEAD").takeIf { Regex("[0-9a-f]{40}").matches(it) } ?: ""
val buildCommitTime = git("log", "-1", "--format=%ct").toLongOrNull() ?: 0L

android {
    namespace = "com.notsonata.comixium"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.notsonata.comixium"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
        buildConfigField("String", "COMMIT", "\"$buildCommit\"")
        buildConfigField("long", "COMMIT_TIME", "${buildCommitTime}L")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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

    testOptions {
        // Robolectric renders Compose screenshots of the native chrome on the JVM (no emulator needed).
        unitTests.isIncludeAndroidResources = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.swiperefreshlayout)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
