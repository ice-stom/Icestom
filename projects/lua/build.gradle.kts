plugins {
    id("java")
    `maven-publish`
}

group = "io.gitlab.icestom"

repositories {
    mavenCentral()
    mavenLocal()
}

dependencies {
    implementation("org.slf4j:slf4j-api:2.0.17")

    implementation(libs.luau)

    implementation("org.jetbrains:annotations:24.0.1")

    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly(libs.bundles.luau.natives)
}

tasks.withType<JavaCompile> {
    options.release.set(25)
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}