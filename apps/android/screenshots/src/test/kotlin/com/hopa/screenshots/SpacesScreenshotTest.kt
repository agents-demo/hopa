package com.hopa.screenshots

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.hopa.feature.spaces.SpacesLibraryScreen
import com.hopa.feature.spaces.SpacesUiState
import com.hopa.spaces.SpaceKind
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

    private fun space(
        id: String,
        title: String,
        glyph: String,
        version: Int = 1,
        kind: SpaceKind = SpaceKind.GAME,
        pinned: Boolean = false,
        openedAgo: Long? = null,
        createdAgo: Long = 0L,
    ): SpaceSummary {
        val now = System.currentTimeMillis()
        return SpaceSummary(
            id = id,
            title = title,
            prompt = "A $title, made for one phone.",
            createdAt = now - createdAgo,
            updatedAt = now - (openedAgo ?: createdAgo),
            version = version,
            glyph = glyph,
            kind = kind,
            pinned = pinned,
            lastOpenedAt = openedAgo?.let { now - it },
            schema = SpaceSummary.SCHEMA,
        )
    }

    @Test
    fun libraryWithSpaces() {
        val hour = 60L * 60L * 1000L
        val spaces = listOf(
            space(
                "11111111-7a2b-4c3d-9e8f-000000000001",
                "Tic-Tac-Toe",
                "\u26AB",
                pinned = true,
                openedAgo = 20L * 60L * 1000L,
            ),
            space(
                "2f9c4d1e-2222-4b6a-8a10-000000000002",
                "Emoji Match",
                "\uD83E\uDDE0",
                version = 2,
                pinned = true,
                openedAgo = 3L * hour,
            ),
            space(
                "3d7b8c2a-3333-4f5e-9b21-000000000003",
                "Unicorn Dice Race",
                "\uD83C\uDFB2",
                version = 2,
                openedAgo = 2L * hour,
            ),
            space(
                "4c6a9d3b-4444-4a7c-8d32-000000000004",
                "Mole Rush",
                "\uD83D\uDC39",
                version = 3,
                openedAgo = 30L * hour,
            ),
            space(
                "5b5f1e4c-5555-4d8b-9e43-000000000005",
                "Pomodoro",
                "\u23F3",
                kind = SpaceKind.TOOL,
                openedAgo = 26L * hour,
            ),
            space(
                "6a4e2f5d-6666-4e9a-8f54-000000000006",
                "Split the bill",
                "\uD83E\uDDFE",
                kind = SpaceKind.TOOL,
                openedAgo = 3L * 24L * hour,
            ),
            space(
                "7f3d1a6e-7777-4b0c-9a65-000000000007",
                "Snake",
                "\uD83D\uDC0D",
                openedAgo = 5L * 24L * hour,
            ),
            space(
                "8e2c0b7f-8888-4c1d-8b76-000000000008",
                "Weekly habit tracker",
                "\u2705",
                kind = SpaceKind.TOOL,
                openedAgo = 12L * 24L * hour,
            ),
            space(
                "9d1b9c8a-9999-4d2e-9c87-000000000009",
                "Space quiz",
                "\u2753",
                openedAgo = 18L * 24L * hour,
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
                    onRename = { _, _ -> },
                    onUndoDelete = {},
                    onEvent = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/spaces-library.png")
    }

    @Test
    fun libraryAsList() {
        val spaces = listOf(
            space(
                "11111111-1111-1111-1111-111111111111",
                "Tic-Tac-Toe",
                "\u26AB",
                pinned = true,
                openedAgo = 30L * 60L * 1000L,
            ),
            space(
                "33333333-3333-3333-3333-333333333333",
                "Unicorn Dice Race",
                "\uD83C\uDFB2",
                version = 2,
                openedAgo = 4L * 60L * 60L * 1000L,
            ),
        )
        compose.setContent {
            HopaTheme {
                SpacesLibraryScreen(
                    state = SpacesUiState(
                        spaces = spaces,
                        loading = false,
                        layout = com.hopa.feature.spaces.SpacesLayout.LIST,
                    ),
                    onBack = {},
                    onCreate = {},
                    onOpen = {},
                    onEdit = {},
                    onDuplicate = {},
                    onHistory = {},
                    onDelete = {},
                    onRename = { _, _ -> },
                    onUndoDelete = {},
                    onEvent = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/spaces-library-list.png")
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
                    onRename = { _, _ -> },
                    onUndoDelete = {},
                    onEvent = {},
                )
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/spaces-empty.png")
    }
}
