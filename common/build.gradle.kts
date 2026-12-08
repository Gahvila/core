plugins {
    `java-library`
    `maven-publish`
}

dependencies {
    compileOnly("com.github.retrooper:packetevents-api:2.14.0")
    compileOnly("net.kyori:adventure-api:5.2.0")
    compileOnly("net.kyori:adventure-text-minimessage:5.2.0")
    compileOnly("org.slf4j:slf4j-api:2.0.16")

    api("com.github.simplix-softworks:simplixstorage:3.2.7")
    api("org.mariadb.jdbc:mariadb-java-client:3.5.7")
    api("com.zaxxer:HikariCP:6.3.0") {
        exclude(group = "org.slf4j")
    }

    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("net.kyori:adventure-api:5.2.0")
    testImplementation("org.slf4j:slf4j-api:2.0.16")
}

tasks.test {
    useJUnitPlatform()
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
            artifactId = "gahvilacore-common"
            version = project.version.toString()
            from(components["java"])
        }
    }
}
