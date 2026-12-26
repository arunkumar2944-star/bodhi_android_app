import java.net.URI
plugins {

    alias(libs.plugins.android.application)

    alias(libs.plugins.kotlin.compose)

    // Room annotation/code generation
    alias(libs.plugins.ksp)

    id("com.google.gms.google-services")
}


// Optional hosted testing API override; never default to the live CRM.
val hostedApiUrl = providers.gradleProperty("bodhiApiBaseUrl").orNull?.trim()?.let { value ->
    val uri = URI(value)
    require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null) {
        "bodhiApiBaseUrl must be an HTTPS backend URL without credentials, query or fragment"
    }
    value.trimEnd('/') + "/"
}
// Release APKs use the self-hosted VPS V1.1 CRM backend unless explicitly overridden.
val releaseApiUrl = hostedApiUrl
    ?: "https://www.bodhimultiverse.com/CRM/"
val releaseFallbackApiUrl = "https://www.bodhimutiverse.com/CRM/"

require(releaseApiUrl.startsWith("https://")) {
    "RELEASE BUILD FAILED: Production API endpoint MUST use secure HTTPS. Provided: $releaseApiUrl"
}


android {

    namespace =
        "com.prodigit.bodhiattendance"


    compileSdk {

        version =
            release(36)
    }


    defaultConfig {

        applicationId =
            "com.prodigit.bodhiattendance"

        minSdk =
            26

        targetSdk =
            36

        versionCode = 28

        versionName = "1.0.28"

        testInstrumentationRunner =
            "androidx.test.runner.AndroidJUnitRunner"
    }


    buildTypes {

        debug {

            buildConfigField(
                "String",
                "BASE_URL",
                "\"${hostedApiUrl ?: "http://127.0.0.1:5000/"}\""
            )

            buildConfigField(
                "String",
                "FALLBACK_BASE_URL",
                "\"${releaseFallbackApiUrl}\""
            )
        }

        release {

            buildConfigField(
                "String",
                "BASE_URL",
                "\"${releaseApiUrl}\""
            )

            buildConfigField(
                "String",
                "FALLBACK_BASE_URL",
                "\"${releaseFallbackApiUrl}\""
            )

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            optimization {
                enable = false
            }
        }
    }


    compileOptions {

        sourceCompatibility =
            JavaVersion.VERSION_11

        targetCompatibility =
            JavaVersion.VERSION_11
    }


    buildFeatures {

        compose =
            true

        buildConfig =
            true
    }



}

// ============================================================
// IMPORTANT:
// androidComponents is OUTSIDE android { }
// ============================================================

androidComponents {

    onVariants { variant ->

        variant.outputs.forEach { output ->

            val apkName =
                if (variant.buildType == "debug") {

                    "BodhiAttendance-Debug.apk"

                } else {

                    "BodhiAttendance-Release.apk"
                }

            (output as? com.android.build.api.variant.impl.VariantOutputImpl)
                ?.outputFileName
                ?.set(apkName)
        }
    }
}


dependencies {
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.9")
    implementation("com.google.android.gms:play-services-location:21.4.0")


    // ============================================================
    // COMPOSE BOM
    // ============================================================

    implementation(
        platform(
            libs.androidx.compose.bom
        )
    )


    // ============================================================
    // COIL
    // ============================================================

    implementation(
        "io.coil-kt.coil3:coil-compose:3.3.0"
    )

    implementation(
        "io.coil-kt.coil3:coil-gif:3.3.0"
    )


    // ============================================================
    // ROOM / SQLITE OFFLINE STORAGE
    // ============================================================

    implementation(
        libs.androidx.room.runtime
    )

    implementation(
        libs.androidx.room.ktx
    )

    ksp(
        libs.androidx.room.compiler
    )


    // ============================================================
    // COMPOSE
    // ============================================================

    implementation(
        libs.androidx.activity.compose
    )

    implementation(
        libs.androidx.compose.material3
    )

    implementation(
        libs.androidx.compose.ui
    )

    implementation(
        libs.androidx.compose.ui.graphics
    )

    implementation(
        libs.androidx.compose.ui.tooling.preview
    )


    // ============================================================
    // ANDROID CORE
    // ============================================================

    implementation(
        libs.androidx.core.ktx
    )

    implementation(
        libs.androidx.lifecycle.runtime.ktx
    )


    // ============================================================
    // FIREBASE MESSAGING
    // ============================================================

    implementation(
        platform("com.google.firebase:firebase-bom:33.9.0")
    )

    implementation(
        "com.google.firebase:firebase-messaging"
    )


    // ============================================================
    // SPLASH SCREEN
    // ============================================================

    implementation(
        "androidx.core:core-splashscreen:1.0.1"
    )


    // ============================================================
    // MATERIAL ICONS
    // ============================================================

    implementation(
        "androidx.compose.material:material-icons-extended"
    )


    // ============================================================
    // VIEWMODEL + COMPOSE
    // ============================================================

    implementation(
        "androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4"
    )


    // ============================================================
    // RETROFIT
    // ============================================================

    implementation(
        "com.squareup.retrofit2:retrofit:2.11.0"
    )

    implementation(
        "com.squareup.retrofit2:converter-gson:2.11.0"
    )


    // ============================================================
    // NAVIGATION
    // ============================================================

    implementation(
        libs.androidx.navigation.compose
    )


    // ============================================================
    // UNIT TESTING
    // ============================================================

    testImplementation(
        libs.junit
    )


    // ============================================================
    // ANDROID TESTING
    // ============================================================

    androidTestImplementation(
        platform(
            libs.androidx.compose.bom
        )
    )

    androidTestImplementation(
        libs.androidx.compose.ui.test.junit4
    )

    androidTestImplementation(
        libs.androidx.espresso.core
    )

    androidTestImplementation(
        libs.androidx.junit
    )


    // ============================================================
    // DEBUG
    // ============================================================

    debugImplementation(
        libs.androidx.compose.ui.test.manifest
    )

    debugImplementation(
        libs.androidx.compose.ui.tooling
    )
}
