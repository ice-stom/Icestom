import org.gradle.api.tasks.Sync

plugins {
    base
}

val staticSourceDir = layout.projectDirectory.dir("site")
val distDir = layout.buildDirectory.dir("dist")

val assembleDist = tasks.register<Sync>("assembleDist") {
    group = "build"
    description = "Copies static site files into build/dist."

    into(distDir)

    if (staticSourceDir.asFile.isDirectory) {
        from(staticSourceDir)
    } else {
        doFirst {
            logger.warn(
                "Static site directory not found at {}. build/dist will be empty.",
                staticSourceDir.asFile,
            )
        }
    }
}

tasks.named("assemble") {
    dependsOn(assembleDist)
}