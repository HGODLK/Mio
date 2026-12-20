import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, realpath, rm, mkdir, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { installationOf, selectedInstallation } from '../agent-host/lib/agents/agent-install.js';
import { trackAgy, agyHistory, indexChild } from '../agent-host/lib/agents/agy-history.mjs';

test('选择版本仅改变本次安装，不改变推荐版', () => {
  const before = installationOf('codex');
  const custom = selectedInstallation('codex', {}, '.', '9.0.0-rc.1');
  assert.equal(custom.packages[0].version, '9.0.0-rc.1');
  assert.deepEqual(installationOf('codex'), before);
  assert.throws(() => selectedInstallation('codex', {}, '.', '../foo'));
  assert.throws(() => selectedInstallation('acp:agy', {}, '.', '999.0.0'));
});

test('agy 按父会话隔离，能分页，找不到记录时只显示委派回传', async t => {
  const home = await realpath(await mkdtemp(join(tmpdir(), 'deskone-')));
  t.after(() => rm(home, { recursive: true, force: true }));
  const live = { session: { ref: { sessionId: 'one' } } };
  trackAgy(live, { type: 'tool.call', callId: 'task', name: 'agy_subagent', argsJson: '{"prompt":"制作"}' });
  trackAgy(live, { type: 'tool.result', callId: 'task', text: '完成' });
  const read = window => agyHistory(live, 'agy:task', window, home);
  await assert.rejects(agyHistory(live, 'agy:unknown', null, home));
  const dir = join(home, '.gemini/antigravity-cli/brain/sub/.system_generated/logs');
  await mkdir(dir, { recursive: true });
  await writeFile(join(dir, 'transcript.jsonl'), '{"type":"USER_INPUT","content":"制作"}\n{"type":"PLANNER_RESPONSE","content":"答复"}\n{');
  await indexChild({ conversationId: 'sub', rootConversationId: 'two' }, home);
  assert.equal((await read()).events[1].blocks[0].text, '委派回传 · 完成');
  await indexChild({ conversationId: 'sub', rootConversationId: 'one' }, home);
  const page = await read({ count: 1 });
  assert.equal(page.events[0].blocks[0].text, '答复');
  assert.equal(page.hasOlder, true);
  assert.equal((await read({ skipFromStart: page.skippedFromStart })).events[0].text, '制作');
});
