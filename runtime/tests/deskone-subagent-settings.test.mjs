import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands, runAgentCommand } from '../agent-host/lib/agents/commands.js';
import {
  SUBAGENT_DEFAULTS,
  SubagentSettingsStore,
  claudeSubagentOptions,
  codexSubagentOptions,
  mergeSubagentSettings,
  subagentBackendOptions,
  subagentCapabilities,
  subagentCapabilitiesAll,
} from '../agent-host/lib/agents/subagent-settings.js';
import * as vendor from '../agent-host/lib/vendor/agent-backends/agent-backends.mjs';

const full = {
  model: 'claude-haiku-4-5',
  effort: 'high',
  maxConcurrent: 3,
  permission: 'danger-full-access',
  allowNested: false,
  instructionsEnabled: true,
  instructions: '  只读审查，不要修改文件。  ',
};

test('子代理设置校验与默认值', () => {
  assert.deepEqual(mergeSubagentSettings(SUBAGENT_DEFAULTS, {}), SUBAGENT_DEFAULTS);
  assert.deepEqual(mergeSubagentSettings(SUBAGENT_DEFAULTS, full), {
    ...full,
    model: 'claude-haiku-4-5',
    instructions: '  只读审查，不要修改文件。  ',
  });
  for (const bad of [
    { model: 1 },
    { model: 'a'.repeat(257) },
    { model: 'bad\nmodel' },
    { effort: 'turbo' },
    { maxConcurrent: -1 },
    { maxConcurrent: 9 },
    { maxConcurrent: 1.5 },
    { permission: 'root' },
    { allowNested: 'yes' },
    { instructionsEnabled: 1 },
    { instructions: 'x'.repeat(20001) },
    null,
    [],
  ]) {
    assert.throws(() => mergeSubagentSettings(SUBAGENT_DEFAULTS, bad), error => error.code === 'bad-request');
  }
  // 只更新指定字段，其余保持原值。
  const partial = mergeSubagentSettings({ ...SUBAGENT_DEFAULTS, model: 'keep', effort: 'low' }, { maxConcurrent: 2 });
  assert.equal(partial.model, 'keep');
  assert.equal(partial.effort, 'low');
  assert.equal(partial.maxConcurrent, 2);
});

test('子代理设置主机文件持久化与坏文件回退', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'deskone-subagent-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const store = new SubagentSettingsStore(dir);
  assert.deepEqual(await store.read(), SUBAGENT_DEFAULTS);
  await store.update(full);
  const saved = JSON.parse(await readFile(join(dir, 'subagent-settings.json'), 'utf8'));
  assert.equal(saved.model, full.model);
  assert.equal(saved.effort, full.effort);
  assert.equal(saved.maxConcurrent, full.maxConcurrent);
  assert.equal(saved.permission, full.permission);
  assert.equal(saved.allowNested, false);
  assert.equal(saved.instructions, full.instructions);

  // 新实例（模拟主机重启）读到同一份配置。
  const reopened = new SubagentSettingsStore(dir);
  assert.deepEqual(await reopened.read(), full);
  await reopened.update({ effort: '', maxConcurrent: 0 });
  assert.deepEqual(await new SubagentSettingsStore(dir).read(), { ...full, effort: '', maxConcurrent: 0 });

  // 损坏文件不阻塞启动，回退默认值；下一次保存覆盖坏文件。
  await writeFile(join(dir, 'subagent-settings.json'), '{broken', 'utf8');
  const recovered = new SubagentSettingsStore(dir);
  assert.deepEqual(await recovered.read(), SUBAGENT_DEFAULTS);
  await recovered.update({ model: 'fixed' });
  assert.equal((await recovered.read()).model, 'fixed');
});

