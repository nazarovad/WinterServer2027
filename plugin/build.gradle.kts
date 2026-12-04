plugins {
    java
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.24"
}

group = "ru.winterserver2027"
version = "0.1.0"

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://api.modrinth.com/maven") {
        content { includeGroup("maven.modrinth") }
    }
}

dependencies {
    paperweight.paperDevBundle("26.3.build.273-stable")
    compileOnly("maven.modrinth:journeymap:iwh0E0Vq")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.jar {
    archiveBaseName.set("WinterVillages")
}
