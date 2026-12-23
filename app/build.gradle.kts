plugins {
  alias(libs.plugins.android.application)
}

android {
  namespace = "com.wdfotos.app"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.wdfotos.app"
    minSdk = 26
    targetSdk = 36
    versionCode = 10
    versionName = "0.7.1"

    ndk { abiFilters += "arm64-v8a" }
    resourceConfigurations += listOf("es", "en")
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
  }

  buildTypes {
    release {
      isCrunchPngs = true
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      val releaseKeystore = file(System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks")
      signingConfig = if (releaseKeystore.exists() && System.getenv("STORE_PASSWORD") != null) {
        signingConfigs.getByName("release")
      } else {
        signingConfigs.getByName("debug")
      }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }

  buildFeatures {
    buildConfig = false
  }

  lint {
    checkReleaseBuilds = false
  }

  // TDLib nativo solo arm64: la .so va comprimida en la APK y se
  // extrae al instalar (useLegacyPackaging), que es lo que más reduce
  // el tamaño de descarga frente a dejarla sin comprimir.
  packaging {
    jniLibs {
      useLegacyPackaging = true
    }
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

dependencies {
  // TDLib precompilado (libtdjni arm64-v8a + clases Java). Versión
  // fijada; el resto de ABIs del AAR quedan fuera por abiFilters.
  implementation("io.github.tdlib-android:core:0.1.6")
}
