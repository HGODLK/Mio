import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { randomUUID } from 'node:crypto';
import { listChannelModels } from '../agent-host/lib/agents/channels.js';

const model = 'deepseek-v4.1-flash-1214';

test('两种兼容接口支持路径回退、嵌套列表与不同鉴权头', async t => {
  const key = randomUUID();
  const server = createServer((req, res) => {
    const bearer = req.headers.authorization === 'Bearer ' + key;
    if (req.url === '/compatible/v1/models' && bearer) {
      res.end(JSON.stringify({ data: { models: [{ model_id: model }] } }));
    } else if (req.url === '/messages-api/v1/models' && req.headers['x-api-key'] === key) {
      res.end(JSON.stringify({ data: [{ id: model }] }));
    } else {
      res.writeHead(404).end();
    }
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => server.close());
  const root = 'http://127.0.0.1:' + server.address().port;
  for (const endpoints of [{ openai: root + '/compatible' }, { anthropic: root + '/messages-api' }]) {
    assert.deepEqual(await listChannelModels({ endpoints, key }), [model]);
  }
});

test('阿里云 Token Plan 仅对模型目录使用同域 Bearer，保留对话地址', async t => {
  const root = 'https://token-plan.cn-beijing.maas.aliyuncs.com';
  const endpoints = { anthropic: root + '/apps/anthropic' };
  const key = randomUUID();
  let status = 200;
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, root + '/compatible-mode/v1/models');
    assert.deepEqual(options.headers, { authorization: 'Bearer ' + key });
    assert.equal(options.redirect, 'manual');
    return Response.json({ data: [{ id: model }] }, { status });
  });
  assert.deepEqual(await listChannelModels({ endpoints, key, authHeader: 'x-api-key' }), [model]);
  assert.equal(endpoints.anthropic, root + '/apps/anthropic');
  status = 401;
  await assert.rejects(listChannelModels({ endpoints, key }), /401/);
});

test('相似域名不使用百炼模型目录', async t => {
  const base = 'https://token-plan.cn-beijing.maas.aliyuncs.com.invalid/apps/anthropic';
  const urls = [];
  t.mock.method(globalThis, 'fetch', async url => {
    urls.push(url);
    return new Response('', { status: 404 });
  });
  await assert.rejects(listChannelModels({ endpoints: { anthropic: base }, key: randomUUID() }), /404/);
  assert.ok(urls.length && urls.every(url => url.startsWith(base + '/')));
});
