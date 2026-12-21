plugins {
    kotlin("jvm") version "2.1.0"
    kotlin("plugin.serialization") version "2.1.0"
    application
}

group = "com.nurikabe"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://frcmaven.wpi.edu/artifactory/release/")
}

val wpilibVersion = "2026.2.1"
val targetOs = (findProperty("targetOs") as String?) ?: when {
    System.getProperty("os.name").lowercase().contains("win") -> "windows"
    else -> "linux"
}

val skikoArtifact = if (targetOs == "windows") {
    "skiko-awt-runtime-windows-x64"
} else {
    "skiko-awt-runtime-linux-x64"
}
val wpilibClassifier = if (targetOs == "windows") "windowsx86-64" else "linuxx86-64"
val nativeExt = if (targetOs == "windows") "dll" else "so"

val nativeLibs by configurations.creating

dependencies {
    implementation("org.jetbrains.skiko:$skikoArtifact:0.156.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("org.jetbrains.kotlin:kotlin-compiler-embeddable:2.1.0")

    implementation("edu.wpi.first.ntcore:ntcore-java:$wpilibVersion")
    implementation("edu.wpi.first.wpinet:wpinet-java:$wpilibVersion")
    implementation("edu.wpi.first.wpiutil:wpiutil-java:$wpilibVersion")

    nativeLibs("edu.wpi.first.ntcore:ntcore-cpp:$wpilibVersion:$wpilibClassifier@zip")
    nativeLibs("edu.wpi.first.wpinet:wpinet-cpp:$wpilibVersion:$wpilibClassifier@zip")
    nativeLibs("edu.wpi.first.wpiutil:wpiutil-cpp:$wpilibVersion:$wpilibClassifier@zip")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
}

val extractNatives by tasks.registering(Sync::class) {
    from(nativeLibs.map { zipTree(it) }) {
        include("**/*.$nativeExt")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("natives"))
}

distributions {
    main {
        contents {
            from(extractNatives) {
                into("bin")
            }
        }
    }
}

tasks.named<JavaExec>("run") {
    dependsOn(extractNatives)
    val nativesDir = layout.buildDirectory.dir("natives").get().asFile.absolutePath
    jvmArgs("-Djava.library.path=$nativesDir")
}

application {
    mainClass.set("Shinigami.MainKt")
    applicationDefaultJvmArgs = listOf("-Djava.library.path=.")
}