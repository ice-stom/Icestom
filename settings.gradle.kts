rootProject.name = "IceStom"

val subprojects = listOf(
    "icestom",
    "stomtrack",
    "linefold",
    "protocol",
    "tracklua",
    "lua",
    "site",
    "polar"
)

subprojects.forEach { name ->
    include(":$name")
    project(":$name").projectDir = file("projects/$name")
}