# Third-party components

HookStudio's own source is MIT licensed; this does not replace dependency licenses.

| Distributed component | Version | Upstream | License |
| --- | --- | --- | --- |
| Kotlin standard library | 2.0.21 | https://github.com/JetBrains/kotlin | Apache License 2.0; see licenses/Apache-2.0.txt and licenses/kotlin-COPYRIGHT.txt |
| JetBrains Java annotations | 13.0 | https://github.com/JetBrains/java-annotations | Apache License 2.0; Copyright JetBrains s.r.o. |
| OpenJDK runtime | Java 17 (build recorded by CI) | https://adoptium.net/ | GPLv2 with the Classpath Exception and component-specific notices in the bundled runtime's legal/ directory |

The Gradle Wrapper is a build-time component under Apache License 2.0 and is not installed with the app. GitHub release archives are built with Eclipse Temurin 17; local builds may package another JDK 17 distribution, whose notices remain in its runtime image.

ADB and JADX are discovered external tools and are not redistributed in HookStudio archives. They retain their respective upstream licenses.

Windows release builds add an `activeCodePage=UTF-8` application manifest setting to the bundled `java.exe` using the open-source `scripts/windows-utf8.ps1` build script. No JVM code is changed. This is a modified launcher resource; upstream Authenticode signatures, if present, no longer validate after this resource change. The complete upstream OpenJDK source is available from https://github.com/adoptium/temurin17-binaries and https://github.com/openjdk/jdk17u.
