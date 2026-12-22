val publishToCentral = providers.gradleProperty("centralRelease").map(String::toBoolean).getOrElse(false)
val repositoryUrl = providers.gradleProperty("POM_URL").orElse("https://github.com/GarbageCan1024/max-compose-multiplatform")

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
        pom {
            name.set(if (project.name == "max-cmp-compose") "max-cmp" else project.name)
            description.set("AppLovin MAX integration for Kotlin and Compose Multiplatform on Android and iOS.")
            url.set(repositoryUrl)
            licenses {
                license {
                    name.set("Apache License, Version 2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0")
                }
            }
            scm {
                url.set(repositoryUrl)
                connection.set(repositoryUrl.map { "scm:git:$it.git" })
            }
            developers {
                developer {
                    id.set(providers.gradleProperty("POM_DEVELOPER_ID").orElse("GarbageCan1024"))
                    name.set(providers.gradleProperty("POM_DEVELOPER_NAME").orElse("GarbageCan1024"))
                }
            }
        }
    }
}

if (publishToCentral) {
    require(!project.version.toString().endsWith("-SNAPSHOT")) {
        "Central requires a release VERSION_NAME."
    }
    listOf("POM_URL", "POM_DEVELOPER_ID", "POM_DEVELOPER_NAME").forEach {
        require(providers.gradleProperty(it).orNull?.isNotBlank() == true) { "Central requires $it." }
    }
}
