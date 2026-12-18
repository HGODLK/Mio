package com.deskone.core.model

data class BrowserTab(
    val id: String,
    val title: String = "新标签页",
    val url: String = "",
)

enum class BrowserLoadState { IDLE, LOADING, READY, ERROR }

data class BrowserUiState(
    val tabs: List<BrowserTab> = emptyList(),
    val activeTabId: String = "",
    val loadState: BrowserLoadState = BrowserLoadState.IDLE,
    val progress: Float = 0f,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
    val cdpRunning: Boolean = false,
    val cdpError: String? = null,
    val cdpClients: Int = 0,
) {
    val activeTab: BrowserTab? get() = tabs.firstOrNull { it.id == activeTabId }
}

data class CdpProxyState(
    val running: Boolean = false,
    val address: String = "127.0.0.1:9222",
    val socketName: String = "",
    val error: String? = null,
    val connectedClients: Int = 0,
)