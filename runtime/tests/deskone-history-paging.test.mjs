import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AgentError, AgentHub } from '../agent-host/lib/agents/hub.js';
import { serve } from '../agent-host/lib/agents/routes.js';

async function openDemo() {
  const dataRoot = await mkdtemp(join(tmpdir(), 'deskone-paging-'));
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
    capabilities: {},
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
      push: events => listeners[0](events),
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

let seq = 0;
function turnEvents(n) {
  return [
    { type: 'turn.start', turn: n, time: 1000 + n },
    { type: 'user.message', id: `c${n}`, seq: ++seq, source: 'user', text: `问题 ${n}`, time: 1000 + n },
    { type: 'assistant.message', attemptId: `a${n}`, seq: ++seq, turn: n, anchor: `a${n}`, blocks: [{ type: 'text', text: `回答 ${n}` }], canonical: true, time: 1000 + n },
    { type: 'turn.end', turn: n, time: 2000 + n, reason: { kind: 'completed' } },
  ];
}

const noop = () => {};
const idsOf = events => events.map(event => event.type === 'user.message' ? event.id : event.type);

test('默认 attach 不传 window 时仍回放整份日志且不带分页字段', async () => {
  const ctx = await openDemo();
  try {
    const all = [...turnEvents(1), ...turnEvents(2), ...turnEvents(3)];
    ctx.push(all);
    const view = ctx.hub.attach(ctx.key, noop);
    assert.deepEqual(view.events, all);
    assert.equal(Object.hasOwn(view, 'hasMore'), false);
    assert.equal(Object.hasOwn(view, 'nextCursor'), false);
    assert.ok(Array.isArray(view.submissions));
    assert.equal(typeof view.detach, 'function');
    view.detach();
    // prepareAttachment 无 window 的旧用法同样保持整份回放并保留 capabilities。
    const prepared = await ctx.hub.prepareAttachment(ctx.key);
    const attached = prepared(noop);
    assert.deepEqual(attached.events, all);
    assert.equal(Object.hasOwn(attached, 'hasMore'), false);
    assert.equal(typeof attached.capabilities, 'object');
    attached.detach();
  } finally {
    await ctx.close();
  }
});

test('limit 按完整回合取最新页，before 游标向前翻页不重不漏', async () => {
  const ctx = await openDemo();
  try {
    const all = [1, 2, 3, 4, 5].flatMap(turnEvents);
    ctx.push(all);
    const first = ctx.hub.attach(ctx.key, noop, { limit: 2 });
    assert.deepEqual(first.events, all.slice(12));
    assert.equal(first.hasMore, true);
    assert.equal(typeof first.nextCursor, 'number');
    first.detach();

    const second = ctx.hub.attach(ctx.key, noop, { limit: 2, before: first.nextCursor });
    assert.deepEqual(second.events, all.slice(4, 12));
    assert.equal(second.hasMore, true);
    assert.ok(second.nextCursor < first.nextCursor);
    second.detach();

    const third = ctx.hub.attach(ctx.key, noop, { limit: 2, before: second.nextCursor });
    assert.deepEqual(third.events, all.slice(0, 4));
    assert.equal(third.hasMore, false);
    assert.equal(third.nextCursor, null);
    third.detach();

    // 三页按“更早在前”拼起来恰好是完整且不重复的原始日志。
    assert.deepEqual([...third.events, ...second.events, ...first.events], all);
    // 已翻到最前再往前取：空页，不会重复返回任何事件。
    const empty = ctx.hub.attach(ctx.key, noop, { limit: 2, before: 0 });
    assert.deepEqual(empty.events, []);
    assert.equal(empty.hasMore, false);
    assert.equal(empty.nextCursor, null);
    empty.detach();
    // limit 大于总块数：一次返回全部且没有更多。
    const whole = ctx.hub.attach(ctx.key, noop, { limit: 99 });
    assert.deepEqual(whole.events, all);
    assert.equal(whole.hasMore, false);
    assert.equal(whole.nextCursor, null);
    whole.detach();
  } finally {
    await ctx.close();
  }
});

test('回合边界不被切开：回合前事件、回合间事件、未结束回合各成整块', async () => {
  const ctx = await openDemo();
  try {
    const preamble = [
      { type: 'session.ready', model: 'm1', title: '会话', time: 1 },
      { type: 'session.title', title: '整理后的标题', time: 2 },
    ];
    const turn1 = turnEvents(1);
    const between = [{ type: 'notice', level: 'info', text: '回合间提示', time: 3 }];
    const turn2 = turnEvents(2);
    const active = [
      { type: 'turn.start', turn: 3, time: 4 },
      { type: 'user.message', id: 'c3', seq: ++seq, source: 'user', text: '进行中', time: 4 },
      { type: 'assistant.delta', attemptId: 'a3', delta: { kind: 'text', text: '部分回答' }, time: 5 },
    ];
    const all = [...preamble, ...turn1, ...between, ...turn2, ...active];
    ctx.push(all);

    const pages = [];
    let before;
    for (let guard = 0; guard < 10; guard += 1) {
      const view = ctx.hub.attach(ctx.key, noop, before === undefined ? { limit: 1 } : { limit: 1, before });
      pages.push(view.events);
      view.detach();
      if (!view.hasMore) break;
      before = view.nextCursor;
      assert.equal(typeof before, 'number');
    }
    // 期望从新到旧：进行中的第 3 轮、第 2 轮、回合间通知、第 1 轮、会话开头。
    assert.equal(pages.length, 5);
    assert.deepEqual(pages[0], active);
    assert.deepEqual(pages[1], turn2);
    assert.deepEqual(pages[2], between);
    assert.deepEqual(pages[3], turn1);
    assert.deepEqual(pages[4], preamble);
    // 每一页内出现的 turn.end 都有同页的 turn.start，绝不是半轮；未结束回合整块返回。
    for (const page of pages) {
      const started = [];
      for (const event of page) {
        if (event.type === 'turn.start') started.push(event.turn);
        if (event.type === 'turn.end') assert.ok(started.includes(event.turn), `第 ${event.turn} 轮被切开`);
      }
    }
    const reversed = pages.slice().reverse().flat();
    assert.deepEqual(reversed, all);
    // 只给 before 不给 limit：返回游标之前的全部旧事件，hasMore=false。
    const newestOne = ctx.hub.attach(ctx.key, noop, { limit: 1 });
    const allOlder = ctx.hub.attach(ctx.key, noop, { before: newestOne.nextCursor });
    newestOne.detach();
    allOlder.detach();
    assert.deepEqual(allOlder.events, all.slice(0, all.length - active.length));
    assert.equal(allOlder.hasMore, false);
    assert.equal(allOlder.nextCursor, null);
  } finally {
    await ctx.close();
  }
});

test('分页参数非法时报 bad-request，且不会残留订阅或影响旧式 attach', async () => {
  const ctx = await openDemo();
  try {
    for (const window of [{ limit: 0 }, { limit: -1 }, { limit: 1.5 }, { limit: '2' }, { limit: NaN }, { before: -1 }, { before: 1.5 }, { before: 'x' }, { limit: 0, before: 5 }]) {
      assert.throws(
        () => ctx.hub.attach(ctx.key, noop, window),
        error => error instanceof AgentError && error.code === 'bad-request',
        `window ${JSON.stringify(window)} should be rejected`,
      );
    }
    for (const window of [{ limit: 0 }, { before: 'x' }]) {
      await assert.rejects(ctx.hub.prepareAttachment(ctx.key, window), error => error instanceof AgentError && error.code === 'bad-request');
    }
    // 非法请求没有添加监听：之后正常 attach 的事件只送达一次。
    const seen = [];
    const view = ctx.hub.attach(ctx.key, message => seen.push(message));
    ctx.push([{ type: 'notice', level: 'info', text: '一次', time: 9 }]);
    assert.equal(seen.length, 1);
    assert.deepEqual(seen[0].events.map(event => event.text), ['一次']);
    view.detach();
    // 空对象 window 与不传等价（旧客户端/透传默认值场景）。
    const plain = ctx.hub.attach(ctx.key, noop, {});
    assert.equal(Object.hasOwn(plain, 'hasMore'), false);
    plain.detach();
  } finally {
    await ctx.close();
  }
});

test('channels 分发层把 attach 的 limit/before 透传到 hub 并带回游标', async () => {
  const ctx = await openDemo();
  const connection = new EventEmitter();
  connection.frames = [];
  connection.send = text => { connection.frames.push(JSON.parse(text)); };
  connection.close = () => {};
  const request = async message => {
    connection.emit('message', JSON.stringify(message));
    for (let attempt = 0; attempt < 400; attempt += 1) {
      const reply = connection.frames.find(frame => frame.id === message.id);
      if (reply) return reply;
      await new Promise(resolve => setTimeout(resolve, 2));
    }
    throw new Error(`no reply for ${message.op}`);
  };
  try {
    const all = [1, 2, 3].flatMap(turnEvents);
    ctx.push(all);
    serve(connection, ctx.hub);
    assert.equal(connection.frames[0].op, 'ready');

    const newest = await request({ id: 1, op: 'attach', key: ctx.key, limit: 1 });
    assert.equal(newest.ok, true);
    assert.deepEqual(newest.result.events, all.slice(8));
    assert.equal(newest.result.hasMore, true);
    assert.equal(typeof newest.result.nextCursor, 'number');
    assert.equal(newest.result.key, ctx.key);

    const older = await request({ id: 2, op: 'attach', key: ctx.key, limit: 1, before: newest.result.nextCursor });
    assert.equal(older.ok, true);
    assert.deepEqual(older.result.events, all.slice(4, 8));
    assert.equal(older.result.hasMore, true);

    const oldest = await request({ id: 3, op: 'attach', key: ctx.key, limit: 1, before: older.result.nextCursor });
    assert.equal(oldest.ok, true);
    assert.deepEqual(oldest.result.events, all.slice(0, 4));
    assert.equal(oldest.result.hasMore, false);
    assert.equal(oldest.result.nextCursor, null);

    // 不传分页参数的旧客户端仍然拿到整份日志，响应形状不变。
    const legacy = await request({ id: 4, op: 'attach', key: ctx.key });
    assert.equal(legacy.ok, true);
    assert.deepEqual(legacy.result.events, all);
    assert.equal(Object.hasOwn(legacy.result, 'hasMore'), false);
    assert.equal(Object.hasOwn(legacy.result, 'nextCursor'), false);

    const invalid = await request({ id: 5, op: 'attach', key: ctx.key, limit: 0 });
    assert.equal(invalid.ok, false);
    assert.equal(invalid.error.code, 'bad-request');

    // 翻页后实时推送仍从当前 attach 送到客户端，不会丢事件。
    ctx.push([{ type: 'notice', level: 'info', text: '实时事件', time: 99 }]);
    await new Promise(resolve => setTimeout(resolve, 20));
    const pushed = connection.frames.find(frame => frame.op === 'events' && frame.events?.some(event => event.text === '实时事件'));
    assert.ok(pushed, '实时 events 帧应当送达');
  } finally {
    connection.emit('close');
    await ctx.close();
  }
});
