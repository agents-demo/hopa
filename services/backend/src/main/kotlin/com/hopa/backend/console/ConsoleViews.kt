package com.hopa.backend.console

import kotlinx.html.DL
import kotlinx.html.HTML
import kotlinx.html.TBODY
import kotlinx.html.UL
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.classes
import kotlinx.html.div
import kotlinx.html.dd
import kotlinx.html.dl
import kotlinx.html.dt
import kotlinx.html.footer
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.h3
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.img
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.li
import kotlinx.html.link
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.nav
import kotlinx.html.option
import kotlinx.html.p
import kotlinx.html.section
import kotlinx.html.select
import kotlinx.html.span
import kotlinx.html.table
import kotlinx.html.tbody
import kotlinx.html.td
import kotlinx.html.textArea
import kotlinx.html.th
import kotlinx.html.thead
import kotlinx.html.title
import kotlinx.html.tr
import kotlinx.html.ul
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.InputType
import java.util.UUID

/** One device as the console renders it; presence comes from the registry. */
data class ConsoleDevice(
    val id: String,
    val platform: String,
    val name: String,
    val lastSeenAt: String?,
    val revokedAt: String?,
    val online: Boolean,
)

/** One lookup result with its masked phone, queue depth and device list. */
data class ConsoleLookupRow(
    val groupId: String,
    val memberId: String,
    val displayName: String,
    val maskedPhone: String?,
    val verified: Boolean,
    val accountStatus: String,
    val queueDepth: Int?,
    val devices: List<ConsoleDevice>,
    /** The full number, set only for an explicit reveal request. */
    val fullPhone: String? = null,
)

/** One span of a task's trace, as the status page renders it. */
data class ConsoleSpan(
    val operation: String,
    val startedAt: String,
    val durationMs: Long,
    val status: String,
)

/** One row of the all-devices page. */
data class ConsolePhoneRow(
    val deviceId: String,
    val groupId: String,
    val platform: String,
    val name: String,
    val online: Boolean,
    val lastSeenAt: String?,
    val revoked: Boolean,
    val maskedPhone: String?,
    /** The full number, set only for the row named in a reveal request. */
    val fullPhone: String? = null,
)

/** The Overview's four stats and its six most recent devices, all from the inventory. */
data class ConsoleOverview(
    val devices: Int,
    val online: Int,
    val groups: Int,
    val revoked: Int,
    val recent: List<ConsoleRecentDevice>,
)

/** One group on the console's group list. */
data class ConsoleGroupRow(
    val id: String,
    val name: String,
    val kind: String,
    val type: String?,
    val memberCount: Int,
)

/** The group page's summary, from the admin group read. */
data class ConsoleGroupSummary(
    val id: String,
    val name: String,
    val kind: String,
    val type: String?,
    val memberCount: Int,
)

/** One stored grant; [subject] is the display name behind `approve.for`. */
data class ConsoleGrant(
    val permission: String,
    val subject: String? = null,
)

/** One member on the group page, with the devices of their own personal group. */
data class ConsoleMemberRow(
    val id: String,
    val displayName: String,
    val kind: String,
    val hasAccount: Boolean,
    val grants: List<ConsoleGrant>,
    val pendingKey: Boolean,
    val online: Boolean?,
    val personalGroupId: String?,
    val personalGroupName: String?,
    val devices: List<ConsoleDevice>,
)

/**
 * One invite's state as the console renders it. The secret and its hash are
 * deliberately absent: the invite row and the store never carry either.
 */
data class ConsoleInviteRow(
    val kind: String,
    val state: String,
    val createdBy: String,
    val expiresAt: String,
    val acceptedAt: String?,
    val acceptedBy: String?,
)

/** One recent device on the Overview, carrying its group so it can link. */
data class ConsoleRecentDevice(
    val id: String,
    val name: String,
    val platform: String,
    val groupId: String,
    val lastSeenAt: String?,
    val online: Boolean,
    val revoked: Boolean,
)

