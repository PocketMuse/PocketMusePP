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
application { mainClass.set("pocketmuse.harness.cli.MainKt") }
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
    standardInput = System.`in`
}
