import java.util.Properties

// DeskOne 自有运行时：独立 agent-host + Ubuntu/Node，不再读取上游子模块的构建产物。
val runtimeOut = rootProject.file("runtime/out")
val runtimeAbi = providers.gradleProperty("deskoneRuntimeAbi").orElse("arm64-v8a")
// 正式签名材料只读仓库根目录的本机 keystore.properties（已忽略，不入库）；密钥库本身放在仓库外。
val releaseKeystoreProps = Properties().also { props ->
    val file = rootProject.file("keystore.properties")
    if (file.isFile) file.reader(Charsets.UTF_8).use { props.load(it) }
}

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val deskOneHostFiles = tasks.register<Sync>("deskOneHostFiles") {
    from(rootProject.file("runtime/agent-host/lib/agents")) {
        include(
            "hub.js", "browser-mcp.mjs", "acp-env.js", "deskone-acp.mjs",
            "channels.js", "api-keys.js", "commands.js", "gateway.js", "login.js",
            "subagent-settings.js", "subagent-messages.js", "agent-install.js", "agy-history.mjs", "mio-login.mjs", "mio-account.mjs", "mio-title.mjs",
        )
    }
    // 带 ACP 原生分叉/回退客户端能力的 vendored backend 覆盖层（不重建 rootfs，运行时只覆盖该文件）。
    from(rootProject.file("runtime/agent-host/lib/vendor/agent-backends/agent-backends.mjs")) {
        rename { "deskone-agent-backends.mjs" }
    }
    into(layout.buildDirectory.dir("generated/deskoneHost"))
}

val deviceTools by tasks.registering(Exec::class) {
    val target = layout.buildDirectory.dir("generated/deviceAssets/"+runtimeAbi.get())
    inputs.files(rootProject.files("runtime/device_tools.py","runtime/locks/devices.json","runtime/device_fd.c","runtime/desk-device.py"))
    outputs.dir(target)
    workingDir(rootProject.projectDir)
    commandLine("python", "runtime/device_tools.py", runtimeAbi.get(), target.get().asFile)
}

android {
    namespace = "com.mio"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.shuyunr.mio"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1-冰美式"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
        ndk {
            abiFilters += runtimeAbi.get()
        }
    }

    sourceSets {
        getByName("main") {
            val abi = runtimeAbi.get()
            assets.srcDir(layout.buildDirectory.dir("generated/deviceAssets/$abi").get().asFile)
            assets.srcDir(layout.buildDirectory.dir("generated/deskoneHost").get().asFile)
            assets.srcDir(layout.buildDirectory.dir("generated/officeAssets").get().asFile)
            assets.srcDir(File(runtimeOut, "$abi/assets"))
            jniLibs.srcDir(File(runtimeOut, "$abi/jniLibs"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += listOf(
                "**/libproot.so",
                "**/libproot-loader.so",
                "**/libtalloc.so",
                "**/libandroid-shmem.so",
                "**/libtawcroot.so",
            )
        }
    }

    signingConfigs {
        if (releaseKeystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(releaseKeystoreProps.getProperty("storeFile"))
                storePassword = releaseKeystoreProps.getProperty("storePassword")
                keyAlias = releaseKeystoreProps.getProperty("keyAlias")
                keyPassword = releaseKeystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // 正式包开启 R8 混淆裁剪与无用资源收缩；缺少本机签名材料时只产出未签名包，绝不写入密钥。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
}

dependencies {
    implementation("com.github.mik3y:usb-serial-for-android:3.9.0")
    implementation(project(":office-engine"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.compose.animation:animation:1.11.4")
    implementation("androidx.compose.foundation:foundation:1.11.4")
    implementation("androidx.compose.ui:ui:1.11.4")
    implementation("androidx.compose.ui:ui-tooling-preview:1.11.4")
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.window:window:1.5.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.eclipse.jgit:org.eclipse.jgit:5.13.3.202401111512-r")
    implementation("org.tukaani:xz:1.10")
    implementation("org.slf4j:slf4j-nop:1.7.36")
    // CommonMark Java（BSD-2-Clause）：成熟块/行内解析器，表格、删除线和任务列表用官方扩展。
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.24.0")
    implementation("org.commonmark:commonmark-ext-task-list-items:0.24.0")
    implementation("org.commonmark:commonmark-ext-autolink:0.24.0")
    // Termux terminal-emulator / terminal-view 本地源码库（GPLv3），为真实交互式终端提供模拟器、渲染与输入法桥接。
    implementation(project(":third_party:termux-terminal"))

    debugImplementation("androidx.compose.ui:ui-tooling:1.11.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // 仅 JVM 单测提供 XmlPullParser 实现；Android 运行时使用系统自带实现。
    testImplementation("net.sf.kxml:kxml2:2.3.0")
}

val officeWeb = rootProject.file("office-web")
val installOffice by tasks.registering(Exec::class) {
    workingDir(officeWeb)
    inputs.files(officeWeb.resolve("package.json"), officeWeb.resolve("package-lock.json"))
    outputs.file(officeWeb.resolve("node_modules/.package-lock.json"))
    val npm = if (System.getProperty("os.name").startsWith("Windows")) "npm.cmd" else "npm"
    commandLine(npm, "ci", "--ignore-scripts", "--no-audit", "--no-fund")
}
val buildOffice by tasks.registering(Exec::class) {
    dependsOn(installOffice)
    workingDir(officeWeb)
    inputs.files(officeWeb.resolve("package-lock.json"), officeWeb.resolve("index.html"), officeWeb.resolve("build.mjs"))
    outputs.dir(layout.buildDirectory.dir("generated/officeAssets"))
    commandLine("node", "build.mjs")
}
tasks.named("preBuild") { dependsOn(deskOneHostFiles, buildOffice, deviceTools) }
