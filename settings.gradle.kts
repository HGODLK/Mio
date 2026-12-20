pluginManagement {
    // 本地库模块 :third_party:termux-terminal 使用 Android Library 插件，版本与工程 AGP 对齐。
    plugins {
        id("com.android.library") version "9.2.1"
    }
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroup("com.github.mik3y") } }
    }
}

rootProject.name = "DeskOneAndroid"
include(":app", ":office-engine")
// Termux 终端模拟器/渲染器 vendored 本地库（GPLv3，见 third_party/termux-terminal/LICENSE.md）。
include(":third_party:termux-terminal")
