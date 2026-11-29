import java.security.MessageDigest

plugins {
    kotlin("jvm") version "2.0.21"
    application
}

group = "dev.hookstudio"
val hookStudioVersion = file("VERSION").readText().trim()
require(hookStudioVersion.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+"))) { "VERSION must be major.minor.patch" }
version = hookStudioVersion

application {
    mainClass.set("dev.hookstudio.MainKt")
    applicationDefaultJvmArgs = listOf("-Dapple.awt.application.appearance=system")
}

val isMacHost = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
val nativeAppearanceDirectory = layout.buildDirectory.dir("generated/native-appearance")
val nativeJdk = javaToolchains.compilerFor {
    languageVersion.set(JavaLanguageVersion.of(17))
}
val compileMacAppearance = tasks.register<Exec>("compileMacAppearance") {
    onlyIf { isMacHost }
    val source = layout.projectDirectory.file("src/main/native/macos/WindowAppearance.m")
    val library = nativeAppearanceDirectory.map { it.file("native/macos/libhookstudio-appearance.dylib") }
    inputs.file(source)
    outputs.file(library)
    doFirst {
        val include = nativeJdk.get().metadata.installationPath.dir("include").asFile
        val output = library.get().asFile
        output.parentFile.mkdirs()
        commandLine(
            "xcrun", "clang", "-dynamiclib", "-fobjc-arc", "-fblocks",
            "-arch", "arm64", "-arch", "x86_64", "-mmacosx-version-min=11.0",
            "-framework", "AppKit", "-I${include.absolutePath}", "-I${include.resolve("darwin").absolutePath}",
            source.asFile.absolutePath, "-o", output.absolutePath
        )
    }
}

tasks.processResources {
    if (isMacHost) {
        dependsOn(compileMacAppearance)
        from(nativeAppearanceDirectory)
    }
    filesMatching("version.txt") {
        expand(mapOf("version" to hookStudioVersion))
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(kotlin("stdlib"))
    testImplementation(kotlin("test-junit"))
}

tasks.jar {
    manifest {
        attributes["Main-Class"] = application.mainClass.get()
    }
}

// Native launchers include a private Java runtime; ADB/JADX remain external tools.
val hostOs = System.getProperty("os.name").lowercase()
val desktopOs = when {
    hostOs.startsWith("mac") -> "macos"
    hostOs.startsWith("windows") -> "windows"
    hostOs.startsWith("linux") -> "linux"
    else -> error("Unsupported desktop OS: $hostOs")
}
val desktopArch = when (val arch = System.getProperty("os.arch").lowercase()) {
    "aarch64", "arm64" -> "arm64"
    "amd64", "x86_64" -> "x64"
    else -> error("Unsupported desktop architecture: $arch")
}
val desktopDirectory = layout.buildDirectory.dir("desktop")
val desktopImage = desktopDirectory.map { it.dir(if (isMacHost) "HookStudio.app" else "HookStudio") }
val releaseDirectory = layout.buildDirectory.dir("releases")
val releaseName = "HookStudio-$hookStudioVersion-$desktopOs-$desktopArch"
val desktopIcon = if (isMacHost) desktopDirectory.map { it.file("HookStudio.icns") }
    else layout.projectDirectory.file("src/main/resources/hookstudio-icon.${if (desktopOs == "windows") "ico" else "png"}").let { providers.provider { it } }

val prepareMacIcon = tasks.register<Exec>("prepareMacIcon") {
    onlyIf { isMacHost }
    inputs.file("src/main/resources/hookstudio-icon.png")
    inputs.file("scripts/macos-icon.sh")
    outputs.file(desktopDirectory.map { it.file("HookStudio.icns") })
    commandLine("/bin/sh", "scripts/macos-icon.sh", desktopDirectory.get().asFile.absolutePath)
}

tasks.register<Exec>("packageDesktop") {
    group = "distribution"
    description = "Build a native application image with a bundled Java 17 runtime."
    dependsOn("installDist")
    if (isMacHost) dependsOn(prepareMacIcon)
    inputs.dir(layout.buildDirectory.dir("install/HookStudio/lib"))
    inputs.file(desktopIcon)
    inputs.file("LICENSE")
    inputs.file("THIRD_PARTY_NOTICES.md")
    inputs.dir("licenses")
    inputs.property("version", hookStudioVersion)
    inputs.property("packageFormatVersion", 3)
    if (desktopOs == "windows") inputs.file("scripts/windows-utf8.ps1")
    outputs.dir(desktopImage)
    doFirst {
        val image = desktopImage.get().asFile
        delete(image)
        desktopDirectory.get().asFile.mkdirs()
        val jpackage = nativeJdk.get().metadata.installationPath.file("bin/jpackage${if (desktopOs == "windows") ".exe" else ""}").asFile
        check(jpackage.isFile) { "JDK 17 with jpackage is required: $jpackage" }
        commandLine(
            jpackage.absolutePath, "--type", "app-image", "--name", "HookStudio",
            "--app-version", hookStudioVersion, "--vendor", "HookStudio contributors",
            "--description", "Android APK analysis and LSPosed development workbench",
            "--input", layout.buildDirectory.dir("install/HookStudio/lib").get().asFile.absolutePath,
            "--main-jar", tasks.named<Jar>("jar").get().archiveFileName.get(),
            "--main-class", "dev.hookstudio.MainKt", "--icon", desktopIcon.get().asFile.absolutePath,
            "--dest", desktopDirectory.get().asFile.absolutePath,
            "--jlink-options", "--strip-debug --no-man-pages --no-header-files",
            "--java-options", "-Dfile.encoding=UTF-8",
            "--java-options", "-Dapple.awt.application.name=HookStudio",
            "--java-options", "-Dapple.awt.application.appearance=system"
        )
    }
    doLast {
        if (desktopOs == "windows") {
            val patch = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                "-File", file("scripts/windows-utf8.ps1").absolutePath, "-Image", desktopImage.get().asFile.absolutePath)
                .redirectErrorStream(true).start()
            val diagnostics = patch.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            logger.lifecycle(diagnostics)
            check(patch.waitFor() == 0) { "Failed to enable Windows UTF-8 launchers: $diagnostics" }
        }
        copy {
            from("LICENSE", "THIRD_PARTY_NOTICES.md")
            from("licenses") { into("licenses") }
            into(desktopImage.get().dir(if (isMacHost) "Contents/Resources/licenses/HookStudio" else "licenses/HookStudio"))
        }
    }
}

val nativeArchive = when (desktopOs) {
    "macos" -> tasks.register<Exec>("nativeArchive") {
        dependsOn("packageDesktop")
        inputs.dir(desktopImage)
        val archive = releaseDirectory.map { it.file("$releaseName.zip") }
        outputs.file(archive)
        doFirst {
            releaseDirectory.get().asFile.mkdirs()
            delete(archive)
            commandLine("/usr/bin/ditto", "-c", "-k", "--sequesterRsrc", "--keepParent",
                desktopImage.get().asFile.absolutePath, archive.get().asFile.absolutePath)
        }
    }
    "windows" -> tasks.register<Zip>("nativeArchive") {
        dependsOn("packageDesktop")
        from(desktopImage) { into("HookStudio") }
        destinationDirectory.set(releaseDirectory)
        archiveFileName.set("$releaseName.zip")
    }
    else -> tasks.register<Exec>("nativeArchive") {
        dependsOn("packageDesktop")
        inputs.dir(desktopImage)
        val archive = releaseDirectory.map { it.file("$releaseName.tar.gz") }
        outputs.file(archive)
        doFirst {
            releaseDirectory.get().asFile.mkdirs()
            delete(archive)
            // Native tar preserves runtime symlinks and all executable mode bits.
            commandLine("tar", "-czf", archive.get().asFile.absolutePath,
                "-C", desktopDirectory.get().asFile.absolutePath, "HookStudio")
        }
    }
}

tasks.register("archiveDesktop") {
    group = "distribution"
    description = "Archive this host's native application and write a SHA-256 checksum."
    dependsOn(nativeArchive)
    doLast {
        val extension = if (desktopOs == "linux") "tar.gz" else "zip"
        val archive = releaseDirectory.get().file("$releaseName.$extension").asFile
        val digest = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        archive.resolveSibling("${archive.name}.sha256").writeText("$hash  ${archive.name}\n")
        println("Release archive: $archive")
    }
}

tasks.test {
    // CI uses a virtual display on Linux; standard unit tests also work headlessly.
    testLogging { events("failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
