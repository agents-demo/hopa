plugins {
    id("hopa.kotlin-jvm")
    id("hopa.ktlint")
    alias(libs.plugins.kotlin.serialization)
    id("hopa.publish")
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

// Decision anchors (ADR-0037): this module reads the shared data in
// spec/anchors/<app>/. The app gets the graph, rules and app description; the
// tests read all of spec/ below, so they also get the shared cases and prompts.
// Scenario chains (ADR-0037) ride the same path from spec/scenarios/.
// Each copy spec carries its OWN into() (relative to the root destination);
// a second task-level into() would override the first and copy both sources
// into one folder.
val anchorData = tasks.register<Sync>("anchorData") {
    into(layout.buildDirectory.dir("anchor-data/main"))
    from(file("../../spec/anchors")) {
        include("*/app.json", "*/graph.json", "*/rules.json")
        into("anchors")
    }
    from(file("../../spec/scenarios")) {
        include("*.json")
        into("scenarios")
    }
    // Single-app task catalog (ADR-0037): the one JSON file the one-app tool
    // reads for deeplinks, intents and internal APIs before the anchor fallback.
    from(file("../../spec/app-tasks")) {
        include("*.json")
        into("app-tasks")
    }
}

// The conformance and comparison tests read the shared corpus.
sourceSets {
    main {
        resources.srcDir(anchorData.map { layout.buildDirectory.dir("anchor-data/main").get() })
    }
    test {
        resources.srcDir(file("../../spec"))
    }
}

tasks.register<JavaExec>("decisionReport") {
    group = "verification"
    description = "Runs every shipped decision layer over spec/decisions and prints the table"
    mainClass.set("com.hopa.decision.report.DecisionReport")
    classpath = sourceSets["main"].runtimeClasspath
    args = listOf(file("../../spec/decisions/corpus.v1.json").path)
}
