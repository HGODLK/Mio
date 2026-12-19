// 子代理运行配置：主机持久化设置，并映射到各后端真实提供的接口。
// 子代理只读限制只做额外拒绝，不改变父会话授权。
import { randomUUID } from 'node:crypto';
import { mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { AgentError } from './errors.js';

export const SUBAGENT_DEFAULTS = Object.freeze({
  model: '',
  effort: '',
  maxConcurrent: 0,
  permission: 'inherit',
  allowNested: true,
  instructionsEnabled: false,
  instructions: '',
});
export const SUBAGENT_EFFORT_LEVELS = Object.freeze(['low', 'medium', 'high', 'xhigh', 'max']);
export const SUBAGENT_PERMISSIONS = Object.freeze(['inherit', 'read-only', 'workspace-write', 'danger-full-access']);
export const SUBAGENT_MAX_CONCURRENT = 8;
export const SUBAGENT_MAX_INSTRUCTIONS = 20000;

const NONE = Object.freeze({
  model: false,
  effort: false,
  maxConcurrent: false,
  permission: false,
  nested: false,
  instructions: false,
});
const CAPABILITIES = Object.freeze({
  // Claude Code 的 Claude Agent SDK 可注入子代理模型、思考强度、并发、嵌套深度和追加系统提示词。
  claude: Object.freeze({ model: true, effort: true, maxConcurrent: true, permission: true, nested: true, instructions: true }),
  // Codex app-server 的 thread/start config 可覆盖 agents.max_threads 与 agents.max_depth。
  codex: Object.freeze({ model: false, effort: false, maxConcurrent: true, permission: false, nested: true, instructions: false }),
});
const KNOWN_BACKENDS = ['claude', 'codex', 'acp:dsh', 'acp:agy', 'acp:pi', 'acp:gemini', 'acp:opencode', 'acp:qwen'];

export const subagentCapabilities = backendId => CAPABILITIES[backendId] ?? NONE;

export function subagentCapabilitiesAll() {
  return Object.fromEntries(KNOWN_BACKENDS.map(id => [id, { ...subagentCapabilities(id) }]));
}

const bad = message => new AgentError('bad-request', message);

function stringField(value, name, max) {
  if (typeof value !== 'string') throw bad(`${name} must be a string`);
  if (value.includes('\0')) throw bad(`${name} must not contain NUL`);
  if (value.length > max) throw bad(`${name} must be at most ${max} characters`);
  return value;
}

/** 只更新 patch 中出现的字段；未知字段忽略，保持旧客户端兼容。 */
export function mergeSubagentSettings(current = SUBAGENT_DEFAULTS, patch) {
  if (patch === undefined) return { ...current };
  if (!patch || typeof patch !== 'object' || Array.isArray(patch)) throw bad('settings must be an object');
  const next = { ...current };
  if (Object.hasOwn(patch, 'model')) {
    const model = stringField(patch.model, 'model', 256).trim();
    if (/[\u0000-\u001f]/.test(model)) throw bad('model must not contain control characters');
    next.model = model;
  }
  if (Object.hasOwn(patch, 'effort')) {
    const effort = stringField(patch.effort, 'effort', 32).trim();
    if (effort !== '' && !SUBAGENT_EFFORT_LEVELS.includes(effort)) {
      throw bad(`effort must be one of ${SUBAGENT_EFFORT_LEVELS.join(', ')} or empty`);
    }
    next.effort = effort;
  }
  if (Object.hasOwn(patch, 'maxConcurrent')) {
    const value = patch.maxConcurrent;
    if (!Number.isSafeInteger(value) || value < 0 || value > SUBAGENT_MAX_CONCURRENT) {
      throw bad(`maxConcurrent must be an integer from 0 to ${SUBAGENT_MAX_CONCURRENT}`);
    }
    next.maxConcurrent = value;
  }
  if (Object.hasOwn(patch, 'permission')) {
    if (!SUBAGENT_PERMISSIONS.includes(patch.permission)) {
      throw bad(`permission must be one of ${SUBAGENT_PERMISSIONS.join(', ')}`);
    }
    next.permission = patch.permission;
  }
  if (Object.hasOwn(patch, 'allowNested')) {
    if (typeof patch.allowNested !== 'boolean') throw bad('allowNested must be a boolean');
    next.allowNested = patch.allowNested;
  }
  if (Object.hasOwn(patch, 'instructionsEnabled')) {
    if (typeof patch.instructionsEnabled !== 'boolean') throw bad('instructionsEnabled must be a boolean');
    next.instructionsEnabled = patch.instructionsEnabled;
  }
  if (Object.hasOwn(patch, 'instructions')) {
    next.instructions = stringField(patch.instructions, 'instructions', SUBAGENT_MAX_INSTRUCTIONS);
  }
  return next;
}

// 使用 SDK 标记的子代理身份，不根据任务名或提示词判断。空结果继续走原来的授权链。
const readTools = new Set(['Read', 'Glob', 'Grep', 'LS', 'ToolSearch']);
async function limitSubagentTool(input) {
  if (!input.agent_id || readTools.has(input.tool_name)) return {};
  return {
    hookSpecificOutput: {
      hookEventName: 'PreToolUse',
      permissionDecision: 'deny',
      permissionDecisionReason: 'DeskOne 子代理已设为只读，仅允许文件读取与搜索。',
    },
  };
}

/** Claude Code：通过 CLI 环境变量与 SDK 的 appendSubagentSystemPrompt 选项下发。 */
export function claudeSubagentOptions(settings) {
  const env = {
    // 深度 1 表示子代理不能再派生子代理；2 允许一层嵌套。
    CLAUDE_CODE_MAX_SUBAGENT_SPAWN_DEPTH: settings.allowNested ? '2' : '1',
  };
  if (settings.model) env.CLAUDE_CODE_SUBAGENT_MODEL = settings.model;
  if (settings.effort) env.CLAUDE_CODE_SUBAGENT_EFFORT = settings.effort;
  if (settings.maxConcurrent > 0) env.CLAUDE_CODE_MAX_CONCURRENT_SUBAGENTS = String(settings.maxConcurrent);
  const instructions = settings.instructionsEnabled ? settings.instructions.trim() : '';
  return {
    env,
    ...(settings.permission === 'read-only' ? { hooks: { PreToolUse: [{ hooks: [limitSubagentTool] }] } } : {}),
    ...(instructions ? { instructions } : {}),
  };
}

/** Codex：通过 app-server thread/start 的 config 覆盖下发。 */
export function codexSubagentOptions(settings) {
  const config = { 'agents.max_depth': settings.allowNested ? 2 : 1 };
  if (settings.maxConcurrent > 0) config['agents.max_threads'] = settings.maxConcurrent;
  return { config };
}

/** 返回该后端真正支持的子代理配置；不支持或未验证的字段不会传给后端。 */
export function subagentBackendOptions(backendId, settings) {
  if (!settings) return undefined;
  if (backendId === 'claude') return claudeSubagentOptions(settings);
  if (backendId === 'codex') return codexSubagentOptions(settings);
  return undefined;
}

export class SubagentSettingsStore {
  #file;
  #value;
  #pending = Promise.resolve();

  constructor(dataRoot) {
    this.#file = dataRoot ? join(dataRoot, 'subagent-settings.json') : undefined;
  }

  async #load() {
    if (this.#value !== undefined) return this.#value;
    if (!this.#file) return (this.#value = { ...SUBAGENT_DEFAULTS });
    try {
      const raw = JSON.parse(await readFile(this.#file, 'utf8'));
      this.#value = mergeSubagentSettings({ ...SUBAGENT_DEFAULTS }, raw);
    } catch {
      // 文件缺失或损坏都回退默认值，不让坏配置阻止主机启动。
      this.#value = { ...SUBAGENT_DEFAULTS };
    }
    return this.#value;
  }

  async read() {
    await this.#pending.catch(() => {});
    return { ...await this.#load() };
  }

  update(patch) {
    const result = this.#pending.then(async () => {
      const current = await this.#load();
      const next = mergeSubagentSettings(current, patch);
      if (this.#file && JSON.stringify(next) !== JSON.stringify(current)) {
        await mkdir(dirname(this.#file), { recursive: true, mode: 0o700 });
        const temporary = `${this.#file}.${randomUUID()}.tmp`;
        try {
          await writeFile(temporary, `${JSON.stringify(next)}\n`, { mode: 0o600 });
          await rename(temporary, this.#file);
        } catch (error) {
          await rm(temporary, { force: true });
          throw error;
        }
      }
      this.#value = next;
      return { ...next };
    });
    this.#pending = result.catch(() => {});
    return result;
  }

  get pending() { return this.#pending; }
}