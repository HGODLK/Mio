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
      assert.equal(installationOf('acp:agy').version, '1.6.0');
    }
    assert.equal(installationOf('claude', { CLAUDE_SDK_VERSION }).version, '0.3.346');
    assert.equal(installationOf('acp:dsh').version, '0.3.0-rc.4');
    const spec = installationOf('codex');
    assert.equal(spec.version, '0.177.4');
    assert.equal(versionMismatch(spec, 'codex-cli 0.177.4'), false);
    assert.equal(versionMismatch(spec, '0.177.5'), true);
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
