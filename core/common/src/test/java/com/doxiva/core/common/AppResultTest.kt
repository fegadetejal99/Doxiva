package com.doxiva.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppResultTest {

    @Test
    fun `map transforms success value`() {
        val result: AppResult<Int> = AppResult.Success(21)
        val mapped = result.map { it * 2 }

        assertEquals(AppResult.Success(42), mapped)
        assertEquals(42, mapped.getOrNull())
    }

    @Test
    fun `map preserves error`() {
        val err = AppError.Storage("Missing file")
        val result: AppResult<Int> = AppResult.Error(err)
        val mapped = result.map { it * 2 }

        assertEquals(AppResult.Error(err), mapped)
        assertNull(mapped.getOrNull())
    }
}
