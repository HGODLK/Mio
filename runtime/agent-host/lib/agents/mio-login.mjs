import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline';
import { join } from 'node:path';
import { writeJson } from './api-keys.js';

export function agyWindows(payload) {
  const data = payload?.command?.data;
  const groups = Object.values(data ?? {}).find(list=>Array.isArray(list) && list.some(g=>g.buckets));
  return (groups ?? []).flatMap(group=>(group.buckets ?? []).filter(
    bucket=>Number.isFinite(bucket.remaining_fraction)
  ).map(bucket=>({
    group:group.name, name:bucket.window, utilization:1-bucket.remaining_fraction,
    resetsAt:Date.parse(bucket.reset_time) || undefined,
  })));
}

export class HarnessLogin {
  dispose() { this.child?.kill(); }
  async auth(root, command, env, action, loginId, includeUsage) {
    const base = {backend:'acp:dsh',login:true,auth:'unknown'};
    if (loginId && loginId !== this.view?.loginId) return {...base,state:'cancelled'};
    if (action === 'cancel') {
      this.dispose();
      return this.view = {...base,state:'cancelled', loginId};
    }
    if (action === 'status' && (loginId || this.view?.state === 'waiting')) return this.view;
    if (action === 'status' && this.pending) return this.pending;
    if (!['status','login','logout'].includes(action)) throw Error('未知账号操作');
    this.dispose();
    const patch = join(root,'mio-auth.patch.yml');
    writeJson(patch,[{id:'acp',disabled:true},{id:'acp-app-startup',disabled:true},
      {insert:[{id:'webserver',name:'@deepseek-ai/dsh-host-webserver',config:{host:'127.0.0.1',port:0}},
        {id:'mio-auth',name:new URL('./mio-account.mjs', import.meta.url).href}]}]);
    const child = this.child = spawn(command,['--profile','acp','--patch',patch],{
      env:{...process.env,...env,MIO_ACCOUNT_ACTION:action,MIO_ACCOUNT_USAGE:includeUsage ? "1" : "0"},stdio:['ignore','pipe','ignore']});
    if (action === 'login') base.loginId = randomUUID();
    this.view = {...base,state:'starting'};
    this.pending = new Promise(resolve=>{
      const timer = setTimeout(()=>{child.kill();finish({state:'timed-out'});},action==='login'?300000:15000);
      const finish = data=>{
        if (data.state !== 'waiting') clearTimeout(timer);
        if (child !== this.child || !['starting','waiting'].includes(this.view.state)) return resolve({...base,state:'cancelled'});
        this.view = {...base,...data};
        this.pending = null;
        resolve(this.view);
      };
      createInterface({input:child.stdout}).on('line',line=>{
        if (line.startsWith('MIO_AUTH ')) {
          try { finish(JSON.parse(line.slice(9))); } catch { finish({state:'failed'}); }
        }
      });
      const failed = ()=>finish({state:'failed',error:'请检查 DeepSeek Harness 安装及版本'});
      child.once('error',failed);
      child.once('close',failed);
    });
    return action === 'login' ? this.view : this.pending;
  }
}

export function accountModel(id) {
  try {
    const pair = JSON.parse(id);
    return Array.isArray(pair) && pair[0] === 'deepseek-account' && typeof pair[1] === 'string';
  } catch { return false; }
}

export function codexWindows(limits) {
  return [limits?.primary,limits?.secondary].filter(w=>Number.isFinite(w?.usedPercent)).map(w=>({
    name:w.windowDurationMins === 300 ? '5h' : w.windowDurationMins === 10080 ? 'weekly' : String(w.windowDurationMins)+' 分钟',
    utilization:w.usedPercent / 100, resetsAt:w.resetsAt ? w.resetsAt*1000 : undefined,
  }));
}


export function claudeWindows(limits) {
  return ['five_hour', 'seven_day'].flatMap(name => {
    const window = limits?.[name];
    const percent = window?.utilization_precise ?? window?.utilization;
    if (!Number.isFinite(percent)) return [];
    return [{name, utilization:percent / 100, resetsAt:Date.parse(window.resets_at) || undefined}];
  });
}

// 只向官方客户端提交只读控制请求；不创建用户回合，不扫描历史会话。
export async function readUsage(backend, {argv:[file,...args],env}) {
  if (backend === 'acp:agy') {
    const {stdout} = await promisify(execFile)(file,[...args,'usage','--json'],{
      env,timeout:7000,maxBuffer:256000,
    });
    return agyWindows(JSON.parse(stdout));
  }
  const claude = backend === 'claude';
  const flags = claude ? ['-p','--verbose','--input-format','stream-json','--output-format','stream-json',
    '--no-session-persistence','--strict-mcp-config','--tools','','--setting-sources','user'] : ['app-server'];
  return new Promise(resolve=>{
    const cli = spawn(file,[...args,...flags],{env,stdio:['pipe','pipe','ignore'],windowsHide:true});
    let done = false;
    const finish = (windows=[]) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      cli.stdin.destroy();
      cli.kill();
      resolve(windows);
    };
    const timer = setTimeout(()=>finish(), 9000);
    cli.on('error',()=>finish());
    cli.stdin.on('error',()=>finish());
    cli.once('close',()=>finish());
    const send = data => cli.stdin.write(JSON.stringify(data)+'\n');
    createInterface({input:cli.stdout}).on('line',line=>{
      let msg;
      try { msg=JSON.parse(line); } catch { return; }
      if (claude) {
        if (msg.type === 'control_response' && msg.response?.request_id === '2')
          finish(claudeWindows(msg.response.response?.rate_limits));
      } else if (msg.id === 1 && msg.result) {
        send({method:'initialized'});
        send({method:'account/rateLimits/read',id:2,params:{}});
      } else if (msg.id === 2) finish(codexWindows(msg.result?.rateLimits));
    });
    if (claude) {
      send({type:'control_request',request_id:'1',request:{subtype:'initialize'}});
      send({type:'control_request',request_id:'2',request:{subtype:'get_usage',skip_behaviors:true}});
    } else send({method:'initialize',id:1,params:{clientInfo:{name:'mio',title:'Mio',version:'1.0'}}});
  });
}
