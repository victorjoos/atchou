plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Push notifications need app/google-services.json from the Firebase console (not committed, see server/README.md).
// Without it the app builds and runs, it just never receives notifications.
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

android {
  namespace = "be.lasarriette.atchou"
  compileSdk { version = release(37) }
  defaultConfig {
    applicationId = "be.lasarriette.atchou"
    minSdk = 28
    targetSdk = 37
    versionCode = 15
    versionName = "1.14"
  }

  signingConfigs {
    System.getenv("ATCHOU_KEYSTORE")?.let { path ->
      create("release") {
        storeFile = file(path)
        storePassword = System.getenv("ATCHOU_KEYSTORE_PASSWORD")
        keyAlias = System.getenv("ATCHOU_KEY_ALIAS")
        keyPassword = System.getenv("ATCHOU_KEY_PASSWORD")
      }
    }
  }

  buildTypes {
    debug {
      applicationIdSuffix = ".debug"
    }
    release {
      signingConfigs.findByName("release")?.let { signingConfig = it }
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

gradle.taskGraph.whenReady {
  if (allTasks.any { it.name.contains("Release") } && System.getenv("ATCHOU_KEYSTORE") == null) {
    throw GradleException("Release builds must be signed: set ATCHOU_KEYSTORE, ATCHOU_KEYSTORE_PASSWORD, ATCHOU_KEY_ALIAS and ATCHOU_KEY_PASSWORD.")
  }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Networking and images
  implementation(libs.okhttp)
  implementation(libs.work.runtime.ktx)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)

  // Camera
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)

  // Drawing mode: sheet detection and perspective correction
  implementation(libs.play.services.mlkit.document.scanner)

  // Google Sign-In
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services.auth)
  implementation(libs.googleid)

  // Push notifications (FCM)
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.messaging)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
