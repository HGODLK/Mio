import test from 'node:test';
import assert from 'node:assert/strict';
import { createCodexAuth } from '../agent-host/lib/vendor/agent-backends/agent-backends.mjs';

function setup({ account = null, requires = true, status = { authMethod: null, requiresOpenaiAuth: true }, credential, config = {} } = {}) {
  const state = { account, requires, status };
  const global = [];
  const hub = {
    generation: 1,
    onGlobal(listener) { global.push(listener); return () => global.splice(global.indexOf(listener), 1); },
    onGlobalRequest() {},
    async call(method) {
      if (method === 'account/read') {
        if (state.account instanceof Error) throw state.account;
        return { account: state.account, requiresOpenaiAuth: state.requires };
      }
      if (method === 'getAuthStatus') {
        if (state.status instanceof Error) throw state.status;
        return state.status;
      }
      if (method === 'config/read') return { config };
      if (method === 'account/login/start') return { loginId: 'L', verificationUrl: 'https://auth.openai.com/device', userCode: 'X' };
      return {};
    },
  };
  const auth = createCodexAuth({ hub, credential, config });
  const seen = [];
  auth.subscribe(notice => seen.push(notice.level));
  return { auth, seen, state, emit: (method, params) => global.slice().forEach(listener => listener(method, params)) };
}
const replay = auth => { const rows = []; auth.subscribe(notice => rows.push(notice.key)); return rows; };

test('确认缺少凭据时提示，登录成功后撤销且不再重放', async () => {
  const { auth, seen, emit } = setup();
  await auth.start();
  assert.deepEqual(seen, ['warning']);
  assert.deepEqual(replay(auth), ['codex-auth-required']);
  const login = await auth.deviceLogin();
  emit('account/login/completed', { loginId: 'L', success: true });
  assert.equal(await login.done, true);
  assert.deepEqual(seen, ['warning', 'clear']);
  assert.deepEqual(replay(auth), []);
});

test('已登录、探测失败或状态未确认都不误报', async () => {
  for (const options of [
    { account: { type: 'chatgpt', planType: 'plus' } },
    { account: { type: 'apiKey' } },
    { account: new Error('offline') },
    { requires: false },
    { config: { model_provider: 'custom' } },
    { status: new Error('offline') },
    { status: { authMethod: 'chatgpt', requiresOpenaiAuth: true } },
  ]) {
    const { auth, seen } = setup(options);
    await auth.start();
    assert.deepEqual(seen, [], JSON.stringify(options));
  }
});

test('外部完成登录或重新读到账号后撤销旧提示', async () => {
  const { auth, seen, state, emit } = setup();
  await auth.start();
  state.account = { type: 'chatgpt', planType: 'plus' };
  emit('account/login/completed', { loginId: null, success: true });
  await new Promise(resolve => setImmediate(resolve));
  assert.deepEqual(seen, ['warning', 'clear']);
  assert.equal(auth.source, 'codex-login');
});

test('重新连接时缺失已解决也会撤销', async () => {
  const { auth, seen, state } = setup();
  await auth.start();
  state.account = { type: 'apiKey' };
  await auth.reconnect();
  assert.deepEqual(seen, ['warning', 'clear']);
});
