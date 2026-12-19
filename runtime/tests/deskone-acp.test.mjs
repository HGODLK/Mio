import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { resolveDshArgs } from '../agent-host/lib/agents/acp-env.js';
import { adaptAcp, deskoneModeEvents } from '../agent-host/lib/agents/deskone-acp.mjs';

test('DSH 同名模型按渠道隔离图片和推理能力', t => {
  const dir = mkdtempSync(join(tmpdir(), 'deskone-'));
  t.after(() => rmSync(dir, { recursive:true, force:true }));
  const profile = {id:'shared', supportsImage:true, reasoningEnabled:true,
    tiers:[{level:'off'},{level:'high',apiValue:'high'}]};
  writeFileSync(join(dir,'deskone-models.json'), JSON.stringify({
    first:[profile], second:[{id:'shared',supportsImage:false,reasoningEnabled:false}]
  }));
  function model(id) {
    const args = resolveDshArgs([],dir,{id,transport:'gateway',models:['shared']},{v1Url:'http://127.0.0.1/v1'});
    return JSON.parse(readFileSync(args.at(-1),'utf8'))[0].config.providers['deskone-gateway'].models[0];
  }
  assert.deepEqual(model('first').input, ['text','image']);
  assert.deepEqual(model('first').reasoningEfforts, {off:null,high:'high'});
  assert.deepEqual(model('second').input, ['text']);
  assert.equal(model('second').reasoningEfforts,false);
});

test('未知 ACP 版本不做局部替换', () => {
  const source = 'return this.modelControl.options(signal);';
  assert.equal(adaptAcp(source), source);
});

test('DSH 审批模式只接受三种平台模式并映射为持久事件', () => {
  assert.deepEqual(deskoneModeEvents('read-only'), [
    ['sandbox/mode', { mode: 'read-only' }],
    ['approval/policy', { policy: 'ask' }],
  ]);
  assert.deepEqual(deskoneModeEvents('workspace-write'), [
    ['sandbox/mode', { mode: 'workspace-write' }],
    ['approval/policy', { policy: 'ask' }],
  ]);
  assert.deepEqual(deskoneModeEvents('danger-full-access'), [
    ['sandbox/mode', { mode: 'danger-full-access' }],
    ['approval/policy', { policy: 'never' }],
  ]);
  for (const bad of ['', 'yolo', 'bypassPermissions', 'default']) {
    assert.throws(() => deskoneModeEvents(bad), /Unsupported permission mode/);
  }
});

/**
 * 与 DSH 0.3.0-rc.4 `dsh-acp/lib/index.js` 相同的 8 处文本锚点组成的最小可执行桥。
 * 只有全部锚点命中 adaptAcp 才会补丁；补丁后可导入并真实调用 setConfig/deskModes。
 */
function fakeCompiledSession() {
  return [
    'export async function imageProbe(ctx, config) {',
    '  let imagePromptEnabled = false;',
    '  imagePromptEnabled = await supportsAcpImagePrompts(ctx, config.provider, config.model);',
    '  return imagePromptEnabled;',
    '}',
    '',
    'export function wire(ctx, ownedRecord) {',
    '  ctx.on("agent/status", () => {});',
    '}',
    '',
    'function assistantUpdates(ctx, session, event) { return []; }',
    '',
    'export class FakeAcpSession {',
    '  constructor(ctx, agent, modelControl) {',
    '    this.ctx = ctx;',
    '    this.agent = agent;',
    '    this.modelControl = modelControl;',
    '    this.outputTail = Promise.resolve();',
    '  }',
    '  assertActive() {}',
    '  configOptions(signal) {',
    '    this.assertActive();',
    '    return this.modelControl.options(signal);',
    '  }',
    '  topologyChanged() {',
    '    this.modelControl.options().then((configOptions) => configOptions);',
    '  }',
    '  setConfig(configId, value, signal) {',
    '    this.assertActive();',
    '    return this.modelControl.set(configId, value, signal);',
    '  }',
    '  onSessionEvent(session, event) {',
    '    const delivery = this.outputTail.then(async () => {',
    '      const result = [];',
    '      for (const update of await assistantUpdates(this.ctx, session, event)) { result.push(update); }',
    '      return result;',
    '    });',
    '    return delivery;',
    '  }',
    '}',
  ].join('\n');
}

const PRESET_BY_KNOBS = {
  'read-only|ask': 'read-only',
  'workspace-write|ask': 'workspace-write',
  'danger-full-access|never': 'full-access',
};

