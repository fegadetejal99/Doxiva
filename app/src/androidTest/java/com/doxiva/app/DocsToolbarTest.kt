package com.doxiva.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.doxiva.app.screens.DocsToolbar
import org.junit.Rule
import org.junit.Test

class DocsToolbarTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun responsiveWidthsAndFontScales() {
        val width = mutableStateOf(320)
        val scale = mutableStateOf(1f)
        val searching = mutableStateOf(false)
        var chosen = ""
        ui.setContent {
            val density = minOf(1f, ui.activity.resources.displayMetrics.widthPixels / 820f)
            CompositionLocalProvider(LocalDensity provides Density(density, scale.value)) {
                Box(Modifier.width(width.value.dp).testTag("toolbar")) {
                    DocsToolbar(searching.value, "All", searching.value, {}, { chosen = it }) {
                        Box(Modifier.size(48.dp).testTag("sort"))
                        Box(Modifier.size(48.dp).testTag("layout"))
                    }
                }
            }
        }
        for (w in listOf(280, 320, 339, 360, 412, 600, 800)) {
            for (font in listOf(1f, 1.5f, 2f)) for (search in listOf(false, true)) {
                ui.runOnIdle { width.value = w; scale.value = font; searching.value = search }
                val labels = if (search) listOf("All folders", "This folder", "Filters •")
                    else listOf("All", "Recent", "Favorites")
                val nodes = labels.map { ui.onNodeWithText(it) } +
                    listOf(ui.onNodeWithTag("sort"), ui.onNodeWithTag("layout"))
                val area = ui.onNodeWithTag("toolbar").fetchSemanticsNode().boundsInRoot
                val bounds = nodes.map { it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
                bounds.forEachIndexed { i, box ->
                    check(box.left >= area.left && box.right <= area.right)
                    check(bounds.take(i).none { it.overlaps(box) }) { "Overlap at $w dp, $font scale: $bounds" }
                }
                if (!search && w >= 339 && font == 1f) check(bounds.map { it.top }.distinct().size == 1)
            }
        }
        ui.onNodeWithText("This folder").performClick()
        ui.runOnIdle { check(chosen == "This folder") }
    }
}