/**
 * The chrome every authenticated page shares: build version, live DB state and
 * the signed-in admin's email. [adminEmail] is null on the sign-in page, which
 * therefore has no rail and no sign-out.
 */
data class Shell(
    val version: String,
    val db: String,
    val adminEmail: String?,
)

/**
 * The server-rendered console pages. Every value is emitted as a text node or
 * an attribute — never `unsafe` — so a display name or query containing HTML is
 * escaped. No page reads or renders a task body, task event, turn or chat.
 */
object ConsoleViews {
    fun signIn(error: Boolean, shell: Shell): HTML.() -> Unit = layout(null, "Sign in", shell) {
        section("auth-card") {
            if (error) {
                p("form-error") {
                    attributes["role"] = "alert"
                    +"Email or password is not valid"
                }
            }
            form(action = "/console/sign-in", method = FormMethod.post, classes = "form") {
                div("form-field") {
                    label("field-label") {
                        htmlFor = "email"
                        +"Email"
                    }
                    input(type = InputType.text, name = "email") {
                        id = "email"
                        classes = setOf("field-input")
                        autoComplete = "username"
                        required = true
                    }
                }
                div("form-field") {
                    label("field-label") {
                        htmlFor = "password"
                        +"Password"
                    }
                    input(type = InputType.password, name = "password") {
                        id = "password"
                        classes = setOf("field-input")
                        autoComplete = "current-password"
                        required = true
                    }
                }
                div("form-actions") {
                    input(type = InputType.submit) {
                        classes = setOf("btn", "btn-primary")
                        value = "Sign in"
                    }
                }
            }
        }
    }

    fun overview(data: ConsoleOverview, shell: Shell): HTML.() -> Unit = layout("overview", "Overview", shell) {
        div("stat-grid") {
            statCard("Devices", data.devices)
            statCard("Online now", data.online)
            statCard("Groups", data.groups)
            statCard("Revoked", data.revoked)
        }
        section("section") {
            h2 { +"Find a group" }
            renderLookupForm()
        }
        section("section") {
            h2 { +"Recent devices" }
            if (data.recent.isEmpty()) {
                p("empty") {
                    +"No devices yet. "
                    a(href = "/console/lookup") { +"Look up a group" }
                }
            } else {
                div("table-wrap") {
                    table {
                        thead {
                            tr {
                                th { +"Device" }
                                th { +"Platform" }
                                th { +"Status" }
                                th { +"Last seen" }
                                th { +"Group" }
                            }
                        }
                        tbody {
                            data.recent.forEach { renderRecentDeviceRow(it) }
                        }
                    }
                }
            }
        }
    }

    fun lookupForm(hint: String, shell: Shell): HTML.() -> Unit = layout("groups", "Groups", shell) {
        renderLookupForm(hint)
    }

    fun lookupError(query: String, message: String, shell: Shell): HTML.() -> Unit =
        layout("groups", "Groups", shell) {
            p("form-error") { +message }
            p { +"Query: $query" }
            renderLookupForm()
        }

    fun lookupResults(query: String, rows: List<ConsoleLookupRow>, shell: Shell): HTML.() -> Unit =
        layout("groups", "Groups", shell) {
            p { +"Query: $query" }
            renderLookupForm()
            if (rows.isEmpty()) {
                p("empty") { +"No matching group." }
            } else {
                rows.forEach { renderLookupRow(it) }
            }
        }

    /** Every group, with the lookup form still available for a phone or member id. */
    fun groups(rows: List<ConsoleGroupRow>, shell: Shell): HTML.() -> Unit =
        layout("groups", "Groups", shell) {
            section("section") {
                h2 { +"Groups" }
                renderLookupForm("Or look up a phone number, member id or group id.")
            }
            section("card") {
                h3 { +"All groups" }
                if (rows.isEmpty()) {
                    p("empty") { +"No groups." }
                } else {
                    div("table-wrap") {
                        table {
                            thead {
                                tr {
                                    th { +"Group" }
                                    th { +"Kind" }
                                    th { +"Type" }
                                    th { +"Members" }
                                }
                            }
                            tbody {
                                rows.forEach { renderGroupRow(it) }
                            }
                        }
                    }
                }
            }
        }

