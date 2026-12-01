plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "cl.portaalerta"
    compileSdk = 34

    defaultConfig {
        applicationId = "cl.portaalerta"
        minSdk = 26
        targetSdk = 34
        // En CI cada compilación sube el número, para que Android acepte instalarla encima de la anterior.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "1.2.$build"
        // Solo teléfonos (ARM de 64 y 32 bits): reduce el tamaño del APK.
        // -Pemulator agrega x86_64 para probar en el emulador de Android Studio (el APK final sigue siendo solo ARM).
        ndk { abiFilters += if (project.hasProperty("emulator")) listOf("x86_64", "arm64-v8a") else listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Llave de firma: el CI la recibe por secretos de GitHub (nunca en el repositorio, que es público).
    val keystorePath = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Sin secretos configurados se firma con la llave de depuración (instalable, pero sin firma fija).
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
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
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    lint {
        abortOnError = false
        textReport = true
        textOutput = layout.buildDirectory.file("reports/lint.txt").get().asFile
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    // Bloqueo de la app con huella, patrón o PIN del teléfono.
    implementation("androidx.biometric:biometric:1.1.0")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    // Lectura de códigos de barras y de texto 100 % en el teléfono (modelos incluidos en la app).
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    // Base de datos cifrada (SQLCipher) para clientes y recordatorios.
    implementation("net.zetetic:sqlcipher-android:4.6.1@aar")
    implementation("androidx.sqlite:sqlite:2.4.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")

    // Capturas reales de las pantallas con Robolectric + Roborazzi (se ejecutan solo con -Pscreens)
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.26.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-junit-rule:1.26.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Modo equipo (Firebase): el plugin solo se activa cuando existe el archivo de configuración.
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

// Las pruebas de capturas son lentas: solo corren cuando se pide con -Pscreens.
tasks.withType<Test>().configureEach {
    if (!project.hasProperty("screens")) exclude("**/screens/**")
}
