import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.sidvean.codevean"
  compileSdk { version = release(36) { minorApiLevel = 1 } }
  val enableAbiSplit = providers.gradleProperty("codevean.abiSplit").orNull
    .equals("true", ignoreCase = true)

  defaultConfig {
    applicationId = "com.sidvean.codevean"
    minSdk = 24
    targetSdk = 36
    if (!enableAbiSplit) {
      ndk {
        abiFilters += listOf("arm64-v8a", "armeabi-v7a")
      }
    }
    val propVersionCode = providers.gradleProperty("codeveanVersionCode").orNull?.toIntOrNull()
    val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    val isGitHubActions = System.getenv("GITHUB_ACTIONS").equals("true", ignoreCase = true)
    val ciMonotonicCode = (((System.currentTimeMillis() / 1000L) - 1735689600L) / 10L)
      .toInt()
      .coerceAtLeast(1000 + (ciRunNumber ?: 0))
    versionCode = propVersionCode ?: if (isGitHubActions || (ciRunNumber != null && ciRunNumber > 0)) {
      ciMonotonicCode
    } else {
      2
    }
    versionName = providers.gradleProperty("codeveanVersionName").orNull
      ?.takeIf { it.isNotBlank() }
      ?: if (ciRunNumber != null && ciRunNumber > 0) "1.1.$ciRunNumber" else "1.1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    val googleWebClientId = (System.getenv("GOOGLE_WEB_CLIENT_ID") ?: "")
      .replace("\\", "\\\\")
      .replace("\"", "\\\"")
    buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
    buildConfigField("String", "UPDATE_REPO", "\"sidvean/Codevean-new\"")
    fun resolveBackendEndpoint(
      gradleKeys: List<String>,
      envKeys: List<String>,
      fallback: String
    ): String {
      val fromProp = gradleKeys.firstNotNullOfOrNull { key ->
        providers.gradleProperty(key).orNull?.trim()?.takeIf { it.isNotEmpty() }
      }
      val fromEnv = envKeys.firstNotNullOfOrNull { key ->
        System.getenv(key)?.trim()?.takeIf { it.isNotEmpty() }
      }
      return (fromProp ?: fromEnv ?: fallback)
        .trimEnd('/')
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
    }

    val defaultCloudRunnerUrl = resolveBackendEndpoint(
      gradleKeys = listOf("codevean.cloudRunnerUrl", "DEFAULT_CLOUD_RUNNER_URL"),
      envKeys = listOf("DEFAULT_CLOUD_RUNNER_URL", "CODEVEAN_CLOUD_RUNNER_URL"),
      fallback = "https://runner.65-52-164-114.sslip.io"
    )
    val defaultSocialApiUrl = resolveBackendEndpoint(
      gradleKeys = listOf("codevean.socialApiUrl", "DEFAULT_SOCIAL_API_URL"),
      envKeys = listOf("DEFAULT_SOCIAL_API_URL", "CODEVEAN_SOCIAL_API_URL"),
      fallback = "https://social.65-52-164-114.sslip.io"
    )
    val defaultCopilotBridgeUrl = resolveBackendEndpoint(
      gradleKeys = listOf("codevean.copilotBridgeUrl", "DEFAULT_COPILOT_BRIDGE_URL"),
      envKeys = listOf("DEFAULT_COPILOT_BRIDGE_URL", "CODEVEAN_COPILOT_BRIDGE_URL"),
      fallback = "https://65-52-164-114.sslip.io"
    )

    buildConfigField(
      "String",
      "DEFAULT_CLOUD_RUNNER_URL",
      "\"$defaultCloudRunnerUrl\""
    )
    buildConfigField(
      "String",
      "DEFAULT_SOCIAL_API_URL",
      "\"$defaultSocialApiUrl\""
    )
    buildConfigField(
      "String",
      "DEFAULT_COPILOT_BRIDGE_URL",
      "\"$defaultCopilotBridgeUrl\""
    )
  }

  androidResources {
    noCompress += listOf("zip")
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  lint {
    abortOnError = true
    warningsAsErrors = false
    checkReleaseBuilds = false
    disable += setOf(
        "GradleDependency",
        "NewerVersionAvailable",
        "AndroidGradlePluginVersion",
        "OldTargetApi",
        "DefaultLocale",
        "ExifInterface",
        "InlinedApi",
        "NewApi",
        "SdCardPath",
        "RedundantLabel"
    )
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        it.maxHeapSize = "2g"
        it.forkEvery = 10
        it.systemProperty(
          "robolectric.dependency.repo.url",
          "https://maven-central.storage-download.googleapis.com/maven2"
        )
        it.systemProperty("robolectric.dependency.repo.id", "gcs-maven-central")
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }

  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }

  splits {
    abi {
      isEnable = enableAbiSplit
      reset()
      include("arm64-v8a", "armeabi-v7a")
      isUniversalApk = false
    }
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.browser)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.zxing.core)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  implementation(libs.firebase.auth)
  implementation(libs.firebase.messaging)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  coreLibraryDesugaring(libs.desugar.jdk.libs)
  implementation(libs.sora.editor)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.okhttp.sse)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.work.testing)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
