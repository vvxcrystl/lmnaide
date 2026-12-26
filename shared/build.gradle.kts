plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.lmnaide.calendar.shared"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }
}

ksp {
    arg("room.generateKotlin", "true")
}

dependencies {
    "cloudImplementation"("androidx.work:work-runtime-ktx:2.11.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
}
