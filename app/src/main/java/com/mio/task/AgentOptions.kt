package com.mio.task

import com.mio.core.model.AgentBackend
import com.mio.core.model.ModelSource
import com.mio.core.model.ModelSourceRef
import com.mio.state.AgentChatController
import com.mio.state.ModelSourceCatalog

private fun AgentChatController.providers(backend: AgentBackend) =
    ModelSourceCatalog.candidatesFor(backend, channels.value.channels, modelProfiles())

/** 计划可以固定的模型服务。 */
internal fun AgentChatController.sourceOptions(backend: AgentBackend): List<ModelSourceRef> =
    if (!ModelSourceCatalog.supportsSource(backend)) emptyList()
    else listOf(ModelSourceRef(ModelSource.OFFICIAL_LOGIN)) + providers(backend).map { ModelSourceRef(ModelSource.PROVIDER, it.id, it.name) }

/** 该服务下已知的模型：请求编号与显示名。官方登录的列表需先探测。 */
internal fun AgentChatController.modelOptions(backend: AgentBackend, source: ModelSourceRef): List<Pair<String, String>> =
    if (source.source == ModelSource.PROVIDER) providers(backend).find { it.id == source.channelId }?.models.orEmpty().map { it.requestModelId to it.displayName }
    else sourceModels.value[backend.wire + "/" + source.storageKey].orEmpty().map { it.id to it.label }
