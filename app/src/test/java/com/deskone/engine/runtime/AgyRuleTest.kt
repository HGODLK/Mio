package com.deskone.engine.runtime

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgyRuleTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun onlyOwnRuleChanges() {
        val root = temp.root
        val rule = File(root, "root/.gemini/config/rules/deskone-system.md")
        syncAgyRule(root, "中文回答")
        assertTrue(rule.readText().contains("trigger: always_on"))
        syncAgyRule(root, "更新")
        assertTrue(rule.readText().endsWith("更新\n"))
        syncAgyRule(root, "")
        assertFalse(rule.exists())
        rule.writeText("自定义")
        syncAgyRule(root, "新规则")
        syncAgyRule(root, "")
        assertEquals("自定义", rule.readText())
    }
}
