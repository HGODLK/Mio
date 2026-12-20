import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentError, AgentHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands, runAgentCommand } from '../agent-host/lib/agents/commands.js';

async function openDemo({ capabilities = {} } = {}) {
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-history-'));
  const listeners = [];
  const session = {
    ref: { sessionId: 'initial' },
    status: 'idle',
    subscribe: listener => {
      listeners.push(listener);
      return () => {};
    },
    history: async () => [],
    dispose: async () => {},
    capabilities,
  };
  const hub = new AgentHub({
    dataRoot,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({
      ACP_PRESETS: [],
      claudeBackend: { id: 'demo', open: async () => session },
      codexBackend: { id: 'other' },
    }),
  });
  try {
    const key = await hub.start({ backendId: 'demo', target: { kind: 'create', cwd: dataRoot } });
    return {
      hub,
      session,
      key,
      listeners,
      close: async () => {
        await hub.dispose();
        await rm(dataRoot, { recursive: true, force: true });
      },
    };
  } catch (error) {
    await hub.dispose().catch(() => {});
    await rm(dataRoot, { recursive: true, force: true });
    throw error;
  }
}

function rejectsWith(promise, code, message) {
  return assert.rejects(promise, error => {
    assert.ok(error instanceof AgentError, `expected AgentError, got ${error?.constructor?.name}`);
    assert.equal(error.code, code);
    if (message instanceof RegExp) assert.match(error.message, message);
    else if (message !== undefined) assert.equal(error.message, message);
    return true;
  });
}

test('fork 无 anchor 不向后端传参，有 anchor 原样透传', async () => {
  const calls = [];
  const ctx = await openDemo({
    capabilities: {
      fork: {
        fork: async (...args) => {
          calls.push(args);
          return { backendId: 'demo', sessionId: `child-${calls.length}`, extra: 'ignored' };
        },
      },
    },
  });
  try {
    assert.deepEqual(await ctx.hub.fork(ctx.key), { backendId: 'demo', sessionId: 'child-1' });
    assert.deepEqual(calls[0], []);
    assert.deepEqual(await ctx.hub.fork(ctx.key, undefined), { backendId: 'demo', sessionId: 'child-2' });
    assert.deepEqual(calls[1], []);
    assert.deepEqual(await ctx.hub.fork(ctx.key, 'msg-42'), { backendId: 'demo', sessionId: 'child-3' });
    assert.deepEqual(calls[2], ['msg-42']);
    assert.deepEqual(await ctx.hub.fork(ctx.key, ' raw-anchor '), { backendId: 'demo', sessionId: 'child-4' });
    assert.deepEqual(calls[3], [' raw-anchor ']);
  } finally {
    await ctx.close();
  }
});

test('fork 非法 anchor 报 bad-request 且不调用后端', async () => {
  const calls = [];
  const ctx = await openDemo({
    capabilities: {
      fork: {
        fork: async (...args) => {
          calls.push(args);
          return { backendId: 'demo', sessionId: 'child' };
        },
      },
    },
  });
  try {
    for (const anchor of ['', '   ', null, 42, {}]) {
      await rejectsWith(ctx.hub.fork(ctx.key, anchor), 'bad-request', 'anchor must be a nonempty string');
    }
    assert.deepEqual(calls, []);
  } finally {
    await ctx.close();
  }
});

test('rewind 只请求对话回退并原样返回回退后的会话', async () => {
  const calls = [];
  const ctx = await openDemo({
    capabilities: {
      rewind: {
        rewind: async (...args) => {
          calls.push(args);
          return {
            kind: 'rewound',
            session: { backendId: 'demo', sessionId: 'rewound-1', extra: 'ignored' },
            files: { filesChanged: ['a.txt'] },
            conversationError: 'ignored',
          };
        },
      },
    },
  });
  try {
    assert.deepEqual(await ctx.hub.rewind(ctx.key, 'msg-42'), { backendId: 'demo', sessionId: 'rewound-1' });
    assert.deepEqual(calls, [['msg-42', 'conversation']]);
  } finally {
    await ctx.close();
  }
});

