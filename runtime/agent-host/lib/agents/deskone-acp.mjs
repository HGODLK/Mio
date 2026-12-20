import { registerHooks } from 'node:module';

/**
 * DeskOne 审批模式 → DSH 会话日志里的持久事件。
 * DSH 的权限由 sandbox/mode 与 approval/policy 两个整值开关折叠而成；
 * 只接受界面实际提供的三种模式，未知值直接拒绝，避免写坏会话状态。
 */
export function deskoneModeEvents(value) {
  if (value !== "read-only" && value !== "workspace-write" && value !== "danger-full-access") throw new Error("Unsupported permission mode");
  return [
    ["sandbox/mode", { mode: value }],
    ["approval/policy", { policy: value === "danger-full-access" ? "never" : "ask" }],
  ];
}

// 仅适配已知的 DSH ACP 桥，其他版本保留原始行为。
export function adaptSteering(source) {
  const guard = 'if (this.inflight !== void 0) throw invalidParams$1("a prompt is already in flight for this session");';
  if (!source.includes(guard) || !source.includes('admitAcpPrompt(this.ctx, promptSelection, params.prompt, imageEnabled,')) return source;
  return source.replace(guard, `
    if (params._meta?.mioSteer === true) {
      const current = this.inflight;
      if (!current?.messageQueued || current.settlementStarted || typeof this.agent.steer !== "function")
        throw invalidParams$1("steering unavailable");
      const signal = requestSignal ?? new AbortController().signal;
      const content = await admitAcpPrompt(this.ctx, this.agent.model.current(), params.prompt, imageEnabled, signal);
      signal.throwIfAborted();
      if (this.inflight !== current || current.settlementStarted || current.admissionController.signal.aborted)
        throw invalidParams$1("turn ended during steering");
      this.agent.steer(createUserMessage({content, source: {kind: "user"}}));
      return {stopReason:"end_turn", _meta:{mioSteered:true}};
    }
    ${guard}`);
}

