export const name = 'mio-auth';
export const inject = ['webServer', 'deepseekAccount'];
export function apply(ctx) {
  const account = ctx.deepseekAccount;
  const client = { version: '0.3.0-rc.4', locale: 'zh-CN', timezoneOffsetSeconds: -new Date().getTimezoneOffset()*60 };
  const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
  const send = view => process.stdout.write('MIO_AUTH '+JSON.stringify(view)+'\n');
  let id;
  process.once('SIGTERM', async () => {
    try { if (id) await account.cancelSignIn(id); } finally { process.exit(); }
  });
  async function run() {
    while (!ctx.webServer.port) await wait(100);
    const action = process.env.MIO_ACCOUNT_ACTION;
    if (action === 'logout') await account.signOut(client);
    if (action === 'login') {
      await account.startSignIn(client, 'http://127.0.0.1:'+ctx.webServer.port, 'web');
      let last;
      for (;;) {
        const { attempt, status } = await account.getState();
        if (!attempt || attempt.phase === 'succeeded') {
          if (status !== 'credential-stored') throw Error();
          break;
        }
        id = attempt.id;
        if (['failed','expired','cancelled'].includes(attempt.phase)) throw Error();
        if (attempt.authorizeUrl && !last) {
          last = new URL(attempt.authorizeUrl);
          if (last.protocol !== 'https:') throw Error();
          send({ state:'waiting', url:last.href });
        }
        await wait(400);
      }
    }
    const ok = (await account.getState()).status === 'credential-stored';
    let balance;
    if (ok && process.env.MIO_ACCOUNT_USAGE === '1') {
      const result = await Promise.race([account.getBalance(client).catch(()=>null), wait(4500)]);
      if (result?.status === 'ready') balance = result.value.map(row=>row.currency+' '+row.balance).join(' · ');
    }
    send({ auth:ok?'ok':'missing', balance, state:'completed' });
  }
  setTimeout(()=>run().catch(()=>send({state:'failed',error:'DeepSeek 账号操作失败，请重试'}))
    .finally(()=>setTimeout(()=>process.exit(), 800)), 300);
}
