import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// The keystore and its passwords live outside the repository: ~/.digit/keystore.properties by default,
// or the file named by DIGIT_KEYSTORE_PROPERTIES.
val keystoreProps = Properties().also { props ->
    val path = System.getenv("DIGIT_KEYSTORE_PROPERTIES") ?: "${System.getProperty("user.home")}/.digit/keystore.properties"
    val file = File(path)
    if (file.exists()) file.inputStream().use { props.load(it) }
}
val hasReleaseKey = keystoreProps.getProperty("storeFile")?.let { File(it).exists() } == true

android {
    namespace = "com.harnessmobile.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ai.digit.agent"
        // Android 11+: AccessibilityService.takeScreenshot and reliable gesture dispatch.
        minSdk = 30
        targetSdk = 35
        versionCode = 41
        versionName = "0.22.0"
        buildConfigField("String", "UPDATE_REPO", "\"theuslpszbr15/digitAI\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // IA no celular (MediaPipe) ships 25 MB per ABI: phones are arm64; the debug build also runs on the x86_64 emulator.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Release signing: see keystoreProps above. A release without the keystore is refused (see the check below),
    // so an APK signed with the public debug key can never be published by accident.
    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = File(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            ndk { abiFilters += listOf("x86_64") }
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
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
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // PRoot (the embedded Linux) is executed straight from the native library directory, so the libraries must be extracted.
        jniLibs.useLegacyPackaging = true
    }
}

// The React UI (../web) is built by Vite straight into src/main/assets/web.
val buildWeb by tasks.registering(Exec::class) {
    val webDir = rootProject.file("web")
    workingDir = webDir
    val npm = if (System.getProperty("os.name").lowercase().contains("windows")) "npm.cmd" else "npm"
    commandLine(npm, "run", "build")
    inputs.dir(webDir.resolve("src"))
    inputs.file(webDir.resolve("index.html"))
    inputs.file(webDir.resolve("package.json"))
    outputs.dir(file("src/main/assets/web"))
    onlyIf { !project.hasProperty("skipWeb") }
}
tasks.named("preBuild") { dependsOn(buildWeb) }

// Fail fast, before compiling anything, when a release artifact is requested without the private keystore.
gradle.taskGraph.whenReady {
    val releaseArtifact = allTasks.any { it.project == project && it.name in setOf("assembleRelease", "bundleRelease", "packageRelease") }
    if (releaseArtifact && !hasReleaseKey) {
        throw GradleException(
            "Release sem keystore: crie ~/.digit/keystore.properties (storeFile, storePassword, keyAlias, keyPassword) " +
                "ou aponte DIGIT_KEYSTORE_PROPERTIES para ele. Veja README › Assinatura. Builds de debug não são afetados.",
        )
    }
}

dependencies {
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // IA no celular: runs .task / .litertlm models (Gemma, Qwen…) on the phone, no internet.
    implementation("com.google.mediapipe:tasks-genai:0.10.35")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