test('rewind 被拒绝时抛 rewind-refused 并保留后端原因', async () => {
  const replies = [
    { kind: 'refused', reason: '该消息不在会话的对话链中' },
    { kind: 'refused' },
  ];
  const calls = [];
  const ctx = await openDemo({
    capabilities: {
      rewind: {
        rewind: async (...args) => {
          calls.push(args);
          return replies.shift();
        },
      },
    },
  });
  try {
    await rejectsWith(ctx.hub.rewind(ctx.key, 'missing-anchor'), 'rewind-refused', '该消息不在会话的对话链中');
    await rejectsWith(ctx.hub.rewind(ctx.key, 'missing-anchor-2'), 'rewind-refused', '后端拒绝回退');
    assert.deepEqual(calls, [
      ['missing-anchor', 'conversation'],
      ['missing-anchor-2', 'conversation'],
    ]);
  } finally {
    await ctx.close();
  }
});

test('rewind 没有返回有效会话时抛 rewind-failed', async () => {
  const replies = [
    { kind: 'rewound' },
    { kind: 'rewound', session: null },
    { kind: 'rewound', session: { backendId: 'demo' } },
    { kind: 'rewound', session: { backendId: 'demo', sessionId: '' } },
    {},
  ];
  const ctx = await openDemo({
    capabilities: {
      rewind: {
        rewind: async () => replies.shift(),
      },
    },
  });
  try {
    for (let index = 0; index < 5; index += 1) {
      await rejectsWith(ctx.hub.rewind(ctx.key, 'msg-1'), 'rewind-failed', '后端没有返回回退后的会话');
    }
    assert.equal(replies.length, 0);
  } finally {
    await ctx.close();
  }
});

test('空或非法 anchor 在 hub 与 commands 层均被拒绝且不调用后端', async () => {
  const forkCalls = [];
  const rewindCalls = [];
  const ctx = await openDemo({
    capabilities: {
      fork: {
        fork: async (...args) => {
          forkCalls.push(args);
          return { backendId: 'demo', sessionId: 'child' };
        },
      },
      rewind: {
        rewind: async (...args) => {
          rewindCalls.push(args);
          return { kind: 'rewound', session: { backendId: 'demo', sessionId: 'rewound' } };
        },
      },
    },
  });
  try {
    for (const anchor of [undefined, null, '', '   ', 42, {}]) {
      await rejectsWith(ctx.hub.rewind(ctx.key, anchor), 'bad-request', 'anchor is required');
    }
    const commands = createAgentCommands(ctx.hub);
    for (const anchor of [undefined, null, '', '   ']) {
      await rejectsWith(commands.rewind({ key: ctx.key, anchor }), 'bad-request', 'anchor is required');
    }
    await rejectsWith(commands.rewind({ key: ctx.key }), 'bad-request', 'anchor is required');
    await rejectsWith(commands.rewind({ key: ctx.key, anchor: 42 }), 'bad-request', 'anchor must be a string');
    await rejectsWith(commands.rewind({ key: ctx.key, anchor: 'x'.repeat(1025) }), 'bad-request', 'anchor must be at most 1024 characters');
    await rejectsWith(commands.rewind({ anchor: 'msg-1' }), 'bad-request', 'key is required');
    await rejectsWith(commands.rewind({ key: '', anchor: 'msg-1' }), 'bad-request', 'key is required');
    await rejectsWith(commands.fork({ key: ctx.key, anchor: 42 }), 'bad-request', 'anchor must be a string');
    await rejectsWith(commands.fork({ key: ctx.key, anchor: 'x'.repeat(1025) }), 'bad-request', 'anchor must be at most 1024 characters');
    assert.deepEqual(forkCalls, []);
    assert.deepEqual(rewindCalls, []);
  } finally {
    await ctx.close();
  }
});

