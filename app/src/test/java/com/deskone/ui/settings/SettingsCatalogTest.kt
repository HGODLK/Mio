package com.deskone.ui.settings

import com.deskone.state.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设置页重做的纯逻辑：分类可见性、搜索定位、双栏/单栏返回规则与深链初始路由。 */
class SettingsCatalogTest {
    @Test
    fun visibleSectionsFollowRequiredOrderAndHideEmptyGeneral() {
        assertEquals(
            listOf(
                SettingsSection.APPEARANCE,
                SettingsSection.INTERACTION,
                SettingsSection.MODELS,
                SettingsSection.AGENTS,
                SettingsSection.PERSONALIZATION,
                SettingsSection.OFFICE,
                SettingsSection.FILES,
                SettingsSection.WORKSPACES,
                SettingsSection.DEVICES,
                SettingsSection.STORAGE,
                SettingsSection.RUNTIME,
                SettingsSection.ABOUT,
            ),
            SettingsCatalog.visibleSections,
        )
        assertEquals(
            listOf("外观", "通用", "模型服务", "Agent", "个性化", "Office", "文件与权限", "工作区", "设备", "存储与缓存", "运行环境", "关于"),
            SettingsCatalog.visibleSections.map { it.label },
        )
        // 通用当前没有任何功能项，不展示；以后增加通用搜索项会自动出现。
        assertFalse(SettingsCatalog.isVisible(SettingsSection.GENERAL))
        assertEquals(SettingsSection.APPEARANCE, SettingsCatalog.firstVisible())
        // 每个搜索项都指向可见分类，且 id 唯一。
        assertEquals(SettingsCatalog.entries.size, SettingsCatalog.entries.map { it.id }.toSet().size)
        SettingsCatalog.entries.forEach { entry ->
            assertTrue("${entry.id} 指向了不可见分类", SettingsCatalog.isVisible(entry.section))
            assertTrue(entry.title.isNotBlank())
            assertTrue(entry.description.isNotBlank())
        }
    }

    @Test
    fun searchMatchesChineseEnglishSynonymsAndKeepsTitleHitsFirst() {
        assertEquals("theme", SettingsCatalog.search("主题").first().id)
        assertTrue(SettingsCatalog.search("深色").any { it.id == "theme" })
        assertTrue(SettingsCatalog.search("DARK").any { it.id == "theme" })
        assertTrue(SettingsCatalog.search("api key").any { it.id == "providers" })
        assertTrue(SettingsCatalog.search("日志").any { it.id == "runtime-logs" })
        assertTrue(SettingsCatalog.search("C++").any { it.id == "toolchains" })
        assertTrue(SettingsCatalog.search("不存在的东西").isEmpty())
        assertTrue(SettingsCatalog.search("   ").isEmpty())
        assertEquals("ui-scale", SettingsCatalog.search("界面大小").first().id)
        // 搜索结果显示设置项所属分类，用于“搜索定位”。
        assertEquals(SettingsSection.RUNTIME, SettingsCatalog.search("技术日志").first().section)
        assertTrue(SettingsCatalog.search("技术日志").first().expandsLogs)
    }

    @Test
    fun routeBackRulesDifferBetweenWideAndPhone() {
        val category = SettingsRoute(SettingsSection.MODELS)
        val detail = SettingsRoute(SettingsSection.MODELS, ProviderDetailNew)

        // 平板双栏：分类主页是顶层，二级页退回分类主页。
        assertFalse(category.canGoBack(wide = true))
        assertNull(category.back(wide = true))
        assertTrue(detail.canGoBack(wide = true))
        assertEquals(category, detail.back(wide = true))

        // 手机单栏：分类页退回设置首页，二级页退回分类主页。
        assertTrue(category.canGoBack(wide = false))
        assertEquals(SettingsRoute(), category.back(wide = false))
        assertTrue(detail.canGoBack(wide = false))
        assertEquals(category, detail.back(wide = false))

        // 手机设置首页没有更上一层。
        assertFalse(SettingsRoute().canGoBack(wide = false))
        assertNull(SettingsRoute().back(wide = false))
    }

    @Test
    fun effectivePageFallsBackFromHiddenGeneralAndWideHome() {
        assertEquals(SettingsRoute(), SettingsRoute().effectivePage(wide = false))
        assertEquals(SettingsRoute(SettingsCatalog.firstVisible()), SettingsRoute().effectivePage(wide = true))
        assertEquals(
            SettingsRoute(SettingsCatalog.firstVisible()),
            SettingsRoute(SettingsSection.GENERAL).effectivePage(wide = true),
        )
        assertEquals(SettingsRoute(), SettingsRoute(SettingsSection.GENERAL).effectivePage(wide = false))
        assertEquals(
            SettingsRoute(SettingsSection.RUNTIME),
            SettingsRoute(SettingsSection.RUNTIME).effectivePage(wide = false),
        )
    }

    @Test
    fun initialRouteHonorsDeepLinksAndVisibleFallback() {
        val runtime = initialSettingsRoute(SettingsSection.ABOUT, "runtime")
        assertEquals(SettingsRoute(SettingsSection.RUNTIME), runtime.route)
        assertTrue(runtime.expandLogs)

        val providers = initialSettingsRoute(SettingsSection.GENERAL, "providers")
        assertEquals(SettingsRoute(SettingsSection.MODELS), providers.route)
        assertFalse(providers.expandLogs)

        assertEquals(SettingsRoute(), initialSettingsRoute(SettingsSection.GENERAL, null).route)
        assertEquals(
            SettingsRoute(SettingsSection.AGENTS),
            initialSettingsRoute(SettingsSection.AGENTS, null).route,
        )
    }

    @Test
    fun layoutBreakpointMatchesTabletAndPhone() {
        assertTrue(SettingsLayout.isWide(700f))
        assertTrue(SettingsLayout.isWide(1280f))
        assertFalse(SettingsLayout.isWide(699f))
        assertFalse(SettingsLayout.isWide(600f))
    }

    @Test
    fun providerDetailKeysRoundTripNewAndExistingProvider() {
        assertEquals(ProviderDetailNew, providerDetailKeyFor(null))
        assertEquals(ProviderEditorTarget.New, providerTargetFromDetail(ProviderDetailNew))

        val key = providerDetailKeyFor("provider-a")
        assertEquals("provider:provider-a", key)
        assertEquals(ProviderEditorTarget.Edit("provider-a"), providerTargetFromDetail(key))

        assertNull(providerTargetFromDetail(null))
        assertNull(providerTargetFromDetail("other"))
        assertNull(providerTargetFromDetail("provider:"))
    }
}