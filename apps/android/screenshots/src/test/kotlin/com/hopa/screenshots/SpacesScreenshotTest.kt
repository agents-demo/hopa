package com.hopa.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.hopa.feature.spaces.SpacesLibraryScreen
import com.hopa.feature.spaces.SpacesUiState
import com.hopa.spaces.SpaceSummary
import com.hopa.ui.theme.HopaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class SpacesScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun libraryWithSpaces() {
        val now = 1_796_500_000_000L
        val spaces = listOf(
            SpaceSummary(
                id = "11111111-1111-1111-1111-111111111111",
                title = "Unicorn dice race",
                prompt = "A two-player turn-based dice race with unicorns.",
                createdAt = now,
                updatedAt = now,
                version = 1, glyph = "\uD83C\uDFB2",
            ),
            SpaceSummary(
                id = "22222222-2222-2222-2222-222222222222",
                title = "Emoji memory",
                prompt = "A memory card game with emoji.",
                createdAt = now,
                updatedAt = now,
                version = 2, glyph = "\uD83E\uDDE0",
            ),
        )
        compose.setContent {
            HopaTheme {
                SpacesLibraryScreen(
                    state = SpacesUiState(spaces = spaces, loading = false),
                    onBack = {},
                    onCreate = {},
                    onOpen = {},
                    onEdit = {},
                    onDuplicate = {},
                    onHistory = {},
                    onDelete = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/spaces-library.png")
    }

    @Test
    fun emptyLibrary() {
        compose.setContent {
            HopaTheme {
                SpacesLibraryScreen(
                    state = SpacesUiState(spaces = emptyList(), loading = false),
                    onBack = {},
                    onCreate = {},
                    onOpen = {},
                    onEdit = {},
                    onDuplicate = {},
                    onHistory = {},
                    onDelete = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/spaces-empty.png")
    }
}
