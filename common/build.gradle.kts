plugins {
    java
}

dependencies {
    compileOnly("com.github.retrooper:packetevents-api:2.14.0")
    compileOnly("net.kyori:adventure-api:5.2.0")
    compileOnly("net.kyori:adventure-text-minimessage:5.2.0")
    compileOnly("com.github.simplix-softworks:simplixstorage:3.2.7")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

