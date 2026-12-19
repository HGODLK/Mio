import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { createServer } from 'node:http';
import { mkdtemp, readFile, rm, writeFile, unlink } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { credentialScopeOf, buildNativeChannelRow, putApiKey } from '../agent-host/lib/agents/api-keys.js';
import { CLAUDE_SLOT_ORDER, sourceModelPlan, resolveProviderActual } from '../agent-host/lib/agents/channels.js';
import * as vendor from '../agent-host/lib/vendor/agent-backends/agent-backends.mjs';

function fakeModule() {
  const tokens = new Map();
  return {
    ACP_PRESETS: [],
    fileChannelTokens: () => ({
      read: ref => tokens.get(ref),
      write: (ref, value) => tokens.set(ref, value),
      erase: ref => tokens.delete(ref),
    }),
    channelTokenRef: name => name,
    channelProfileSlug: name => name.trim().toLowerCase().replace(/[^a-z0-9]+/g, '-'),
    tokens,
  };
}

/** 可配置的假后端：每次 open 独立一份 models 状态，并记录 host/target/set 调用。 */
function fakeBackend(id, capture, config = {}) {
  const refused = config.refused ?? [];
  const ignored = config.ignored ?? [];
  return {
    id,
    descriptor: { label: id },
    async open(target, host) {
      const state = { model: config.model, options: config.options ?? [], setCalls: [], disposed: false };
      const session = {
        ref: { sessionId: `${id}-${capture.length + 1}` },
        cwd: target.cwd ?? host.cwd,
        status: 'idle',
        subscribe: () => () => {},
        history: async () => [],
        dispose: async () => { state.disposed = true; },
        submit: async () => ({ accepted: true }),
        capabilities: {
          models: {
            current: () => ({ model: state.model }),
            list: async () => state.options,
            set: async ({ model }) => {
              state.setCalls.push(model);
              if (refused.includes(model)) return { kind: 'refused', reason: 'test-refused' };
              if (!ignored.includes(model)) state.model = model;
              return { kind: 'switched' };
            },
          },
        },
      };
      capture.push({ host, target, session, state });
      return session;
    },
  };
}

async function setupHub(backendsConfig) {
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-source-models-'));
  const module = fakeModule();
  const capture = [];
  const backends = Object.fromEntries(Object.entries(backendsConfig).map(([id, config]) => [id, fakeBackend(id, capture, config)]));
  const hub = new AgentHub({
    dataRoot,
    cliEnv: { cachedEnv: () => ({ PATH: '/bin' }), resolve: async () => ({ env: { PATH: '/bin' } }) },
    load: async () => ({
      ...module,
      claudeBackend: backends.claude ?? fakeBackend('claude', capture, {}),
      codexBackend: backends.codex ?? fakeBackend('codex', capture, {}),
    }),
  });
  return { dataRoot, module, capture, hub };
}

async function writeChannels(dataRoot, channels) {
  await writeFile(join(dataRoot, 'model-channels.json'), JSON.stringify({ channels }));
}

function saveKey(module, dataRoot, channelId, key) {
  module.tokens.set(`dsh-go-ch-${credentialScopeOf(dataRoot)}-${channelId}`, key);
}

async function readSourceRow(entry, tokens) {
  const store = JSON.parse(await readFile(join(entry.host.dataDir, 'channels.json'), 'utf8'));
  assert.equal(store.active, 'source');
  assert.equal(store.channels.length, 1);
  const row = store.channels[0];
  const token = tokens.get(row.tokenRef);
  assert.ok(token, 'source token should exist in the token store');
  return { row, token };
}

async function mockUpstream(name) {
  const requests = [];
  const server = createServer((req, res) => {
    const chunks = [];
    req.on('data', chunk => chunks.push(chunk));
    req.on('end', () => {
      const raw = Buffer.concat(chunks).toString('utf8');
      let body;
      try { body = raw ? JSON.parse(raw) : null; } catch { body = raw; }
      requests.push({ method: req.method, url: req.url, headers: req.headers, body });
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({
        id: `resp-${name}-${requests.length}`, from: name, model: body?.model,
        content: [{ type: 'text', text: `from-${name}` }], output_text: `from-${name}`,
      }));
    });
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  const { port } = server.address();
  return {
    name, requests, root: `http://127.0.0.1:${port}`,
    close: () => new Promise(resolve => {
      server.closeAllConnections?.();
      server.close(() => resolve());
    }),
  };
}

async function postClaude(row, token, model) {
  const res = await fetch(`${row.baseUrl}/v1/messages`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', 'x-api-key': token, 'anthropic-version': '2023-06-01' },
    body: JSON.stringify({ model, max_tokens: 16, messages: [{ role: 'user', content: 'hi' }] }),
  });
  return { status: res.status, json: await res.json() };
}

