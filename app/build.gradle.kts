plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    ndkVersion = "27.1.12297006"
    namespace = "com.example.pocketmusepp"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.example.pocketmusepp"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/modelAssets").get().asFile)
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("generated/chatJni").get().asFile)
    androidResources { noCompress += listOf("mnn", "weight", "txt") }
}

val modelName = "Qwen3.5-0.8B-MNN"
val modelFiles = listOf("config.json", "llm_config.json", "llm.mnn", "llm.mnn.weight",
    "tokenizer.txt", "visual.mnn", "visual.mnn.weight")
val modelDirectory = rootProject.layout.projectDirectory.dir("assets/models/llm/$modelName")
val validateModel by tasks.registering {
    val required = modelFiles.map { modelDirectory.file(it).asFile }
    doLast {
        required.forEach { require(it.isFile) { "Missing model file: $it" } }
    }
}
val packageModel by tasks.registering(Sync::class) {
    dependsOn(validateModel)
    from(modelDirectory) { include(modelFiles) }
    into(layout.buildDirectory.dir("generated/modelAssets/models/$modelName"))
}

val nativePackage = rootProject.layout.projectDirectory.dir("external/to-mnn-rust/artifacts/native/aarch64-linux-android")
val cargoOutput = layout.buildDirectory.dir("cargo")
val compileChat by tasks.registering(Exec::class) {
    val host = System.getProperty("os.name").lowercase()
    val toolchain = when {
        host.startsWith("windows") -> "windows-x86_64"
        host.startsWith("mac") -> "darwin-x86_64"
        else -> "linux-x86_64"
    }
    val linker = "toolchains/llvm/prebuilt/$toolchain/bin/aarch64-linux-android29-clang" +
        if (host.startsWith("windows")) ".cmd" else ""
    environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER",
        androidComponents.sdkComponents.ndkDirectory.get().file(linker).asFile.absolutePath)
    environment("CARGO_TARGET_DIR", cargoOutput.get().asFile.absolutePath)
    environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
    workingDir("native")
    commandLine("cargo", "+1.100.1", "build", "--locked", "--release", "--target", "aarch64-linux-android")
    inputs.dir("native/src")
    inputs.files("native/Cargo.toml", "native/Cargo.lock")
    inputs.file(rootProject.file("external/to-mnn-rust/MNN_REVISION"))
    inputs.file(rootProject.file("external/to-mnn-rust/Cargo.toml"))
    inputs.dir(rootProject.file("external/to-mnn-rust/crates/llm"))
    inputs.dir(rootProject.file("external/to-mnn-rust/crates/mnn"))
    inputs.dir(rootProject.file("external/to-mnn-rust/crates/mnn-sys"))
    inputs.dir(rootProject.file("external/to-mnn-rust/native"))
    inputs.dir(nativePackage)
    outputs.file(cargoOutput.map { it.file("aarch64-linux-android/release/libpocketmuse.so") })
}
val packageChat by tasks.registering(Sync::class) {
    dependsOn(compileChat)
    from(compileChat.map { it.outputs.files })
    from(nativePackage) { include("libMNN.so", "libc++_shared.so") }
    into(layout.buildDirectory.dir("generated/chatJni/arm64-v8a"))
}
tasks.named("preBuild") { dependsOn(packageModel, packageChat) }

dependencies {
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.serialization)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.appauth)
    implementation(libs.androidx.browser)
    implementation("androidx.lifecycle:lifecycle-runtime-compose:${libs.versions.lifecycleRuntimeKtx.get()}")
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
