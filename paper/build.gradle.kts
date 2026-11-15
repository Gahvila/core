plugins {
    java
    id("io.papermc.paperweight.userdev")
}

dependencies {
    paperweight.paperDevBundle("26.1.2.build.60-stable")
    implementation(project(":common"))

    compileOnly("net.luckperms:api:5.4")
    compileOnly("me.clip:placeholderapi:2.11.6")
    compileOnly("com.github.retrooper:packetevents-spigot:2.14.0")
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.14") {
        exclude(group = "it.unimi.dsi", module = "fastutil")
        exclude(group = "com.google.code.gson", module = "gson")
        exclude(group = "com.google.guava", module = "guava")
    }
    compileOnly("com.intellectualsites.plotsquared:plotsquared-core:7.6.0") {
        exclude(group = "org.slf4j")
    }
    compileOnly("com.intellectualsites.plotsquared:plotsquared-bukkit:7.6.0") {
        exclude(group = "org.slf4j")
    }

    implementation("com.github.simplix-softworks:simplixstorage:3.2.7")
    implementation("com.zaxxer:HikariCP:6.3.0") {
        exclude(group = "org.slf4j")
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}
