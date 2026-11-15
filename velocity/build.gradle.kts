plugins {
    java
}

dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    annotationProcessor("com.velocitypowered:velocity-api:4.3.1")
    implementation(project(":common"))

    compileOnly("com.github.retrooper:packetevents-velocity:2.14.0")
    compileOnly("org.libertybans:bans-api:1.2.0-M1")
    implementation("com.github.simplix-softworks:simplixstorage:3.2.7")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