async function postCodex(row, token, model) {
  const res = await fetch(`${row.baseUrl}/responses`, {
    method: 'POST',
    headers: { 'content-type': 'application/json', authorization: `Bearer ${token}` },
    body: JSON.stringify({ model, input: 'hi', stream: false }),
  });
  return { status: res.status, json: await res.json() };
}

const slugSuffix = channelId => createHash('sha256').update(channelId).digest('hex').slice(0, 8);

test('sourceModelPlan 生成 codex/claude 计划，resolveProviderActual 不伪造未知模型', () => {
  assert.deepEqual(CLAUDE_SLOT_ORDER, ['default', 'sonnet', 'opus', 'haiku']);

  const codex = sourceModelPlan('codex', { models: ['gpt-a', ' ', 'gpt-b', 'gpt-a'], modelSlots: { default: 'gpt-b' } });
  assert.deepEqual(codex.allowed, [
    { id: 'gpt-b', label: 'gpt-b', actual: 'gpt-b' },
    { id: 'gpt-a', label: 'gpt-a', actual: 'gpt-a' },
  ]);
  assert.equal(codex.defaultRequest, 'gpt-b');
  assert.equal(codex.defaultActual, 'gpt-b');

  const claude = sourceModelPlan('claude', { models: ['m1', 'm2', 'm3', 'm4', 'm5'], modelSlots: { default: 'm3' } });
  assert.deepEqual(claude.allowed, [
    { id: 'default', label: 'm3', actual: 'm3' },
    { id: 'sonnet', label: 'm1', actual: 'm1' },
    { id: 'opus', label: 'm2', actual: 'm2' },
    { id: 'haiku', label: 'm4', actual: 'm4' },
  ]);
  assert.equal(claude.defaultRequest, 'default');
  assert.equal(claude.defaultActual, 'm3');
  assert.deepEqual(claude.slotMap, { default: 'm3', sonnet: 'm1', opus: 'm2', haiku: 'm4' });

  const two = sourceModelPlan('claude', { models: ['x', 'y'] });
  assert.deepEqual(two.allowed.map(option => [option.id, option.label, option.actual]), [
    ['default', 'x', 'x'], ['sonnet', 'y', 'y'],
  ]);
  assert.deepEqual(two.slotMap, { default: 'x', sonnet: 'y', opus: 'x', haiku: 'x' });

  assert.deepEqual(sourceModelPlan('gemini', { models: ['x'] }).allowed, []);
  assert.deepEqual(sourceModelPlan('codex', { models: [] }).allowed, []);
  assert.deepEqual(sourceModelPlan('claude', { models: [] }).allowed, []);

  const plan = claude;
  assert.equal(resolveProviderActual('codex', codex, 'gpt-b'), 'gpt-b');
  assert.equal(resolveProviderActual('claude', plan, 'sonnet'), 'm1');
  assert.equal(resolveProviderActual('claude', plan, 'm3'), 'm3');
  assert.equal(resolveProviderActual('claude', plan, 'claude-3-5-sonnet-20241022'), 'm1');
  assert.equal(resolveProviderActual('claude', plan, 'CLAUDE-OPUS-4'), 'm2');
  assert.equal(resolveProviderActual('claude', plan, 'claude-haiku-latest'), 'm4');
  assert.equal(resolveProviderActual('claude', plan, 'claude-builtin-x'), 'claude-builtin-x');
  assert.equal(resolveProviderActual('claude', plan, 'm9'), 'm9');
  assert.equal(resolveProviderActual('claude', two, 'opus'), 'x');
  assert.equal(resolveProviderActual('claude', two, 'claude-opus-4'), 'x');
  assert.equal(resolveProviderActual('claude', { allowed: [], slotMap: {} }, 'sonnet'), 'sonnet');
});

