import org.gradle.process.CommandLineArgumentProvider

plugins {
    java
    id("org.springframework.boot") version "3.5.16"
}

group = "com.upcpocket"
version = "0.1.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

val bootBom = "org.springframework.boot:spring-boot-dependencies:3.5.16"
val mockitoAgent by configurations.creating

dependencies {
    implementation(platform(bootBom))
    mockitoAgent(platform(bootBom))
    mockitoAgent("org.mockito:mockito-core") { isTransitive = false }
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.security:spring-security-crypto")
    implementation("org.flywaydb:flyway-core")
    implementation("org.apache.commons:commons-csv:1.14.1")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("com.h2database:h2")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

tasks.test {
    useJUnitPlatform()
    maxParallelForks = 1
    // JDK 21 / cloud sandboxes may block the self-attach used by Mockito's inline mock maker.
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-javaagent:${mockitoAgent.singleFile.absolutePath}")
    })
}
