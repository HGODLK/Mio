import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands } from '../agent-host/lib/agents/commands.js';

test('仅支持分叉的空闲会话可创建独立会话', async () => {
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-fork-'));
  let count = 0;
  const session = {
    ref: { sessionId: 'initial' }, status: 'idle',
    subscribe: () => () => {}, history: async () => [], dispose: async () => {},
    capabilities: { fork: { fork: async () => ({ backendId: 'demo', sessionId: 'child-' + ++count }) } },
  };
  const hub = new AgentHub({
    dataRoot,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({
      ACP_PRESETS: [], claudeBackend: { id: 'demo', open: async () => session },
      codexBackend: { id: 'other' },
    }),
  });
  try {
    const commands = createAgentCommands(hub);
    const key = await hub.start({ backendId: 'demo', target: { kind: 'create', cwd: dataRoot } });
    assert.equal(key, 'demo/initial');
    assert.deepEqual(await commands.fork({ key }), { backendId: 'demo', sessionId: 'child-1' });
    session.status = 'running';
    await assert.rejects(commands.fork({ key }), /请等待/);
    session.status = 'idle';
    delete session.capabilities.fork;
    await assert.rejects(commands.fork({ key }), /cannot fork/);
    assert.equal(count, 1);
  } finally {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  }
});
