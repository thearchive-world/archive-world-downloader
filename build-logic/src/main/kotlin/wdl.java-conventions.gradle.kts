import com.diffplug.gradle.spotless.SpotlessTask
import org.gradle.api.plugins.quality.Checkstyle
import wdl.buildlogic.registerCheckLicenseHeader

plugins {
    java
    checkstyle
    id("com.diffplug.spotless")
}

group = providers.gradleProperty("mod_group").get()
version = "${providers.gradleProperty("mod_version").get()}+${providers.gradleProperty("minecraft_version").get()}"

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net/")
    maven("https://maven.neoforged.net/releases")
}

// Every compile runs on java_build_version's Java rather than the toolchain's, so one JDK compiles all of the mod's
// classes on every band. --release is java_version only as a convention, so a task that sets its own release keeps it.
val javaTarget = providers.gradleProperty("java_version").get().toInt()
val javaToolchain = providers.gradleProperty("java_toolchain_version").orNull?.toInt() ?: javaTarget
val javaBuildMajor = providers.gradleProperty("java_build_version").get().takeWhile { it.isDigit() }.toInt()

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(javaToolchain)
        vendor = JvmVendorSpec.ADOPTIUM
    }
}

val buildCompiler = javaToolchains.compilerFor {
    languageVersion = JavaLanguageVersion.of(javaBuildMajor)
    vendor = JvmVendorSpec.ADOPTIUM
}

tasks.withType<JavaCompile>().configureEach {
    javaCompiler = buildCompiler
    options.release.convention(javaTarget)
    if (javaTarget == 8) options.compilerArgs.add("-Xlint:-options")
}
tasks.named<JavaCompile>("compileTestJava") { options.release.set(javaToolchain) }

checkstyle {
    toolVersion = "14.5.0"
    configFile = rootProject.file("config/checkstyle/checkstyle.xml")
    maxWarnings = 0
}

val buildJvmLauncher = javaToolchains.launcherFor {
    languageVersion = JavaLanguageVersion.current()
    vendor = JvmVendorSpec.ADOPTIUM
}

// The pinned Checkstyle needs a newer Java than these toolchains. It reads source text rather than bytecode, so on
// them its tasks run on the Java that runs the build and the language level the sources compile at is unchanged.
if (javaToolchain < 21) {
    tasks.withType<Checkstyle>().configureEach {
        javaLauncher = buildJvmLauncher
    }
}

// PITest forks the suite rather than only reading class files, so its launcher has to be one the tests themselves can
// run on. From Minecraft 1.13 on that is the Java the build itself runs on, since the PITest release those bands pin
// is not Java 8 bytecode. A band below 1.13 cannot use that launcher: its Forge, legacy FML, reaches
// sun.reflect.ReflectionFactory.newFieldAccessor, which exists only on Java 8, so every test that bootstraps the
// vanilla registries dies on a newer JVM. Those bands therefore run PITest on their own Java-8 toolchain, against a
// Java-8 PITest release pinned in common/build.gradle.kts. The pitest task is selected by name off JavaExec (its actual
// supertype), not by the PitestTask type, since the pitest plugin is never on build-logic's classpath.
val bandJavaVersion = providers.gradleProperty("java_version").get().toInt()
if (bandJavaVersion < 11) {
    val pitestLauncher = if (providers.gradleProperty("minecraft_version").get().split('.')[1].toInt() < 13) {
        javaToolchains.launcherFor {
            languageVersion = JavaLanguageVersion.of(bandJavaVersion)
            vendor = JvmVendorSpec.ADOPTIUM
        }
    } else {
        buildJvmLauncher
    }
    tasks.withType<JavaExec>().matching { it.name == "pitest" }.configureEach {
        javaLauncher = pitestLauncher
    }
}

spotless {
    java {
        target("src/**/*.java")
        eclipse("4.40").configFile(rootProject.file("config/spotless/eclipse-formatter.prefs"))
        trimTrailingWhitespace()
        endWithNewline()
    }
}

// When a project's clean ends, Spotless closes the class loaders all its tasks share, which fails a formatter running
// in another project (https://github.com/diffplug/spotless/issues/3067). Drop this block when Spotless has fixed that.
val cleanTasks = rootProject.subprojects.map { "${it.path}:clean" }
tasks.withType<SpotlessTask>().configureEach { mustRunAfter(cleanTasks) }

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
// The html and syntax groups are the build's one check for an unclosed or unknown HTML tag and an unknown Javadoc tag,
// and they read main sources alone: Checkstyle reports none of the three in any source set.
// PRIVATE member level because doclint checks only what javadoc documents, and at the default -protected every private
// member and package-private type goes unchecked.
tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).apply {
        memberLevel = JavadocMemberLevel.PRIVATE
        addBooleanOption("Xdoclint:reference,html,syntax", true)
    }
}

if (providers.gradleProperty("javadoc_gate").orNull.toBoolean()) {
    tasks.named("check") { dependsOn(tasks.named("javadoc")) }
}

// Prints the compile tasks' own compiler rather than a java on PATH, so the release reproducibility record names the
// JDK a third party must match.
tasks.register("printCompileJavaVersion") {
    val meta = buildCompiler.map { it.metadata }
    doLast {
        val m = meta.get()
        println("${m.vendor} ${m.javaRuntimeVersion} (Java ${m.languageVersion.asInt()})")
    }
}

// Captured into a val for configuration-cache compatibility (no Project access inside the task action).
tasks.register("printVersion") {
    val projectVersion = version.toString()
    doLast { println("PROJECT_VERSION=$projectVersion") }
}

registerCheckLicenseHeader()
