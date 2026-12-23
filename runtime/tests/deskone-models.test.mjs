import { mioCodexCatalog } from '../agent-host/lib/agents/channels.js';
import { adaptSteering } from '../agent-host/lib/agents/deskone-acp.mjs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { installationOf, versionMismatch, agyRelease } from '../agent-host/lib/agents/agent-install.js';
import { dshModelId, dshModelKey, selectDshModel } from '../agent-host/lib/agents/acp-env.js';
import { CLAUDE_SDK_VERSION } from '../agent-host/lib/vendor/agent-backends/agent-backends.mjs';

test('DeskOne 0.0.1 内置推荐安装版本', () => {
  const before = agyRelease.platform;
  try {
    for (const platform of ['linux_amd64', 'linux_arm64']) {
      agyRelease.platform = platform;
      assert.equal(installationOf('acp:agy').version, '1.6.3');
    }
    assert.equal(installationOf('claude', { CLAUDE_SDK_VERSION }).version, '0.3.357');
    assert.equal(installationOf('acp:dsh').version, '0.3.0-rc.4');
    const spec = installationOf('codex');
    assert.equal(spec.version, '0.180.0');
    assert.equal(versionMismatch(spec, 'codex-cli 0.180.0'), false);
    assert.equal(versionMismatch(spec, '0.179.0'), true);
  } finally { agyRelease.platform = before; }
});

test('DSH 默认模型、恢复已有选择和拒绝切换', async () => {
  const channel = { models: ['one', 'two'], modelSlots: { default: 'two' } };
  let model = '["deepseek-official","one"]';
  const models = {
    current: () => ({ model }),
    set: async next => { model = next.model; return { kind: 'switched' }; },
  };
  assert.equal(dshModelId(model), null);
  await selectDshModel(models, channel, false);
  assert.equal(dshModelId(model), 'two');
  model = dshModelKey('one');
  await selectDshModel(models, channel, true);
  assert.equal(dshModelId(model), 'one');
  models.set = async () => ({ kind: 'refused' });
  await assert.rejects(selectDshModel(models, channel, false));
});

test('Codex 服务商目录只列出允许的模型并保留输入能力', () => {
  const id = 'deepseek-v4.1-flash-1214';
  const { models } = mioCodexCatalog([id], [{ id, supportsImage: true, contextWindow: '120000' }]);
  assert.equal(models.length, 1);
  assert.equal(models[0].slug, id);
  assert.equal(models[0].context_window, 120000);
  assert.deepEqual(models[0].input_modalities, ['text', 'image']);
  assert.deepEqual(mioCodexCatalog([id]).models[0].input_modalities, ['text']);
});

test('DSH 只允许显式引导进入正在运行的回合', async () => {
  const source = `async function prompt(params, imageEnabled, requestSignal) {
    if (this.inflight !== void 0) throw invalidParams$1("a prompt is already in flight for this session");
    return admitAcpPrompt(this.ctx, promptSelection, params.prompt, imageEnabled, requestSignal);
  }`;
  assert.equal(adaptSteering('unknown'), 'unknown');
  const prompt = new Function('invalidParams$1', 'admitAcpPrompt', 'createUserMessage',
    'return ' + adaptSteering(source))(Error, async (_, model, text) => text, value => value);
  const messages = [];
  const ctx = { inflight: { messageQueued: true, admissionController: new AbortController() },
    agent: { model: { current: () => ({}) }, steer: message => messages.push(message) } };
  await assert.rejects(prompt.call(ctx, {}), /already in flight/);
  const request = { _meta: { mioSteer: true }, prompt: '继续' };
  assert.equal((await prompt.call(ctx, request))._meta.mioSteered, true);
  ctx.inflight.settlementStarted = true;
  await assert.rejects(prompt.call(ctx, request), /unavailable/);
  assert.deepEqual(messages.map(m => m.content), ['继续']);
});