    /**
     * One group: its metadata, members with grants and `pendingKey`, the devices
     * of each member's personal group, and invites by state. No secret, phone or
     * key material is ever rendered.
     */
    fun group(
        group: ConsoleGroupSummary,
        members: List<ConsoleMemberRow>,
        invites: List<ConsoleInviteRow>,
        shell: Shell,
    ): HTML.() -> Unit = layout("groups", "Group", shell) {
        section("card") {
            h2 { +group.name }
            dl("kv") {
                kvText("Group id", group.id, mono = true)
                kvText("Kind", group.kind)
                kvText("Type", group.type ?: "—")
                kvText("Members", group.memberCount.toString())
            }
            p { a(href = "/console/groups") { +"All groups" } }
        }
        section("card") {
            h3 { +"Members" }
            if (members.isEmpty()) {
                p("empty") { +"No members." }
            } else {
                div("table-wrap") {
                    table {
                        thead {
                            tr {
                                th { +"Member" }
                                th { +"Kind" }
                                th { +"Account" }
                                th { +"Grants" }
                                th { +"Pending key" }
                                th { +"Status" }
                            }
                        }
                        tbody {
                            members.forEach { renderMemberRow(it) }
                        }
                    }
                }
            }
        }
        section("card") {
            h3 { +"Devices by personal group" }
            renderMemberDevices(members)
        }
        section("card") {
            h3 { +"Invites" }
            if (invites.isEmpty()) {
                p("empty") { +"No invites." }
            } else {
                div("table-wrap") {
                    table {
                        thead {
                            tr {
                                th { +"State" }
                                th { +"Kind" }
                                th { +"Created by" }
                                th { +"Expires" }
                                th { +"Accepted by" }
                                th { +"Accepted at" }
                            }
                        }
                        tbody {
                            invites.forEach { renderInviteRow(it) }
                        }
                    }
                }
            }
        }
    }

    fun device(row: ConsoleDevice, group: String, shell: Shell): HTML.() -> Unit =
        layout("devices", "Device", shell) {
            section("card") {
                h2 { +row.name }
                dl("kv") {
                    kvText("Device id", row.id, mono = true)
                    kvText("Platform", row.platform)
                    kvText("Last seen", row.lastSeenAt ?: "—", mono = true)
                    kvText("Revoked", if (row.revokedAt != null) "yes" else "no")
                    kvStatus("Status", if (row.revokedAt != null) "revoked" else if (row.online) "online" else "offline")
                }
            }
            div("split") {
                section("card") {
                    h3 { +"Diagnostics" }
                    renderDiagForm(row, group)
                }
                section("card") {
                    h3 { +"Send an action" }
                    renderActionForm(group, listOf(row), fixedDeviceId = row.id)
                }
            }
        }

    fun diagAccepted(taskId: String, trace: String, state: String, deviceId: String, shell: Shell): HTML.() -> Unit =
        layout("devices", "Diagnostic accepted", shell) {
            section("card") {
                dl("kv") {
                    kvText("Task id", taskId, mono = true)
                    kvStatus("State", state)
                    kvText("Trace", trace, mono = true)
                    kvText("Device", deviceId, mono = true)
                }
                p { a(href = "/console") { +"Back to the console" } }
            }
        }

    /** The confirmation page after an action is queued for a device. */
    fun actionAccepted(
        taskId: String,
        state: String,
        trace: String,
        target: String,
        group: String,
        shell: Shell,
    ): HTML.() -> Unit = layout("groups", "Action accepted", shell) {
        section("card") {
            dl("kv") {
                kvText("Task id", taskId, mono = true)
                kvStatus("State", state)
                kvText("Trace", trace, mono = true)
                kvText("Device", target, mono = true)
            }
            p {
                a(href = "/console/group/$group") { +"Back to the group" }
                +" "
                a(href = "/console/action/$taskId?group=$group") { +"View status" }
            }
        }
    }

