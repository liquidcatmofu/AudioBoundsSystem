import {createHash} from 'node:crypto';
import {stat, readFile, mkdir, writeFile, rename} from 'node:fs/promises';
import {fileURLToPath} from 'node:url';
import {resolve, relative, isAbsolute, dirname, basename, delimiter, join} from 'node:path';

export const root = fileURLToPath(new URL('../../', import.meta.url));
export const stateRoot = resolve(root, process.env.ABS_E2E_STATE_DIR ?? '.e2e');
export function requireNode() {
  if (Number(process.versions.node.split('.')[0]) !== 24) throw Error('ABS E2E requires Node.js 24.x (no npm dependencies).');
}
export const hash = bytes => createHash('sha256').update(bytes).digest('hex');
export const fileHash = async path => hash(await readFile(path));
export function inside(base, path) {
  const rel = relative(resolve(base), resolve(path));
  if (!rel || rel === '..' || rel.startsWith(`..${process.platform === 'win32' ? '\\' : '/'}`) || isAbsolute(rel)) throw Error(`Path must be strictly inside ${base}: ${path}`);
  return resolve(path);
}
export async function json(path) { return JSON.parse(await readFile(path, 'utf8')); }
export async function writeJson(path, value) {
  await mkdir(dirname(path), {recursive:true});
  const temp = `${path}.${process.pid}.tmp`;
  await writeFile(temp, `${JSON.stringify(value, null, 2)}\n`);
  await rename(temp, path);
}
export async function writeAudioFixture(path, entry) {
  const {cacheFile, contentHash, durationTicks} = entry;
  const file = resolve(dirname(path), '../../../abs_cache', cacheFile);
  const {size, mtimeMs} = await stat(file, {bigint:true});
  if (await fileHash(file) !== contentHash || !Number.isSafeInteger(durationTicks) || durationTicks < 1)
    throw Error('Invalid fixture generation ' + cacheFile);
  const playbackVerification = ['v1', size, mtimeMs, contentHash, durationTicks, cacheFile].join(':');
  await writeJson(path, {...entry, playbackVerification});
}

// Only for isolated audio fixtures. Never rewrite existing folder metadata.
export async function createAudioFixtureDirectory(audioDir, ownerUuid='78f112c1-6e63-48c1-bbb9-e1979858650e') {
  const folder = dirname(audioDir);
  const id = basename(folder);
  const metadata = {schemaVersion:1, id, displayName:id, parentId:null,
    ownerUuid, ownerName:'AudioFixture',
    organizationId:null, permissionBits:8, revision:0};
  for (const category of ['audio','tts','sequences']) await mkdir(join(folder,category), {recursive:true});
  const path = join(folder,'meta.json');
  const content = JSON.stringify(metadata);
  try {
    await writeFile(path,content,{flag:'wx'});
  } catch (error) {
    if (error.code !== 'EEXIST' || await readFile(path,'utf8') !== content) throw error;
  }
}

export function javaEnvironment(home) {
  const env={...process.env};const oldPath=process.env.PATH;
  for(const key of Object.keys(env))if(key.toUpperCase()==='PATH')delete env[key];
  for(const key of Object.keys(env))if(['JAVA_TOOL_OPTIONS','_JAVA_OPTIONS','JDK_JAVA_OPTIONS'].includes(key.toUpperCase()))delete env[key];
  return {...env,JAVA_HOME:home,PATH:join(home,'bin')+delimiter+oldPath};
}
export function javaArg(arg) {
  if (arg.includes('\0')) throw Error('NUL in Java argument');
  return '"' + arg.replaceAll('\\', '\\\\').replaceAll('"', '\\"').replaceAll('\n', '\\n').replaceAll('\r', '\\r') + '"';
}
export function abortError(signal) { return signal?.reason instanceof Error ? signal.reason : Error('Runner interrupted'); }
export async function delay(ms, signal) {
  if (signal?.aborted) throw abortError(signal);
  await new Promise((resolve, reject) => {
    const onAbort=()=>{clearTimeout(timer);reject(abortError(signal));};
    const timer=setTimeout(()=>{signal?.removeEventListener('abort', onAbort);resolve();},ms);
    signal?.addEventListener('abort',onAbort,{once:true});
  });
}
export async function until(check, {timeoutMs=15000, intervalMs=100, signal, label='condition'}={}) {
  const deadline=performance.now()+timeoutMs;
  do {
    if(signal?.aborted)throw abortError(signal);
    const result=await check();
    if(result)return result;
    if(performance.now()>=deadline)break;
    await delay(Math.min(intervalMs,deadline-performance.now()),signal);
  } while(performance.now()<deadline);
  throw Error(`Timed out waiting for ${label} (${timeoutMs} ms)`);
}