test('Claude 渠道行按排序模型生成 canonical 槽位 env 与 models 映射', () => {
  const direct = buildNativeChannelRow({}, 'claude', {
    id: 'relay', name: 'Relay', url: 'https://relay.example/', model: 'gpt-a',
    models: ['gpt-a', 'gpt-b'], modelSlots: { default: 'gpt-a' },
    headers: { 'X-Test': '1' }, extraEnv: { EXTRA_FLAG: 'yes', ANTHROPIC_MODEL: 'old' }, gateway: false,
  }, 'tok');
  assert.equal(direct.baseUrl, 'https://relay.example');
  assert.equal(direct.tokenRef, 'tok');
  assert.equal(direct.env.ANTHROPIC_MODEL, 'gpt-a');
  assert.equal(direct.env.ANTHROPIC_DEFAULT_SONNET_MODEL, 'gpt-b');
  assert.equal(direct.env.ANTHROPIC_DEFAULT_OPUS_MODEL, 'gpt-a');
  assert.equal(direct.env.ANTHROPIC_DEFAULT_HAIKU_MODEL, 'gpt-a');
  assert.equal(direct.env.EXTRA_FLAG, 'yes');
  assert.equal(direct.env.ANTHROPIC_CUSTOM_HEADERS, 'X-Test: 1');
  assert.deepEqual(direct.models, {
    'gpt-a': 'gpt-a', 'gpt-b': 'gpt-b',
    default: 'gpt-a', sonnet: 'gpt-b', opus: 'gpt-a', haiku: 'gpt-a',
  });

  // modelSlots.default 在渠道模型内时排到最前；缺失槽位回退首个模型，不再全部落到第一个。
  const ordered = buildNativeChannelRow({}, 'claude', {
    id: 'relay', name: 'Relay', url: 'https://relay.example', model: 'gpt-a',
    models: ['gpt-a', 'gpt-b', 'gpt-c'], modelSlots: { default: 'gpt-b' },
    extraEnv: { EXTRA_FLAG: 'yes' }, gateway: true,
  }, 'tok');
  assert.equal(ordered.env.ANTHROPIC_MODEL, 'gpt-b');
  assert.equal(ordered.env.ANTHROPIC_DEFAULT_SONNET_MODEL, 'gpt-a');
  assert.equal(ordered.env.ANTHROPIC_DEFAULT_OPUS_MODEL, 'gpt-c');
  assert.equal(ordered.env.ANTHROPIC_DEFAULT_HAIKU_MODEL, 'gpt-b');
  assert.equal(ordered.env.EXTRA_FLAG, 'yes');
  assert.equal(ordered.env.ANTHROPIC_CUSTOM_HEADERS, undefined);

  const five = buildNativeChannelRow({}, 'claude', {
    id: 'relay', name: 'Relay', url: 'https://relay.example', models: ['m1', 'm2', 'm3', 'm4', 'm5'],
  }, 'tok');
  assert.deepEqual(Object.keys(five.models).sort(), ['default', 'haiku', 'm1', 'm2', 'm3', 'm4', 'opus', 'sonnet']);
  assert.equal(five.models.haiku, 'm4');
  assert.equal(five.models.m5, undefined);
  assert.equal(five.env.ANTHROPIC_DEFAULT_HAIKU_MODEL, 'm4');

  // 旧式只传单个 model 的 putApiKey 路径仍能生成完整映射。
  const legacy = buildNativeChannelRow({}, 'claude', { id: 'old', name: 'Old', url: 'https://relay.example', model: 'only-model' }, 'tok');
  assert.equal(legacy.env.ANTHROPIC_MODEL, 'only-model');
  assert.equal(legacy.env.ANTHROPIC_DEFAULT_SONNET_MODEL, 'only-model');
  assert.equal(legacy.models.default, 'only-model');
  assert.equal(legacy.models['only-model'], 'only-model');
});