    /** The status page: state and trace only, never the task body or its output. */
    fun actionStatus(
        taskId: String,
        state: String,
        trace: String,
        target: String,
        group: String,
        createdAt: String,
        terminal: Boolean,
        expired: Boolean = false,
        spans: List<ConsoleSpan> = emptyList(),
        events: List<String> = emptyList(),
        shell: Shell,
    ): HTML.() -> Unit =
        layout("groups", "Action status", shell, refreshSeconds = if (terminal) null else 3) {
            section("card") {
                dl("kv") {
                    kvText("Task id", taskId, mono = true)
                    kvStatus("State", state)
                    // Read-only: the row is never mutated by this page, so a stale
                    // non-terminal task keeps its state and carries this label.
                    if (expired) kvText("Deadline", "expired, unclaimed")
                    kvText("Trace", trace, mono = true)
                    kvText("Device", target, mono = true)
                    kvText("Created", createdAt, mono = true)
                }
                p { a(href = "/console/group/$group") { +"Back to the group" } }
            }
            // The timeline and the event kinds only: operation, timing and status
            // for spans, the kind alone for events. No span or event ever carries
            // a payload here, so a task body or sealed blob cannot leak.
            section("card") {
                h3 { +"Trace" }
                if (spans.isEmpty()) {
                    p("empty") { +"No spans recorded." }
                } else {
                    div("table-wrap") {
                        table {
                            thead {
                                tr {
                                    th { +"Operation" }
                                    th { +"Started" }
                                    th { +"Duration" }
                                    th { +"Status" }
                                }
                            }
                            tbody {
                                spans.forEach { renderSpanRow(it) }
                            }
                        }
                    }
                }
            }
            section("card") {
                h3 { +"Events" }
                if (events.isEmpty()) {
                    p("empty") { +"No events recorded." }
                } else {
                    ul {
                        events.forEach { kind ->
                            li { span("mono") { +kind } }
                        }
                    }
                }
            }
        }

    fun error(status: Int, message: String, shell: Shell): HTML.() -> Unit = layout(null, "Error", shell) {
        section("card") {
            h2 { +"Error $status" }
            p { +message }
        }
    }

    /** The confirmation page after an account and its group are gone. */
    fun removed(groupId: String, devices: Int, shell: Shell): HTML.() -> Unit =
        layout("groups", "Account removed", shell) {
            section("card") {
                p { +"Group $groupId and its $devices device(s) are gone." }
                p { a(href = "/console") { +"Back to the console" } }
            }
        }

    /** Every device across groups, with the phone masked unless revealed. */
    fun phones(rows: List<ConsolePhoneRow>, shell: Shell): HTML.() -> Unit =
        layout("devices", "Devices", shell) {
            p("summary") {
                span("mono") { +rows.count { it.online }.toString() }
                +" of "
                span("mono") { +rows.size.toString() }
                +" online"
            }
            if (rows.isEmpty()) {
                p("empty") { +"No devices." }
            } else {
                div("table-wrap") {
                    table {
                        thead {
                            tr {
                                th { +"Name" }
                                th { +"Platform" }
                                th { +"Status" }
                                th { +"Last seen" }
                                th { +"Group" }
                                th { +"Phone" }
                                th { span("sr-only") { +"Actions" } }
                            }
                        }
                        tbody {
                            rows.forEach { renderPhoneRow(it) }
                        }
                    }
                }
            }
        }

    // -- shell -----------------------------------------------------------------

