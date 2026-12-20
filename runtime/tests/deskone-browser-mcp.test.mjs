import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const script = join(here, '..', 'agent-host', 'lib', 'agents', 'browser-mcp.mjs');
const wait = ms => new Promise(resolve => setTimeout(resolve, ms));

async function until(predicate, { timeout = 5000, interval = 25, label = 'condition' } = {}) {
  const deadline = Date.now() + timeout;
  for (;;) {
    const value = predicate();
    if (value) return value;
    if (Date.now() > deadline) throw new Error('timeout waiting for ' + label);
    await wait(interval);
  }
}

/** 启动真实 MCP 子进程；请求通过 stdout/stdin 走 JSON-RPC，应用侧用临时目录里的 .req/.out 文件模拟。 */
function startServer(t) {
  const dir = mkdtempSync(join(tmpdir(), 'deskone-browser-mcp-'));
  const child = spawn(process.execPath, [script, 'test-browser-key'], {
    env: { ...process.env, DESKONE_BROWSER_DIR: dir },
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  let buffer = '';
  let stderr = '';
  const waiters = new Map();
  child.stdout.setEncoding('utf8');
  child.stderr.setEncoding('utf8');
  child.stderr.on('data', chunk => { stderr += chunk; });
  child.stdout.on('data', chunk => {
    buffer += chunk;
    let index;
    while ((index = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, index);
      buffer = buffer.slice(index + 1);
      if (!line.trim()) continue;
      const message = JSON.parse(line);
      const resolve = waiters.get(message.id);
      if (resolve) { waiters.delete(message.id); resolve(message); }
    }
  });
  t.after(async () => {
    child.kill();
    // 等子进程真正退出再删临时目录：Windows 上子进程仍打开着目录内文件时 rmSync 会 EPERM。
    if (child.exitCode === null && child.signalCode === null) {
      await new Promise(resolve => {
        const timer = setTimeout(() => { child.kill('SIGKILL'); resolve(); }, 1500);
        child.once('exit', () => { clearTimeout(timer); resolve(); });
      });
    }
    rmSync(dir, { recursive: true, force: true, maxRetries: 10, retryDelay: 50 });
  });
  const request = (id, method, params) => new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error(`rpc timeout ${method} (stderr=${stderr})`)), 8000);
    waiters.set(id, message => { clearTimeout(timer); resolve(message); });
    child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id, method, ...(params === undefined ? {} : { params }) }) + '\n');
  });
  const notify = (method, params) => { child.stdin.write(JSON.stringify({ jsonrpc: '2.0', method, params }) + '\n'); };
  return { dir, request, notify };
}

function requestFiles(dir) {
  return readdirSync(dir).filter(name => name.endsWith('.req'));
}

async function readRequest(dir) {
  const name = await until(() => requestFiles(dir)[0], { label: 'browser .req file' });
  return { name, path: join(dir, name), payload: JSON.parse(readFileSync(join(dir, name), 'utf8')) };
}

test('initialize 与 tools/list 暴露完整 viewport 参数和截图坐标协议说明', async t => {
  const server = startServer(t);
  const init = await server.request(1, 'initialize', { protocolVersion: '2025-03-26', capabilities: {}, clientInfo: { name: 'test', version: '1' } });
  assert.equal(init.result.protocolVersion, '2025-03-26');
  assert.equal(init.result.serverInfo.name, 'deskone_browser');

  const listed = await server.request(2, 'tools/list', {});
  assert.deepEqual(listed.result.tools.map(item => item.name), ['browser', 'mcp_list', 'mcp_call']);
  const tool = listed.result.tools[0];
  assert.equal(tool.name, 'browser');
  const schema = tool.inputSchema;
  assert.equal(schema.additionalProperties, false);
  assert.deepEqual(schema.required, ['action']);
  assert.deepEqual(schema.properties.action.enum, ['open', 'read', 'click', 'fill', 'scroll', 'screenshot', 'viewport']);
  // zoom 放开到 25..200
  assert.equal(schema.properties.zoom.minimum, 25);
  assert.equal(schema.properties.zoom.maximum, 200);
  assert.equal(schema.properties.zoom.type, 'integer');
  // 自定义分辨率范围
  assert.equal(schema.properties.width.minimum, 640);
  assert.equal(schema.properties.width.maximum, 3840);
  assert.equal(schema.properties.height.minimum, 360);
  assert.equal(schema.properties.height.maximum, 2560);
  // 显示方式枚举与 desktop 开关
  assert.deepEqual(schema.properties.fitMode.enum, ['fit-width', 'fit-contain', 'actual-size']);
  assert.equal(schema.properties.desktop.type, 'boolean');
  assert.equal(schema.properties.x.minimum, 0);
  assert.equal(schema.properties.y.minimum, 0);
  // 可选局部截图 region：对象参数、四个字段必填、保持 additionalProperties=false
  assert.equal(schema.properties.region.type, 'object');
  assert.equal(schema.properties.region.additionalProperties, false);
  assert.deepEqual(schema.properties.region.required, ['x', 'y', 'width', 'height']);
  for (const name of ['x', 'y']) {
    assert.equal(schema.properties.region.properties[name].type, 'integer');
    assert.equal(schema.properties.region.properties[name].minimum, 0);
  }
  for (const name of ['width', 'height']) {
    assert.equal(schema.properties.region.properties[name].type, 'integer');
    assert.equal(schema.properties.region.properties[name].minimum, 1);
  }
  // 描述里必须说明截图坐标版本、视口信息与局部截图语义
  for (const keyword of ['fitMode', 'coordinateVersion', 'imageWidth', 'imageHeight', 'zoom', 'desktop', 'screenshot',
    'region', 'fullImageWidth', 'fullImageHeight', 'crop']) {
    assert.ok(tool.description.includes(keyword), `description missing ${keyword}`);
  }
  const pong = await server.request(3, 'ping', {});
  assert.deepEqual(pong.result, {});
});