test('putApiKey 全局路径写入的 Claude 行也带 canonical env 与 models 映射', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'deskone-put-key-'));
  try {
    putApiKey(vendor, 'claude', dir, {
      id: 'relay', name: 'Relay', key: 'sk-test', url: 'https://relay.example',
      model: 'gpt-a', models: ['gpt-a', 'gpt-b'], modelSlots: { default: 'gpt-a' },
      extraEnv: { EXTRA_FLAG: 'yes' }, gateway: true,
    }, undefined);
    const store = JSON.parse(await readFile(join(dir, 'channels.json'), 'utf8'));
    assert.equal(store.active, 'relay');
    const row = store.channels[0];
    assert.equal(row.env.ANTHROPIC_MODEL, 'gpt-a');
    assert.equal(row.env.ANTHROPIC_DEFAULT_SONNET_MODEL, 'gpt-b');
    assert.equal(row.env.EXTRA_FLAG, 'yes');
    assert.deepEqual(row.models, {
      'gpt-a': 'gpt-a', 'gpt-b': 'gpt-b',
      default: 'gpt-a', sonnet: 'gpt-b', opus: 'gpt-a', haiku: 'gpt-a',
    });
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test('Codex 服务商来源强制渠道模型、裁剪 capabilities 并校验 setModel', async () => {
  const { dataRoot, module, capture, hub } = await setupHub({
    codex: {
      model: 'gpt-5-codex',
      options: [{ id: 'gpt-5-codex', label: 'GPT-5 Codex' }, { id: 'glm-4.6', label: 'GLM 4.6' }],
      ignored: ['kimi-k2'], refused: ['refused-model'],
    },
  });
  try {
    saveKey(module, dataRoot, 'codex-a', 'key-a');
    await writeChannels(dataRoot, [{
      id: 'codex-a', name: 'Codex A', endpoints: { responses: 'https://relay.example/v1' },
      models: ['glm-4.6', 'deepseek-v4.1', 'kimi-k2', 'refused-model'], modelSlots: { default: 'deepseek-v4.1' },
    }]);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'provider', channelId: 'codex-a' } });
    const fake = capture[0];
    assert.equal(fake.state.model, 'deepseek-v4.1');
    assert.deepEqual(fake.state.setCalls, ['deepseek-v4.1']);

    const caps = await hub.capabilities(key);
    assert.deepEqual(caps.source, { kind: 'provider', channelId: 'codex-a', channelName: 'Codex A' });
    assert.equal(caps.models.current, 'deepseek-v4.1');
    assert.deepEqual(caps.models.options, [
      { id: 'deepseek-v4.1', label: 'deepseek-v4.1' },
      { id: 'glm-4.6', label: 'glm-4.6' },
      { id: 'kimi-k2', label: 'kimi-k2' },
      { id: 'refused-model', label: 'refused-model' },
    ]);
    assert.equal(caps.models.options.some(option => option.id === 'gpt-5-codex'), false);

    // 内置 GPT 不在来源内：直接报错且不调用后端。
    await assert.rejects(hub.setModel(key, 'gpt-5-codex'), error => error.code === 'model-not-in-source');
    assert.deepEqual(fake.state.setCalls, ['deepseek-v4.1']);

    assert.deepEqual(await hub.setModel(key, 'glm-4.6'), { kind: 'switched' });
    assert.equal(fake.state.model, 'glm-4.6');
    assert.equal((await hub.capabilities(key)).models.current, 'glm-4.6');

    // 后端 refused 原样返回。
    const refused = await hub.setModel(key, 'refused-model');
    assert.equal(refused.kind, 'refused');
    assert.equal(refused.reason, 'test-refused');
    assert.equal((await hub.capabilities(key)).models.current, 'glm-4.6');

    // 后端回报成功但 current 没有变成所选模型：抛 model-source-mismatch 并回滚。
    await assert.rejects(hub.setModel(key, 'kimi-k2'), error => error.code === 'model-source-mismatch');
    assert.equal((await hub.capabilities(key)).models.current, 'glm-4.6');
    assert.equal(fake.state.model, 'glm-4.6');
    assert.deepEqual(fake.state.setCalls, ['deepseek-v4.1', 'glm-4.6', 'refused-model', 'kimi-k2', 'glm-4.6']);

    // 后端当前模型漂移到来源外时如实返回，不冒充仍在来源内。
    fake.state.model = 'gpt-5-codex';
    const drifted = await hub.capabilities(key);
    assert.equal(drifted.models.current, 'gpt-5-codex');
    assert.deepEqual(drifted.models.options.map(option => option.id), ['deepseek-v4.1', 'glm-4.6', 'kimi-k2', 'refused-model']);
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  }
});

