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
    // Spotless is declared here (not in build-logic) and applied per-subproject: loaded from the
    // build-logic included build, its Eclipse JDT formatter fails intermittently
    // (InvocationTargetException) under the configuration cache + build cache + parallel execution,
    // while from the root buildscript classpath it is stable.
    alias(libs.plugins.spotless) apply false
    alias(libs.plugins.mod.publish.plugin) apply false
}
