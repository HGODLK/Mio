import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands, runAgentCommand } from '../agent-host/lib/agents/commands.js';
import {
  SUBAGENT_SEND_MARKER,
  buildSubagentSendPrompt,
  subagentMessagingTool,
} from '../agent-host/lib/agents/subagent-messages.js';

/** 建一个带假后端的 Hub；session 的 capabilities 与 submit 都由用例提供。 */
async function openFakeSession(t, { backendId, sessionId, historyEvents = [], subagents, submit, status = 'running' }) {
  const dir = await mkdtemp(join(tmpdir(), 'deskone-subagent-send-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const submitted = [];
  const backend = {
    id: backendId,
    descriptor: { label: backendId },
    detect: async () => ({ installed: true }),
    async open() {
      return {
        ref: { sessionId },
        cwd: dir,
        status,
        subscribe: () => () => {},
        history: async () => historyEvents,
        dispose: async () => {},
        capabilities: { subagents },
        submit: async (input, placement) => {
          submitted.push({ input, placement });
          return submit ? await submit(input, placement) : { accepted: true };
        },
      };
    },
  };
  const hub = new AgentHub({
    dataRoot: dir,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({ ACP_PRESETS: [], claudeBackend: backend, codexBackend: backend }),
  });
  t.after(() => hub.dispose().catch(() => {}));
  const key = await hub.start({ backendId, target: { kind: 'create', cwd: dir } });
  const commands = createAgentCommands(hub);
  return { hub, key, commands, submitted };
}

test('subagent-send 通过父会话 submit 转发定向指令（Claude SendMessage）', async t => {
  const text = '请把报告第 3 节补成两条结论，不要改代码。';
  const subagents = { messaging: 'parent-mediated', history: async () => ({ events: [], uuids: [] }) };
  const { key, commands, submitted } = await openFakeSession(t, {
    backendId: 'claude',
    sessionId: 'claude-parent-session',
    historyEvents: [
      { type: 'subagent.start', agentId: 'sub-1', description: '审查报告', time: 1 },
      { type: 'subagent.start', agentId: 'sub-2', description: '补测试', time: 2 },
      { type: 'subagent.end', agentId: 'sub-2', status: 'completed', time: 3 },
    ],
    subagents,
  });

  const response = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'sub-1', text });
  assert.equal(response.ok, true);
  assert.equal(response.result.state, 'submitted');
  assert.equal(response.result.via, 'parent-mediated');
  assert.equal(response.result.agentId, 'sub-1');
  assert.equal(response.result.placement, 'followup');
  assert.deepEqual(response.result.target, { state: 'running' });
  assert.match(response.result.clientMessageId, /^deskone-subagent-send:/);
  // 不伪造送达：只报告父会话已接受指令。
  assert.equal(Object.hasOwn(response.result, 'delivered'), false);

  assert.equal(submitted.length, 1);
  assert.equal(submitted[0].placement, 'followup');
  const sent = submitted[0].input.text;
  assert.notEqual(sent, text, '不能把子代理定向消息当普通用户消息直接提交');
  assert.ok(sent.startsWith(`${SUBAGENT_SEND_MARKER}${text.length}\nsub-1\n`));
  assert.ok(sent.includes('SendMessage'));
  assert.ok(sent.includes('to="sub-1"'));
  assert.ok(sent.endsWith(text), '用户原文必须原样保留在末尾');
});

test('运行中可追加；已完成目标按允许恢复续派；Codex 使用 send_input', async t => {
  const subagents = { messaging: 'parent-mediated', messagingTool: 'send_input', history: async () => ({ events: [], uuids: [] }) };
  const { key, commands, submitted } = await openFakeSession(t, {
    backendId: 'codex',
    sessionId: 'codex-thread-root',
    status: 'running',
    historyEvents: [
      { type: 'subagent.start', agentId: 'thread-running', description: '扫描依赖', time: 1 },
      { type: 'subagent.start', agentId: 'thread-done', description: '整理清单', time: 2 },
      { type: 'subagent.end', agentId: 'thread-done', status: 'completed', time: 3 },
    ],
    subagents,
  });

  const running = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'thread-running', text: '补查一下许可证。' });
  assert.equal(running.ok, true);
  assert.equal(running.result.state, 'submitted');
  assert.deepEqual(running.result.target, { state: 'running' });
  assert.ok(submitted[0].input.text.includes('send_input'));
  assert.ok(submitted[0].input.text.includes('id="thread-running"'));
  assert.ok(submitted[0].input.text.includes('不要中断它'));

  const resumed = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'thread-done', text: '再把清单按目录归类。' });
  assert.equal(resumed.ok, true);
  assert.equal(resumed.result.state, 'submitted');
  assert.deepEqual(resumed.result.target, { state: 'completed' });
  assert.equal(resumed.result.placement, 'followup');
  assert.ok(submitted[1].input.text.includes('只有该后端允许恢复时才续派'));
  assert.ok(submitted[1].input.text.endsWith('再把清单按目录归类。'));
});

