plugins {
    kotlin("jvm")
    application
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

kotlin { jvmToolchain(21) }

// Keep the desktop application and its process adapters out of Android's classpath.
val androidCore by configurations.creating { isCanBeResolved = false }
val coreJar by tasks.registering(Jar::class) {
    archiveClassifier.set("core")
    from(sourceSets.main.get().output)
    exclude("pocketmuse/harness/cli/**")
}
artifacts { add(androidCore.name, coreJar) }
application { mainClass.set("pocketmuse.harness.cli.MainKt") }
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
    standardInput = System.`in`
}