test('子代理配置只映射后端真实支持的接口，不携带权限配置', () => {
  const claude = claudeSubagentOptions(mergeSubagentSettings(SUBAGENT_DEFAULTS, full));
  assert.equal(claude.env.CLAUDE_CODE_SUBAGENT_MODEL, 'claude-haiku-4-5');
  assert.equal(claude.env.CLAUDE_CODE_SUBAGENT_EFFORT, 'high');
  assert.equal(claude.env.CLAUDE_CODE_MAX_CONCURRENT_SUBAGENTS, '3');
  assert.equal(claude.env.CLAUDE_CODE_MAX_SUBAGENT_SPAWN_DEPTH, '1');
  assert.equal(claude.instructions, '只读审查，不要修改文件。');
  assert.equal(JSON.stringify(claude).includes('danger-full-access'), false);

  const claudeNested = claudeSubagentOptions(mergeSubagentSettings(SUBAGENT_DEFAULTS, { ...full, allowNested: true, instructionsEnabled: false, maxConcurrent: 0, model: '', effort: '' }));
  assert.equal(claudeNested.env.CLAUDE_CODE_MAX_SUBAGENT_SPAWN_DEPTH, '2');
  assert.equal(Object.hasOwn(claudeNested.env, 'CLAUDE_CODE_SUBAGENT_MODEL'), false);
  assert.equal(Object.hasOwn(claudeNested.env, 'CLAUDE_CODE_SUBAGENT_EFFORT'), false);
  assert.equal(Object.hasOwn(claudeNested.env, 'CLAUDE_CODE_MAX_CONCURRENT_SUBAGENTS'), false);
  assert.equal(Object.hasOwn(claudeNested, 'instructions'), false);

  const codex = codexSubagentOptions(mergeSubagentSettings(SUBAGENT_DEFAULTS, full));
  assert.deepEqual(codex.config, { 'agents.max_depth': 1, 'agents.max_threads': 3 });
  assert.equal(JSON.stringify(codex).includes('danger-full-access'), false);
  const codexNested = codexSubagentOptions(mergeSubagentSettings(SUBAGENT_DEFAULTS, { ...full, allowNested: true, maxConcurrent: 0 }));
  assert.deepEqual(codexNested.config, { 'agents.max_depth': 2 });

  assert.equal(subagentBackendOptions('acp:dsh', full), undefined);
  assert.equal(subagentBackendOptions('acp:agy', full), undefined);
  assert.equal(subagentCapabilities('claude').instructions, true);
  assert.equal(subagentCapabilities('claude').permission, true);
  assert.equal(subagentCapabilities('codex').model, false);
  assert.equal(subagentCapabilities('codex').maxConcurrent, true);
  assert.equal(subagentCapabilities('acp:dsh').nested, false);
  assert.equal(subagentCapabilitiesAll()['acp:pi'].maxConcurrent, false);
});

test('vendored 后端的 Claude 追加指令与 Codex config 覆盖可被测试', () => {
  const base = {
    abortController: new AbortController(),
    cwd: process.cwd(),
    sessionId: '00000000-0000-0000-0000-000000000000',
    permissionMode: 'default',
    env: {},
    canUseTool: async () => ({ behavior: 'deny' }),
  };
  const withInstructions = vendor.buildQueryOptions({ ...base, subagentInstructions: '只读检查' });
  assert.equal(withInstructions.appendSubagentSystemPrompt, '只读检查');
  const plain = vendor.buildQueryOptions(base);
  assert.equal(Object.hasOwn(plain, 'appendSubagentSystemPrompt'), false);
  const codex = vendor.resolveCodexStartOptions({}, undefined, false, [], { 'agents.max_depth': 1, 'agents.max_threads': 4 });
  assert.deepEqual(codex.config, { 'agents.max_depth': 1, 'agents.max_threads': 4 });
  const noSubagent = vendor.resolveCodexStartOptions({}, undefined, false, []);
  assert.equal(Object.hasOwn(noSubagent, 'config'), false);
});

