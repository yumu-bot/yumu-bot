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
    fun `all four dan tables start at zero dan`() {
        for (type in SkillMania7Dan.Type.entries) {
            val result = type.from(0.0)

            assertEquals(0.0, result.level, type.name)
            assertEquals("0", result.grade, type.name)
        }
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

    @Test
    fun `reform beginner one is easier than beginner three`() {
        val reform = SkillMania7Dan.Type.REFORM

        assertEquals(listOf("0", "-1", "-2", "-3", "1"), reform.grades.take(5))
        assertEquals(listOf(0.0, -1.0, -2.0, -3.0, 1.0), reform.levels.take(5))
        assertEquals(-1.0, reform.from(1.2).level)
        assertEquals("-1", reform.from(1.2).grade)
        assertEquals(-2.0, reform.from(2.0).level)
        assertEquals(-3.0, reform.from(3.0).level)
        assertEquals(1.0, SkillMania7Dan.Type.REFORM.from(3.4).level)
    }

}
