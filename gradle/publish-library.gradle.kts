val publishToCentral = providers.gradleProperty("centralRelease").map(String::toBoolean).getOrElse(false)
val repositoryUrl = providers.gradleProperty("POM_URL").get().trimEnd('/').removeSuffix(".git")

val notices = rootProject.files("LICENSE", "NOTICE")
val artifactId = project.findProperty("POM_ARTIFACT_ID")?.toString() ?: project.name
val documentation = mapOf(
    "coordinates" to "${project.group}:$artifactId:${project.version}",
    "site" to providers.gradleProperty("DOCS_URL").get().trimEnd('/'),
    "module" to artifactId,
    "source" to "$repositoryUrl/tree/v${project.version}/${project.name}/src",
)
tasks.withType<Zip>().configureEach {
    // Keep KLIB resources inside the default component and AAR notices outside classes.jar.
    val destination = when {
        name.endsWith("Klib") -> "default/resources/META-INF"
        this is org.gradle.jvm.tasks.Jar || name.endsWith("Aar") -> "META-INF"
        else -> return@configureEach
    }
    from(notices) { into(destination) }
    // Each publication signs its own JAR. The full Dokka site is built once for Pages.
    if (archiveClassifier.orNull == "javadoc") {
        inputs.properties(documentation)
        from(rootProject.file("gradle/javadoc/index.html")) { expand(documentation) }
    }
}

val checkPublicationVersion = tasks.register<Exec>("checkPublicationVersion") {
    group = "verification"
    description = "Checks release metadata before publishing this module to any Maven repository."
    workingDir(layout.projectDirectory.dir("..").asFile)
    commandLine("python3", "scripts/versioning.py", "check")
}
tasks.withType<org.gradle.api.publish.maven.tasks.AbstractPublishToMaven>().configureEach {
    dependsOn(checkPublicationVersion)
}

extensions.configure<PublishingExtension> {
    repositories {
        maven {
            name = "Verification"
            url = uri(providers.gradleProperty("verificationRepository")
                .getOrElse(rootProject.layout.buildDirectory.dir("verification-maven").get().asFile.absolutePath))
        }
    }
    publications.withType<MavenPublication>().configureEach {
        if (name == "kotlinMultiplatform") {
            val apiCoordinates = when (project.name) {
                "max-cmp-core" -> setOf("org.jetbrains.kotlinx:kotlinx-coroutines-core")
                "max-cmp-compose" -> setOf(
                    "${project.group}:max-cmp-core",
                    "org.jetbrains.compose.runtime:runtime",
                    "org.jetbrains.compose.ui:ui",
                    "org.jetbrains.compose.foundation:foundation",
                )
                else -> emptySet()
            }
            pom.withXml {
                val dependencies = asElement().getElementsByTagName("dependency")
                for (index in 0 until dependencies.length) {
                    val dependency = dependencies.item(index) as org.w3c.dom.Element
                    val group = dependency.getElementsByTagName("groupId").item(0).textContent
                    val artifact = dependency.getElementsByTagName("artifactId").item(0).textContent
                    if ("$group:$artifact" in apiCoordinates) {
                        dependency.getElementsByTagName("scope").item(0)?.textContent = "compile"
                    }
                }
            }
        }
        // The publishing plugin reads the remaining POM fields from gradle.properties.
        pom {
            scm {
                url.set(repositoryUrl)
                connection.set("scm:git:$repositoryUrl.git")
                developerConnection.set("scm:git:ssh://git@${repositoryUrl.substringAfter("://")}.git")
            }
            issueManagement {
                system.set("GitHub Issues")
                url.set("$repositoryUrl/issues")
            }
        }
    }
}

if (publishToCentral) {
    require(!project.version.toString().endsWith("-SNAPSHOT")) {
        "Central requires a release VERSION_NAME."
    }
    listOf("POM_URL", "POM_DEVELOPER_ID", "POM_DEVELOPER_NAME", "POM_DEVELOPER_URL").forEach {
        require(providers.gradleProperty(it).orNull?.isNotBlank() == true) { "Central requires $it." }
    }
}
