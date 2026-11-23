plugins {
    id("java")
    `maven-publish`
    id("com.gradleup.shadow") version("9.4.3")
}

group = "io.gitlab.icestom"
version = "0.0.25"

repositories {
    mavenCentral()
    mavenLocal()
}

dependencies {
    implementation("org.jetbrains:annotations:24.0.1")

    compileOnly("net.kyori:adventure-api:4.21.0")
    implementation("net.kyori:adventure-text-serializer-gson:4.21.0")

    implementation("io.github.openboatutils:Protocol:0.0.7")

    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-xml:2.21.2")
    implementation("com.fasterxml.woodstox:woodstox-core:6.5.0")
}

tasks.withType<JavaCompile> {
    options.release.set(21)
}

tasks.shadowJar {
    archiveClassifier.set("all")

    relocate("net.kyori", "io.gitlab.icestom.stomtrack.shadow.net.kyori")
    relocate("io.github.openboatutils", "io.gitlab.icestom.stomtrack.shadow.io.github.openboatutils")
    relocate("com.fasterxml", "io.gitlab.icestom.stomtrack.shadow.com.fasterxml")
    relocate("com.google.gson", "io.gitlab.icestom.stomtrack.shadow.com.google.gson")
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}