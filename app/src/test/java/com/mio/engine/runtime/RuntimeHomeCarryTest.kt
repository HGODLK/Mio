package com.mio.engine.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RuntimeHomeCarryTest {
    @get:Rule val folder = TemporaryFolder()
    private val files get() = folder.root
    private val base get() = File(files, "runtime")
    private val carry get() = File(files, "runtime-home-carry")
    private fun put(path: String, text: String) = File(files, path).run { parentFile!!.mkdirs(); writeText(text) }
    private fun subject() = RuntimeHomeCarry(base, carry)

    @Test fun 重装保留整个用户目录() {
        put("runtime/rootfs/root/.codex/auth.json", "登录")
        put("runtime/rootfs/root/workspace/a.txt", "文件")
        put("runtime/rootfs/opt/old", "旧")
        subject().retire()
        assertFalse(File(base, "rootfs").exists())
        put("runtime/rootfs/root/.profile", "默认")
        subject().restore()
        assertEquals("登录", File(base, "rootfs/root/.codex/auth.json").readText())
        assertEquals("文件", File(base, "rootfs/root/workspace/a.txt").readText())
        assertFalse(carry.exists())
    }

    @Test fun 中断后再次执行不覆盖已保留的数据() {
        put("runtime-home-carry/keep", "用户")
        put("runtime/rootfs/root/fresh", "新")
        subject().retire()
        assertEquals("用户", File(carry, "keep").readText())
        assertEquals("新", File(files, "runtime-home-carry.1/fresh").readText())
        put("runtime/rootfs/root/default", "默认")
        subject().restore()
        assertEquals("用户", File(base, "rootfs/root/keep").readText())
        assertEquals("新", File(files, "runtime-home-carry.1/fresh").readText())
        assertFalse(File(files, "runtime-home-carry.2").exists())
    }

    @Test fun 清理途中被杀时残缺环境不会被恢复而是继续清理() {
        put("runtime/runtime.retiring", "")
        put("runtime-home-carry/keep", "用户")
        put("runtime/rootfs/etc/partial", "残缺")
        assertTrue(subject().interrupted)
        subject().restore()
        assertFalse(File(base, "rootfs/root").exists())
        subject().retire()
        assertFalse(File(base, "rootfs").exists())
        assertFalse(subject().interrupted)
        assertEquals("用户", File(carry, "keep").readText())
    }

    @Test fun 重置先归位再清掉全部副本() {
        put("runtime-home-carry/.dsh/skills/a", "技能")
        put("runtime-home-carry.1/auth", "旧登录")
        subject().prepareReset()
        assertEquals("技能", File(base, "rootfs/root/.dsh/skills/a").readText())
        subject().forget()
        assertTrue(files.listFiles()!!.none { it.name.startsWith("runtime-home-carry") })
    }

    @Test fun 旧升级中断留下的用户目录也会保留() {
        put("runtime/home.carry/keep", "用户")
        subject().retire()
        assertEquals("用户", File(carry, "keep").readText())
    }

    @Test fun 没有待恢复数据时不动现有目录() {
        put("runtime/rootfs/root/a", "现有")
        subject().restore()
        assertEquals("现有", File(base, "rootfs/root/a").readText())
    }

    @Test fun 恢复阶段来自真实磁盘状态() {
        assertNull(subject().pending())
        put("runtime/runtime.retiring", "")
        assertEquals(RecoveryStage.CLEANING, subject().pending())
        File(base, "runtime.retiring").delete()
        put("runtime-home-carry/keep", "用户")
        assertEquals(RecoveryStage.UNPACKING, subject().pending())
        put("runtime/rootfs/etc/ok", "新")
        assertEquals(RecoveryStage.RESTORING, subject().pending())
        subject().restore()
        assertNull(subject().pending())
    }
}