test('Claude 服务商来源只暴露前四个渠道模型槽位，强制回 default 并校验 setModel', async () => {
  const { dataRoot, module, capture, hub } = await setupHub({
    claude: {
      model: 'claude-builtin-unknown',
      options: [{ id: 'claude-sonnet-4-5', label: 'Claude Sonnet 4.5' }],
    },
  });
  try {
    saveKey(module, dataRoot, 'claude-a', 'key-a');
    await writeChannels(dataRoot, [{
      id: 'claude-a', name: 'Claude A', endpoints: { anthropic: 'https://relay.example' },
      models: ['m1', 'm2', 'm3', 'm4', 'm5'],
    }]);
    const key = await hub.start({ backendId: 'claude', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'provider', channelId: 'claude-a' } });
    const fake = capture[0];
    assert.equal(fake.state.model, 'default');
    assert.deepEqual(fake.state.setCalls, ['default']);

    let caps = await hub.capabilities(key);
    assert.equal(caps.models.current, 'm1');
    assert.deepEqual(caps.models.options, [
      { id: 'default', label: 'm1' },
      { id: 'sonnet', label: 'm2' },
      { id: 'opus', label: 'm3' },
      { id: 'haiku', label: 'm4' },
    ]);
    assert.equal(caps.source.kind, 'provider');

    assert.deepEqual(await hub.setModel(key, 'sonnet'), { kind: 'switched' });
    assert.equal(fake.state.model, 'sonnet');
    caps = await hub.capabilities(key);
    assert.equal(caps.models.current, 'm2');

    // 内置 Claude 模型与真实模型 ID 都不是 Claude 来源可寻址的 id。
    const before = fake.state.setCalls.length;
    await assert.rejects(hub.setModel(key, 'claude-3-5-sonnet-latest'), error => error.code === 'model-not-in-source');
    await assert.rejects(hub.setModel(key, 'm2'), error => error.code === 'model-not-in-source');
    assert.equal(fake.state.setCalls.length, before);

    assert.deepEqual(await hub.setModel(key, 'default'), { kind: 'switched' });
    assert.equal((await hub.capabilities(key)).models.current, 'm1');

    // 渠道被删除后 capabilities 仍基于会话打开时的计划安全返回。
    await unlink(join(dataRoot, 'model-channels.json'));
    caps = await hub.capabilities(key);
    assert.equal(caps.models.current, 'm1');
    assert.deepEqual(caps.models.options.map(option => option.id), ['default', 'sonnet', 'opus', 'haiku']);
    assert.equal((await hub.liveSessions())[0].model, null);
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  }
});

