import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    // Kotlin 走 AGP 9 的内置支持；版本由根工程 buildscript 的 KGP 2.5.0 决定
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.smalljelly.jellyrotation"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.smalljelly.jellyrotation"
        // 33 = Android 13：SoftGlass / NexioUI 的渐进模糊依赖 RuntimeShader，从 13 才有。
        minSdk = 33
        targetSdk = 37
        versionCode = 200
        versionName = "2.0.0"
    }

    // 调试签名密钥放在工程目录里，方便打包和本地安装；不存在时回退到系统默认调试签名。
    // 正式发布请换成你自己的密钥（不要用这个）。
    val localDebugKeystore = rootProject.file("keystore/debug.jks")
    signingConfigs {
        getByName("debug") {
            if (localDebugKeystore.exists()) {
                storeFile = localDebugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            // 这样 assembleRelease 产出的包可以直接安装
            if (localDebugKeystore.exists()) {
                signingConfig = signingConfigs.getByName("debug")
            }
            optimization {
                enable = true
                // 刻意不设 packageScope。
                //
                // 上一版用 packageScope 把 androidx / kotlin 等包分开优化，出过事故：
                // 某个 Compose 相关的类（被混淆成 Lrb;）继承了 kotlin.collections.h，
                // 而 h 在「kotlin 作用域」里被裁成了包内可见，跨作用域继承直接抛
                // java.lang.IllegalAccessError: Class rb extended by class ... is inaccessible，
                // 一进 Activity 就闪退（1.1 的 release 包就是这么挂的）。
                // 不指定作用域 = 所有类放在一起优化，不会出现跨作用域的可见性问题。
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    // UI 全部跟随 NexioUI（含 SoftGlass 玻璃材质），与 batterydata 保持一致
    implementation(libs.nexioui)
    implementation(libs.softglass)
}









