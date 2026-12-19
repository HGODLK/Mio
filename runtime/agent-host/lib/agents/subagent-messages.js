// DeskOne：子代理定向消息（parent-mediated）的输入校验与父会话转发封装。
// Claude 与 Codex 由父代理用自己的工具把消息转发给子代理；主机只通过父会话 submit 下发指令，
// 不直接伪造子代理已收到，也不把这条指令退化成父会话的普通用户消息。

/** 父会话回显/历史里识别这条定向消息的固定标记（与提示词注入同风格，带版本号）。 */
export const SUBAGENT_SEND_MARKER = '<!-- deskone:subagent-send:v1 -->';
export const SUBAGENT_SEND_MAX_AGENT_ID = 512;
export const SUBAGENT_SEND_MAX_TEXT = 100_000;
/** 运行中也要能追加，所以交给后端排队（followup），不打断当前回合。 */
export const SUBAGENT_SEND_PLACEMENT = 'followup';

// 目标 ID 只能是单个标识符：不能带空白、换行、引号或尖括号，避免破坏封装格式或误导父代理。
const AGENT_ID = /^[^\s<>"\u0000-\u001f\u007f]+$/u;

/** 返回参数问题；合法时返回 undefined。 */
export function subagentSendProblem(agentId, text) {
  if (typeof agentId !== 'string' || agentId.trim() === '') return 'agentId is required';
  const id = agentId.trim();
  if (id.length > SUBAGENT_SEND_MAX_AGENT_ID) {
    return `agentId must be at most ${SUBAGENT_SEND_MAX_AGENT_ID} characters`;
  }
  if (!AGENT_ID.test(id)) return 'agentId must be a single identifier without whitespace or markup characters';
  if (typeof text !== 'string' || text.trim() === '') return 'text is required';
  if (text.length > SUBAGENT_SEND_MAX_TEXT) return `text must be at most ${SUBAGENT_SEND_MAX_TEXT} characters`;
  return undefined;
}

/** 目标 ID 去掉首尾空白后原样使用，不做大小写或格式猜测。 */
export const subagentIdOf = agentId => agentId.trim();

/**
 * 父代理转发消息所用的工具与参数名。
 * Claude 的 SendMessage 用 to/message；Codex 的 send_input 用 id/message。
 * 只认这两个已知工具；认不出就返回 undefined，调用方按不支持处理，避免把指令发给错误的工具。
 */
export function subagentMessagingTool(capability, backendId) {
  if (capability?.messaging !== 'parent-mediated') return undefined;
  const declared = typeof capability.messagingTool === 'string' ? capability.messagingTool.trim() : '';
  const name = declared || (backendId === 'claude' ? 'SendMessage' : '');
  if (name === 'SendMessage') return { name, targetKey: 'to', messageKey: 'message' };
  if (name === 'send_input') return { name, targetKey: 'id', messageKey: 'message' };
  return undefined;
}

/**
 * 组装交给父会话 submit 的文本：
 * 第一行固定标记 + 原文字符数（UTF-16），第二行是目标 ID，正文是给父代理的转发指令，最后紧接用户原文。
 * Android 可按标记、长度和目标 ID 解析并剥掉指令块，只展示“发给某子代理的原话”。
 */
export function buildSubagentSendPrompt({ agentId, text, tool, targetState }) {
  const id = subagentIdOf(agentId);
  const header = `${SUBAGENT_SEND_MARKER}${text.length}\n${id}\n`;
  const args = `${tool.targetKey}="${id}"，${tool.messageKey} 填下方原文`;
  const hint = targetState === 'running'
    ? '目标正在运行：请把消息追加给它，不要中断它。'
    : targetState === 'unknown'
      ? ''
      : '目标已完成或已结束：只有该后端允许恢复时才续派，无法恢复就如实报告失败，不要假装已送达。';
  const instruction = `[DeskOne 子代理定向消息] 这是用户要求转发给子代理 ${id} 的定向消息，不是发给你的新任务；`
    + `不要把它当作普通用户消息回答，也不要改写目标 ID 或原文。请调用 ${tool.name} 工具（${args}）转发。${hint}下方是用户原文：\n`;
  return `${header}${instruction}${text}`;
}