test('Claude 强制模型按 default→真实模型回退，全部失败拒绝进入 Ready；无模型渠道提前报错', async () => {
  const channel = {
    id: 'claude-a', name: 'Claude A', endpoints: { anthropic: 'https://relay.example' }, models: ['m1', 'm2'],
  };
  // default 被拒绝后尝试渠道首个真实模型。
  const fallback = await setupHub({ claude: { model: 'claude-builtin-unknown', refused: ['default'] } });
  try {
    saveKey(fallback.module, fallback.dataRoot, 'claude-a', 'key-a');
    await writeChannels(fallback.dataRoot, [channel]);
    const key = await fallback.hub.start({ backendId: 'claude', target: { kind: 'create', cwd: fallback.dataRoot }, source: { kind: 'provider', channelId: 'claude-a' } });
    assert.equal(fallback.capture[0].state.model, 'm1');
    assert.deepEqual(fallback.capture[0].state.setCalls, ['default', 'm1']);
    assert.equal((await fallback.hub.capabilities(key)).models.current, 'm1');
  } finally {
    await fallback.hub.dispose();
    await rm(fallback.dataRoot, { recursive: true, force: true });
  }

  // default 被拒绝且真实模型不生效：source-model-unconfirmed，会话被清理。
  const failed = await setupHub({ claude: { model: 'claude-builtin-unknown', refused: ['default'], ignored: ['m1'] } });
  try {
    saveKey(failed.module, failed.dataRoot, 'claude-a', 'key-a');
    await writeChannels(failed.dataRoot, [channel]);
    await assert.rejects(
      failed.hub.start({ backendId: 'claude', target: { kind: 'create', cwd: failed.dataRoot }, source: { kind: 'provider', channelId: 'claude-a' } }),
      error => error.code === 'source-model-unconfirmed' && /模型/.test(error.message),
    );
    assert.deepEqual(failed.capture[0].state.setCalls, ['default', 'm1']);
    assert.equal(failed.capture[0].state.disposed, true);
    assert.deepEqual(failed.hub.liveSessions(), []);
  } finally {
    await failed.hub.dispose();
    await rm(failed.dataRoot, { recursive: true, force: true });
  }

  // 渠道没有有效模型：在打开会话前报 source-has-no-models。
  const empty = await setupHub({ claude: { model: 'claude-builtin-unknown' } });
  try {
    saveKey(empty.module, empty.dataRoot, 'claude-a', 'key-a');
    await writeChannels(empty.dataRoot, [{ ...channel, models: ['', '   '] }]);
    await assert.rejects(
      empty.hub.start({ backendId: 'claude', target: { kind: 'create', cwd: empty.dataRoot }, source: { kind: 'provider', channelId: 'claude-a' } }),
      error => error.code === 'source-has-no-models' && /模型/.test(error.message),
    );
    assert.equal(empty.capture.length, 0);
    assert.deepEqual(empty.hub.liveSessions(), []);
  } finally {
    await empty.hub.dispose();
    await rm(empty.dataRoot, { recursive: true, force: true });
  }
});

test('官方与旧来源不经过渠道强制，也不限制 vendor 模型选项', async () => {
  const { dataRoot, module, capture, hub } = await setupHub({
    codex: { model: 'gpt-5-codex', options: [{ id: 'gpt-5-codex', label: 'GPT-5 Codex' }, { id: 'glm-4.6', label: 'GLM 4.6' }] },
    claude: { model: 'claude-sonnet-4-5', options: [{ id: 'claude-sonnet-4-5', label: 'Claude Sonnet 4.5' }, { id: 'claude-opus-4-1', label: 'Claude Opus 4.1' }] },
  });
  try {
    saveKey(module, dataRoot, 'codex-a', 'key-a');
    await writeChannels(dataRoot, [{
      id: 'codex-a', name: 'Codex A', endpoints: { responses: 'https://relay.example/v1' },
      models: ['deepseek-v4.1'], modelSlots: { default: 'deepseek-v4.1' },
    }]);
    const official = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'official' } });
    assert.deepEqual(capture[0].state.setCalls, []);
    assert.equal(capture[0].state.model, 'gpt-5-codex');
    let caps = await hub.capabilities(official);
    assert.deepEqual(caps.source, { kind: 'official' });
    assert.equal(caps.models.current, 'gpt-5-codex');
    assert.deepEqual(caps.models.options, [{ id: 'gpt-5-codex', label: 'GPT-5 Codex' }, { id: 'glm-4.6', label: 'GLM 4.6' }]);
    assert.deepEqual(await hub.setModel(official, 'glm-4.6'), { kind: 'switched' });
    assert.equal(capture[0].state.model, 'glm-4.6');

    // 旧来源（无 source）沿用后端自身选项，不走渠道校验。
    const legacy = await hub.start({ backendId: 'claude', target: { kind: 'create', cwd: dataRoot } });
    assert.deepEqual(capture[1].state.setCalls, []);
    assert.equal(capture[1].state.model, 'claude-sonnet-4-5');
    caps = await hub.capabilities(legacy);
    assert.equal(caps.source, undefined);
    assert.equal(caps.models.current, 'claude-sonnet-4-5');
    assert.deepEqual(caps.models.options, [
      { id: 'claude-sonnet-4-5', label: 'Claude Sonnet 4.5' },
      { id: 'claude-opus-4-1', label: 'Claude Opus 4.1' },
    ]);
    assert.deepEqual(await hub.setModel(legacy, 'claude-opus-4-1'), { kind: 'switched' });
    assert.equal(capture[1].state.model, 'claude-opus-4-1');
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  }
});