test('viewport 调用原样转发 width/height/zoom/fitMode/desktop 并回传实际视口 JSON', async t => {
  const server = startServer(t);
  const args = { action: 'viewport', width: 1366, height: 768, zoom: 75, fitMode: 'fit-contain', desktop: true };
  const pending = server.request(10, 'tools/call', { name: 'browser', arguments: args });
  const request = await readRequest(server.dir);
  assert.equal(request.payload.key, 'test-browser-key');
  assert.deepEqual(request.payload.args, args);
  assert.ok(request.payload.expires > Date.now());
  assert.ok(request.payload.expires <= Date.now() + 86000);
  const info = {
    requestedWidth: 1366, requestedHeight: 768, renderWidth: 1366, renderHeight: 768,
    cssViewportWidth: 1366, cssViewportHeight: 768, displayWidth: 720, displayHeight: 800,
    fitScale: 0.375, zoom: 75, desktop: true, fitMode: 'fit-contain',
    coordinateVersion: 4, changed: true, message: '视口已变化，旧截图坐标已失效，请重新截图',
  };
  writeFileSync(request.path.replace(/\.req$/, '.out'), JSON.stringify({ result: JSON.stringify(info) }));
  const reply = await pending;
  assert.equal(reply.result.content.length, 1);
  assert.equal(reply.result.content[0].type, 'text');
  assert.deepEqual(JSON.parse(reply.result.content[0].text), info);
  // 处理完成后临时请求文件被清理
  await until(() => requestFiles(server.dir).length === 0, { label: 'request cleanup' });
});