test('目标不属于本会话、参数非法或自指父会话时抛错且不提交普通消息', async t => {
  const subagents = { messaging: 'parent-mediated', history: async () => ({ events: [], uuids: [] }) };
  const { key, commands, submitted } = await openFakeSession(t, {
    backendId: 'claude',
    sessionId: 'parent-session-id',
    historyEvents: [{ type: 'subagent.start', agentId: 'sub-known', time: 1 }],
    subagents,
  });

  const unknown = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'ghost', text: '你好' });
  assert.equal(unknown.ok, false);
  assert.equal(unknown.error.code, 'unknown-subagent');

  const self = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'parent-session-id', text: '你好' });
  assert.equal(self.ok, false);
  assert.equal(self.error.code, 'bad-request');

  for (const bad of [
    { op: 'subagent-send', key, agentId: '', text: '你好' },
    { op: 'subagent-send', key, agentId: 'sub-known' },
    { op: 'subagent-send', key, agentId: 'sub-known', text: '   ' },
    { op: 'subagent-send', key, agentId: 'sub 1', text: '你好' },
    { op: 'subagent-send', key, agentId: 'sub<1>', text: '你好' },
    { op: 'subagent-send', key, agentId: 'sub-known', text: 'x'.repeat(100_001) },
  ]) {
    const response = await runAgentCommand(commands, bad);
    assert.equal(response.ok, false);
    assert.equal(response.error.code, 'bad-request');
  }
  assert.equal(submitted.length, 0, '校验失败时不能向父会话提交任何消息');
});

test('本会话事件里没有目标时，只用本会话 history 核对归属', async t => {
  const history = async agentId => {
    if (agentId === 'remote-child') {
      return {
        events: [{ type: 'assistant.message', agentId: 'remote-child', blocks: [{ type: 'text', text: '在' }] }],
        uuids: ['u-1'],
        parentAgentId: null,
        hasOlder: false,
        skippedFromStart: 0,
      };
    }
    if (agentId === 'empty-child') return { events: [{ type: 'subagent.start', agentId: 'empty-child', time: 1 }], uuids: [] };
    throw new Error('codex-subagent-unavailable');
  };
  const subagents = { messaging: 'parent-mediated', history };
  const { key, commands, submitted } = await openFakeSession(t, {
    backendId: 'claude',
    sessionId: 'parent-check',
    historyEvents: [],
    subagents,
  });

  const verified = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'remote-child', text: '继续。' });
  assert.equal(verified.ok, true);
  assert.equal(verified.result.state, 'submitted');
  assert.deepEqual(verified.result.target, { state: 'unknown' });
  assert.equal(submitted.length, 1);

  const missing = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'not-here', text: '继续。' });
  assert.equal(missing.ok, false);
  assert.equal(missing.error.code, 'unknown-subagent');
  assert.equal(submitted.length, 1);

  // history 返回的 start 事件也说明目标属于本会话。
  const fromPage = await runAgentCommand(commands, { op: 'subagent-send', key, agentId: 'empty-child', text: '开始。' });
  assert.equal(fromPage.ok, true);
  assert.deepEqual(fromPage.result.target, { state: 'running' });
});

test('后端不支持 parent-mediated 时抛 unsupported；父会话拒绝时明确失败', async t => {
  const direct = await openFakeSession(t, {
    backendId: 'claude',
    sessionId: 'parent-direct',
    historyEvents: [{ type: 'subagent.start', agentId: 'sub-1', time: 1 }],
    subagents: { messaging: 'direct' },
  });
  const refusedDirect = await runAgentCommand(direct.commands, { op: 'subagent-send', key: direct.key, agentId: 'sub-1', text: '你好' });
  assert.equal(refusedDirect.ok, false);
  assert.equal(refusedDirect.error.code, 'unsupported');
  assert.equal(direct.submitted.length, 0);

  const none = await openFakeSession(t, {
    backendId: 'claude',
    sessionId: 'parent-none',
    historyEvents: [{ type: 'subagent.start', agentId: 'sub-1', time: 1 }],
    subagents: undefined,
  });
  const refusedNone = await runAgentCommand(none.commands, { op: 'subagent-send', key: none.key, agentId: 'sub-1', text: '你好' });
  assert.equal(refusedNone.ok, false);
  assert.equal(refusedNone.error.code, 'unsupported');

  const rejecting = await openFakeSession(t, {
    backendId: 'claude',
    sessionId: 'parent-reject',
    historyEvents: [{ type: 'subagent.start', agentId: 'sub-1', time: 1 }],
    subagents: { messaging: 'parent-mediated' },
    submit: async () => ({ accepted: false, dropped: true, reason: 'has no room' }),
  });
  const refused = await runAgentCommand(rejecting.commands, { op: 'subagent-send', key: rejecting.key, agentId: 'sub-1', text: '你好' });
  assert.equal(refused.ok, false);
  assert.equal(refused.error.code, 'subagent-send-refused');
  assert.match(refused.error.message, /has no room/);
});

test('工具参数映射与封装文本结构固定可解析', () => {
  assert.deepEqual(subagentMessagingTool({ messaging: 'parent-mediated' }, 'claude'), { name: 'SendMessage', targetKey: 'to', messageKey: 'message' });
  assert.deepEqual(subagentMessagingTool({ messaging: 'parent-mediated', messagingTool: 'send_input' }, 'codex'), { name: 'send_input', targetKey: 'id', messageKey: 'message' });
  assert.equal(subagentMessagingTool({ messaging: 'parent-mediated', messagingTool: 'unknown_tool' }, 'codex'), undefined);
  assert.equal(subagentMessagingTool({ messaging: 'direct' }, 'claude'), undefined);

  const prompt = buildSubagentSendPrompt({
    agentId: ' child-1 ',
    text: '第一行\n第二行 🙂',
    tool: { name: 'SendMessage', targetKey: 'to', messageKey: 'message' },
    targetState: 'cancelled',
  });
  const [first, id, ...rest] = prompt.split('\n');
  assert.equal(first, `${SUBAGENT_SEND_MARKER}${'第一行\n第二行 🙂'.length}`);
  assert.equal(id, 'child-1');
  const body = rest.join('\n');
  assert.ok(body.endsWith('第一行\n第二行 🙂'));
});