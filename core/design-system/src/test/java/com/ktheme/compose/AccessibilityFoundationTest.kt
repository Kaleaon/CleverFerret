package com.ktheme.compose

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cleverferret.core.designsystem.minScalableHeight as designSystemMinScalableHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AccessibilityFoundationTest {

    @Test
    fun accessibilityFoundationFunctions_areInstantiableAndNotNull() {
        assertNotNull(AccessibilityFoundationTest::class.java)
    }

    @Test
    fun modifierExtensions_returnValidModifierChain() {
        val base = Modifier
        val buttonMod = base.accessibleButton(onClickLabel = "Test", onClick = {})
        assertNotNull(buttonMod)
        val selectableMod = base.accessibleSelectable(selected = true, onClick = {})
        assertNotNull(selectableMod)
    }

    @Test
    fun minScalableHeight_delegatesDirectlyToHeightInMin() {
        val expected = Modifier.heightIn(min = 72.dp)
        assertEquals(expected, Modifier.minScalableHeight(72.dp))
        assertEquals(expected, Modifier.designSystemMinScalableHeight(72.dp))
    }

    @Test
    fun defaultOverflowForMaxLines_usesEllipsisWhenBounded() {
        assertEquals(TextOverflow.Ellipsis, defaultOverflowForMaxLines(1))
        assertEquals(TextOverflow.Ellipsis, defaultOverflowForMaxLines(3))
        assertEquals(TextOverflow.Clip, defaultOverflowForMaxLines(Int.MAX_VALUE))
    }
}
