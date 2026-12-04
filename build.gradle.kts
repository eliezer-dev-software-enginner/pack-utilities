plugins {
    id("java")
    id("maven-publish")
    id("com.gradleup.shadow") version "9.2.2"
}

val jitpackBuild = System.getenv("JITPACK") == "true"
group = if (jitpackBuild) System.getenv("GROUP") else "pack.utilities"
version = if (jitpackBuild) System.getenv("VERSION") else "1.0.0"

repositories {
    mavenCentral()
    mavenLocal()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

dependencies {
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.0")
    implementation("org.apache.pdfbox:pdfbox:2.0.29")

    testImplementation(platform("org.junit:junit-bom:6.0.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    //lombok
    compileOnly("org.projectlombok:lombok:1.18.38")
    annotationProcessor("org.projectlombok:lombok:1.18.38")
    testCompileOnly("org.projectlombok:lombok:1.18.38")
    testAnnotationProcessor("org.projectlombok:lombok:1.18.38")
}

tasks.test {
    useJUnitPlatform()
}

tasks.shadowJar {
    // Shadow strips the root module-info.class, which would downgrade this artifact from
    // the explicit `module pack.utilities` to an automatic one. Only the multi-release
    // copies need excluding.
    exclude("META-INF/versions/*/module-info.class")

    manifest {
        attributes["Main-Class"] = "pack.utilities.Main"
        // Fallback for consumers still resolving a jar published before module-info.java
        // existed. Without this, the JitPack filename pack-utilities-v1.0.0.jar derives the
        // invalid module name "pack.utilities.v1.0.0" and cannot enter a module graph.
        attributes["Automatic-Module-Name"] = "pack.utilities"
    }

    archiveBaseName.set("utilities-pack")
    // MUST NOT be "" — that collides with the plain `jar` output. Both tasks would write
    // build/libs/utilities-pack-1.0.0.jar, and whichever ran last would win, silently
    // publishing the shadow jar (automatic module) instead of the modular plain jar.
    archiveClassifier.set("all")
    archiveVersion.set(project.version.toString())
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

// Android consumers only need the formatter and cannot consume the Java 21
// PDF/desktop utility artifact. Compile the same source as a small Java 17 JAR
// instead of copying its masking rules into each mobile library.
val compileAndroidFormatters by tasks.registering(JavaCompile::class) {
    source(file("src/main/java/pack/utilities/FormatterPack.java"))
    classpath = files()
    destinationDirectory.set(layout.buildDirectory.dir("classes/java/androidFormatters"))
    options.release.set(17)
}

val androidFormattersJar by tasks.registering(Jar::class) {
    dependsOn(compileAndroidFormatters)
    archiveBaseName.set("pack-formatters")
    from(compileAndroidFormatters.flatMap { it.destinationDirectory })
    manifest.attributes["Automatic-Module-Name"] = "pack.utilities.formatters"
}

// Publish the modular plain JAR for consumers using Maven local.
publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            artifactId = "pack-utilities"
            from(components["java"])
            pom {
                name.set("pack-utilities")
                description.set("Utilities used across the Megalodonte ecosystem")
            }
        }
        create<MavenPublication>("androidFormatters") {
            artifactId = "pack-formatters"
            artifact(androidFormattersJar)
            pom {
                name.set("pack-formatters")
                description.set("Java 17 Brazilian input formatters for Android consumers")
            }
        }
    }
}
