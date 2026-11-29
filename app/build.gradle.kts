plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "cn.hy.clipbridge"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "cn.hy.clipbridge"
        minSdk = 31
        targetSdk = 37
        versionCode = 2
        versionName = "1.1.0"
    }

    buildTypes {
        release {
            // 没有正式 keystore 时用 debug 签名，产物可直接安装
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // COUI-Kit：ColorOS 风格 Compose 组件（权限引导列表、输入弹窗等）
    implementation("io.github.itoseo:coui:0.0.1-alpha20")
    implementation("androidx.activity:activity-compose:1.13.0")
}
