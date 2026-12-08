// Root build script. Versions are pinned in gradle/libs.versions.toml.
// The Kotlin Gradle plugin version below must match the Kotlin version in
// gradle/libs.versions.toml (currently 2.3.21). The on-device Maven repo
// injected by Code On The Go, if any, is added by the IDE and not here.
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.21")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
}

tasks.register<Delete>("clean") {
    delete(rootProject.layout.buildDirectory)
}