    private fun layout(
        active: String?,
        titleText: String,
        shell: Shell,
        refreshSeconds: Int? = null,
        bodyBlock: FlowContent.() -> Unit,
    ): HTML.() -> Unit = {
        head {
            meta { charset = "utf-8" }
            meta { name = "viewport"; content = "width=device-width, initial-scale=1" }
            title { +"$titleText — HOPA console" }
            link { rel = "stylesheet"; href = "/console/assets/app.css"; type = "text/css" }
            link { rel = "icon"; href = "/console/assets/favicon-32.png" }
            if (refreshSeconds != null) {
                meta { httpEquiv = "refresh"; content = refreshSeconds.toString() }
            }
        }
        body {
            renderTopBar(titleText, shell)
            if (shell.adminEmail != null) {
                div("shell") {
                    renderRail(active)
                    main("main") {
                        div("content") { bodyBlock() }
                    }
                }
            } else {
                main("main main-auth") { bodyBlock() }
            }
            renderFooter()
        }
    }

    private fun FlowContent.renderTopBar(titleText: String, shell: Shell) {
        header("topbar") {
            div("topbar-inner") {
                h1("topbar-title") { +titleText }
                div("topbar-meta") {
                    span { +"v${shell.version}" }
                    span("sep") { +"·" }
                    renderDbState(shell.db)
                    if (shell.adminEmail != null) {
                        span("sep") { +"·" }
                        span { +shell.adminEmail }
                        span("sep") { +"·" }
                        form(action = "/console/sign-out", method = FormMethod.post, classes = "sign-out") {
                            input(type = InputType.submit) {
                                classes = setOf("link-button")
                                value = "Sign out"
                            }
                        }
                    }
                }
            }
        }
    }

    private fun FlowContent.renderDbState(db: String) {
        val tone = when (db) {
            "ok" -> "ok"
            "down" -> "down"
            else -> "unconfigured"
        }
        span(classes = "dbstate dbstate-$tone") {
            span("dot") {}
            +"db $db"
        }
    }

    private fun FlowContent.renderRail(active: String?) {
        nav("rail") {
            attributes["aria-label"] = "Console"
            div("rail-head") {
                img(src = "/console/assets/mark-80.png", alt = "", classes = "mark")
                span("wordmark") { +"HOPA console" }
            }
            ul("rail-nav") {
                railItem("overview", "/console", "Overview", active)
                railItem("groups", "/console/groups", "Groups", active)
                railItem("devices", "/console/phones", "Devices", active)
            }
        }
    }

    private fun UL.railItem(key: String, href: String, label: String, active: String?) {
        li(classes = if (active == key) "rail-item active" else "rail-item") {
            a(href = href) {
                if (active == key) attributes["aria-current"] = "page"
                +label
            }
        }
    }

    private fun FlowContent.renderFooter() {
        footer("footer") {
            div("footer-inner") { +"HOPA console — internal support and operations." }
        }
    }

    // -- shared fragments ------------------------------------------------------

    private fun FlowContent.renderLookupForm(hint: String? = null) {
        if (hint != null) {
            p("field-hint") { +hint }
        }
        form(action = "/console/lookup", method = FormMethod.get, classes = "form") {
            label("field-label") {
                htmlFor = "query"
                +"Query (phone, member id or group id)"
            }
            div("search-row") {
                input(type = InputType.search, name = "query") {
                    id = "query"
                    classes = setOf("field-input")
                    autoComplete = "off"
                }
                input(type = InputType.submit) {
                    classes = setOf("btn", "btn-primary")
                    value = "Look up"
                }
            }
        }
    }

    private fun FlowContent.renderDiagForm(row: ConsoleDevice, group: String) {
        form(action = "/console/device/${row.id}/diag", method = FormMethod.post, classes = "form") {
            div("form-field") {
                label("field-label") {
                    htmlFor = "diag-type"
                    +"Diagnostic"
                }
                select("field-input") {
                    id = "diag-type"
                    name = "type"
                    option { value = "diag.ping"; +"Ping" }
                    option { value = "diag.state"; +"State" }
                    option { value = "diag.reset"; +"Reset" }
                }
            }
            input(type = InputType.hidden, name = "group") { value = group }
            div("form-actions") {
                input(type = InputType.submit) {
                    classes = setOf("btn", "btn-primary")
                    value = "Send"
                }
            }
        }
    }

