plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.m5devs.libreshare.lite"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.m5devs.libreshare.lite"
        minSdk = 14
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    buildFeatures {
        buildConfig = false
    }

    sourceSets["main"].assets.srcDirs(
        "src/main/assets",
        "../app/src/main/assets",
    )

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
}

dependencies {
    testImplementation(libs.junit)
}