test('主机会话打开时带上已保存的子代理配置，且命令协议可读写', async t => {
  const dir = await mkdtemp(join(tmpdir(), 'deskone-subagent-hub-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  const captures = [];
  const fakeBackend = id => ({
    id,
    descriptor: { label: id },
    detect: async () => ({ installed: true, version: id === 'codex' ? '0.177.4' : undefined }),
    async open(target, host) {
      const session = {
        ref: { sessionId: `${id}-session` },
        cwd: target.cwd ?? host.cwd,
        status: 'idle',
        subscribe: () => () => {},
        history: async () => [],
        dispose: async () => {},
        capabilities: {},
      };
      captures.push({ id, host, target, session });
      return session;
    },
  });
  const hub = new AgentHub({
    dataRoot: dir,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({
      ACP_PRESETS: [],
      claudeBackend: fakeBackend('claude'),
      codexBackend: fakeBackend('codex'),
    }),
  });
  t.after(() => hub.dispose().catch(() => {}));
  const commands = createAgentCommands(hub);

  const initial = await runAgentCommand(commands, { op: 'subagent-settings' });
  assert.equal(initial.ok, true);
  assert.deepEqual(initial.result.settings, SUBAGENT_DEFAULTS);
  assert.equal(initial.result.capabilities.claude.instructions, true);

  const saved = await runAgentCommand(commands, { op: 'subagent-settings', settings: full });
  assert.equal(saved.ok, true);
  assert.equal(saved.result.settings.model, full.model);

  await hub.start({ backendId: 'claude', target: { kind: 'create', cwd: dir } });
  await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: dir } });
  const claudeHost = captures.find(entry => entry.id === 'claude').host;
  assert.equal(claudeHost.subagentSettings.env.CLAUDE_CODE_SUBAGENT_MODEL, full.model);
  assert.equal(claudeHost.subagentSettings.env.CLAUDE_CODE_SUBAGENT_EFFORT, 'high');
  assert.equal(claudeHost.subagentSettings.env.CLAUDE_CODE_MAX_CONCURRENT_SUBAGENTS, '3');
  assert.equal(claudeHost.subagentSettings.env.CLAUDE_CODE_MAX_SUBAGENT_SPAWN_DEPTH, '1');
  assert.equal(claudeHost.subagentSettings.instructions, '只读审查，不要修改文件。');
  assert.equal(JSON.stringify(claudeHost.subagentSettings).includes('danger-full-access'), false);

  const codexHost = captures.find(entry => entry.id === 'codex').host;
  assert.deepEqual(codexHost.subagentSettings.config, { 'agents.max_depth': 1, 'agents.max_threads': 3 });

  const invalid = await runAgentCommand(commands, { op: 'subagent-settings', settings: { maxConcurrent: 99 } });
  assert.equal(invalid.ok, false);
  assert.equal(invalid.error.code, 'bad-request');

  // 重新创建 Hub（模拟主机重启）仍读取持久化配置。
  const restarted = new AgentHub({
    dataRoot: dir,
    cliEnv: { cachedEnv: () => ({}), resolve: async () => ({}) },
    load: async () => ({ ACP_PRESETS: [], claudeBackend: fakeBackend('claude'), codexBackend: fakeBackend('codex') }),
  });
  t.after(() => restarted.dispose().catch(() => {}));
  assert.equal((await restarted.subagentSettings()).settings.model, full.model);
});
test('只读子代理保留读取与搜索，主代理仍按原权限处理', async () => {
  const readOnly = claudeSubagentOptions({ ...SUBAGENT_DEFAULTS, permission: 'read-only' });
  const check = readOnly.hooks.PreToolUse[0].hooks[0];
  assert.deepEqual(await check({ tool_name: 'Write' }), {});
  assert.deepEqual(await check({ agent_id: 'child', tool_name: 'Read' }), {});
  for (const tool_name of ['Write', 'Bash', 'Edit', 'Agent', 'mcp__external']) {
    const result = await check({ agent_id: 'child', tool_name });
    assert.equal(result.hookSpecificOutput.permissionDecision, 'deny');
  }
  assert.equal(claudeSubagentOptions(SUBAGENT_DEFAULTS).hooks, undefined);
});
