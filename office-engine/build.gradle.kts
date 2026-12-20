plugins { id("com.android.library") }

val abi = providers.gradleProperty("deskoneRuntimeAbi").orElse("arm64-v8a").get()
val engine = layout.buildDirectory.dir("engine/$abi")
val prepareEngine by tasks.registering(Exec::class) {
    inputs.file("prepare.py")
    inputs.file("reader.js")
    outputs.dir(engine)
    commandLine("python", "prepare.py", abi, engine.get().asFile)
}
android {
    namespace = "org.libreoffice.androidlib"
    compileSdk = 37
    buildFeatures { buildConfig = true }
    defaultConfig {
        minSdk = 26
        buildConfigField("String", "GIT_COMMIT", "\"26.04.7.0-1023-sarasa1\"")
        buildConfigField("boolean", "GOOGLE_PLAY_ENABLED", "false")
        buildConfigField("int", "MIN_WEBVIEW_VERSION", "92")
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    (sourceSets as org.gradle.api.NamedDomainObjectContainer<out com.android.build.api.dsl.AndroidSourceSet>).getByName("main").apply {
        val root = engine.get().asFile
        java.srcDir(root.resolve("java"))
        kotlin.srcDir(root.resolve("java"))
        res.srcDir(root.resolve("res"))
        assets.srcDir(root.resolve("assets"))
        jniLibs.srcDir(root.resolve("lib"))
    }
}
tasks.named("preBuild") { dependsOn(prepareEngine) }
dependencies {
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.13.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.1")
}
