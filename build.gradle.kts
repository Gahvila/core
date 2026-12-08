import java.util.Properties

plugins {
    java
    `maven-publish`
    id("com.gradleup.shadow") version "9.4.1"
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.21" apply false
}

val propsFile = file("gradle.properties")
val props = Properties().apply {
    load(propsFile.inputStream())
}

val projectVersion = props["version"]?.toString() ?: "3.0-SNAPSHOT"
val currentBuildNumber = props["buildNumber"]?.toString()?.toIntOrNull() ?: 283
val newBuildNumber = currentBuildNumber + 1

version = projectVersion
group = "net.gahvila"
description = "GahvilaCore"

allprojects {
    group = "net.gahvila"
    version = projectVersion

    repositories {
        mavenLocal()
        mavenCentral()
        maven("https://central.sonatype.com/repository/maven-snapshots/") {
            content {
                includeGroup("net.minestom")
            }
        }
        gradlePluginPortal()
        maven("https://jitpack.io")
        maven("https://maven.enginehub.org/repo/")
        maven("https://repo.gahvila.net/snapshots/")
        maven("https://repo.papermc.io/repository/maven-public/")
        maven("https://repo.codemc.io/repository/maven-releases/")
        maven("https://repo.codemc.io/repository/maven-snapshots/")
        maven("https://oss.sonatype.org/content/repositories/snapshots/")
        maven("https://s01.oss.sonatype.org/content/repositories/snapshots/")
        maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
    }
}

subprojects {
    apply(plugin = "java")

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
    }

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }
}

dependencies {
    implementation(project(":common"))
    implementation(project(":paper"))
    implementation(project(":velocity"))
    implementation(project(":minestom")) {
        exclude(group = "net.kyori")
    }

    implementation("com.github.simplix-softworks:simplixstorage:3.2.7")
    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.7")
    implementation("com.zaxxer:HikariCP:6.3.0") {
        exclude(group = "org.slf4j")
    }
}

publishing {
    repositories {
        maven {
            name = "gahvila"
            url = uri("https://repo.gahvila.net/snapshots/")
            credentials(PasswordCredentials::class)
            authentication {
                create<BasicAuthentication>("basic")
            }
        }
    }
    publications {
        create<MavenPublication>("maven") {
            groupId = "net.gahvila"
            artifactId = "gahvilacore"
            version = projectVersion
            artifact(tasks.shadowJar)

            pom {
                name.set("GahvilaCore")
                description.set("GahvilaCore")
                developers {
                    developer {
                        id.set("Gahvila")
                        name.set("Gahvila")
                    }
                }
            }
        }
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks {
    named<JavaCompile>("compileJava") {
        enabled = false
    }
    named<ProcessResources>("processResources") {
        enabled = false
    }
    withType<JavaCompile> {
        options.encoding = "UTF-8"
    }

    jar {
        archiveClassifier.set("plain")
    }

    shadowJar {
        archiveClassifier.set("")
        archiveFileName.set("${rootProject.name}-${version}.jar")

        mergeServiceFiles()

        relocate("de.leonhard.storage", "net.gahvila.gahvilacore.shaded.storage")
        relocate("de.tr7zw.changeme.nbtapi", "net.gahvila.gahvilacore.shaded.nbtapi")
        relocate("com.esotericsoftware.yamlbeans", "net.gahvila.gahvilacore.shaded.yamlbeans")
        relocate("org.json", "net.gahvila.gahvilacore.shaded.json")
        relocate("com.zaxxer.hikari", "net.gahvila.gahvilacore.shaded.hikari")
        relocate("org.mariadb.jdbc", "net.gahvila.gahvilacore.shaded.mariadb")

        exclude("org/slf4j/**")
        exclude("org/jetbrains/**")
        exclude("org/intellij/**")
        exclude("net/kyori/**")

        from(project(":common").sourceSets.main.get().output)
        from(project(":paper").sourceSets.main.get().output)
        from(project(":velocity").sourceSets.main.get().output)
        from(project(":minestom").sourceSets.main.get().output)

        configurations = listOf(project.configurations.runtimeClasspath.get())
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }

    assemble {
        dependsOn("updateBuildNumber")
        dependsOn(shadowJar)
    }

    register("updateBuildNumber") {
        doLast {
            props["buildNumber"] = newBuildNumber.toString()
            props.store(propsFile.outputStream(), null)
            println("Updated build number to $newBuildNumber")
        }
    }
}
