plugins {
    `java-library`
    `maven-publish`
}

dependencies {
    api(project(":common"))
    api("net.kyori:adventure-text-minimessage:5.2.0")

    compileOnly("net.minestom:minestom:26_3-20261205.145536-15") // 26_3 @ 064de0cf7a
    compileOnly("dev.hollowcube:polar:1.16.1")
    compileOnly("it.unimi.dsi:fastutil:8.5.12")
    compileOnly("net.luckperms:api:5.4")
    compileOnly("org.slf4j:slf4j-api:2.0.16")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            groupId = project.group.toString()
            artifactId = "gahvilacore-minestom"
            version = project.version.toString()
            from(components["java"])
        }
    }
}
