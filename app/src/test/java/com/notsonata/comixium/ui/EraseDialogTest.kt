package com.notsonata.comixium.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import com.notsonata.comixium.ui.theme.ComixColors
import com.notsonata.comixium.ui.theme.ComixiumTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The slider that confirms erasing: only a drag all the way across (or TalkBack's action) does it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class EraseDialogTest {
    @get:Rule val compose = createComposeRule()

    private var confirmed = 0

    private fun slider() {
        compose.setContent {
            ComixiumTheme(ComixColors()) {
                Box(Modifier.padding(16.dp).width(320.dp)) { SlideToConfirm("Slide to delete", onConfirm = { confirmed++ }) }
            }
        }
    }

    @Test fun aDragAllTheWayConfirmsOnce() {
        slider()
        compose.onNodeWithTag("slide-to-confirm").performTouchInput { swipeRight(startX = left + 30f, endX = right, durationMillis = 400) }
        compose.waitForIdle()
        assertEquals(1, confirmed)
        // Done: dragging again does nothing more.
        compose.onNodeWithTag("slide-to-confirm").performTouchInput { swipeRight(startX = left + 30f, endX = right, durationMillis = 400) }
        compose.waitForIdle()
        assertEquals(1, confirmed)
    }

    @Test fun letGoHalfwayAndNothingHappens() {
        slider()
        compose.onNodeWithTag("slide-to-confirm").performTouchInput { swipeRight(startX = left + 30f, endX = centerX, durationMillis = 300) }
        compose.waitForIdle()
        assertEquals(0, confirmed)
    }

    @Test fun aTapOnTheTrackDoesNothing() {
        slider()
        compose.onNodeWithTag("slide-to-confirm").performTouchInput { click(center) }
        compose.waitForIdle()
        assertEquals(0, confirmed)
    }

    @Test fun talkBackCanConfirmIt() {
        slider()
        compose.onNodeWithTag("slide-to-confirm").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(1, confirmed)
    }
}
