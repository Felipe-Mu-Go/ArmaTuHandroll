plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services") apply false
}

val standaloneTransferTest = providers.gradleProperty("armaStandaloneTransferTest").orNull == "true"
val transferTestFirebase = providers.gradleProperty("armaTransferTestFirebase").orNull == "true"
val transferTestEndpoint = providers.gradleProperty("armaTestAppsScriptUrl").orElse("").get()
require(transferTestEndpoint.isEmpty() ||
    Regex("https://script\\.google\\.com/macros/s/[A-Za-z0-9_-]+/exec").matches(transferTestEndpoint)) {
    "armaTestAppsScriptUrl debe ser la URL /exec de una implementación de Apps Script"
}
require(!standaloneTransferTest || transferTestEndpoint.isNotEmpty()) {
    "La app de prueba independiente requiere armaTestAppsScriptUrl"
}
require(!transferTestFirebase || standaloneTransferTest) {
    "armaTransferTestFirebase requiere armaStandaloneTransferTest"
}

if (standaloneTransferTest) {
    layout.buildDirectory.set(layout.projectDirectory.dir("build/standalone-transfer"))
}
if (!standaloneTransferTest || transferTestFirebase) {
    apply(plugin = "com.google.gms.google-services")
}

val offlineMenu = providers.fileContents(rootProject.layout.projectDirectory.file("apps-script/Code.gs"))
    .asText.get().substringAfter("var DEFAULT_MENU_ = ").substringBefore("};").plus("}")
    .replace("\n", "").replace("\r", "").replace("\\", "\\\\").replace("\"", "\\\"")

android {
    namespace = "com.armatuhandroll"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.armatuhandroll"
        minSdk = 24
        targetSdk = 34
        buildConfigField("String", "OFFLINE_MENU", "\"$offlineMenu\"")
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "APPS_SCRIPT_OVERRIDE", "\"\"")
        buildConfigField("boolean", "FIREBASE_PUSH_ENABLED", "true")
        manifestPlaceholders["launcherLabel"] = "@string/app_name"
        manifestPlaceholders["paymentReturnScheme"] = "armatuhandroll"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "APPS_SCRIPT_OVERRIDE", "\"$transferTestEndpoint\"")
            if (standaloneTransferTest) {
                applicationIdSuffix = ".transferpruebas"
                manifestPlaceholders["launcherLabel"] = "Arma Tu Handroll Pruebas"
                manifestPlaceholders["paymentReturnScheme"] = "armatuhandroll-transferpruebas"
                buildConfigField("boolean", "FIREBASE_PUSH_ENABLED", transferTestFirebase.toString())
            }
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

androidComponents {
    if (standaloneTransferTest) {
        beforeVariants(selector().withBuildType("release")) { it.enable = false }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.ui:ui-text-google-fonts")
    implementation("com.google.android.gms:play-services-base:18.5.0")

    implementation(
        platform("com.google.firebase:firebase-bom:34.4.0")
    )

    implementation(
        "com.google.firebase:firebase-messaging"
    )

    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
