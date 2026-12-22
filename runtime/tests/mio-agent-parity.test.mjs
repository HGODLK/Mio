import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as wait } from 'node:timers/promises';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { createAcpBackend } from '../agent-host/lib/vendor/agent-backends/agent-backends.mjs';
import { agyRelease, uninstallAgent } from '../agent-host/lib/agents/agent-install.js';
import { claudeSdkDir } from '../agent-host/lib/agents/claude-sdk.js';

// 最小 ACP 服务端：第二条 prompt 视为引导，按 ORDER 控制两条请求的答复顺序。
const AGENT = `
import { createInterface } from 'node:readline';
const out = m => process.stdout.write(JSON.stringify({ jsonrpc: '2.0', ...m }) + '\\n');
const say = text => out({ method: 'session/update', params: { sessionId: 's', update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text } } } });
const end = id => out({ id, result: { stopReason: 'end_turn' } });
let first;
createInterface({ input: process.stdin }).on('line', line => {
  const { id, method, params } = JSON.parse(line);
  if (method === 'initialize') return out({ id, result: { protocolVersion: 1, agentCapabilities: {} } });
  if (method === 'session/new') return out({ id, result: { sessionId: 's' } });
  if (method !== 'session/prompt') return;
  if (process.env.ORDER === 'broken') return out({ id, result: null });
  if (first === undefined) { first = id; return say('前'); }
  out({ method: 'session/update', params: { sessionId: 's', update: { sessionUpdate: 'user_message_chunk', content: params.prompt[0] } } });
  const order = process.env.ORDER;
  if (order === 'reject') { out({ id, error: { code: -32602, message: '拒绝' } }); setTimeout(() => { say('后'); end(first); }, 80); return; }
  const [a, b] = order === 'steer-first' ? [id, first] : [first, id];
  end(a);
  setTimeout(() => { say('后'); end(b); }, 80);
});
`;

for (const order of ['steer-first', 'main-first', 'reject']) {
  test(`agy 引导并入当前回合，全部答复后才结束：${order}`, async t => {
    const dir = await mkdtemp(join(tmpdir(), 'mio-steer-'));
    const script = join(dir, 'agent.mjs');
    await writeFile(script, AGENT);
    const backend = createAcpBackend({ key: 'agy', label: 'agy', command: process.execPath, args: [script], versionArgs: ['--version'] });
    const events = [];
    const session = await backend.open({ kind: 'create', cwd: dir }, {
      cwd: dir, dataDir: dir, env: { ...process.env, ORDER: order }, locale: () => 'zh', debug() {}, warn() {},
    });
    t.after(async () => { await session.dispose(); await rm(dir, { recursive: true, force: true }); });
    session.subscribe(batch => events.push(...batch));
    assert.equal((await session.submit({ text: '一', clientMessageId: 'm1' }, 'turn')).accepted, true);
    for (let i = 0; i < 50 && !events.some(e => e.type === 'assistant.delta'); i++) await wait(20);
    assert.equal((await session.submit({ text: '二', clientMessageId: 'm2' }, 'steer')).accepted, true);
    await wait(30);
    assert.equal(session.status, 'running');
    for (let i = 0; i < 100 && session.status !== 'idle'; i++) await wait(20);
    assert.equal(session.status, 'idle');
    await wait(30);
    assert.equal(events.filter(e => e.type === 'turn.start').length, 1);
    assert.equal(events.filter(e => e.type === 'turn.end').length, 1);
    assert.deepEqual(events.filter(e => e.type === 'user.message').map(e => [e.id, e.turn]), [['m1', 1], ['m2', 1]]);
    assert.deepEqual(events.filter(e => e.type === 'assistant.message').map(e => e.blocks[0].text), ['前', '后']);
    assert.equal(events.some(e => e.type === 'notice' && /引导消息未送达/.test(e.text)), order === 'reject');
    assert.equal((await session.submit({ text: '三', clientMessageId: 'm3' }, 'steer')).accepted, false);
  });
}

async function openFake(t, order) {
  const dir = await mkdtemp(join(tmpdir(), 'mio-steer-'));
  const script = join(dir, 'agent.mjs');
  await writeFile(script, AGENT);
  const backend = createAcpBackend({ key: 'agy', label: 'agy', command: process.execPath, args: [script], versionArgs: ['--version'] });
  const session = await backend.open({ kind: 'create', cwd: dir }, {
    cwd: dir, dataDir: dir, env: { ...process.env, ORDER: order }, locale: () => 'zh', debug() {}, warn() {},
  });
  t.after(async () => { await session.dispose(); await rm(dir, { recursive: true, force: true }); });
  return session;
}

test('答复内容异常时回合仍会结束', async t => {
  const session = await openFake(t, 'broken');
  session.subscribe(() => {});
  await session.submit({ text: '一', clientMessageId: 'm1' }, 'turn');
  for (let i = 0; i < 50 && session.status !== 'idle'; i++) await wait(20);
  assert.equal(session.status, 'idle');
});

