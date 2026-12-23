// Unimined puts an ASM older than the catalog's on this classpath, and a subproject's script loads classes from here
// ahead of its own, so the Remapper constructor forge's checkReobf calls is missing unless the ASM is raised here.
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
