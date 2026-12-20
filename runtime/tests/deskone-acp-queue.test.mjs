import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as wait } from 'node:timers/promises';
import { AgentHub } from '../agent-host/lib/agents/hub.js';

test('agy 最后一次回调之后才空闲，排队输入按顺序各发送一次', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'deskone-acp-queue-'));
  const sent = [];
  let receive;
  const session = {
    ref: { sessionId: 'queue-test' }, cwd: dir, status: 'running',
    subscribe(callback) { receive = callback; return () => {}; },
    history: async () => [], dispose: async () => {}, capabilities: {},
    async submit(input, placement) {
      sent.push([input.text, placement]);
      this.status = 'running';
      receive([{ type: 'user.message', clientMessageId: input.clientMessageId, id: 'remote-' + input.clientMessageId, text: input.text }]);
      this.status = 'idle';
      return { accepted: true };
    },
  };
  const backend = { id: 'acp:agy', descriptor: { label: 'agy' }, detect: async () => ({ installed: true }), open: async () => session };
  const hub = new AgentHub({
    dataRoot: dir,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({ ACP_PRESETS: [{ key: 'agy', command: 'agy' }], createAcpBackend: () => backend,
      claudeBackend: { id: 'claude' }, codexBackend: { id: 'codex' } }),
  });
  t.after(async () => {
    await hub.dispose();
    await rm(dir, { recursive: true, force: true });
  });
  const key = await hub.start({ backendId: backend.id, target: { kind: 'create', cwd: dir } });
  for (const text of ['one', 'two']) {
    const result = await hub.submit(key, { text, clientMessageId: text }, 'followup');
    assert.equal(result.accepted, true);
  }
  assert.deepEqual(sent, []);
  session.status = 'idle';
  for (let i = 0; i < 30 && sent.length < 2; i++) await wait(60);
  assert.deepEqual(sent, [['one', 'turn'], ['two', 'turn']]);
});
