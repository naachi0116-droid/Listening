plugins {
    id("com.android.application")
}
android {
    namespace = "com.naachi.eigolog"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.naachi.eigolog"
        minSdk = 29
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = (System.getenv("BUILD_NO") ?: "1").toInt()
        versionName = "0." + (System.getenv("BUILD_NO") ?: "1")
    }
    // 個人用アプリの署名鍵（更新のたびに入れ直さなくて済むよう、毎回同じ鍵で署名する）
    signingConfigs {
        create("rel") {
            storeFile = file("../eigo.jks")
            storePassword = "eigodrive123"
            keyAlias = "eigo"
            keyPassword = "eigodrive123"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("rel")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.2.0")
}
