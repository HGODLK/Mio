package com.deskone.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolchainCatalogTest {
    @Test fun catalogUsesUbuntuPackagesForAllFourRequestedToolchains() {
        val specs = ToolchainCatalog.all
        assertEquals(listOf("java", "go", "rust", "c"), specs.map { it.id })
        assertTrue("openjdk-21-jdk-headless" in specs.first { it.id == "java" }.packages)
        assertTrue("build-essential" in specs.first { it.id == "c" }.packages)
        assertTrue("rustc" in specs.first { it.id == "rust" }.packages)
    }

    @Test fun parsesDpkgInstalledSizeKbIntoBytesAndMissingAsNotInstalled() {
        val parsed = ToolchainCatalog.parseStatus("java=1\njava_kb=1234\ngo_kb=0\nc=1\nc_kb=2048\n")
        assertEquals(ToolchainPhase.INSTALLED, parsed["java"]!!.phase)
        assertEquals(1234L * 1024L, parsed["java"]!!.usedBytes)
        assertEquals(ToolchainPhase.NOT_INSTALLED, parsed["go"]!!.phase)
        assertEquals(0L, parsed["go"]!!.usedBytes)
        assertEquals(2048L * 1024L, parsed["c"]!!.usedBytes)
    }

    @Test fun scriptsNeverInstallAgentHostOrTouchTerminalTimeout() {
        val java = ToolchainCatalog.all.first { it.id == "java" }
        val script = ToolchainCatalog.installScript(java)
        assertTrue(script.contains("apt-get install -y --no-install-recommends openjdk-21-jdk-headless"))
        assertTrue(script.contains("DEBIAN_FRONTEND=noninteractive"))
        assertTrue(script.startsWith("export DEBIAN_FRONTEND"))
        assertEquals(false, script.contains("agent-host"))
    }
}
