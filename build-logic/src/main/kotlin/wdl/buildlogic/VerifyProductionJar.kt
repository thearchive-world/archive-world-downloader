package wdl.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.kotlin.dsl.named

fun Project.registerVerifyProductionJar(producingTask: String) {
    registerVerifyProductionJar(tasks.named<AbstractArchiveTask>(producingTask).flatMap { it.archiveFile })
}

// A producing task can be marked up-to-date while its jar is missing, under the configuration-cache + build-cache
// instability. The registered task has no outputs, so it always runs and never goes falsely up-to-date itself; it
// turns that silent miss into a failed build.
fun Project.registerVerifyProductionJar(producedJar: Provider<RegularFile>) {
    val verifyProductionJar = tasks.register("verifyProductionJar") {
        group = "verification"
        description = "Fails the build if the production jar is missing."
        dependsOn(producedJar)
        doLast {
            val file = producedJar.get().asFile
            if (!file.exists()) {
                throw GradleException("Production jar missing: $file. The task that writes it was skipped as stale; "
                    + "re-run with --rerun-tasks or ./gradlew clean build.")
            }
        }
    }
    tasks.named("build") { dependsOn(verifyProductionJar) }

    tasks.register("printProductionJar") {
        inputs.files(producedJar)
        doLast { println(producedJar.get().asFile.absolutePath) }
    }
}
