import { mkdir, open, readdir, realpath, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { pathToFileURL } from 'node:url';

const valid = value => typeof value === 'string' && /^[a-zA-Z0-9_-]{1,128}$/.test(value);
const index = (home, root) => join(home, '.deskone', 'agy-children', root);
const transcript = (home, id) => join(home, '.gemini', 'antigravity-cli', 'brain', id, '.system_generated/logs/transcript.jsonl');

// 只记录父子标识，不保存整个钩子输入。路径由固定规则构造。
export async function indexChild(input, home = homedir()) {
  const { conversationId: id, rootConversationId: root } = input;
  if (!valid(id) || !valid(root) || id === root) return;
  const dir = index(home, root);
  await mkdir(dir, { recursive: true, mode: 0o700 });
  if (await realpath(dir) !== dir) return;
  await writeFile(join(dir, id), '', { mode: 0o600, flag: 'wx' }).catch(e => {
    if (e.code !== 'EEXIST') throw e;
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  let data = '';
  for await (const chunk of process.stdin.setEncoding('utf8')) if (data.length < 1048576) data += chunk;
  try { await indexChild(JSON.parse(data)); } catch { /* 钩子不干扰主任务 */ }
}

const text = v => typeof v === 'string' ? v.trim().slice(0, 16000) : '';
export function trackAgy(live, event) {
  const id = event.callId;
  if (!id || event.parentCallId) return;
  const calls = live.agyCalls ??= new Map();
  if (event.type === 'tool.call' && event.name === 'agy_subagent') {
    let args = {};
    try { args = JSON.parse(event.argsJson) ?? {}; } catch {}
    const prompt = [args.prompt, args.task, args.message, args.description, event.presentation?.title].map(text).find(Boolean);
    calls.set(id, { prompt, time: event.time, output: '' });
  }
  const call = calls.get(id);
  if (!call) return;
  if (event.type === 'tool.output') call.output = (call.output + (event.text || '')).slice(-16000);
  if (event.type === 'tool.result') {
    call.result = text(event.errorText) || text(event.text) || call.output;
    call.finished = event.time;
  }
}

async function rowsFor(home, id) {
  const path = transcript(home, id);
  if (await realpath(path) !== path) return [];
  const file = await open(path, 'r');
  try {
    const stat = await file.stat();
    if (!stat.isFile() || stat.size > 16 * 1024 * 1024) return [];
    const rows = [];
    for (const line of (await file.readFile('utf8')).split('\n')) {
      if (!line) continue;
      let row;
      try { row = JSON.parse(line); } catch { continue; }
      const body = text(row?.content) || text(row?.text);
      if (!body) continue;
      if (row.type === 'USER_INPUT' || row.role === 'user') rows.push({ role: 'user', body });
      else if (row.type === 'PLANNER_RESPONSE' || row.role === 'assistant') rows.push({ role: 'assistant', body });
      else if (row.type === 'GENERIC' || row.role === 'tool') rows.push({ role: 'tool', body, name: text(row.toolName) || '工具' });
    }
    return rows;
  } finally { await file.close(); }
}

export async function agyHistory(live, agentId, window, home = homedir()) {
  const id = agentId.slice(4);
  const call = live.agyCalls?.get(id);
  if (!agentId.startsWith('agy:') || !call) throw new Error('此会话中没有对应的委派记录');
  const root = live.session.ref.sessionId;
  let rows;
  if (valid(root)) {
    const children = await readdir(index(home, root)).catch(() => []);
    const matches = [];
    for (const child of children.filter(valid).slice(-128)) {
      const exactId = child === id || call.result?.split(/[^a-zA-Z0-9_-]+/).includes(child);
      if (call.child && child !== call.child) continue;
      if (!exactId && !call.child && !call.prompt) continue;
      const list = await rowsFor(home, child).catch(() => []);
      if (!list.length) continue;
      if (exactId || call.child === child) { rows = list; call.child = child; break; }
      if (list.find(r => r.role === 'user')?.body === call.prompt) matches.push({ child, list });
    }
    if (!rows && matches.length === 1 &&
        [...live.agyCalls.values()].filter(c => c.prompt === call.prompt).length === 1) {
      rows = matches[0].list;
      call.child = matches[0].child;
    }
  }
  // ACP 未提供独立记录时只回放真实委派和返回，明确标注来源。
  if (!rows) {
    rows = [];
    if (call.prompt) rows.push({ role: 'user', body: '委派任务 · ' + call.prompt });
    const output = call.result || call.output;
    if (output) rows.push({ role: 'assistant', body: '委派回传 · ' + output });
  }
  const end = Math.min(rows.length, window?.skipFromStart ?? rows.length);
  const start = Math.max(0, end - Math.min(32, window?.count ?? 24));
  const events = [];
  for (let i = start; i < end; i++) {
    const { role, body, name } = rows[i];
    const base = { parentCallId: id, seq: i * 2 + 1, time: call.time };
    const key = agentId + ':' + i;
    if (role === 'user') events.push({ ...base, type: 'user.message', text: body, id: key });
    else if (role === 'tool') {
      events.push({ ...base, type: 'tool.call', name, callId: key, argsJson: '{}' });
      events.push({ ...base, type: 'tool.result', seq: base.seq + 1, callId: key, text: body });
    } else events.push({ ...base, type: 'assistant.message', attemptId: key, blocks: [{ type: 'text', text: body }] });
  }
  return { events, hasOlder: start > 0, skippedFromStart: start, uuids: [] };
}