test('Codex 来源会话经独立 slug 网关命中所选上游，切换渠道后改道', async () => {
  const mockA = await mockUpstream('A');
  const mockB = await mockUpstream('B');
  const { dataRoot, module, capture, hub } = await setupHub({ codex: { model: 'gpt-5-codex', options: [{ id: 'gpt-5-codex', label: 'GPT-5 Codex' }] } });
  try {
    saveKey(module, dataRoot, 'relay-a', 'real-key-a');
    saveKey(module, dataRoot, 'relay-b', 'real-key-b');
    await writeChannels(dataRoot, [
      {
        id: 'relay-a', name: 'Relay A', endpoints: { responses: `${mockA.root}/v1` },
        models: ['alpha-1', 'alpha-2', 'alpha-3'], modelSlots: { default: 'alpha-2' },
        transport: 'gateway', authHeader: 'bearer',
      },
      {
        id: 'relay-b', name: 'Relay B', endpoints: { responses: `${mockB.root}/v1` },
        models: ['beta-1', 'beta-2'], transport: 'gateway', authHeader: 'bearer',
      },
    ]);
    const keyA = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'provider', channelId: 'relay-a' } });
    assert.equal(capture[0].state.model, 'alpha-2');
    assert.equal((await hub.capabilities(keyA)).models.current, 'alpha-2');
    const a = await readSourceRow(capture[0], module.tokens);
    assert.equal(a.row.baseUrl, `http://127.0.0.1:${new URL(a.row.baseUrl).port}/gw/codex-src-${slugSuffix('relay-a')}/v1`);
    assert.notEqual(a.token, 'real-key-a');
    assert.equal(Object.keys(a.row.models)[0], 'alpha-2');
    const resA = await postCodex(a.row, a.token, capture[0].state.model);
    assert.equal(resA.status, 200);
    assert.equal(resA.json.from, 'A');
    assert.equal(mockA.requests.length, 1);
    assert.equal(mockB.requests.length, 0);
    assert.equal(mockA.requests[0].url, '/v1/responses');
    assert.equal(mockA.requests[0].headers.authorization, 'Bearer real-key-a');
    assert.equal(mockA.requests[0].body.model, 'alpha-2');

    const keyB = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'provider', channelId: 'relay-b' } });
    assert.equal(capture[1].state.model, 'beta-1');
    assert.equal((await hub.capabilities(keyB)).models.current, 'beta-1');
    const b = await readSourceRow(capture[1], module.tokens);
    assert.equal(b.row.baseUrl, `http://127.0.0.1:${new URL(b.row.baseUrl).port}/gw/codex-src-${slugSuffix('relay-b')}/v1`);
    assert.notEqual(b.row.baseUrl, a.row.baseUrl);
    const resB = await postCodex(b.row, b.token, capture[1].state.model);
    assert.equal(resB.status, 200);
    assert.equal(resB.json.from, 'B');
    assert.equal(mockA.requests.length, 1);
    assert.equal(mockB.requests.length, 1);
    assert.equal(mockB.requests[0].url, '/v1/responses');
    assert.equal(mockB.requests[0].headers.authorization, 'Bearer real-key-b');
    assert.equal(mockB.requests[0].body.model, 'beta-1');
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
    await mockA.close();
    await mockB.close();
  }
});

