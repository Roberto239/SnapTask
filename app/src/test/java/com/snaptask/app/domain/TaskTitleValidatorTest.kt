package com.snaptask.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskTitleValidatorTest {

    @Test
    fun `empty title is invalid`() {
        assertFalse(TaskTitleValidator.isValid("   "))
    }

    @Test
    fun `normal title is valid`() {
        assertTrue(TaskTitleValidator.isValid("Купить молоко"))
    }

    @Test
    fun `normalize trims and collapses spaces`() {
        assertEquals("Купить молоко", TaskTitleValidator.normalize("  Купить   молоко  "))
    }

    @Test
    fun `title longer than max length is invalid`() {
        assertFalse(TaskTitleValidator.isValid("a".repeat(TaskTitleValidator.MAX_LENGTH + 1)))
    }

    @Test
    fun `title with max length is valid`() {
        assertTrue(TaskTitleValidator.isValid("a".repeat(TaskTitleValidator.MAX_LENGTH)))
    }
}