test('已请求停止后不再发出引导', async t => {
  const session = await openFake(t, 'main-first');
  session.subscribe(() => {});
  await session.submit({ text: '一', clientMessageId: 'm1' }, 'turn');
  await session.cancel();
  assert.equal((await session.submit({ text: '二', clientMessageId: 'm2' }, 'steer')).accepted, false);
});

async function hubWith(t, id, session, extra = {}) {
  const dir = await mkdtemp(join(tmpdir(), 'mio-parity-'));
  const backend = { id, descriptor: { label: id }, detect: async () => ({ installed: true }), open: async () => session };
  const hub = new AgentHub({
    dataRoot: dir, cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}), invalidate() {} },
    load: async () => ({ ACP_PRESETS: [{ key: id.slice(4), command: 'x' }], createAcpBackend: () => backend,
      claudeBackend: { id: 'claude' }, codexBackend: { id: 'codex' }, ...extra }),
  });
  t.after(async () => { await hub.dispose(); await rm(dir, { recursive: true, force: true }); });
  return { hub, dir };
}
const fakeSession = (status, capabilities = {}) => ({
  ref: { sessionId: 'x' }, cwd: '.', status, sent: [], disposed: false, capabilities,
  subscribe: () => () => {}, history: async () => [], async dispose() { this.disposed = true; },
  async submit(input, placement) { this.sent.push(placement); return { accepted: true }; },
});

test('主机把运行中的 agy 引导直接交给后端，不再排队', async t => {
  const session = fakeSession('running');
  const { hub, dir } = await hubWith(t, 'acp:agy', session);
  const key = await hub.start({ backendId: 'acp:agy', target: { kind: 'create', cwd: dir } });
  assert.equal((await hub.submit(key, { text: 'a', clientMessageId: 'a' }, 'steer')).accepted, true);
  assert.deepEqual(session.sent, ['steer']);
});

test('卸载拒绝运行中的会话，空闲时关闭会话并删除程序', async t => {
  const before = { ...agyRelease };
  const session = fakeSession('running');
  const { hub, dir } = await hubWith(t, 'acp:agy', session);
  t.after(() => Object.assign(agyRelease, before));
  Object.assign(agyRelease, { platform: 'linux_arm64', dir: join(dir, 'bin') });
  await mkdir(agyRelease.dir);
  await writeFile(join(agyRelease.dir, 'agy'), '');
  await hub.start({ backendId: 'acp:agy', target: { kind: 'create', cwd: dir } });
  await assert.rejects(hub.uninstall('acp:agy'), /正在运行/);
  assert.equal(existsSync(join(agyRelease.dir, 'agy')), true);
  session.status = 'idle';
  assert.deepEqual(await hub.uninstall('acp:agy'), { ok: true });
  assert.equal(session.disposed, true);
  assert.equal(existsSync(join(agyRelease.dir, 'agy')), false);
});

test('卸载期间拒绝打开该后端的会话', async t => {
  const before = { ...agyRelease };
  const session = fakeSession('idle');
  let release;
  session.dispose = () => new Promise(resolve => { release = resolve; });
  const { hub, dir } = await hubWith(t, 'acp:agy', session);
  t.after(() => Object.assign(agyRelease, before));
  Object.assign(agyRelease, { platform: 'linux_arm64', dir: join(dir, 'bin') });
  const options = { backendId: 'acp:agy', target: { kind: 'create', cwd: dir } };
  await hub.start(options);
  const removing = hub.uninstall('acp:agy');
  for (let i = 0; i < 50 && !release; i++) await wait(10);
  await assert.rejects(hub.start(options), /正在卸载/);
  release();
  assert.equal((await removing).ok, true);
});

test('卸载 Claude 只删 SDK 目录并清掉已加载的模块指向', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'mio-claude-'));
  try {
    await mkdir(claudeSdkDir(dir), { recursive: true });
    await writeFile(join(dir, 'keep'), '');
    let reset;
    const result = await uninstallAgent('claude', { CLAUDE_SDK_VERSION: '1.0.0', useClaudeSdkModule: (...args) => { reset = args; } }, dir);
    assert.deepEqual([result.ok, reset, existsSync(claudeSdkDir(dir)), existsSync(join(dir, 'keep'))], [true, [undefined, undefined], false, true]);
  } finally { await rm(dir, { recursive: true, force: true }); }
});

test('DSH 适配补丁未生效时只提示一次', async t => {
  const before = process.env.DESKONE_ACP;
  process.env.DESKONE_ACP = '1';
  t.after(() => { if (before === undefined) delete process.env.DESKONE_ACP; else process.env.DESKONE_ACP = before; });
  for (const [capabilities, expected] of [[{}, 1], [{ fork: { fork() {} } }, 0]]) {
    const { hub, dir } = await hubWith(t, 'acp:dsh', fakeSession('idle', capabilities));
    const key = await hub.start({ backendId: 'acp:dsh', target: { kind: 'create', cwd: dir } });
    for (const id of ['1', '2']) await hub.submit(key, { text: id, clientMessageId: id });
    const { events } = hub.attach(key, () => {});
    assert.equal(events.filter(e => e.key === 'dsh-adapter').length, expected);
  }
});
