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
        versionCode = 3
        versionName = "0.2.0"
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
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
