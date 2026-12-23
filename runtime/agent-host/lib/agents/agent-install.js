// Installs a backend's command on the host: the Claude SDK into the bridge's
// data directory, Codex and Pi with `npm install --global` (on a phone that is
// /usr/local, kept across engine upgrades), agy from its release manifest the
// way its official install.sh does, in Node because a phone has no curl. No
// login, session or input here.
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync, chmodSync, copyFileSync, createWriteStream, existsSync, mkdirSync, mkdtempSync, renameSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { claudeSdkDir, installClaudeSdk } from './claude-sdk.js';
import { cleanAgentDiagnostic } from './diagnostics.js';
import { installPackages, managerCommand, runManager } from './package-install.js';

// 随 DeskOne 0.0.1 发布，版本升级须同步验证模型切换和网关请求。
const DSH_VERSION = '0.3.0-rc.4';
const PREVIOUS_AGY = {
  "linux_amd64": {
    "version": "1.6.2",
    "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.2-5702762789470208/linux-x64/cli_linux_x64.tar.gz",
    "sha512": "97ce6d696c04f8cc871a92097c043e0f9d092298963a7ec2af8d9b5f72d83dc2b62ebb067fbf2ab8d4d06bbabb91408504dbfd24f93f557fd39d40088cdae971"
  },
  "linux_arm64": {
    "version": "1.6.2",
    "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.2-5702762789470208/linux-arm/cli_linux_arm64.tar.gz",
    "sha512": "5c5bdf9015fb5df32726e4e79d87ff19739288135281958f8c79291e2b14421283a454c3933600cc11dc0e4bc905bc62103d09df5b53046604afea968a35d05d"
  }
};
const AGY_BUILDS = {
  "linux_amd64": {
    "version": "1.6.3",
    "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.3-6436761342181376/linux-x64/cli_linux_x64.tar.gz",
    "sha512": "f54007ef7aaafea36535459780c4450f86bf37c402503a87d880363645400eab63fda19fcf2deb55e451bbf901968ece1590e648a91e43be3ac072314ce1104f"
  },
  "linux_arm64": {
    "version": "1.6.3",
    "url": "https://storage.googleapis.com/antigravity-public/antigravity-cli/1.6.3-6436761342181376/linux-arm/cli_linux_arm64.tar.gz",
    "sha512": "2dfabab22d081f94d9b6abfddd2a06dc2afacbd64fc13889d128f644c1cdc1742db510351c38925a12d1f5da2c7c9bab5ce88f938df62517d8205e4e25b741a6"
  }
};
const CODEX_VERSION = '0.180.0';
const PI_VERSION = '1.10.0';
const PI_ACP_VERSION = '0.0.36';
const MB = 1 << 20;

/** install.sh's Linux platform names. Its musl probes, with the musl loader standing in for `ldd /bin/ls`. */
function agyPlatform() {
  const arch = { x64: 'amd64', arm64: 'arm64' }[process.arch];
  if (process.platform !== 'linux' || !arch) return undefined;
  const musl = ['libc.musl-x86_64.so.1', 'libc.musl-aarch64.so.1', 'ld-musl-x86_64.so.1', 'ld-musl-aarch64.so.1']
    .some(name => existsSync(`/lib/${name}`));
  return `linux_${arch}${musl ? '_musl' : ''}`;
}

/** Where agy comes from and goes; tests point it at a local server and directory. */
export const agyRelease = {
  platform: agyPlatform(),
  dir: '/usr/local/bin',
};

/** What installing `id` puts on this host, when the bridge can install it. */
export function installationOf(id, module) {
  if (id === 'claude') return { kind: 'claude-sdk', version: module.CLAUDE_SDK_VERSION };
  if (id === 'codex') return { kind: 'npm-global', version: CODEX_VERSION, packages: [{ name: '@openai/codex', version: CODEX_VERSION }] };
  if (id === 'acp:dsh' || id === 'dsh') {
    return { kind: 'npm-global', version: DSH_VERSION, packages: [{ name: '@deepseek-ai/dsh', version: DSH_VERSION }] };
  }
  if (id === 'acp:pi') {
    return { kind: 'npm-global', version: PI_VERSION,
      packages: [{ name: '@earendil-works/pi-coding-agent', version: PI_VERSION }, { name: 'pi-acp', version: PI_ACP_VERSION }] };
  }
  if (id === 'acp:agy' && AGY_BUILDS[agyRelease.platform]) return { kind: 'agy-release', version: AGY_BUILDS[agyRelease.platform].version };
  return undefined;
}

export function versionMismatch(spec, detected) {
  if (!spec || !detected) return false;
  const actual = String(detected).match(/\d+\.\d+\.\d+(?:-[\w.-]+)?/)?.[0];
  return !!actual && actual !== spec.version;
}

