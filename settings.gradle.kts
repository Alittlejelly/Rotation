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

// NexioUI 以源码方式引入（third_party/NexioUI = 上游 tag 0.1.5 的源码 + 一处本地补充）。
// 最早走源码是因为浮层下拉需要 anchorOffsetX/Y 把「收起态内容」和锚点胶囊对齐到 0，
// 而 0.1.1 的 aar 里没有这两个参数；0.1.3 起上游把整套下拉重写并吸收了这项能力
// （现在是 OptionDropdownMenu），那一批补丁已经不需要了。
// 现在只剩 CollapsibleTopAppBar 多了一个 `largeTitleTopOffset` 参数（默认 0，等同上游），
// 用来把大标题往状态栏方向收一点。升级上游时把这个参数补回去即可。
includeBuild("third_party/NexioUI") {
    dependencySubstitution {
        substitute(module("com.github.HaoZai000.NexioUI:nexioui")).using(project(":nexioui"))
    }
}
