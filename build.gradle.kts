plugins {
    // No loom/moddev apply-false here: this band is Forge-only and includes only :common (settings.gradle.kts), so
    // neither Fabric Loom nor NeoForge's ModDevGradle is ever applied by anything this root build configures. Spotless
    // is declared here (not in build-logic) and applied per-subproject: loaded from the build-logic included build, its
    // Eclipse JDT formatter fails intermittently (InvocationTargetException) under the configuration cache + build
    // cache + parallel execution, while from the root buildscript classpath it is stable.
    alias(libs.plugins.spotless) apply false
}
