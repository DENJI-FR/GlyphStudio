import org.gradle.api.GradleException

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.glyphstudio.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.glyphstudio.app"
        minSdk = 34
        targetSdk = 35
        versionCode = 10
        versionName = "1.6.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

val verifyGlyphSdkAar by tasks.registering {
    val sdkFile = layout.projectDirectory.file("libs/GlyphSDK.aar").asFile
    doLast {
        if (!sdkFile.exists()) {
            throw GradleException(
                """
                Missing official Nothing Glyph SDK AAR: ${sdkFile.absolutePath}

                Download `sdk/glyph-matrix-sdk-2.0.aar` from:
                  https://github.com/Nothing-Developer-Programme/Glyph-Developer-Kit
                and place it at:
                  app/libs/GlyphSDK.aar

                Or run:
                  curl -L -o app/libs/GlyphSDK.aar \\
                    https://raw.githubusercontent.com/Nothing-Developer-Programme/Glyph-Developer-Kit/main/sdk/glyph-matrix-sdk-2.0.aar
                """.trimIndent()
            )
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(verifyGlyphSdkAar)
}

dependencies {
    // Official Nothing Glyph Developer Kit (drop in app/libs/GlyphSDK.aar)
    implementation(files("libs/GlyphSDK.aar"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.zxing.core)

    debugImplementation(libs.androidx.compose.ui.tooling)
}