test('Claude 来源会话经 canonical env 与独立 slug 网关命中所选上游，切换渠道后改道', async () => {
  const mockA = await mockUpstream('A');
  const mockB = await mockUpstream('B');
  const { dataRoot, module, capture, hub } = await setupHub({
    claude: { model: 'claude-builtin-unknown', options: [{ id: 'claude-sonnet-4-5', label: 'Claude Sonnet 4.5' }] },
  });
  try {
    saveKey(module, dataRoot, 'relay-a', 'real-key-a');
    saveKey(module, dataRoot, 'relay-b', 'real-key-b');
    await writeChannels(dataRoot, [
      {
        id: 'relay-a', name: 'Relay A', endpoints: { anthropic: mockA.root },
        models: ['alpha-1', 'alpha-2', 'alpha-3', 'alpha-4', 'alpha-5'], modelSlots: { default: 'alpha-2' },
        transport: 'gateway', authHeader: 'bearer',
      },
      {
        id: 'relay-b', name: 'Relay B', endpoints: { anthropic: mockB.root },
        models: ['beta-1', 'beta-2'], modelSlots: { default: 'beta-1' },
        transport: 'gateway', authHeader: 'bearer',
      },
    ]);
    const keyA = await hub.start({ backendId: 'claude', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'provider', channelId: 'relay-a' } });
    assert.equal(capture[0].state.model, 'default');
    let caps = await hub.capabilities(keyA);
    assert.equal(caps.models.current, 'alpha-2');
    assert.deepEqual(caps.models.options, [
      { id: 'default', label: 'alpha-2' },
      { id: 'sonnet', label: 'alpha-1' },
      { id: 'opus', label: 'alpha-3' },
      { id: 'haiku', label: 'alpha-4' },
    ]);
    const a = await readSourceRow(capture[0], module.tokens);
    assert.equal(a.row.baseUrl, `http://127.0.0.1:${new URL(a.row.baseUrl).port}/gw/claude-src-${slugSuffix('relay-a')}`);
    assert.equal(a.row.env.ANTHROPIC_MODEL, 'alpha-2');
    assert.equal(a.row.env.ANTHROPIC_DEFAULT_SONNET_MODEL, 'alpha-1');
    assert.equal(a.row.env.ANTHROPIC_DEFAULT_OPUS_MODEL, 'alpha-3');
    assert.equal(a.row.env.ANTHROPIC_DEFAULT_HAIKU_MODEL, 'alpha-4');
    assert.equal(a.row.models.default, 'alpha-2');
    assert.equal(a.row.models.sonnet, 'alpha-1');
    assert.equal(a.row.models['alpha-4'], 'alpha-4');
    assert.equal(a.row.models['alpha-5'], undefined);
    assert.notEqual(a.token, 'real-key-a');
    const resA = await postClaude(a.row, a.token, a.row.env.ANTHROPIC_MODEL);
    assert.equal(resA.status, 200);
    assert.equal(resA.json.from, 'A');
    assert.equal(mockA.requests.length, 1);
    assert.equal(mockB.requests.length, 0);
    assert.equal(mockA.requests[0].url, '/v1/messages');
    assert.equal(mockA.requests[0].headers.authorization, 'Bearer real-key-a');
    assert.equal(mockA.requests[0].body.model, 'alpha-2');

    const keyB = await hub.start({ backendId: 'claude', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'provider', channelId: 'relay-b' } });
    assert.equal(capture[1].state.model, 'default');
    caps = await hub.capabilities(keyB);
    assert.equal(caps.models.current, 'beta-1');
    assert.deepEqual(caps.models.options, [
      { id: 'default', label: 'beta-1' },
      { id: 'sonnet', label: 'beta-2' },
    ]);
    const b = await readSourceRow(capture[1], module.tokens);
    assert.equal(b.row.baseUrl, `http://127.0.0.1:${new URL(b.row.baseUrl).port}/gw/claude-src-${slugSuffix('relay-b')}`);
    assert.equal(b.row.env.ANTHROPIC_MODEL, 'beta-1');
    assert.equal(b.row.env.ANTHROPIC_DEFAULT_SONNET_MODEL, 'beta-2');
    assert.equal(b.row.env.ANTHROPIC_DEFAULT_OPUS_MODEL, 'beta-1');
    assert.notEqual(b.row.baseUrl, a.row.baseUrl);
    const resB = await postClaude(b.row, b.token, b.row.env.ANTHROPIC_MODEL);
    assert.equal(resB.status, 200);
    assert.equal(resB.json.from, 'B');
    assert.equal(mockA.requests.length, 1);
    assert.equal(mockB.requests.length, 1);
    assert.equal(mockB.requests[0].url, '/v1/messages');
    assert.equal(mockB.requests[0].headers.authorization, 'Bearer real-key-b');
    assert.equal(mockB.requests[0].body.model, 'beta-1');
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
    await mockA.close();
    await mockB.close();
  }
});
