import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentHub } from '../agent-host/lib/agents/hub.js';

const LEGACY_ZH = '上次的「跳过权限」不会带到新会话，本会话照常审批；可用 /permission 重新开启';
const LEGACY_EN = 'Bypass permissions from the last session is not carried into a new one; approvals are on. Turn it back on with /permission';

async function harness(open, id = 'claude') {
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-approval-'));
  const hub = new AgentHub({
    dataRoot,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({
      ACP_PRESETS: [],
      claudeBackend: { id, open },
      codexBackend: { id: 'other' },
    }),
  });
  return { hub, dataRoot, close: async () => { await hub.dispose().catch(() => {}); await rm(dataRoot, { recursive: true, force: true }); } };
}

test('hub 过滤 Claude 旧提示（backlog 实时批次 + 历史），保留其它 notice', async () => {
  const session = {
    ref: { sessionId: 's1' }, status: 'idle',
    subscribe: listener => {
      // 与真实 Claude 后端一致：startNotices 先进 backlog，subscribe 后用微任务补发。
      queueMicrotask(() => listener([
        { type: 'notice', level: 'warning', text: LEGACY_ZH },
        { type: 'notice', level: 'warning', text: '其它 warning 保留' },
        { type: 'assistant.message', blocks: [{ type: 'text', text: '正文里出现原句也不算 notice：' + LEGACY_ZH }] },
      ]));
      return () => {};
    },
    history: async () => [{ type: 'notice', level: 'warning', text: LEGACY_EN, seq: 1 }],
    dispose: async () => {},
    capabilities: {},
  };
  const ctx = await harness(async () => session);
  try {
    const key = await ctx.hub.start({ backendId: 'claude', target: { kind: 'create', cwd: ctx.dataRoot } });
    const attached = ctx.hub.attach(key, () => {});
    const notices = attached.events.filter(event => event.type === 'notice').map(event => event.text);
    assert.deepEqual(notices, ['其它 warning 保留']);
    assert.ok(!attached.events.some(event => event.type === 'notice' && `${event.text}`.includes('不会带到新会话')));
    // 助手正文即使包含原句也不是 notice，不当成旧提示删除。
    assert.ok(attached.events.some(event => event.type === 'assistant.message'));
  } finally {
    await ctx.close();
  }
});

test('实时批次里带空白的旧提示文本同样被过滤，相近但不同的文本保留', async () => {
  const session = {
    ref: { sessionId: 's1b' }, status: 'idle',
    subscribe: listener => {
      queueMicrotask(() => listener([
        { type: 'notice', level: 'warning', text: `  ${LEGACY_EN}  ` },
        { type: 'notice', level: 'warning', text: `${LEGACY_ZH}（补充）` },
        { type: 'notice', level: 'info', text: '会话已就绪', key: 'other-notice' },
      ]));
      return () => {};
    },
    history: async () => [],
    dispose: async () => {},
    capabilities: {},
  };
  const ctx = await harness(async () => session);
  try {
    const key = await ctx.hub.start({ backendId: 'claude', target: { kind: 'create', cwd: ctx.dataRoot } });
    const notices = ctx.hub.attach(key, () => {}).events.filter(event => event.type === 'notice').map(event => event.text);
    assert.equal(notices.length, 2);
    assert.ok(notices.some(text => text.includes('（补充）')));
    assert.ok(notices.includes('会话已就绪'));
  } finally {
    await ctx.close();
  }
});

test('非 Claude 后端不受旧提示过滤影响', async () => {
  const session = {
    ref: { sessionId: 'd1' }, status: 'idle',
    subscribe: listener => { queueMicrotask(() => listener([{ type: 'notice', level: 'warning', text: LEGACY_ZH }])); return () => {}; },
    history: async () => [],
    dispose: async () => {},
    capabilities: {},
  };
  const ctx = await harness(async () => session, 'demo');
  try {
    const key = await ctx.hub.start({ backendId: 'demo', target: { kind: 'create', cwd: ctx.dataRoot } });
    const attached = ctx.hub.attach(key, () => {});
    assert.deepEqual(attached.events.filter(event => event.type === 'notice').map(event => event.text), [LEGACY_ZH]);
  } finally {
    await ctx.close();
  }
});

test('原生 mode.changed 持久化到 session-modes.json（供 resume/open 恢复）', async () => {
  const listeners = [];
  const session = {
    ref: { sessionId: 's2' }, status: 'idle',
    subscribe: listener => { listeners.push(listener); return () => {}; },
    history: async () => [],
    dispose: async () => {},
    capabilities: {},
  };
  const ctx = await harness(async () => session);
  let disposed = false;
  try {
    const key = await ctx.hub.start({ backendId: 'claude', target: { kind: 'create', cwd: ctx.dataRoot } });
    assert.equal(listeners.length, 1);
    // 原生切换（如 /permission）经实时推送到达 #filterModeEvents。
    listeners[0]([{ type: 'mode.changed', modeId: 'acceptEdits' }]);
    // set() 在首个 await 之后才把写入挂到 pending；稍等写入登记后再 dispose。
    await new Promise(resolve => setTimeout(resolve, 80));
    await ctx.hub.dispose();
    disposed = true;
    const saved = JSON.parse(await readFile(join(ctx.dataRoot, 'session-modes.json'), 'utf8'));
    assert.equal(saved[key].mode, 'acceptEdits');
  } finally {
    if (!disposed) await ctx.hub.dispose().catch(() => {});
    await rm(ctx.dataRoot, { recursive: true, force: true });
  }
});

test('原生 mode.changed 持久化后，新 Hub 以同一 dataRoot resume 会恢复该模式', async () => {
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-approval-'));
  const listeners = [];
  const applied = [];
  const makeSession = () => ({
    ref: { sessionId: 's3' }, status: 'idle',
    subscribe: listener => { listeners.push(listener); return () => {}; },
    history: async () => [],
    dispose: async () => {},
    capabilities: {
      modes: {
        current: () => 'default',
        list: () => [
          { id: 'default', label: 'Default' },
          { id: 'acceptEdits', label: 'Accept edits' },
          { id: 'bypassPermissions', label: 'Bypass permissions' },
        ],
        set: async mode => { applied.push(mode); },
      },
    },
  });
  const createHub = () => new AgentHub({
    dataRoot,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({
      ACP_PRESETS: [],
      claudeBackend: { id: 'claude', open: async () => makeSession() },
      codexBackend: { id: 'other' },
    }),
  });
  const first = createHub();
  let second;
  try {
    const key = await first.start({ backendId: 'claude', target: { kind: 'create', cwd: dataRoot } });
    assert.equal(listeners.length, 1);
    // 不经过 setMode()，只由后端原生事件通知（/permission 等场景）。
    listeners[0]([{ type: 'mode.changed', modeId: 'acceptEdits' }]);
    await new Promise(resolve => setTimeout(resolve, 80));
    await first.dispose();
    // 模拟重启：新 Hub 使用同一 dataRoot，resume 同一会话 → 恢复上次原生模式。
    second = createHub();
    const resumedKey = await second.start({ backendId: 'claude', target: { kind: 'resume', sessionId: 's3', cwd: dataRoot } });
    assert.equal(resumedKey, key);
    assert.deepEqual(applied, ['acceptEdits']);
  } finally {
    await first.dispose().catch(() => {});
    if (second) await second.dispose().catch(() => {});
    await rm(dataRoot, { recursive: true, force: true });
  }
});
