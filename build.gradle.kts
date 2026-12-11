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

// When a project's clean ends, Spotless closes the class loaders all its tasks share, which fails a formatter running
// in another project (https://github.com/diffplug/spotless/issues/3067). Drop this block when Spotless has fixed that.
val cleanTasks = subprojects.map { "${it.path}:clean" }
subprojects {
    tasks.withType<com.diffplug.gradle.spotless.SpotlessTask>().configureEach { mustRunAfter(cleanTasks) }
}
