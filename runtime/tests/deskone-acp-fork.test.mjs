import test from 'node:test';
import assert from 'node:assert/strict';
import { adaptAcpFork } from '../agent-host/lib/agents/deskone-acp.mjs';

/** DSH 0.3.0-rc.4 dsh-acp 编译产物中的三处最小锚点（真实文件由设备上运行的 DSH 提供）。 */
function fakeCompiledBridge() {
  return [
    'const implementation = {',
    '\t\tasync initialize(_params) {',
    '\t\t\treturn { agentCapabilities: {',
    '\t\t\t\tsessionCapabilities: {',
    '\t\t\t\t\t\tclose: {},',
    '\t\t\t\t\t\tlist: {},',
    '\t\t\t\t\t\tresume: {}',
    '\t\t\t\t\t}',
    '\t\t\t\t} };',
    '\t\t},',
    '\t\tasync listSessions(params, signal) {',
    '\t\t\treturn { sessions: [] };',
    '\t\t},',
    '\t};',
    'const connection = agent({ name: "deepseek-harness-acp" }).onRequest(methods.agent.session.new, () => implementation.newSession()).onNotification(methods.agent.session.cancel, ({ params }) => implementation.cancel(params)).connect(stream);',
  ].join('\n');
}

test('DSH ACP 桥补丁声明 fork 并注册 session/fork 与 session/rewind', () => {
  const source = fakeCompiledBridge();
  const patched = adaptAcpFork(source);
  assert.notEqual(patched, source);
  assert.match(patched, /fork: \{\}/);
  assert.match(patched, /async deskoneFork\(params, signal, mode\)/);
  assert.match(patched, /onRequest\("session\/fork"/);
  assert.match(patched, /onRequest\("session\/rewind", \{ parse: /);
  assert.match(patched, /readonlyView\(\)/);
  assert.match(patched, /view\.fork\(childId, \{ at: boundary, meta: \{\} \}\)/);
  // 生成的方法不能破坏原有方法顺序。
  assert.ok(patched.indexOf('deskoneFork') < patched.indexOf('async listSessions'));
});

test('DSH ACP 桥版本不匹配时保持原样，不冒险改坏普通对话', () => {
  const source = 'export const name = "acp"; // unknown future build';
  assert.equal(adaptAcpFork(source), source);
});

test('自定义 rewind 注册使用三参数解析器，启动连接时不依赖内置方法表', () => {
  const patched = adaptAcpFork(fakeCompiledBridge());
  let connected = false;
  const bridge = {
    onRequest(method, parser, handler) {
      if (method === 'session/rewind') {
        assert.equal(typeof handler, 'function');
        const params = { sessionId: 's', turn: 3 };
        assert.equal(parser.parse(params), params);
      }
      return this;
    },
    onNotification() { return this; },
    connect() { connected = true; },
  };
  new Function('agent', 'methods', 'stream', patched)(() => bridge, { agent: { session: {} } }, {});
  assert.equal(connected, true);
});
