plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.lmnaide.calendar"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.lmnaide.calendar"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "0.1.1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "edition"
    productFlavors {
        create("offline") {
            dimension = "edition"
            buildConfigField("boolean", "CLOUD_ENABLED", "false")
        }
        create("cloud") {
            dimension = "edition"
            buildConfigField("boolean", "CLOUD_ENABLED", "true")
        }
    }

    buildTypes {
        debug {
            // Device checks install separately from the user’s app and data.
            if (providers.gradleProperty("cloudDeviceTest").orNull == "true") {
                applicationIdSuffix = ".devicetest"
                resValue("string", "app_name", "calendar Test")
            }
        }
        release {
            // Signed with the local debug key so release builds install over debug ones, keeping their
            // data. Debug builds are debuggable and unoptimized, and Compose scrolls badly in them.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
}

dependencies {
    "androidTestCloudImplementation"("androidx.test:runner:1.7.0")
    "androidTestCloudImplementation"("androidx.test.ext:junit:1.3.0")
    "androidTestCloudImplementation"(libs.androidx.room.runtime)
    "cloudImplementation"("androidx.work:work-runtime-ktx:2.11.1")
    "cloudImplementation"(libs.play.services.wearable)
    "cloudImplementation"(libs.kotlinx.coroutines.play.services)
    testImplementation("junit:junit:4.13.2")
    implementation(project(":shared"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
