plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "app.taptobudget"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.taptobudget"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"
        testInstrumentationRunner = "app.taptobudget.OfflineBudgetInstrumentation"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
}
