plugins {
    java
    application
    id("com.gradleup.shadow")
}

description = "GahvilaCore Minestom Server (26.3)"

application {
    mainClass.set("net.gahvila.gahvilacore.minestom.server.GahvilaMinestomServer")
}

dependencies {
    implementation(project(":minestom"))

    implementation("net.minestom:minestom:26_3-20261205.145536-15") // 26_3 @ 064de0cf7a
    implementation("dev.hollowcube:polar:1.16.1")
    implementation("net.kyori:adventure-text-minimessage:5.2.0")
    implementation("com.google.code.gson:gson:2.13.1")
    implementation("org.xerial:sqlite-jdbc:3.49.1.0")
    implementation("org.yaml:snakeyaml:1.33")
    implementation("com.h2database:h2:2.1.214")
    implementation("ch.qos.logback:logback-classic:1.5.18")
    implementation("org.slf4j:jul-to-slf4j:2.0.17")
}

tasks {
    withType<JavaCompile> {
        options.encoding = "UTF-8"
    }
    shadowJar {
        archiveBaseName.set("GahvilaCore-MinestomServer")
        archiveClassifier.set("")
        archiveFileName.set("GahvilaCore-MinestomServer-${project.version}.jar")
        mergeServiceFiles()
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
        manifest {
            attributes["Main-Class"] = "net.gahvila.gahvilacore.minestom.server.GahvilaMinestomServer"
        }
    }
    assemble {
        dependsOn(shadowJar)
    }
}