export function adaptAcp(source) {
  source = adaptSteering(source);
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
      this.deskApplyMode(value);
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
    deskApplyMode(value) {
      for (const [type, data] of deskoneModeEvents(value)) this.agent.session.append(type, data);
      // 同步 DSH 的 permission/preset 身份，原生 /permission 与恢复后的会话都能看到匹配的预设；无该服务或为 custom 时跳过。
      try {
        const preset = this.ctx.get("permissionPresets")?.current?.(this.agent.session);
        if (typeof preset === "string" && preset !== "" && preset !== "custom") this.agent.session.append("permission/preset", {preset});
      } catch {}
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
  // 注入桥内的 deskApplyMode 调用模块顶层的 deskoneModeEvents；把同一份实现带进目标模块，单测可直接验证。
  source = 'const deskoneModeEvents = ' + deskoneModeEvents.toString() + ';\n' + source;
  return adaptAcpFork(source);
}

/**
 * 给 DSH 0.3.0-rc.4 的 ACP 桥补原生分叉/回退（官方客户端走内部 session/fork，但 ACP 桥未暴露）。
 * 仅当编译产物锚点完全匹配时生效；不匹配时保留原桥行为，由宿主报告不支持，不假装成功。
 */
export function adaptAcpFork(source) {
  const forkMethod = [
    '\t\tasync deskoneFork(params, signal, mode) {',
    '\t\t\tassertOpen();',
    '\t\t\tconst parentId = brandString(params.sessionId);',
    '\t\t\tconst record = sessions.get(parentId);',
    '\t\t\tif (record === void 0) throw invalidParams("session is not active");',
    '\t\t\tconst meta = params._meta && typeof params._meta === "object" ? params._meta : void 0;',
    '\t\t\tconst anchor = meta && typeof meta.deskoneAnchor === "string" && meta.deskoneAnchor !== "" ? meta.deskoneAnchor : void 0;',
    '\t\t\tlet turn;',
    '\t\t\tif (anchor !== void 0) {',
    '\t\t\t\tconst match = /#(\\d+)(?:\\.\\d+)?$/.exec(anchor);',
    '\t\t\t\tif (match === null) throw invalidParams("unsupported message anchor");',
    '\t\t\t\tturn = Number(match[1]);',
    '\t\t\t}',
    '\t\t\tconst session = record.agent.session;',
    '\t\t\tconst view = typeof session.readonlyView === "function" ? session.readonlyView() : void 0;',
    '\t\t\tif (view === void 0 || typeof view.fork !== "function") throw internalError("session fork is unavailable");',
    '\t\t\tconst events = view.snapshotEvents();',
    '\t\t\tconst ends = events.filter(event => event.type === "turn/end");',
    '\t\t\tlet boundary;',
    '\t\t\tif (mode === "rewind") {',
    '\t\t\t\tif (turn === void 0 || turn <= 1) throw invalidParams("cannot rewind before the first turn");',
    '\t\t\t\tconst target = ends.find(event => Number(event.data && event.data.turn) === turn - 1) ?? ends[turn - 2];',
    '\t\t\t\tboundary = target && target.seq;',
    '\t\t\t} else if (turn === void 0) {',
    '\t\t\t\tconst last = events.findLast(event => event.type === "turn/end");',
    '\t\t\t\tif (last === void 0) throw invalidParams("session has no completed turn to fork from");',
    '\t\t\t\tboundary = last.seq;',
    '\t\t\t\tfor (const next of events.slice(boundary + 1)) {',
    '\t\t\t\t\tif (next.type === "turn/start" || next.type === "user/message" && next.surfaceOp === "append" || next.type === "agent/inbox/spliced") break;',
    '\t\t\t\t\tboundary = next.seq;',
    '\t\t\t\t}',
    '\t\t\t} else {',
    '\t\t\t\tconst target = ends.find(event => Number(event.data && event.data.turn) === turn) ?? ends[turn - 1];',
    '\t\t\t\tboundary = target && target.seq;',
    '\t\t\t}',
    '\t\t\tif (boundary === void 0) throw invalidParams("fork boundary is unavailable");',
    '\t\t\tconst childId = brandString("session-" + randomUUID());',
    '\t\t\tconst child = await view.fork(childId, { at: boundary, meta: {} });',
    '\t\t\ttry {',
    '\t\t\t\tif (typeof child.flush === "function") await child.flush();',
    '\t\t\t} finally {',
    '\t\t\t\tif (typeof child.close === "function") await child.close();',
    '\t\t\t}',
    '\t\t\treturn { sessionId: childId };',
    '\t\t},',
  ].join('\n');
  const forkChanges = [
    [
      'sessionCapabilities: {\n\t\t\t\t\t\tclose: {},\n\t\t\t\t\t\tlist: {},\n\t\t\t\t\t\tresume: {}\n\t\t\t\t\t}',
      'sessionCapabilities: {\n\t\t\t\t\t\tclose: {},\n\t\t\t\t\t\tlist: {},\n\t\t\t\t\t\tresume: {},\n\t\t\t\t\t\tfork: {}\n\t\t\t\t\t}',
    ],
    [
      '\t\tasync listSessions(params, signal) {',
      forkMethod + '\n\t\tasync listSessions(params, signal) {',
    ],
    [
      '.onNotification(methods.agent.session.cancel, ({ params }) => implementation.cancel(params)).connect(stream);',
      '.onNotification(methods.agent.session.cancel, ({ params }) => implementation.cancel(params)).onRequest("session/fork", ({ params, signal }) => implementation.deskoneFork(params, signal, "fork")).onRequest("session/rewind", { parse: (params) => params }, ({ params, signal }) => implementation.deskoneFork(params, signal, "rewind")).connect(stream);',
    ],
  ];
  if (!forkChanges.every(([before]) => source.includes(before))) return source;
  for (const [before, after] of forkChanges) source = source.replace(before, after);
  return source;
}

registerHooks({load(url,context,next) {
  const result = next(url,context);
  if (!url.endsWith('/dsh-acp/lib/index.js') || !result.source) return result;
  return {...result,source:adaptAcp(Buffer.from(result.source).toString())};
}});
