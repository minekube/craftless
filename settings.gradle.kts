pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/")
        gradlePluginPortal()
        mavenCentral()
    }
}

// Fabric Loom 1.20 (required for Minecraft 26.4) runs the build on Java 25, while the
// Yarn/remap lanes keep compiling and running on their Java 21 toolchain. Resolve that
// toolchain from a JDK provider instead of requiring hand-installed JDKs on every machine.
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        maven("https://maven.fabricmc.net/")
        maven("https://libraries.minecraft.net/")
        mavenCentral()
    }
}

rootProject.name = "craftless"

include(
    "protocol",
    "driver-api",
    "driver-runtime",
    "driver-fabric-attach",
    "driver-fabric-discovery",
    "driver-fabric",
    "driver-fabric-official",
    "testkit",
    "daemon",
    "cli",
)
