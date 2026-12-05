pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NexioUI / SoftGlass 由 JitPack 分发（和 batterydata 一致）
        maven("https://jitpack.io")
    }
}

rootProject.name = "JellyRotation"
include(":app")

// NexioUI 以源码方式引入（third_party/NexioUI = 上游 tag 0.1.1 + 本地补丁）。
// 走组合构建而不是 JitPack 的 aar，是因为浮层下拉需要 anchorOffsetX/Y 把
// 「收起态内容」和锚点胶囊对齐到 0 —— 0.1.1 的 aar 里没有这两个参数，
// 不传就会出现 7/5dp 的偏移，展开/收起时看起来像“两个锚点文字”。
includeBuild("third_party/NexioUI") {
    dependencySubstitution {
        substitute(module("com.github.HaoZai000.NexioUI:nexioui")).using(project(":nexioui"))
    }
}
