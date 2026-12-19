package wdl.buildlogic

import java.util.zip.ZipFile
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.kotlin.dsl.named

private const val CLASS_FILE_MAJOR_OFFSET = 44

fun Project.registerVerifyProductionJar(producingTask: String) {
    registerVerifyProductionJar(tasks.named<AbstractArchiveTask>(producingTask).flatMap { it.archiveFile })
}

fun Project.registerVerifyProductionJar(producedJar: Provider<RegularFile>) {
    val javaVersion = providers.gradleProperty("java_version").get().toInt()
    val minecraftVersion = providers.gradleProperty("minecraft_version").get()
    val licenseTexts = listOf(rootProject.file("LICENSE"), rootProject.file("GPL-3.0.txt"))
    val verifyProductionJar = tasks.register("verifyProductionJar") {
        group = "verification"
        description = "Fails if the production jar is missing, lacks a root license text, holds a class above " +
            "java_version, or if java_version is not the Java of minecraft_version."
        dependsOn(producedJar)
        inputs.property("java_version", javaVersion)
        inputs.property("minecraft_version", minecraftVersion)
        inputs.files(licenseTexts)
        // No outputs are declared, so the task runs in every build: the jar is not among its inputs, and an
        // output would let Gradle count the task up to date over a changed jar.
        doLast {
            val file = producedJar.get().asFile
            if (!file.exists()) {
                throw GradleException("Production jar missing: $file")
            }
            val failures = mutableListOf<String>()
            val bound = javaVersion + CLASS_FILE_MAJOR_OFFSET
            ZipFile(file).use { jar ->
                for (text in licenseTexts) {
                    val entry = jar.getEntry("META-INF/${text.name}")
                    if (entry == null) {
                        failures += "lacks META-INF/${text.name}"
                    } else if (!jar.getInputStream(entry).use { it.readBytes() }.contentEquals(text.readBytes())) {
                        failures += "META-INF/${text.name} differs from the root ${text.name}"
                    }
                }
                for (entry in jar.entries()) {
                    if (!entry.name.endsWith(".class")) continue
                    val header = jar.getInputStream(entry).use { it.readNBytes(8) }
                    if (header.size < 8) {
                        failures += "${entry.name} is too short to be a class file"
                        continue
                    }
                    val major = ((header[6].toInt() and 0xFF) shl 8) or (header[7].toInt() and 0xFF)
                    if (major > bound) {
                        failures += "${entry.name} is class-file major $major, above $bound"
                    }
                }
            }
            val minecraftJava = MINECRAFT_JAVA[minecraftVersion]
            if (minecraftJava == null) {
                failures += "MINECRAFT_JAVA has no Java entry for Minecraft $minecraftVersion"
            } else if (minecraftJava != javaVersion) {
                failures += "java_version is $javaVersion but Minecraft $minecraftVersion runs on Java $minecraftJava"
            }
            if (failures.isNotEmpty()) {
                throw GradleException("$file fails verifyProductionJar:\n" + failures.joinToString("\n") { "  $it" })
            }
        }
    }
    tasks.named("check") { dependsOn(verifyProductionJar) }

    tasks.register("printProductionJar") {
        inputs.files(producedJar)
        doLast { println(producedJar.get().asFile.absolutePath) }
    }
}