test('会话忙碌时 fork 与 rewind 都拒绝且不调用后端', async () => {
  const forkCalls = [];
  const rewindCalls = [];
  const ctx = await openDemo({
    capabilities: {
      fork: {
        fork: async (...args) => {
          forkCalls.push(args);
          return { backendId: 'demo', sessionId: `child-${forkCalls.length}` };
        },
      },
      rewind: {
        rewind: async (...args) => {
          rewindCalls.push(args);
          return { kind: 'rewound', session: { backendId: 'demo', sessionId: `rewound-${rewindCalls.length}` } };
        },
      },
    },
  });
  try {
    ctx.session.status = 'running';
    await rejectsWith(ctx.hub.fork(ctx.key, 'msg-1'), 'busy', '请等待当前回合结束后再分叉');
    await rejectsWith(ctx.hub.rewind(ctx.key, 'msg-1'), 'busy', '请等待当前回合结束后再回退');
    assert.equal(forkCalls.length + rewindCalls.length, 0);

    ctx.session.status = 'requires-action';
    await rejectsWith(ctx.hub.fork(ctx.key, 'msg-1'), 'busy', '请等待当前回合结束后再分叉');
    await rejectsWith(ctx.hub.rewind(ctx.key, 'msg-1'), 'busy', '请等待当前回合结束后再回退');
    assert.equal(forkCalls.length + rewindCalls.length, 0);

    ctx.session.status = 'idle';
    assert.equal(ctx.listeners.length, 1);
    ctx.listeners[0]([{ type: 'turn.start', turn: 1 }]);
    await rejectsWith(ctx.hub.fork(ctx.key, 'msg-1'), 'busy', '请等待当前回合结束后再分叉');
    await rejectsWith(ctx.hub.rewind(ctx.key, 'msg-1'), 'busy', '请等待当前回合结束后再回退');
    assert.equal(forkCalls.length + rewindCalls.length, 0);

    ctx.listeners[0]([{ type: 'turn.end', turn: 1 }]);
    assert.deepEqual(await ctx.hub.fork(ctx.key, 'msg-1'), { backendId: 'demo', sessionId: 'child-1' });
    assert.deepEqual(await ctx.hub.rewind(ctx.key, 'msg-1'), { backendId: 'demo', sessionId: 'rewound-1' });
    assert.deepEqual(forkCalls, [['msg-1']]);
    assert.deepEqual(rewindCalls, [['msg-1', 'conversation']]);
  } finally {
    await ctx.close();
  }
});

test('commands 分发层按 op 名称调用带 anchor 的 fork 与 rewind', async () => {
  const forkCalls = [];
  const rewindCalls = [];
  const ctx = await openDemo({
    capabilities: {
      fork: {
        fork: async (...args) => {
          forkCalls.push(args);
          return { backendId: 'demo', sessionId: `child-${forkCalls.length}` };
        },
      },
      rewind: {
        rewind: async (...args) => {
          rewindCalls.push(args);
          if (args[0] === 'missing') return { kind: 'refused', reason: '该消息不在会话的对话链中' };
          return { kind: 'rewound', session: { backendId: 'demo', sessionId: `rewound-${rewindCalls.length}` } };
        },
      },
    },
  });
  try {
    const commands = createAgentCommands(ctx.hub);
    assert.deepEqual(await runAgentCommand(commands, { id: 1, op: 'fork', key: ctx.key, anchor: '  msg-2  ' }), {
      ok: true, result: { backendId: 'demo', sessionId: 'child-1' },
    });
    assert.deepEqual(forkCalls[0], ['msg-2']);

    assert.deepEqual(await runAgentCommand(commands, { id: 2, op: 'fork', key: ctx.key }), {
      ok: true, result: { backendId: 'demo', sessionId: 'child-2' },
    });
    assert.deepEqual(forkCalls[1], []);

    assert.deepEqual(await runAgentCommand(commands, { id: 3, op: 'fork', key: ctx.key, anchor: '   ' }), {
      ok: true, result: { backendId: 'demo', sessionId: 'child-3' },
    });
    assert.deepEqual(forkCalls[2], []);

    assert.deepEqual(await runAgentCommand(commands, { id: 4, op: 'fork', key: ctx.key, anchor: null }), {
      ok: true, result: { backendId: 'demo', sessionId: 'child-4' },
    });
    assert.deepEqual(forkCalls[3], []);

    const maxAnchor = 'a'.repeat(1024);
    assert.deepEqual(await runAgentCommand(commands, { id: 5, op: 'fork', key: ctx.key, anchor: maxAnchor }), {
      ok: true, result: { backendId: 'demo', sessionId: 'child-5' },
    });
    assert.deepEqual(forkCalls[4], [maxAnchor]);

    assert.deepEqual(await runAgentCommand(commands, { id: 6, op: 'rewind', key: ctx.key, anchor: '  msg-3  ' }), {
      ok: true, result: { backendId: 'demo', sessionId: 'rewound-1' },
    });
    assert.deepEqual(rewindCalls[0], ['msg-3', 'conversation']);

    assert.deepEqual(await runAgentCommand(commands, { id: 7, op: 'rewind', key: ctx.key, anchor: 'missing' }), {
      ok: false, error: { code: 'rewind-refused', message: '该消息不在会话的对话链中' },
    });
    assert.deepEqual(rewindCalls[1], ['missing', 'conversation']);

    assert.deepEqual(await runAgentCommand(commands, { id: 8, op: 'rewind', key: ctx.key, anchor: '' }), {
      ok: false, error: { code: 'bad-request', message: 'anchor is required' },
    });
    assert.deepEqual(await runAgentCommand(commands, { id: 9, op: 'fork', key: ctx.key, anchor: 42 }), {
      ok: false, error: { code: 'bad-request', message: 'anchor must be a string' },
    });
    assert.deepEqual(forkCalls.length, 5);
    assert.deepEqual(rewindCalls.length, 2);
  } finally {
    await ctx.close();
  }
});

