import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm, writeFile, mkdir } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands } from '../agent-host/lib/agents/commands.js';
import { credentialScopeOf } from '../agent-host/lib/agents/api-keys.js';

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

function fakeBackend(id, capture) {
  return {
    id,
    descriptor: { label: id },
    async open(target, host) {
      const state = { model: 'm', setCalls: [] };
      capture.push({ host, target, state });
      return {
        ref: { sessionId: 's-' + capture.length },
        cwd: target.cwd ?? host.cwd,
        status: 'idle',
        subscribe: () => () => {},
        history: async () => [],
        dispose: async () => { capture[capture.length - 1].disposed = true; },
        submit: async () => ({ accepted: true }),
        capabilities: {
          models: {
            current: () => ({ model: state.model }),
            list: async () => [],
            set: async ({ model }) => {
              state.setCalls.push(model);
              state.model = model;
              return { kind: 'switched' };
            },
          },
        },
      };
    },
  };
}

async function setup() {
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-source-'));
  const module = fakeModule();
  const capture = [];
  const hub = new AgentHub({
    dataRoot,
    cliEnv: {
      cachedEnv: () => ({ ANTHROPIC_API_KEY: 'leak', ANTHROPIC_BASE_URL: 'https://third.party', PATH: '/bin' }),
      resolve: async () => ({ env: { ANTHROPIC_API_KEY: 'leak', ANTHROPIC_BASE_URL: 'https://third.party', OPENAI_API_KEY: 'leak', PATH: '/bin' } }),
    },
    load: async () => ({
      ...module,
      claudeBackend: fakeBackend('claude', capture),
      codexBackend: fakeBackend('codex', capture),
    }),
  });
  await mkdir(join(dataRoot, 'backends', 'claude'), { recursive: true });
  const scope = credentialScopeOf(dataRoot);
  module.tokens.set(`dsh-go-ch-${scope}-relay-a`, 'real-provider-key');
  await writeFile(join(dataRoot, 'model-channels.json'), JSON.stringify({
    channels: [{
      id: 'relay-a', name: 'Relay A',
      endpoints: { anthropic: 'https://relay.example/anthropic', responses: 'https://relay.example/v1' },
      models: ['deepseek-v4.1-flash-1214'], transport: 'gateway',
      modelSlots: { default: 'deepseek-v4.1-flash-1214' },
    }],
  }));
  return { dataRoot, hub, capture, module, commands: createAgentCommands(hub) };
}

test('官方登录会话使用独立来源目录并清掉第三方路由环境', async () => {
  const { dataRoot, hub, capture, commands } = await setup();
  try {
    const view = await commands.open({ backend: 'claude', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'official' }, prepared: true });
    assert.equal(view.prepared, true);
    assert.deepEqual(view.source, { kind: 'official' });
    const host = capture[0].host;
    assert.equal(host.dataDir, join(dataRoot, 'backends', 'claude', 'sources', 'official'));
    assert.deepEqual(JSON.parse(await readFile(join(host.dataDir, 'channels.json'), 'utf8')), { channels: [] });
    assert.equal(host.env.ANTHROPIC_API_KEY, undefined);
    assert.equal(host.env.ANTHROPIC_BASE_URL, undefined);
    assert.equal(host.env.PATH, '/bin');
    const mainStore = join(dataRoot, 'backends', 'claude', 'channels.json');
    assert.equal(existsSync(mainStore), false);
    assert.deepEqual(await hub.discard(view.key), { discarded: true });
    assert.equal(capture[0].disposed, true);
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  }
});

test('服务商来源只含所选渠道并走独立网关路由，不改全局绑定', async () => {
  const { dataRoot, hub, capture, commands } = await setup();
  try {
    const view = await commands.open({
      backend: 'claude', target: { kind: 'create', cwd: dataRoot },
      source: { kind: 'provider', channelId: 'relay-a' }, prepared: true,
    });
    assert.equal(view.source.kind, 'provider');
    assert.equal(view.source.channelId, 'relay-a');
    assert.equal(view.source.channelName, 'Relay A');
    const host = capture[0].host;
    assert.match(host.dataDir, /[\\/]backends[\\/]claude[\\/]sources[\\/]provider-relay-a-/);
    const store = JSON.parse(await readFile(join(host.dataDir, 'channels.json'), 'utf8'));
    assert.equal(store.active, 'source');
    assert.equal(store.channels.length, 1);
    assert.match(store.channels[0].baseUrl, /^http:\/\/127\.0\.0\.1:\d+\/gw\/claude-src-[0-9a-f]{8}$/);
    assert.equal(store.channels[0].env.ANTHROPIC_MODEL, 'deepseek-v4.1-flash-1214');
    assert.equal(host.env.ANTHROPIC_API_KEY, undefined);
    assert.equal(existsSync(join(dataRoot, 'backends', 'claude', 'channels.json')), false);
    assert.deepEqual(await hub.discard(view.key), { discarded: true });
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  }
});

test('prepare 只在未使用时 discard 生效，提交后自动成为正式会话', async () => {
  const { dataRoot, hub, capture, commands } = await setup();
  try {
    const formal = await commands.open({ backend: 'codex', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'official' } });
    assert.equal(formal.prepared, undefined);
    assert.equal((await hub.discard(formal.key)).discarded, false);
    assert.equal((await commands.attach({ key: formal.key })).key, formal.key);

    const prepared = await commands.open({ backend: 'codex', target: { kind: 'create', cwd: dataRoot }, source: { kind: 'official' }, prepared: true });
    await hub.submit(prepared.key, { text: 'hello', clientMessageId: 'c1' }, 'turn');
    const after = await commands.capabilities({ key: prepared.key });
    assert.equal(after.prepared, undefined);
    assert.equal((await hub.discard(prepared.key)).discarded, false);
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  }
});
