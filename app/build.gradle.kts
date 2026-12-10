import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.ksp)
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
        debug {
            buildConfigField("boolean", "IMAGE_OPENCL", providers.gradleProperty("imageOpenCL").isPresent.toString())
            if (providers.gradleProperty("isolatedInstallTest").isPresent) {
                applicationIdSuffix = ".installcheck"
            }
        }
        release {
            buildConfigField("boolean", "IMAGE_OPENCL", "false")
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
        buildConfig = true
    }
    testOptions.unitTests.isIncludeAndroidResources = true
    sourceSets["test"].resources.srcDir("schemas")
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/modelAssets").get().asFile)
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("generated/chatJni").get().asFile)
    androidResources { noCompress += listOf("mnn", "weight", "txt", "safetensors") }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/converterAssets").get().asFile)
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

val lcm = rootProject.file("assets/models/image/lcm-lora-sd15.safetensors")
val taesd = rootProject.file("assets/models/image/taesd")
val dreamShaper = rootProject.file("assets/models/image/dream-shaper8-lcm-hqq20")
val dreamShaperHashes = Properties().apply {
    file("src/main/assets/dreamshaper8.properties").inputStream().use { load(it) }
}.let { hashes -> hashes.stringPropertyNames().associateWith { hashes.getProperty(it) } }
val tokenizer = rootProject.file("external/to-mnn-rust/crates/runtime/assets/tokenizer")
val validateConversionAssets by tasks.registering {
    val expected = mapOf(
        taesd.resolve("taesd_decoder.mnn") to "c333bf272a3b8f5a3434e8ce69eba4683c8d9419f637d0ac11d06cb45b13a0f7",
        taesd.resolve("taesd_encoder.mnn") to "67e4933420095bda0d2ac4a1badde5833b834745e500436774a4a23b5d89f317",
        tokenizer.resolve("tokenizer.json") to "21fb49ddbc00a46f271df4c77825afc05eb39a82e74a5bbcb3edd77ed3d420af",
        lcm to "8f90d840e075ff588a58e22c6586e2ae9a6f7922996ee6649a7f01072333afe4",
        file("src/main/assets/sd15/graph.bin") to "4fdbf2fb1897534c444b292f30712c69b146d52f0ad6300de845e7833789e8e7",
        file("src/main/assets/sd15/manifest.json") to "feaa91cc80906e54cbc46511a31e0e8984e34585bfd2e2366af6d7fbc7c1fbe5"
    )
    val files = expected + dreamShaperHashes.mapKeys { dreamShaper.resolve(it.key) }
    inputs.files(files.keys)
    inputs.property("assetHashes", files.values.toList())
    val stamp = layout.buildDirectory.file("validated/sd15.sha256")
    outputs.file(stamp)
    doLast {
        files.forEach { (source, sha) ->
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                val block = ByteArray(128 * 1024)
                while (true) {
                    val count = input.read(block)
                    if (count < 0) break
                    digest.update(block, 0, count)
                }
            }
            require(digest.digest().joinToString("") { "%02x".format(it) } == sha) {
                "Unexpected SHA-256 for $source"
            }
        }
        stamp.get().asFile.writeText(files.values.joinToString("\n"))
    }
}
val packageConverter by tasks.registering(Sync::class) {
    dependsOn(validateConversionAssets)
    from(lcm)
    from(dreamShaper) {
        include(dreamShaperHashes.keys)
        into("dreamshaper8")
    }
    from(taesd) { include("taesd_encoder.mnn", "taesd_decoder.mnn") }
    from(tokenizer.resolve("LICENSE")) { rename { "CLIP-LICENSE" } }
    into(layout.buildDirectory.dir("generated/converterAssets/sd15"))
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
    dependsOn(validateConversionAssets)
    inputs.dir("native/src")
    inputs.dir(rootProject.file("external/to-mnn-rust/crates/runtime"))
    inputs.files(taesd.resolve("taesd_encoder.mnn"), taesd.resolve("taesd_decoder.mnn"))
    inputs.files("native/Cargo.toml", "native/Cargo.lock")
    inputs.file(rootProject.file("external/to-mnn-rust/MNN_REVISION"))
    inputs.file(rootProject.file("external/to-mnn-rust/Cargo.toml"))
    inputs.dir(rootProject.file("external/to-mnn-rust/crates/llm"))
    inputs.dir(rootProject.file("external/to-mnn-rust/crates/converter"))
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
tasks.named("preBuild") { dependsOn(packageModel, packageChat, packageConverter) }

dependencies {
    implementation(project(path = ":harness", configuration = "androidCore"))
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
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