test('缺少 fork 或 rewind 原生能力时报 unsupported', async () => {
  const ctx = await openDemo({ capabilities: {} });
  try {
    await rejectsWith(ctx.hub.fork(ctx.key, 'msg-1'), 'unsupported', /cannot fork/);
    await rejectsWith(ctx.hub.rewind(ctx.key, 'msg-1'), 'unsupported', /cannot rewind/);
    const commands = createAgentCommands(ctx.hub);
    assert.deepEqual(await runAgentCommand(commands, { op: 'fork', key: ctx.key }), {
      ok: false, error: { code: 'unsupported', message: 'this session cannot fork' },
    });
    assert.deepEqual(await runAgentCommand(commands, { op: 'rewind', key: ctx.key, anchor: 'msg-1' }), {
      ok: false, error: { code: 'unsupported', message: 'this session cannot rewind' },
    });

    ctx.session.capabilities.fork = { fork: async () => ({ backendId: 'demo', sessionId: 'child-1' }) };
    assert.deepEqual(await ctx.hub.fork(ctx.key, 'msg-1'), { backendId: 'demo', sessionId: 'child-1' });
    await rejectsWith(ctx.hub.rewind(ctx.key, 'msg-1'), 'unsupported', /cannot rewind/);

    delete ctx.session.capabilities.fork;
    ctx.session.capabilities.rewind = { rewind: async () => ({ kind: 'rewound', session: { backendId: 'demo', sessionId: 'rewound-1' } }) };
    await rejectsWith(ctx.hub.fork(ctx.key, 'msg-1'), 'unsupported', /cannot fork/);
    assert.deepEqual(await ctx.hub.rewind(ctx.key, 'msg-1'), { backendId: 'demo', sessionId: 'rewound-1' });
  } finally {
    await ctx.close();
  }
});

test('DeskOne 两个忙碌会话不阻塞第三个草稿，切换后端关闭旧会话', async t => {
  const saved = process.env.DESKONE_ACP;
  process.env.DESKONE_ACP = '1';
  t.after(() => {
    if (saved === undefined) delete process.env.DESKONE_ACP;
    else process.env.DESKONE_ACP = saved;
  });
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-parallel-'));
  let count = 0;
  let closed = 0;
  const hub = new AgentHub({
    dataRoot, maxLive: 2,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({
      ACP_PRESETS: [],
      claudeBackend: { id: 'demo', open: async () => ({
        ref: { sessionId: String(++count) },
        status: 'running', subscribe: () => () => {}, history: async () => [],
        dispose: async () => { closed++; }, capabilities: {},
      }) },
      codexBackend: { id: 'other' },
    }),
  });
  t.after(async () => {
    await hub.dispose();
    await rm(dataRoot, { recursive: true, force: true });
  });
  for (let i = 0; i < 3; i++) {
    await hub.start({ backendId: 'demo', target: { kind: 'create', cwd: dataRoot }, prepared: i === 2 });
  }
  assert.equal(closed, 0);
  assert.deepEqual(await hub.closeAll('demo'), { closed: 3 });
  assert.equal(closed, 3);
});
