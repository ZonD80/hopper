import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.1.10"
    kotlin("plugin.serialization") version "2.1.10"
    kotlin("plugin.compose") version "2.1.10"
    id("org.jetbrains.compose") version "1.7.3"
    id("com.gradleup.shadow") version "8.3.6"
}

group = "com.aengix.hopper"
version = "3.1.1"

repositories {
    mavenCentral()
    google()
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.skiko:skiko-awt-runtime-windows-x64:0.8.18")
    implementation("org.jetbrains.skiko:skiko-awt-runtime-windows-arm64:0.8.18")
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.androidx.navigation:navigation-compose:2.8.0-alpha10")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")

    implementation("com.hierynomus:sshj:0.39.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    implementation("org.bouncycastle:bcutil-jdk18on:1.78.1")

    implementation("com.google.zxing:core:3.5.3")
    implementation("com.google.zxing:javase:3.5.3")
    implementation("com.github.sarxos:webcam-capture:0.3.12")

    implementation("org.json:json:20240303")
    implementation("net.java.dev.jna:jna:5.15.0")
    implementation("net.java.dev.jna:jna-platform:5.15.0")

    testImplementation("junit:junit:4.13.2")
}

kotlin {
    jvmToolchain(21)
}

tasks.shadowJar {
    archiveFileName.set("hopper.jar")
    mergeServiceFiles()
    manifest {
        attributes["Main-Class"] = "com.aengix.hopper.MainKt"
    }
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    exclude("**/*.dylib", "**/*.so")
    exclude("**/*macos*", "**/*linux*")
}

tasks.register<Exec>("packageWindowsInstaller") {
    group = "distribution"
    description = "Build dist/Hopper-Setup.exe for 64-bit x64 and ARM Windows."
    dependsOn(tasks.shadowJar)
    commandLine("bash", "windows/package.sh")
    workingDir(projectDir)
}

compose.desktop {
    application {
        mainClass = "com.aengix.hopper.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Hopper"
            packageVersion = "3.1.1"
            description = "Hopper SSH overlay VPN"
            vendor = "AENGIX"
            windows {
                menuGroup = "Hopper"
                upgradeUuid = "7c1a9e2b-4d55-4f0a-9b31-6e8c4a2d1f70"
            }
        }
    }
}
