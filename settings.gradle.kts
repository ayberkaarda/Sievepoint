pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // Only the clients of the schema registry are not in Maven Central.
        maven("https://packages.confluent.io/maven/") {
            content { includeGroupAndSubgroups("io.confluent") }
        }
    }
}

rootProject.name = "sievepoint"

include("domain", "engine", "generator", "schemas", "server")
