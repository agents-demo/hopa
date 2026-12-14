import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.publish.maven.MavenPublication

// Publishing for the embedded engine and the project modules it needs. The
// version is one property shared by every published module so the POM
// coordinates stay in lockstep with the artifacts. Local publishing never
// needs a token; the GitHub Packages credentials are only read from the
// environment when a publish task actually runs.
plugins {
    `maven-publish`
}

group = "com.hopa"
version = providers.gradleProperty("hopaVersion").orElse("0.1.0").get()

publishing {
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/agents-demo/hopa")
            credentials {
                username = System.getenv("GITHUB_ACTOR") ?: ""
                password = System.getenv("GITHUB_TOKEN") ?: ""
            }
        }
    }
}

afterEvaluate {
    val dependencyProjects = configurations
        .flatMap { configuration -> configuration.dependencies }
        .filterIsInstance<ProjectDependency>()
        .map { it.path }
        .filter { it != project.path }
        .distinct()

    publishing {
        publications {
            if (pluginManager.hasPlugin("com.android.library")) {
                create<MavenPublication>("release") {
                    artifactId = project.name
                    from(components["release"])
                }
            } else {
                create<MavenPublication>("maven") {
                    artifactId = project.name
                    from(components["java"])
                }
            }
        }
    }

    tasks.named("publishToMavenLocal") {
        dependsOn(dependencyProjects.map { "$it:publishToMavenLocal" })
    }
    tasks.matching { it.name == "publishAllPublicationsToGitHubPackagesRepository" }.configureEach {
        dependsOn(dependencyProjects.map { "$it:publishAllPublicationsToGitHubPackagesRepository" })
    }
}
