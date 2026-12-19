package com.hopa.capabilities.accessibility.overlay

import android.content.Context
import com.hopa.capabilities.R

/**
 * Every user-facing string the floating entry, its runners and its run
 * service show. The production factory resolves the `overlay_*` resources with
 * the installed brand; tests pass the same English templates directly.
 */
class OverlayTexts(
    val brand: String,
    val iconLabel: String,
    val micDisabled: String,
    val closeGlyph: String,
    val micError: String,
    val micAllow: String,
    val micDenied: String,
    val runningAsk: String,
    val runningGuide: String,
    val stopped: String,
    val screenReset: String,
    private val askPrefix: String,
    private val guidePrefix: String,
    val busy: String,
    val failed: String,
    val planNeedsApproval: String,
    private val leftAppFormat: String,
    val detailSeparator: String,
    val speakablePointer: String,
    val guideCantSee: String,
    val guideNotSure: String,
    val guideSkipOut: String,
    private val guidedLineFormat: String,
    private val leftGuideFormat: String,
    val guideSkipWhy: String,
    val guideNoRungWhy: String,
    private val guideFailedWhyFormat: String,
    val guideStepLimitWhy: String,
    val guideSourceWhy: String,
    private val noPathSuffixFormat: String,
    private val optionFormat: String,
    val guideChosenAnswer: String,
    val guideChosenAsk: String,
    val guideChosenStop: String,
    val guidePaymentSelf: String,
    private val tapLabelFormat: String,
    val tapSpot: String,
    private val typeFormat: String,
    private val swipeFormat: String,
    val swipeUp: String,
    val swipeDown: String,
    val swipeLeft: String,
    val swipeRight: String,
    val tapBack: String,
    val goHome: String,
    private val openAppFormat: String,
    private val openLinkFormat: String,
    val openLinkGeneric: String,
    val followStep: String,
    val serviceChannelName: String,
    val serviceChannelDescription: String,
    val serviceStop: String,
    val serviceTitle: String,
    val serviceText: String,
    val modelSettings: String = "Model settings",
    val guideUnavailable: String = "Guide needs HOPA on this phone",
    val noForeground: String = "I can't tell which app is in front, so I didn't run anything.",
    private val serverAskingFormat: String = "Asking %1\$s",
    private val serverAnsweredFormat: String = "Answered by %1\$s server \u2014 no taps",
    private val serverSetupHintFormat: String = "To let %1\$s tap for you, set up HOPA on this phone",
    val serverScreenSent: String = "Sent with what's on your screen",
    private val serverUnreachableFormat: String = "%1\$s server is not reachable.",
    private val serverSignInFormat: String = "Sign in to %1\$s first.",
    private val serverRefusedFormat: String = "%1\$s server refused that question.",
    private val serverNeedsHostFormat: String = "%1\$s has a question for you",
) {
    fun askLine(goal: String): String = askPrefix.format(goal.take(MAX_GOAL_CHARS))

    fun guideLine(goal: String): String = guidePrefix.format(goal.take(MAX_GOAL_CHARS))

    fun leftApp(label: String): String = leftAppFormat.format(label)

    fun guidedLine(text: String): String = guidedLineFormat.format(text)

    fun leftGuide(label: String): String = leftGuideFormat.format(label)

    fun guideFailedWhy(detail: String): String = guideFailedWhyFormat.format(detail)

    fun noPath(alternative: String): String = noPathSuffixFormat.format(alternative)

    fun option(option: String): String = optionFormat.format(option)

    fun tapLabel(label: String): String = tapLabelFormat.format(label)

    fun type(text: String): String = typeFormat.format(text)

    fun swipe(direction: String): String = swipeFormat.format(direction)

    fun openApp(app: String): String = openAppFormat.format(app)

    fun openLink(link: String): String = openLinkFormat.format(link)

    fun askingServer(): String = serverAskingFormat.format(brand)

    fun serverAnswered(): String = serverAnsweredFormat.format(brand)

    fun serverSetupHint(): String = serverSetupHintFormat.format(brand)

    fun serverUnreachable(): String = serverUnreachableFormat.format(brand)

    fun serverSignIn(): String = serverSignInFormat.format(brand)

    fun serverRefused(): String = serverRefusedFormat.format(brand)

    fun serverNeedsHost(): String = serverNeedsHostFormat.format(brand)

    companion object {
        const val MAX_GOAL_CHARS = 80

        fun from(
            context: Context,
            brand: String = context.getString(R.string.overlay_brand),
        ): OverlayTexts = OverlayTexts(
            brand = brand,
            iconLabel = context.getString(R.string.overlay_icon_label, brand),
            micDisabled = context.getString(R.string.overlay_mic_disabled, brand),
            closeGlyph = context.getString(R.string.overlay_close_glyph),
            micError = context.getString(R.string.overlay_mic_error),
            micAllow = context.getString(R.string.overlay_mic_allow),
            micDenied = context.getString(R.string.overlay_mic_denied),
            runningAsk = context.getString(R.string.overlay_running_ask),
            runningGuide = context.getString(R.string.overlay_running_guide),
            stopped = context.getString(R.string.overlay_stopped),
            screenReset = context.getString(R.string.overlay_screen_reset),
            askPrefix = context.getString(R.string.overlay_ask_prefix),
            guidePrefix = context.getString(R.string.overlay_guide_prefix),
            busy = context.getString(R.string.overlay_busy, brand),
            failed = context.getString(R.string.overlay_failed),
            planNeedsApproval = context.getString(R.string.overlay_plan_needs_approval),
            leftAppFormat = context.getString(R.string.overlay_left_app),
            detailSeparator = context.getString(R.string.overlay_detail_separator),
            speakablePointer = context.getString(R.string.overlay_speakable_pointer, brand),
            guideCantSee = context.getString(R.string.overlay_guide_cant_see, brand),
            guideNotSure = context.getString(R.string.overlay_guide_not_sure),
            guideSkipOut = context.getString(R.string.overlay_guide_skip_out),
            guidedLineFormat = context.getString(R.string.overlay_guide_guided_line),
            leftGuideFormat = context.getString(R.string.overlay_guide_left_why),
            guideSkipWhy = context.getString(R.string.overlay_guide_skip_why),
            guideNoRungWhy = context.getString(R.string.overlay_guide_no_rung_why),
            guideFailedWhyFormat = context.getString(R.string.overlay_guide_failed_why),
            guideStepLimitWhy = context.getString(R.string.overlay_guide_step_limit_why),
            guideSourceWhy = context.getString(R.string.overlay_guide_source_why),
            noPathSuffixFormat = context.getString(R.string.overlay_guide_no_path_suffix),
            optionFormat = context.getString(R.string.overlay_guide_option),
            guideChosenAnswer = context.getString(R.string.overlay_guide_chosen_answer),
            guideChosenAsk = context.getString(R.string.overlay_guide_chosen_ask),
            guideChosenStop = context.getString(R.string.overlay_guide_chosen_stop),
            guidePaymentSelf = context.getString(R.string.overlay_guide_payment_self),
            tapLabelFormat = context.getString(R.string.overlay_guide_tap_label),
            tapSpot = context.getString(R.string.overlay_guide_tap_spot),
            typeFormat = context.getString(R.string.overlay_guide_type),
            swipeFormat = context.getString(R.string.overlay_guide_swipe),
            swipeUp = context.getString(R.string.overlay_guide_swipe_up),
            swipeDown = context.getString(R.string.overlay_guide_swipe_down),
            swipeLeft = context.getString(R.string.overlay_guide_swipe_left),
            swipeRight = context.getString(R.string.overlay_guide_swipe_right),
            tapBack = context.getString(R.string.overlay_guide_back),
            goHome = context.getString(R.string.overlay_guide_home),
            openAppFormat = context.getString(R.string.overlay_guide_open_app),
            openLinkFormat = context.getString(R.string.overlay_guide_open_link),
            openLinkGeneric = context.getString(R.string.overlay_guide_open_link_generic),
            followStep = context.getString(R.string.overlay_guide_follow),
            serviceChannelName = context.getString(R.string.overlay_service_channel_name, brand),
            serviceChannelDescription = context.getString(R.string.overlay_service_channel_description, brand),
            serviceStop = context.getString(R.string.overlay_stop),
            serviceTitle = context.getString(R.string.overlay_service_title, brand),
            serviceText = context.getString(R.string.overlay_service_text),
            modelSettings = context.getString(R.string.overlay_model_settings),
            guideUnavailable = context.getString(R.string.overlay_guide_unavailable),
            noForeground = context.getString(R.string.overlay_no_foreground),
            serverAskingFormat = context.getString(R.string.overlay_server_asking),
            serverAnsweredFormat = context.getString(R.string.overlay_server_answered),
            serverSetupHintFormat = context.getString(R.string.overlay_server_setup_hint),
            serverScreenSent = context.getString(R.string.overlay_server_screen_sent),
            serverUnreachableFormat = context.getString(R.string.overlay_server_unreachable),
            serverSignInFormat = context.getString(R.string.overlay_server_sign_in),
            serverRefusedFormat = context.getString(R.string.overlay_server_refused),
            serverNeedsHostFormat = context.getString(R.string.overlay_server_needs_host),
        )
    }
}
