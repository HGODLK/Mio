# DeskOne 正式版 R8 混淆与资源收缩的保留规则（proguard-android-optimize.txt 已含 Android 组件、Parcelable、枚举、注解等默认保留项）。

# JGit 内部按名称加载实现并读取运行时资源，整体保留，避免混淆后 Git 工作区能力失效。
-keep class org.eclipse.jgit.** { *; }
-dontwarn org.eclipse.jgit.**
-dontwarn org.slf4j.**

# 保留源文件名与行号（混淆后统一显示 SourceFile），崩溃堆栈可用 mapping.txt 做 retrace。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
