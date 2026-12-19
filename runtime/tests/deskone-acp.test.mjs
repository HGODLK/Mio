import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { resolveDshArgs } from '../agent-host/lib/agents/acp-env.js';
import { adaptAcp } from '../agent-host/lib/agents/deskone-acp.mjs';

test('DSH 同名模型按渠道隔离图片和推理能力', t => {
  const dir = mkdtempSync(join(tmpdir(), 'deskone-'));
  t.after(() => rmSync(dir, { recursive:true, force:true }));
  const profile = {id:'shared', supportsImage:true, reasoningEnabled:true,
    tiers:[{level:'off'},{level:'high',apiValue:'high'}]};
  writeFileSync(join(dir,'deskone-models.json'), JSON.stringify({
    first:[profile], second:[{id:'shared',supportsImage:false,reasoningEnabled:false}]
  }));
  function model(id) {
    const args = resolveDshArgs([],dir,{id,transport:'gateway',models:['shared']},{v1Url:'http://127.0.0.1/v1'});
    return JSON.parse(readFileSync(args.at(-1),'utf8'))[0].config.providers['deskone-gateway'].models[0];
  }
  assert.deepEqual(model('first').input, ['text','image']);
  assert.deepEqual(model('first').reasoningEfforts, {off:null,high:'high'});
  assert.deepEqual(model('second').input, ['text']);
  assert.equal(model('second').reasoningEfforts,false);
});

test('未知 ACP 版本不做局部替换', () => {
  const source = 'return this.modelControl.options(signal);';
  assert.equal(adaptAcp(source), source);
});
