package com.now.nowbot.model.skill

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SkillMania7DanTest {
    @Test
    fun `zero ln dimensions map to zero dan on 4k`() {
        val skills = listOf(5.0, 5.0, 5.0, 0.0, 0.0, 0.0)

        val result = SkillMania7Dan.from(SkillMania7Dan.lnType(4), skills)!!

        assertEquals("underjoy", result.name)
        assertEquals(0.0, result.level)
        assertEquals("0", result.grade)
    }

    @Test
    fun `zero ln dimensions map to zero dan on 7k`() {
        val skills = listOf(5.0, 5.0, 5.0, 0.0, 0.0, 0.0)

        val result = SkillMania7Dan.from(SkillMania7Dan.lnType(7), skills)!!

        assertEquals("ln", result.name)
        assertEquals(0.0, result.level)
        assertEquals("0", result.grade)
    }

    @Test
    fun `only the last quarter below one dan is labelled 1 minus`() {
        val quarter = 3.5 / 4.0

        assertEquals("0", SkillMania7Dan.Type.UNDERJOY_LN.from(quarter * 0.9).grade)
        assertEquals("0+", SkillMania7Dan.Type.UNDERJOY_LN.from(quarter * 1.1).grade)
        assertEquals("0++", SkillMania7Dan.Type.UNDERJOY_LN.from(quarter * 2.1).grade)
        assertEquals("1-", SkillMania7Dan.Type.UNDERJOY_LN.from(quarter * 3.1).grade)
        assertEquals(1.0, SkillMania7Dan.Type.UNDERJOY_LN.from(3.5).level)
    }

    @Test
    fun `positive ln values still map through the anchor table`() {
        val result = SkillMania7Dan.Type.UNDERJOY_LN.from(3.5)

        assertEquals(1.0, result.level)
        assertEquals("1", result.grade)
    }

}
