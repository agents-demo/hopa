plugins {
    id("hopa.kotlin-jvm")
    id("hopa.ktlint")
    alias(libs.plugins.kotlin.serialization)
}

// Vendored LAIX sources under dev/laix/ are copied verbatim from the pinned
// commit (see LAIX.md). They are not ours to restyle, and the structure check
// skips them for the same reason.
ktlint {
    filter {
        exclude("**/dev/laix/**")
    }
}

dependencies {
    api(project(":contracts"))

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Decision anchors (ADR-0027): the Python prototype and this module read the
// same files in anchor/apps/<app>/. The app gets the graph, rules and app
// description; the tests also get the shared cases and prompts.
val anchorData = tasks.register<Sync>("anchorData") {
    from(file("../../anchor/apps")) { include("*/app.json", "*/graph.json", "*/rules.json") }
    into(layout.buildDirectory.dir("anchor-data/main/anchors"))
}
val anchorFixtures = tasks.register<Sync>("anchorFixtures") {
    from(file("../../anchor/apps")) { include("*/cases.json", "*/prompts.json") }
    into(layout.buildDirectory.dir("anchor-data/test/anchors"))
}

// The conformance and comparison tests read the shared corpus.
sourceSets {
    main {
        resources.srcDir(anchorData.map { layout.buildDirectory.dir("anchor-data/main").get() })
    }
    test {
        resources.srcDir(file("../../spec"))
        resources.srcDir(anchorFixtures.map { layout.buildDirectory.dir("anchor-data/test").get() })
    }
}

tasks.register<JavaExec>("decisionReport") {
    group = "verification"
    description = "Runs every shipped decision layer over spec/decisions and prints the table"
    mainClass.set("com.hopa.decision.report.DecisionReport")
    classpath = sourceSets["main"].runtimeClasspath
    args = listOf(file("../../spec/decisions/corpus.v1.json").path)
}
