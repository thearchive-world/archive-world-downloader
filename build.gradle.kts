plugins {
    alias(libs.plugins.loom) apply false
    id("net.minecraftforge.gradle") version "7.0.41" apply false
    id("net.minecraftforge.renamer") version "1.2.0" apply false
    // Spotless is declared here (not in build-logic) and applied per-subproject: loaded from the
    // build-logic included build, its Eclipse JDT formatter fails intermittently
    // (InvocationTargetException) under the configuration cache + build cache + parallel execution,
    // while from the root buildscript classpath it is stable.
    alias(libs.plugins.spotless) apply false
    alias(libs.plugins.mod.publish.plugin) apply false
}