async function download(url, signal) {
  const response = await fetch(url, { signal });
  if (!response.ok) throw new Error(`Download failed: HTTP ${response.status} from ${new URL(url).host}`);
  return response;
}

/** Fetch the manifest, check the payload's SHA-512, take `antigravity` out of a .tar.gz, rename it into place. */
async function installAgy({ signal, onProgress, release }) {
  const tail = [];
  const line = text => {
    tail.push(text);
    onProgress?.({ stage: 'output', manager: 'agy', text });
  };
  onProgress?.({ stage: 'starting', manager: 'agy' });
  const dir = mkdtempSync(join(tmpdir(), 'dsh-agent-install-'));
  try {
    const { version, url, sha512 } = release;
    if (typeof url !== 'string' || !/^[0-9a-f]{128}$/i.test(sha512)) throw new Error('The agy release manifest has no download URL or SHA-512.');
    const response = await download(url, signal);
    const total = Number(response.headers.get('content-length')) || 0;
    const size = received => `${Math.round(received / MB)}${total ? `/${Math.round(total / MB)}` : ''} MB`;
    line(`Downloading agy ${version} (${size(0)})`);
    const payload = join(dir, 'payload');
    const hash = createHash('sha512');
    let received = 0, reported = 0;
    await pipeline(Readable.fromWeb(response.body), async function* (chunks) {
      for await (const chunk of chunks) {
        hash.update(chunk);
        received += chunk.length;
        if (received - reported >= 8 * MB) line(`Downloaded ${size(reported = received)}`);
        yield chunk;
      }
    }, createWriteStream(payload), { signal });
    if (hash.digest('hex') !== sha512.toLowerCase()) {
      line('The download does not match the release checksum; nothing was installed.');
      return { code: 1, tail };
    }
    let binary = payload;
    if (url.includes('.tar.gz')) {
      const extracted = await runManager({ file: 'tar', args: [] }, ['-xzf', 'payload', 'antigravity'], { cwd: dir, signal, onLine: line });
      if (extracted.code !== 0) return { code: extracted.code, tail };
      binary = join(dir, 'antigravity');
    }
    signal?.throwIfAborted();
    mkdirSync(agyRelease.dir, { recursive: true });
    const staged = join(agyRelease.dir, `.agy-${process.pid}`);
    try {
      copyFileSync(binary, staged);
      chmodSync(staged, 0o755);
      renameSync(staged, join(agyRelease.dir, 'agy'));
    } finally {
      rmSync(staged, { force: true });
    }
    line(`Installed agy ${version}.`);
    return { code: 0, tail };
  } catch (error) {
    if (!signal?.aborted) line(cleanAgentDiagnostic([error.message, error.cause?.message].filter(Boolean).join(': ')));
    return { code: null, tail };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

// Hub tracks its detection separately; it may outlive the install deadline.
async function verifyUntilStopped(verify, signal) {
  if (signal.aborted) return { installed: false };
  let stop;
  const stopped = new Promise(resolve => { stop = () => resolve({ installed: false }); });
  signal.addEventListener('abort', stop, { once: true });
  try { return await Promise.race([verify(), stopped]); }
  finally { signal.removeEventListener('abort', stop); }
}

/** `verify()` detects the backend again; an install only counts once detection finds it. */
export async function installAgent(id, module, dataRoot, { version, signal: shutdown, installTimeoutMs = 10 * 60_000, onProgress, verify }) {
  // Registry checks, retries, downloads and verification share one deadline per job.
  const deadline = AbortSignal.timeout(installTimeoutMs);
  const signal = shutdown ? AbortSignal.any([shutdown, deadline]) : deadline;
  const spec = selectedInstallation(id, module, dataRoot, version);
  if (id === 'claude') {
    const result = await installClaudeSdk(dataRoot, spec.version, { signal, onProgress });
    // The SDK reports every abort as cancellation in the final diagnostic.
    if (signal.reason?.name === 'TimeoutError' && !result.ok && Array.isArray(result.tail) && result.tail.length > 0) {
      result.tail[result.tail.length - 1] = 'SDK installation timed out.';
    }
    return result;
  }
  const manager = spec.kind === 'agy-release' ? 'agy' : 'npm';
  try {
    const result = spec.kind === 'agy-release'
      ? await installAgy({ signal, onProgress, release: spec.release })
      : await installPackages(spec.packages, { global: true, signal, onProgress });
    let ok = result.code === 0 && !signal.aborted;
    if (ok) {
      const detected = await verifyUntilStopped(verify, signal);
      ok = detected.installed && !versionMismatch(spec, detected.version);
      if (detected.installed && !ok) result.tail.push('安装结果与所选版本不一致：' + spec.version);
      if (!detected.installed && !signal.aborted) result.tail.push(cleanAgentDiagnostic(detected.hint ?? 'The installed command was not found on this host.'));
    }
    if (signal.aborted) {
      ok = false;
      result.tail.push(signal.reason?.name === 'TimeoutError' ? 'Agent installation timed out.' : 'Agent installation was cancelled.');
    }
    onProgress?.({ stage: ok ? 'complete' : 'failed', manager });
    return ok ? { ok: true } : { ok: false, tail: result.tail.slice(-20) };
  } catch (error) {
    onProgress?.({ stage: 'failed', manager });
    return { ok: false, tail: [cleanAgentDiagnostic(error.message)] };
  }
}

/** 移除 Mio 安装的程序，不碰登录凭据与会话记录。 */
export async function uninstallAgent(id, module, dataRoot, { signal } = {}) {
  const spec = installationOf(id, module);
  if (!spec) return { ok: false, tail: ['此后端不支持卸载'] };
  try {
    if (spec.kind === 'claude-sdk') {
      rmSync(claudeSdkDir(dataRoot), { recursive: true, force: true });
      // 清掉内存里的旧模块指向，否则卸载后仍会显示已安装。
      module.useClaudeSdkModule?.(undefined, undefined);
    } else if (spec.kind === 'agy-release') {
      rmSync(join(agyRelease.dir, 'agy'), { force: true });
    } else {
      const manager = managerCommand('npm');
      if (!manager) return { ok: false, tail: ['找不到 npm'] };
      const result = await runManager(manager, ['uninstall', '--global', '--no-audit', '--no-fund', ...spec.packages.map(pkg => pkg.name)], { signal });
      if (result.code !== 0 || signal?.aborted) return { ok: false, tail: result.tail.slice(-20) };
    }
    return { ok: true };
  } catch (error) {
    return { ok: false, tail: [cleanAgentDiagnostic(error.message)] };
  }
}

const validVersion = v => typeof v === 'string' && /^\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?$/.test(v);
function validAgy(row) {
  return validVersion(row?.version) && /^https:\/\/storage\.googleapis\.com\/antigravity-public\/antigravity-cli\/[\w./-]+$/.test(row.url)
    && /^[a-f0-9]{128}$/i.test(row.sha512);
}
function agyCache(root) { return join(root, 'deskone-' + agyRelease.platform + '-versions.json'); }
function previousAgy(root) {
  try { return JSON.parse(readFileSync(agyCache(root), 'utf8')).filter(validAgy); } catch { return []; }
}

export function selectedInstallation(id, module, root, version) {
  const spec = installationOf(id, module);
  if (!spec || (version != null && !validVersion(version))) throw new Error('无效的安装版本');
  spec.version = version ?? spec.version;
  if (spec.packages) spec.packages[0].version = spec.version;
  if (spec.kind === 'agy-release') {
    spec.release = [AGY_BUILDS[agyRelease.platform], PREVIOUS_AGY[agyRelease.platform], ...previousAgy(root)].find(r => r.version === spec.version);
    if (!spec.release) throw new Error('缺少此版本的官方下载信息，请重新检查更新');
  }
  return spec;
}

export async function availableVersions(id, module, root) {
  const spec = installationOf(id, module);
  if (!spec) throw new Error('此后端没有可用的安装源');
  const agy = spec.kind === 'agy-release';
  const pkg = id === 'claude' ? '@anthropic-ai/claude-agent-sdk' : spec.packages?.[0]?.name;
  const url = agy ? 'https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests/' + agyRelease.platform + '.json'
    : 'https://registry.npmjs.org/' + pkg.replace('/', '%2f');
  const response = await fetch(url, { signal: AbortSignal.timeout(9000),
    headers: agy ? {} : { accept: 'application/vnd.npm.install-v1+json' } });
  if (!response.ok) throw new Error('检查更新失败 ' + response.status);
  const data = await response.json();
  if (agy) {
    if (!validAgy(data)) throw new Error('无效的官方版本清单');
    const rows = [data, AGY_BUILDS[agyRelease.platform], PREVIOUS_AGY[agyRelease.platform], ...previousAgy(root)]
      .filter((r, i, all) => r && all.findIndex(x => x?.version === r.version) === i).slice(0, 30);
    writeFileSync(agyCache(root), JSON.stringify(rows), { mode: 0o600 });
    return { latest: data.version, versions: rows.map(r => r.version) };
  }
  const latest = data['dist-tags']?.latest;
  if (!validVersion(latest)) throw new Error('版本清单不可用');
  const versions = Object.keys(data.versions).reverse().filter(v => validVersion(v) && !v.includes('-')).slice(0, 30);
  const prior = { codex: '0.179.0', claude: '0.3.355' }[id];
  if (prior && data.versions[prior] && !versions.includes(prior)) versions.push(prior);
  return { latest, versions };
}