    private fun FlowContent.renderActionForm(
        group: String,
        devices: List<ConsoleDevice>,
        fixedDeviceId: String? = null,
    ) {
        form(action = "/console/action", method = FormMethod.post, classes = "form") {
            input(type = InputType.hidden, name = "group") { value = group }
            // A fresh nonce per render: it becomes the task's messageId, so a
            // double-submit or replay returns the same row instead of running
            // the goal twice.
            input(type = InputType.hidden, name = "nonce") { value = UUID.randomUUID().toString() }
            if (fixedDeviceId != null) {
                input(type = InputType.hidden, name = "device") { value = fixedDeviceId }
            } else {
                div("form-field") {
                    label("field-label") {
                        htmlFor = "action-device"
                        +"Device"
                    }
                    select("field-input") {
                        id = "action-device"
                        name = "device"
                        devices.forEach { device ->
                            option {
                                value = device.id
                                +"${device.name} (${if (device.online) "online" else "offline"})"
                            }
                        }
                    }
                }
            }
            div("form-field") {
                label("field-label") {
                    htmlFor = "action-goal"
                    +"Action"
                }
                textArea("field-input") {
                    id = "action-goal"
                    name = "goal"
                    rows = "4"
                    maxLength = "2000"
                    required = true
                }
            }
            div("form-actions") {
                input(type = InputType.submit) {
                    classes = setOf("btn", "btn-primary")
                    value = "Send"
                }
            }
        }
    }

    private fun TBODY.renderGroupRow(row: ConsoleGroupRow) {
        tr {
            td {
                a(href = "/console/group/${row.id}") { +row.name }
            }
            td { +row.kind }
            td { +(row.type ?: "—") }
            td("mono") { +row.memberCount.toString() }
        }
    }

    private fun TBODY.renderMemberRow(member: ConsoleMemberRow) {
        tr {
            td { +member.displayName }
            td { +member.kind }
            td { +(if (member.hasAccount) "yes" else "no") }
            td { renderGrants(member.grants) }
            td {
                if (member.pendingKey) {
                    status("pending", "queued")
                } else {
                    status("held", "live")
                }
            }
            td {
                when (member.online) {
                    null -> +"—"
                    true -> status("online", "live")
                    false -> status("offline", "offline")
                }
            }
        }
    }

    private fun FlowContent.renderGrants(grants: List<ConsoleGrant>) {
        if (grants.isEmpty()) {
            +"—"
        } else {
            grants.forEachIndexed { index, grant ->
                if (index > 0) +", "
                span("mono") { +grant.permission }
                grant.subject?.let { subject -> +" ($subject)" }
            }
        }
    }

    private fun FlowContent.renderMemberDevices(members: List<ConsoleMemberRow>) {
        if (members.isEmpty()) {
            p("empty") { +"No members." }
        } else {
            div("table-wrap") {
                table {
                    thead {
                        tr {
                            th { +"Member" }
                            th { +"Personal group" }
                            th { +"Device" }
                            th { +"Platform" }
                            th { +"Status" }
                            th { +"Last seen" }
                        }
                    }
                    tbody {
                        members.forEach { member -> renderMemberDeviceRows(member) }
                    }
                }
            }
        }
    }

    private fun TBODY.renderMemberDeviceRows(member: ConsoleMemberRow) {
        if (member.devices.isEmpty()) {
            tr {
                td { +member.displayName }
                td { +personalGroupLabel(member) }
                td("empty") { +"No devices" }
                td { +"—" }
                td { +"—" }
                td { +"—" }
            }
        } else {
            member.devices.forEach { device ->
                tr {
                    td { +member.displayName }
                    td { +personalGroupLabel(member) }
                    td {
                        val personalGroupId = member.personalGroupId
                        if (personalGroupId == null) {
                            +device.name
                        } else {
                            a(href = "/console/device/${device.id}?group=$personalGroupId") { +device.name }
                        }
                    }
                    td { +device.platform }
                    td { deviceStatus(device.online, device.revokedAt != null) }
                    td("mono") { +(device.lastSeenAt ?: "—") }
                }
            }
        }
    }