async function openPatchedSession({ presetService = 'derive' } = {}) {
  const patched = adaptAcp(fakeCompiledSession());
  assert.notEqual(patched, fakeCompiledSession());
  assert.match(patched, /const deskoneModeEvents = function deskoneModeEvents/);
  const mod = await import('data:text/javascript;base64,' + Buffer.from(patched).toString('base64'));
  const log = [];
  const state = { mode: 'read-only', approval: 'ask', preset: 'read-only' };
  const session = {
    id: 'dsh-session-1',
    append(type, data) {
      log.push([type, data]);
      if (type === 'sandbox/mode') state.mode = data.mode;
      else if (type === 'approval/policy') state.approval = data.policy;
      else if (type === 'permission/preset') state.preset = data.preset;
    },
  };
  const ctx = {
    get(name) {
      if (name === 'sandboxPolicy') return { resolve: () => ({ mode: state.mode }) };
      if (name === 'permissionPresets' && presetService === 'derive') return { current: () => PRESET_BY_KNOBS[`${state.mode}|${state.approval}`] ?? 'custom' };
      if (name === 'permissionPresets' && presetService === 'custom') return { current: () => 'custom' };
      return undefined;
    },
  };
  const modelCalls = [];
  const modelControl = {
    options: async () => [{ id: 'model', category: 'model', type: 'select', name: '模型', currentValue: 'm1', options: [{ value: 'm1', name: 'M1' }] }],
    set: async (id, value) => { modelCalls.push([id, value]); return modelControl.options(); },
  };
  const acp = new mod.FakeAcpSession(ctx, { session }, modelControl);
  return { acp, log, state, modelCalls };
}

test('DSH deskone-mode 写入 sandbox/mode 与 approval/policy，并同步匹配的 permission/preset', async () => {
  const { acp, log, modelCalls } = await openPatchedSession();

  const initial = await acp.configOptions();
  const modeOption = initial.find(option => option.id === 'deskone-mode');
  assert.equal(modeOption.category, 'mode');
  assert.equal(modeOption.currentValue, 'read-only');
  assert.deepEqual(modeOption.options.map(option => option.value), ['read-only', 'workspace-write', 'danger-full-access']);
  // 原有配置项按协议原样透传，不改变 ACP 桥的配置结构。
  assert.deepEqual(initial.find(option => option.id === 'model'), {
    id: 'model', category: 'model', type: 'select', name: '模型', currentValue: 'm1', options: [{ value: 'm1', name: 'M1' }],
  });

  const configured = await acp.setConfig('deskone-mode', 'danger-full-access');
  assert.deepEqual(log, [
    ['sandbox/mode', { mode: 'danger-full-access' }],
    ['approval/policy', { policy: 'never' }],
    ['permission/preset', { preset: 'full-access' }],
  ]);
  // 返回的是写入后的完整 configOptions，deskone-mode 当前值必须已经是新模式。
  assert.equal(configured.find(option => option.id === 'deskone-mode').currentValue, 'danger-full-access');
  assert.equal(modelCalls.length, 0, 'deskone-mode 不应透传给底层 modelControl.set');

  // 不支持的旧值/伪造值被拒绝且不写任何事件。
  // 注入的 setConfig 同步抛错；真实桥里由 async setSessionConfigOption 捕获并回成 ACP invalidParams。
  assert.throws(() => acp.setConfig('deskone-mode', 'yolo'), /Unsupported permission mode/);
  assert.throws(() => acp.setConfig('deskone-mode', 'bypassPermissions'), /Unsupported permission mode/);
  assert.equal(log.length, 3);

  const back = await acp.setConfig('deskone-mode', 'workspace-write');
  assert.deepEqual(log.slice(3), [
    ['sandbox/mode', { mode: 'workspace-write' }],
    ['approval/policy', { policy: 'ask' }],
    ['permission/preset', { preset: 'workspace-write' }],
  ]);
  assert.equal(back.find(option => option.id === 'deskone-mode').currentValue, 'workspace-write');

  // 其他配置项仍按原逻辑交给 modelControl.set，并附带 deskone-mode。
  const switched = await acp.setConfig('model', 'm2');
  assert.deepEqual(modelCalls, [['model', 'm2']]);
  assert.equal(switched.find(option => option.id === 'deskone-mode').currentValue, 'workspace-write');
});

test('DSH 无 permissionPresets 服务或预设为 custom 时不写 permission/preset', async () => {
  for (const presetService of ['none', 'custom']) {
    const { acp, log } = await openPatchedSession({ presetService });
    await acp.setConfig('deskone-mode', 'danger-full-access');
    assert.deepEqual(log, [
      ['sandbox/mode', { mode: 'danger-full-access' }],
      ['approval/policy', { policy: 'never' }],
    ], `presetService=${presetService}`);
  }
});

test('DSH 桥缺少任一锚点时整段保持原样，不注入 deskoneModeEvents', () => {
  const incomplete = fakeCompiledSession().replace('return this.modelControl.set(configId, value, signal);', 'return this.modelControl.set(configId, value, signal) /* 版本不同 */;');
  assert.ok(incomplete.includes('/* 版本不同 */'));
  assert.equal(adaptAcp(incomplete), incomplete);
});
