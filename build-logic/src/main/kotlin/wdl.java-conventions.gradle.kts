import org.gradle.api.plugins.quality.Checkstyle
import wdl.buildlogic.registerCheckLicenseHeader

// Spotless is applied per-subproject, not here: loaded from an included build its Eclipse JDT formatter fails
// intermittently under the configuration cache + build cache + parallel execution.
plugins {
    java
    checkstyle
}

group = providers.gradleProperty("mod_group").get()
version = "${providers.gradleProperty("mod_version").get()}+${providers.gradleProperty("minecraft_version").get()}"

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/")
    maven("https://maven.neoforged.net/releases")
}

// The JDK that COMPILES, normally the language target itself. A band overrides it through java_toolchain_version only
// where the target's own JDK cannot be used: javac 16 assigns local variable slots non-deterministically, so a band
// targeting 16 compiles on 17 and keeps its jar byte-reproducible. Where the two differ, --release pins the shipped
// code to the language target so a newer compiler does not move the artifact, and the tests compile for the toolchain
// they run on.
val javaTarget = providers.gradleProperty("java_version").get().toInt()
val javaToolchain = providers.gradleProperty("java_toolchain_version").orNull?.toInt() ?: javaTarget

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(javaToolchain)
        vendor = JvmVendorSpec.ADOPTIUM
    }
}

if (javaToolchain != javaTarget) {
    tasks.withType<JavaCompile>().configureEach { options.release.set(javaTarget) }
    tasks.named<JavaCompile>("compileTestJava") { options.release.set(javaToolchain) }
}

checkstyle {
    toolVersion = "14.5.0"
    configFile = rootProject.file("config/checkstyle/checkstyle.xml")
    maxWarnings = 0
}

// The pinned Checkstyle needs a newer Java than these toolchains. It reads source text rather than bytecode, so on
// them its tasks run on the Java that runs the build and the language level the sources compile at is unchanged.
if (javaToolchain < 21) {
    val checkstyleLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.current()
        vendor = JvmVendorSpec.ADOPTIUM
    }
    tasks.withType<Checkstyle>().configureEach {
        javaLauncher = checkstyleLauncher
    }
}

// PITest forks the suite rather than only reading class files, so its launcher has to be one the tests themselves can
// run on. On the Loom Java-8 bands that is the Java the build itself runs on, since the PITest release they pin is
// not Java 8 bytecode. A classic-MCP band cannot use that launcher: legacy FML reaches
// sun.reflect.ReflectionFactory.newFieldAccessor, which exists only on Java 8, so every test that bootstraps the
// vanilla registries dies on a newer JVM. Those bands therefore run PITest on their own Java-8 toolchain, against a
// Java-8 PITest release pinned in common/build.gradle.kts. mcp_mappings_version is the discriminator: only a
// classic-MCP band sets it. The pitest task is selected by name off JavaExec (its actual supertype), not by the
// PitestTask type, since the pitest plugin is never on build-logic's classpath.
val bandJavaVersion = providers.gradleProperty("java_version").get().toInt()
if (bandJavaVersion < 11) {
    val modernLauncher = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.current()
        vendor = JvmVendorSpec.ADOPTIUM
    }
    val pitestLauncher = if (providers.gradleProperty("mcp_mappings_version").isPresent) {
        javaToolchains.launcherFor {
            languageVersion = JavaLanguageVersion.of(bandJavaVersion)
            vendor = JvmVendorSpec.ADOPTIUM
        }
    } else {
        modernLauncher
    }
    tasks.withType<JavaExec>().matching { it.name == "pitest" }.configureEach {
        javaLauncher = pitestLauncher
    }
}

// The BOM coordinate lives in the version catalog (Dependabot currency); read via VersionCatalogsExtension since the
// libs accessor is absent in precompiled script plugins (gradle/gradle#15383).
val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    testImplementation(platform(libs.findLibrary("junit-bom").get()))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Gradle's default logs FAILED only, and it prints the "N skipped" summary line just for a task that fails, so
// an aborted assumption on a green run leaves no trace at all in the console or in CI.
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("skipped", "failed")
    }
}

// Javadoc is the one tool in this build that resolves a {@link}, {@linkplain}, @see or @throws target: Checkstyle
// reads one file at a time and resolves none, so a reference to a symbol the band lacks otherwise ships green.
// PRIVATE member level because doclint checks only what javadoc documents, and at the default -protected every private
// member and package-private type goes unchecked.
tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        memberLevel = JavadocMemberLevel.PRIVATE
        addBooleanOption("Xdoclint:reference", true)
    }
}

if (providers.gradleProperty("javadoc_gate").orNull.toBoolean()) {
    tasks.named("check") { dependsOn(tasks.named("javadoc")) }
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// Prints the resolved COMPILE-toolchain JDK (the JVM that emits bytecode), read from the toolchain rather
// than from a shell java on PATH, so the release reproducibility record names the JDK a third party must match.
tasks.register("printCompileJavaVersion") {
    val meta = javaToolchains.compilerFor(java.toolchain).map { it.metadata }
    doLast {
        val m = meta.get()
        println("${m.vendor} ${m.javaRuntimeVersion} (Java ${m.languageVersion.asInt()})")
    }
}

registerCheckLicenseHeader()