    private fun personalGroupLabel(member: ConsoleMemberRow): String =
        member.personalGroupName ?: if (member.hasAccount) "No personal space" else "—"

    private fun TBODY.renderInviteRow(invite: ConsoleInviteRow) {
        tr {
            td {
                status(
                    invite.state,
                    when (invite.state) {
                        "pending" -> "queued"
                        "accepted" -> "live"
                        else -> "offline"
                    },
                )
            }
            td { +invite.kind }
            td { +invite.createdBy }
            td("mono") { +invite.expiresAt }
            td { +(invite.acceptedBy ?: "—") }
            td("mono") { +(invite.acceptedAt ?: "—") }
        }
    }

    private fun FlowContent.renderLookupRow(row: ConsoleLookupRow) {
        section("section") {
            h2 { +"Group" }
            div("pane-grid") {
                div("pane-8") {
                    renderGroupDevices(row)
                    if (row.devices.isNotEmpty()) {
                        section("card") {
                            h3 { +"Send an action" }
                            renderActionForm(row.groupId, row.devices)
                        }
                    }
                }
                div("pane-4") {
                    renderIdentityCard(row)
                    renderDangerZone(row)
                }
            }
        }
    }

    private fun FlowContent.renderGroupDevices(row: ConsoleLookupRow) {
        section("card") {
            h3 { +"Devices" }
            if (row.devices.isEmpty()) {
                p("empty") { +"No devices." }
            } else {
                div("table-wrap") {
                    table {
                        thead {
                            tr {
                                th { +"Device" }
                                th { +"Platform" }
                                th { +"Status" }
                                th { +"Last seen" }
                                th { span("sr-only") { +"Actions" } }
                            }
                        }
                        tbody {
                            row.devices.forEach { renderGroupDeviceRow(it, row.groupId) }
                        }
                    }
                }
            }
        }
    }

    private fun TBODY.renderGroupDeviceRow(device: ConsoleDevice, groupId: String) {
        tr {
            td {
                a(href = "/console/device/${device.id}?group=$groupId") { +device.name }
            }
            td { +device.platform }
            td { deviceStatus(device.online, device.revokedAt != null) }
            td("mono") { +(device.lastSeenAt ?: "—") }
            td {
                a(href = "/console/device/${device.id}?group=$groupId") { +"Details" }
            }
        }
    }

    private fun FlowContent.renderIdentityCard(row: ConsoleLookupRow) {
        section("card") {
            h3 { +"Identity" }
            dl("kv") {
                kvText("Group id", row.groupId, mono = true)
                kvText("Member id", row.memberId, mono = true)
                kvText("Display name", row.displayName)
                kvText("Phone", row.fullPhone ?: row.maskedPhone ?: "—")
                kvText("Verified", if (row.verified) "yes" else "no")
                kvText("Status", row.accountStatus)
                kvText("Queue depth", row.queueDepth?.toString() ?: "—")
            }
            p { a(href = "/console/group/${row.groupId}") { +"Open group page" } }
            if (row.fullPhone == null && row.maskedPhone != null) {
                p {
                    a(href = "/console/lookup?query=${row.groupId}&reveal=1") { +"Reveal number" }
                }
            }
        }
    }

