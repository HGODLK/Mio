package com.deskone.core.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class LegacyCredentialCleanupTest {
    @Test fun onlyLegacyModelKeysArePurged() {
        val keys = listOf("channel_key_abc", "channel_key_dsh-local", "dsh_web_cookie_v1", "other")
        assertEquals(listOf("channel_key_abc", "channel_key_dsh-local"), legacyModelSecretKeys(keys))
        // DSH 登录 cookie 不能被当成旧模型 Key 清掉
        assertEquals(emptyList<String>(), legacyModelSecretKeys(listOf("dsh_web_cookie_v1")))
    }

    @Test fun onlyLegacyModelPreferencesArePurged() {
        val keys = listOf("model_profiles", "selected_model", "effort_dsh-local", "selected_thread", "theme_light", "dsh_model")
        assertEquals(listOf("model_profiles", "selected_model", "effort_dsh-local"), legacyModelPreferenceKeys(keys))
        // 新版仍要用的偏好不在清理范围
        assertEquals(emptyList<String>(), legacyModelPreferenceKeys(listOf("dsh_model", "dsh_effort", "selected_thread", "theme_light")))
    }
}
