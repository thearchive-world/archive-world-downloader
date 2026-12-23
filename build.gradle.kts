// Unimined brings an ASM older than the catalog's, and forge's remapJar and the jar scans in its script run on the one
// this classpath resolves, so the catalog's is declared here.
buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        classpath(libs.asm.commons)
    }
}

plugins {
    alias(libs.plugins.unimined) apply false
    alias(libs.plugins.spotless) apply false
    alias(libs.plugins.mod.publish.plugin) apply false
}
