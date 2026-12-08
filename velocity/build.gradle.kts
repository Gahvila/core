plugins {
    java
}

dependencies {
    compileOnly("com.velocitypowered:velocity-api:4.3.1")
    annotationProcessor("com.velocitypowered:velocity-api:4.3.1")
    implementation(project(":common"))

    compileOnly("com.github.retrooper:packetevents-velocity:2.14.0")
    compileOnly("net.luckperms:api:5.4")
    compileOnly("com.github.NEZNAMY:TAB-API:5.5.0")
    implementation("com.github.simplix-softworks:simplixstorage:3.2.7")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

