// Top-level build file where you can add configuration options common to all sub-projects/modules.
// AGP 9 会把自带的 Kotlin（2.2.10）放进 buildscript classpath，而 NexioUI 需要能读 Kotlin 2.5 的类元数据，
// 所以这里用 buildscript 依赖把 KGP 顶到 2.5.0（Gradle 取最高版本），app 里再按无版本号方式应用。
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