    private fun FlowContent.renderDangerZone(row: ConsoleLookupRow) {
        val masked = row.maskedPhone
        if (masked != null && row.accountStatus != "none") {
            section("danger-zone") {
                h3("danger-title") { +"Remove account" }
                p {
                    +("Deletes the group, its devices, its tokens and the account. " +
                        "The phone number can register again afterwards.")
                }
                form(action = "/console/account/remove", method = FormMethod.post, classes = "form") {
                    input(type = InputType.hidden, name = "group") { value = row.groupId }
                    input(type = InputType.hidden, name = "member") { value = row.memberId }
                    div("form-field") {
                        label("field-label") {
                            htmlFor = "confirm"
                            +"Type the last four digits ($masked) to confirm"
                        }
                        input(type = InputType.text, name = "confirm") {
                            id = "confirm"
                            classes = setOf("field-input")
                            required = true
                        }
                    }
                    div("form-actions") {
                        input(type = InputType.submit) {
                            classes = setOf("btn", "btn-danger")
                            value = "Remove account"
                        }
                    }
                }
            }
        }
    }

    private fun TBODY.renderPhoneRow(row: ConsolePhoneRow) {
        tr {
            td {
                a(href = "/console/device/${row.deviceId}?group=${row.groupId}") { +row.name }
            }
            td { +row.platform }
            td { phoneStatus(row) }
            td("mono") { +(row.lastSeenAt ?: "—") }
            td {
                a(href = "/console/lookup?query=${row.groupId}") {
                    span("mono ellipsis") {
                        attributes["title"] = row.groupId
                        +row.groupId
                    }
                }
            }
            td {
                val shown = row.fullPhone ?: row.maskedPhone
                +(shown ?: "—")
                if (row.fullPhone == null && row.maskedPhone != null) {
                    +" "
                    a(href = "/console/phones?reveal=${row.deviceId}") { +"reveal" }
                }
            }
            td {
                a(href = "/console/device/${row.deviceId}?group=${row.groupId}") {
                    classes = setOf("btn", "btn-secondary")
                    +"Send action"
                }
            }
        }
    }

    private fun TBODY.renderRecentDeviceRow(device: ConsoleRecentDevice) {
        tr {
            td {
                a(href = "/console/device/${device.id}?group=${device.groupId}") { +device.name }
            }
            td { +device.platform }
            td { deviceStatus(device.online, device.revoked) }
            td("mono") { +(device.lastSeenAt ?: "—") }
            td {
                a(href = "/console/lookup?query=${device.groupId}") {
                    span("mono ellipsis") {
                        attributes["title"] = device.groupId
                        +device.groupId
                    }
                }
            }
        }
    }

    private fun FlowContent.statCard(label: String, value: Int) {
        div("stat-card") {
            span("stat-value") { +value.toString() }
            span("stat-label") { +label }
        }
    }

    private fun FlowContent.deviceStatus(online: Boolean, revoked: Boolean) {
        when {
            revoked -> status("revoked", "offline")
            online -> status("online", "live")
            else -> status("offline", "offline")
        }
    }

    private fun FlowContent.phoneStatus(row: ConsolePhoneRow) {
        when {
            row.revoked -> status("revoked", "offline")
            row.online -> status("online", "live")
            else -> status("offline", "offline")
        }
    }

    private fun FlowContent.status(word: String, tone: String) {
        span(classes = "status status-$tone") {
            span("dot") {}
            +word
        }
    }

    private fun statusTone(state: String): String = when (state) {
        "queued" -> "queued"
        "failed" -> "failed"
        "online", "done", "delivered", "acked", "progress" -> "live"
        else -> "offline"
    }

    private fun TBODY.renderSpanRow(span: ConsoleSpan) {
        tr {
            td("mono") { +span.operation }
            td("mono") { +span.startedAt }
            td("mono") { +"${span.durationMs} ms" }
            td { status(span.status, if (span.status == "error") "failed" else "live") }
        }
    }

    private fun DL.kvText(label: String, value: String, mono: Boolean = false) {
        dt { +label }
        dd {
            if (mono) span("mono") { +value } else +value
        }
    }

    private fun DL.kvStatus(label: String, state: String) {
        dt { +label }
        dd { status(state, statusTone(state)) }
    }
}
