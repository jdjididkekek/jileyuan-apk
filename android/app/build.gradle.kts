plugins {
    id("com.android.application")
}

// 默认服务器地址：构建时用 -PserverUrl=https://xxx 覆盖；App 首次启动也可手动填
val serverUrl = ((project.findProperty("serverUrl") as String?) ?: "").replace("\"", "")

android {
    namespace = "com.xiaofujia.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.xiaofujia.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 19
        versionName = "2.0.8"
        buildConfigField("String", "DEFAULT_SERVER", "\"$serverUrl\"")
    }

    signingConfigs {
        create("shared") {
            storeFile = file("keystore.p12")
            storePassword = "jly2026key"
            keyAlias = "jileyuan"
            keyPassword = "jly2026key"
            storeType = "PKCS12"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            signingConfig = signingConfigs.getByName("shared")
            isMinifyEnabled = false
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