test('screenshot 返回图片内容与包含宽高和坐标版本的元数据文本', async t => {
  const server = startServer(t);
  const pending = server.request(20, 'tools/call', { name: 'browser', arguments: { action: 'screenshot' } });
  const request = await readRequest(server.dir);
  assert.deepEqual(request.payload.args, { action: 'screenshot' });
  const meta = {
    kind: 'screenshot', imageWidth: 720, imageHeight: 800, coordinateVersion: 5,
    coordinateSpace: 'screenshot-pixels',
    viewport: { requestedWidth: 1920, requestedHeight: 1080, renderWidth: 1920, renderHeight: 2133, cssViewportWidth: 1920, cssViewportHeight: 2133, displayWidth: 720, displayHeight: 800, fitScale: 0.375, zoom: 100, desktop: true, fitMode: 'fit-width', coordinateVersion: 5 },
  };
  writeFileSync(request.path.replace(/\.req$/, '.out'), JSON.stringify({ image: 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAAB', meta }));
  const reply = await pending;
  assert.equal(reply.result.isError, undefined);
  assert.equal(reply.result.content.length, 2);
  assert.deepEqual(reply.result.content[0], { type: 'image', mimeType: 'image/png', data: 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAAB' });
  assert.equal(reply.result.content[1].type, 'text');
  const parsed = JSON.parse(reply.result.content[1].text);
  assert.equal(parsed.imageWidth, 720);
  assert.equal(parsed.imageHeight, 800);
  assert.equal(parsed.coordinateVersion, 5);
  assert.equal(parsed.viewport.fitScale, 0.375);
  assert.equal(parsed.viewport.renderHeight, 2133);
});

test('screenshot 的局部区域参数原样转发，裁剪图与区域元数据文本一并回传', async t => {
  const server = startServer(t);
  const args = { action: 'screenshot', region: { x: 100, y: 50, width: 300, height: 200 } };
  const pending = server.request(21, 'tools/call', { name: 'browser', arguments: args });
  const request = await readRequest(server.dir);
  assert.equal(request.payload.key, 'test-browser-key');
  assert.deepEqual(request.payload.args, args);
  const meta = {
    kind: 'screenshot', imageWidth: 300, imageHeight: 200, coordinateVersion: 5,
    coordinateSpace: 'screenshot-pixels',
    region: { x: 100, y: 50, width: 300, height: 200 },
    fullImageWidth: 720, fullImageHeight: 800,
    viewport: { requestedWidth: 1920, requestedHeight: 1080, renderWidth: 1920, renderHeight: 2133, cssViewportWidth: 1920, cssViewportHeight: 2133, displayWidth: 720, displayHeight: 800, fitScale: 0.375, zoom: 100, desktop: true, fitMode: 'fit-width', coordinateVersion: 5 },
  };
  writeFileSync(request.path.replace(/\.req$/, '.out'), JSON.stringify({ image: 'iVBORw0KGgo', meta }));
  const reply = await pending;
  assert.equal(reply.result.isError, undefined);
  assert.equal(reply.result.content.length, 2);
  assert.deepEqual(reply.result.content[0], { type: 'image', mimeType: 'image/png', data: 'iVBORw0KGgo' });
  const parsed = JSON.parse(reply.result.content[1].text);
  assert.equal(parsed.imageWidth, 300);
  assert.equal(parsed.imageHeight, 200);
  assert.deepEqual(parsed.region, { x: 100, y: 50, width: 300, height: 200 });
  assert.equal(parsed.fullImageWidth, 720);
  assert.equal(parsed.fullImageHeight, 800);
  assert.equal(parsed.coordinateVersion, 5);
  // 旧版整张截图 meta（没有 region/fullImageWidth）仍原样透传，不因新增可选字段改变
  await until(() => requestFiles(server.dir).length === 0, { label: 'cropped request cleanup' });
  const fullPending = server.request(22, 'tools/call', { name: 'browser', arguments: { action: 'screenshot' } });
  const fullRequest = await readRequest(server.dir);
  const fullMeta = { kind: 'screenshot', imageWidth: 720, imageHeight: 800, coordinateVersion: 5, coordinateSpace: 'screenshot-pixels' };
  writeFileSync(fullRequest.path.replace(/\.req$/, '.out'), JSON.stringify({ image: 'iVBORw0KGgo', meta: fullMeta }));
  const fullReply = await fullPending;
  assert.deepEqual(JSON.parse(fullReply.result.content[1].text), fullMeta);
  await until(() => requestFiles(server.dir).length === 0, { label: 'full request cleanup' });
});

test('局部区域非法时 App 返回的 error 原样转为 isError，不产生图片内容', async t => {
  const server = startServer(t);
  const args = { action: 'screenshot', region: { x: 700, y: 0, width: 100, height: 100 } };
  const pending = server.request(23, 'tools/call', { name: 'browser', arguments: args });
  const request = await readRequest(server.dir);
  assert.deepEqual(request.payload.args, args);
  const message = '截图区域超出范围：region(700, 0, 100, 100) 超出当前截图 720×800';
  writeFileSync(request.path.replace(/\.req$/, '.out'), JSON.stringify({ error: message }));
  const reply = await pending;
  assert.equal(reply.result.isError, true);
  assert.deepEqual(reply.result.content, [{ type: 'text', text: message }]);
});

test('旧截图坐标被拒绝时错误文本原样返回 isError 提示重新截图', async t => {
  const server = startServer(t);
  const args = { action: 'click', x: 12, y: 34 };
  const pending = server.request(30, 'tools/call', { name: 'browser', arguments: args });
  const request = await readRequest(server.dir);
  assert.deepEqual(request.payload.args, args);
  const message = '视口已变化（坐标版本 3 → 4），旧截图坐标已失效，请重新截图';
  writeFileSync(request.path.replace(/\.req$/, '.out'), JSON.stringify({ error: message }));
  const reply = await pending;
  assert.equal(reply.result.isError, true);
  assert.equal(reply.result.content[0].text, message);
});

test('旧版仅返回 image 的回复仍按单张图片兼容处理且未知方法返回错误', async t => {
  const server = startServer(t);
  const pending = server.request(40, 'tools/call', { name: 'browser', arguments: { action: 'screenshot' } });
  const request = await readRequest(server.dir);
  writeFileSync(request.path.replace(/\.req$/, '.out'), JSON.stringify({ image: 'AAAA' }));
  const reply = await pending;
  assert.deepEqual(reply.result.content, [{ type: 'image', mimeType: 'image/png', data: 'AAAA' }]);
  const unknown = await server.request(41, 'no/such/method', {});
  assert.equal(unknown.error.code, -32601);
});

test('绑定工具通过当前会话转发，参数不能替换分派动作', async t => {
  const server = startServer(t);
  const args = { server: 'local', tool: 'lookup', arguments: { query: '示例' } };
  const pending = server.request(61, 'tools/call', { name: 'mcp_call', arguments: args });
  const request = await readRequest(server.dir);
  assert.deepEqual(request.payload.args, { ...args, action: 'mcp_call' });
  writeFileSync(request.path.replace(/\.req$/, '.out'), JSON.stringify({ result: 'ok' }));
  assert.equal((await pending).result.content[0].text, 'ok');
});
