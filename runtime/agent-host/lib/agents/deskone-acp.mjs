import { registerHooks } from 'node:module';

// 仅适配已知的 DSH ACP 桥，其他版本保留原始行为。
export function adaptAcp(source) {
  const changes = [
    // 初始化时只检查传输能力，实际提交仍由 assertImageRoute 校验当前模型。
    ['imagePromptEnabled = await supportsAcpImagePrompts(ctx, config.provider, config.model);',
      'imagePromptEnabled = !!ctx.get("attachments") && !!ctx.get("llm");'],
    ['ctx.on("agent/status",', 'ctx.on("agent/assistant-stream", ({agent,frame}) => ownedRecord(agent)?.deskFrame(frame));ctx.on("agent/status",'],
    ['return this.modelControl.options(signal);', 'return this.modelControl.options(signal).then(o => this.deskModes(o));'],
    ['this.modelControl.options().then((configOptions)', 'this.configOptions().then((configOptions)'],
    ['return this.modelControl.set(configId, value, signal);', `
      if (configId !== "deskone-mode") return this.modelControl.set(configId,value,signal).then(o => this.deskModes(o));
      if (!this.deskModes([])[0]?.options.some(o => o.value === value)) throw Error("Unsupported permission mode");
      this.agent.session.append("sandbox/mode", {mode:value});
      this.agent.session.append("approval/policy", {policy:value==="danger-full-access"?"never":"ask"});
      return this.configOptions(signal);`],
    ['onSessionEvent(session, event) {', `
    deskModes(options) {
      const policy = this.ctx.get("sandboxPolicy");
      if (!policy) return options;
      return [...options, {id:"deskone-mode",category:"mode",type:"select",name:"权限模式",
        currentValue:policy.resolve({session:this.agent.session}).mode, options:[
          {value:"read-only",name:"仅可查看"},{value:"workspace-write",name:"工作区内修改"},
          {value:"danger-full-access",name:"完全权限"}]}];
    }
    deskFrame(frame) {
      if (frame.type === "start") this.deskSent = {};
      const chunk = frame.chunk;
      if (frame.type !== "chunk" || !chunk?.text) return;
      const kind = chunk.type === "text-delta" ? "agent_message_chunk" :
        chunk.type === "reasoning-delta" ? "agent_thought_chunk" : null;
      if (!kind) return;
      const sent = this.deskSent ??= {};
      this.outputTail = this.outputTail.then(async () => {
        await this.notify({sessionId:this.agent.session.id,update:{sessionUpdate:kind,content:{type:"text",text:chunk.text}}});
        sent[kind] = (sent[kind] || "") + chunk.text;
      }).catch(() => {});
    }
    async deskCommit(session,event,sent) {
      const result = [];
      for (const update of await assistantUpdates(this.ctx,session,event)) {
        const kind = update.sessionUpdate, text = update.content?.text;
        if (text && sent?.[kind]) {
          if (sent[kind].startsWith(text)) { sent[kind] = sent[kind].slice(text.length); continue; }
          if (text.startsWith(sent[kind])) update.content.text = text.slice(sent[kind].length);
          sent[kind] = "";
        }
        result.push(update);
      }
      return result;
    }
    onSessionEvent(session, event) {`],
    ['const delivery = this.outputTail.then(async () => {', 'const sent = this.deskSent; this.deskSent = undefined; const delivery = this.outputTail.then(async () => {'],
    ['for (const update of await assistantUpdates(this.ctx, session, event))', 'for (const update of await this.deskCommit(session,event,sent))']
  ];
  if (!changes.every(([before]) => source.includes(before))) return source;
  for (const [before,after] of changes) source = source.replace(before,after);
  return source;
}

registerHooks({load(url,context,next) {
  const result = next(url,context);
  if (!url.endsWith('/dsh-acp/lib/index.js') || !result.source) return result;
  return {...result,source:adaptAcp(Buffer.from(result.source).toString())};
}});
