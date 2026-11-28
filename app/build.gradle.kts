plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.smalljelly.jellyrotation"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.smalljelly.jellyrotation"
        // 24 = Android 7.0。旋转设置的最低可用版本；不用再往下兼容。
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        // 调试签名密钥放在工程目录里，方便打包和本地安装。
        // 正式发布请换成你自己的密钥（不要用这个）。
        getByName("debug") {
            storeFile = rootProject.file("keystore/debug.jks")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // 这样 assembleRelease 产出的包可以直接安装
            signingConfig = signingConfigs.getByName("debug")
            optimization {
                enable = true
                // 必须包含本应用自己的包：只包 androidx/kotlin 会让「应用类」与
                // 「库类」分开优化，R8 可能把某个基类裁成私有，运行时抛
                // IllegalAccessError: Class kotlin.collections.x extended by class y is inaccessible。
                packageScope = setOf(
                    "com.smalljelly.**",
                    "androidx.**",
                    "kotlin.**",
                    "kotlinx.**",
                )
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // 只有一处 AndroidX 调用（icon 设置到磁贴）；其余全部是平台 API。
    implementation(libs.androidx.core.ktx)
}