# DeskOne 实验版默认不开启混淆；保留规则文件以兼容后续发布构建。
-keep class org.eclipse.jgit.** { *; }
-dontwarn org.slf4j.**