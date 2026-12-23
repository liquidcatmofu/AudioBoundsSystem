import assert from 'node:assert/strict';
import {access, mkdir, readFile, writeFile} from 'node:fs/promises';
import {join} from 'node:path';
import {fileHash} from '../lib/util.mjs';
import {configureSpeaker} from './audio.mjs';
import {observe, playingSource} from './audio-observation.mjs';
import {harness} from './support.mjs';
import {ownedRoot, verifyWebSession} from './web-session.mjs';

const target = {dimension:'minecraft:overworld', x:0, y:-60, z:0};
const requestHeaders = {'Content-Type':'application/json', 'X-ABS-CSRF':'1'};
async function expectStatus(response, expected) {
  if (response.status !== expected) {
    throw Error(`Expected HTTP ${expected}, got ${response.status}: ${await response.text()}`);
  }
  return response;
}

export async function integrationScenario(context) {
  const h = harness(context);
  const dir = context.clientDirs.a;
  const provider = context.provider;
  await h.a.call('connect', {address:'127.0.0.1:25665'}, {timeoutMs:45000});
  const web = await h.check('webui-access-rotation-and-disconnect', () => verifyWebSession(h, dir));
  const actor = (await h.server.call('players')).players.find(player=>player.name==='PlayerOne');
  assert(actor && !actor.op);
  const rootId = (await ownedRoot(web, actor.uuid)).id;
  const synthesis = async (folder, text) => web.request(`/api/library/${folder}/tts`, {
    method:'POST', timeoutMs:90000, headers:requestHeaders,
    body:JSON.stringify({engineId:'voicevox', speakerId:'1', text, displayName:'Phase5 TTS', params:{speedScale:1.2}}),
  });
  const normalText = '音声統合テスト';
  let entry;
  await h.check('tts-provider-errors-timeout-and-recovery', async () => {
    const engines = await web.request('/api/tts');
    assert.equal(engines.status,200);
    const catalog = await engines.json();
    assert(catalog.installed && catalog.available);
    assert.deepEqual(catalog.engines.map(engine=>engine.id), ['voicevox']);
    for (const [text, status] of [['provider error',502], ['provider timeout',504]]) {
      const response = await synthesis(rootId, text);
      assert.equal(response.status,status);
      assert(!(await response.text()).includes('provider diagnostic sentinel'), 'Provider body must stay private');
      assert(provider.requests.some(request=>request.kind==='query' && request.text===text));
    }
    const response = await synthesis(rootId, normalText);
    assert.equal(response.status,201);
    entry = await response.json();
    assert.match(entry.contentHash, /^[a-f0-9]{64}$/);
    assert.match(entry.id, /^[a-z0-9_-]{1,64}$/);
    assert.match(entry.cacheFile, /^[a-z0-9_-]+\.ogg$/);
    assert.equal(await fileHash(join(h.serverDir,'world/abs_cache',entry.cacheFile)),entry.contentHash);
    assert.deepEqual(provider.requests.filter(request=>request.kind==='synthesis'),
      [{kind:'synthesis',speaker:'1',speedScale:1.2}]);
  });
  await h.check('tts-library-and-provider-cache-reuse', async () => {
    const repeated = await synthesis(rootId, normalText);
    assert.equal(repeated.status,200);
    assert.equal((await repeated.json()).id,entry.id);
    const folder = await web.request('/api/library', {method:'POST',headers:requestHeaders,
      body:JSON.stringify({parentId:rootId,displayName:'Phase5 cache'})});
    assert.equal(folder.status,201);
    const created = await synthesis((await folder.json()).id, normalText);
    assert.equal(created.status,201);
    const other = await created.json();
    assert.notEqual(other.id,entry.id);
    assert.equal(other.contentHash,entry.contentHash);
    assert.equal(provider.requests.filter(request=>request.kind==='query').length,3);
    assert.equal(provider.requests.filter(request=>request.kind==='synthesis').length,1);
    h.record({tts:'cache reuse',queries:3,syntheses:1,contentHash:entry.contentHash});
  });
  await h.check('speech-admin-api-and-preview-over-web-rpc', async () => {
    const speechDirectory = join(h.serverDir, 'world/abs_cache/speech');
    await mkdir(speechDirectory, {recursive: true});
    const ogg = await readFile(join(h.serverDir, 'world/abs_cache', entry.cacheFile));
    await writeFile(join(speechDirectory, `${entry.contentHash}.ogg`), ogg);
    await h.command('abs organization create speechorg SpeechOrg');
    await h.command('abs organization member set speechorg PlayerOne EDITOR');
    let approvedKey;
    let pendingKey;
    try {
      await h.command('op PlayerOne');
      const registration = (semanticId, status) => ({
        method:'POST', headers:requestHeaders,
        body:JSON.stringify({
          voiceProfile:'default', locale:'ja-JP', semanticId,
          pronunciationRevision:1, synthesisProfileRevision:1,
          contentHash:entry.contentHash, granularity:'PHRASE', status,
          origin:'MANUAL_IMPORT', manualProductionStatus:'IMPORTED',
          metadata:{provider:'voicevox'}
        })
      });
      for (const semanticId of ['org.speechorg:cat.integration','org.speechorg:cat.pending']) {
        const registered = await web.request('/api/speech/catalog', registration(semanticId, 'NEEDS_REVIEW'));
        await expectStatus(registered, 200);
      }
      const opAccess = await web.request('/api/speech/access');
      assert.equal(opAccess.status, 200);
      assert((await opAccess.json()).scopes.some(scope => scope.scope === 'org.speechorg'));
      const opCatalog = await web.request('/api/speech/catalog?scope=org.speechorg');
      assert.equal(opCatalog.status, 200);
      const opEntries = (await opCatalog.json()).entries;
      const candidate = opEntries.find(item => item.semanticId === 'org.speechorg:cat.integration');
      const pending = opEntries.find(item => item.semanticId === 'org.speechorg:cat.pending');
      assert(candidate && pending);
      approvedKey = candidate.keyId;
      pendingKey = pending.keyId;
      assert.equal(candidate.status, 'NEEDS_REVIEW');
      assert(candidate.generation);
      const approved = await web.request(`/api/speech/catalog/${approvedKey}?scope=org.speechorg`, {
        method:'PATCH', headers:requestHeaders,
        body:JSON.stringify({status:'APPROVED', expectedGeneration:candidate.generation, reason:'integration'})
      });
      await expectStatus(approved, 200);
    } finally {
      await h.command('deop PlayerOne');
    }

    const me = await web.request('/api/me');
    assert.equal(me.status, 200);
    assert.equal((await me.json()).isOp, false);
    const editorAccess = await web.request('/api/speech/access');
    assert.equal(editorAccess.status, 200);
    const editorScopes = (await editorAccess.json()).scopes;
    const editorScope = editorScopes.find(scope => scope.scope === 'org.speechorg');
    assert(editorScope);
    assert.equal(editorScope.canEditPronunciations, true);
    assert.equal(editorScope.canReviewCatalog, false);
    const editorCatalog = await web.request('/api/speech/catalog?scope=org.speechorg');
    assert.equal(editorCatalog.status, 200);
    const editorCatalogBody = await editorCatalog.json();
    assert.equal('revision' in editorCatalogBody, false);
    assert.equal('updatedAt' in editorCatalogBody, false);
    const approved = editorCatalogBody.entries.find(item => item.semanticId === 'org.speechorg:cat.integration');
    assert.equal(approved?.status, 'APPROVED');
    assert.equal(approved.canPreview, true);
    assert.equal(approved.canReview, false);
    assert.equal('generation' in approved, false);
    assert.equal(editorCatalogBody.entries.some(item => item.semanticId === 'org.speechorg:cat.pending'), false);
    const preview = await web.request(`/api/speech/catalog/${approved.keyId}/preview?scope=org.speechorg`);
    assert.equal(preview.status, 200);
    assert.equal(preview.headers.get('content-type'), 'audio/ogg');
    assert.deepEqual(Buffer.from(await preview.arrayBuffer()), ogg);
    const hiddenPreview = await web.request(`/api/speech/catalog/${pendingKey}/preview?scope=org.speechorg`);
    assert.equal(hiddenPreview.status, 404);

    const pronunciation = {semanticId:'org.speechorg:pron.integration', locale:'ja-JP', scope:'org.speechorg'};
    const created = await web.request('/api/speech/pronunciations?scope=org.speechorg', {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({...pronunciation, displayText:'統合', reading:'とうごう',
        strategy:'PHRASE_DICTIONARY', providerNotation:'tg', providerOverrides:{accent:1}, revision:1})
    });
    await expectStatus(created, 200);
    let createdEntry = (await created.json()).entries.find(item => item.semanticId === pronunciation.semanticId);
    assert.equal(createdEntry.reviewStatus, 'UNREVIEWED');
    assert.equal(createdEntry.canEdit, true);
    assert.equal(createdEntry.canSubmit, true);
    const edited = await web.request('/api/speech/pronunciations?scope=org.speechorg', {
      method:'PATCH', headers:requestHeaders,
      body:JSON.stringify({...pronunciation, displayText:'統合改', reading:'とうごうかい', expectedRevision:1})
    });
    await expectStatus(edited, 200);
    createdEntry = (await edited.json()).entries.find(item => item.semanticId === pronunciation.semanticId);
    assert.equal(createdEntry.revision, 2);
    assert.equal(createdEntry.reviewStatus, 'UNREVIEWED');
    const submitted = await web.request('/api/speech/pronunciations/submit?scope=org.speechorg', {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({...pronunciation, expectedRevision:2})
    });
    await expectStatus(submitted, 200);
    assert.equal((await submitted.json()).entries
      .find(item => item.semanticId === pronunciation.semanticId).reviewStatus, 'NEEDS_REVIEW');
    const editorReview = await web.request('/api/speech/pronunciations/review?scope=org.speechorg', {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({...pronunciation, action:'APPROVE', expectedRevision:2})
    });
    assert.equal(editorReview.status, 403);
    try {
      await h.command('op PlayerOne');
      const reviewed = await web.request('/api/speech/pronunciations/review?scope=org.speechorg', {
        method:'POST', headers:requestHeaders,
        body:JSON.stringify({...pronunciation, action:'APPROVE', expectedRevision:2, reason:'integration'})
      });
      await expectStatus(reviewed, 200);
      const approvedPronunciation = (await reviewed.json()).entries
        .find(item => item.semanticId === pronunciation.semanticId);
      assert.equal(approvedPronunciation.reviewStatus, 'APPROVED');
    } finally {
      await h.command('deop PlayerOne');
    }
    h.record({speechAdmin:{approvedKey, pendingKey, previewBytes:ogg.length,
      pronunciationRevision:2, contentHash:entry.contentHash}});
  });
  await h.check('organization-member-admin-over-web-rpc', async () => {
    const before = await h.state();
    const deniedCommand = await h.playerCommand(h.a, 'abs organization create deniedorg Denied');
    assert((await h.state()).organizations.every(org => org.id !== 'deniedorg'), JSON.stringify(deniedCommand));
    const deniedCreate = await web.request('/api/organizations', {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({id:'deniedweb', displayName:'Denied Web'})
    });
    await expectStatus(deniedCreate, 403);
    assert((await h.state()).organizations.every(org => org.id !== 'deniedweb'));

    await h.command('abs organization create webteam Web Team');
    await h.command('abs organization member set webteam PlayerOne MANAGER');
    const list = await web.request('/api/organizations');
    await expectStatus(list, 200);
    const listBody = await list.json();
    const org = listBody.organizations.find(item => item.id === 'webteam');
    assert(org?.displayName === 'Web Team' && org.status === 'ACTIVE');
    assert.deepEqual(org.roles, ['MANAGER']);
    assert.equal(org.canManageMembers, true);
    assert.equal(org.canSetMembers, true);
    assert.equal(org.canArchive, false);
    assert.equal('revision' in listBody, false);

    const memberId = actor.uuid;
    const add = await web.request(`/api/organizations/webteam/members/${memberId}`, {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({roles:['MANAGER','EDITOR','VIEWER'], expectedRoles:['MANAGER']})
    });
    await expectStatus(add, 200);
    let persisted = await h.state();
    let membership = persisted.memberships.find(item =>
      item.organizationId === 'webteam' && item.playerId === memberId);
    assert.deepEqual([...membership.roles].sort(), ['EDITOR','MANAGER','VIEWER']);
    const commandList = await h.command('abs organization member list webteam');
    assert(commandList.output.some(line => String(line.text ?? line).includes(memberId)),
      'command must see membership added through Web RPC');

    const change = await web.request(`/api/organizations/webteam/members/${memberId}`, {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({roles:['MANAGER','REVIEWER'], expectedRoles:['EDITOR','MANAGER','VIEWER']})
    });
    await expectStatus(change, 200);
    const omittedExpected = await web.request(`/api/organizations/webteam/members/${memberId}`, {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({roles:['VIEWER']})
    });
    await expectStatus(omittedExpected, 400);
    const invalidExpected = await web.request(`/api/organizations/webteam/members/${memberId}`, {
      method:'DELETE', headers:requestHeaders,
      body:JSON.stringify({expectedRoles:'MANAGER'})
    });
    await expectStatus(invalidExpected, 400);
    persisted = await h.state();
    membership = persisted.memberships.find(item =>
      item.organizationId === 'webteam' && item.playerId === memberId);
    assert.deepEqual([...membership.roles].sort(), ['MANAGER','REVIEWER']);
    const stale = await web.request(`/api/organizations/webteam/members/${memberId}`, {
      method:'POST', headers:requestHeaders,
      body:JSON.stringify({roles:['OPERATOR'], expectedRoles:['EDITOR','MANAGER','VIEWER']})
    });
    await expectStatus(stale, 409);
    persisted = await h.state();
    membership = persisted.memberships.find(item =>
      item.organizationId === 'webteam' && item.playerId === memberId);
    assert.deepEqual([...membership.roles].sort(), ['MANAGER','REVIEWER']);
    const remove = await web.request(`/api/organizations/webteam/members/${memberId}`, {
      method:'DELETE', headers:requestHeaders,
      body:JSON.stringify({expectedRoles:['MANAGER','REVIEWER'], reason:'integration removal'})
    });
    await expectStatus(remove, 200);
    persisted = await h.state();
    assert.equal(persisted.memberships.some(item =>
      item.organizationId === 'webteam' && item.playerId === memberId), false);

    const deniedArchive = await web.request('/api/organizations/webteam/archive/request', {
      method:'POST', headers:requestHeaders, body:JSON.stringify({reason:'manager cannot'})
    });
    await expectStatus(deniedArchive, 403);
    await h.command('abs organization member set webteam PlayerOne VIEWER');
    try {
      await h.command('op PlayerOne');
      const request = await web.request('/api/organizations/webteam/archive/request', {
        method:'POST', headers:requestHeaders, body:JSON.stringify({reason:'web rpc archive'})
      });
      await expectStatus(request, 200);
      const pending = await request.json();
      assert(pending.token && pending.expiresAt);
      let state = await h.state();
      assert.equal(state.organizations.find(item => item.id === 'webteam').status, 'ACTIVE');
      const confirmed = await web.request('/api/organizations/webteam/archive/confirm', {
        method:'POST', headers:requestHeaders, body:JSON.stringify({token:pending.token})
      });
      await expectStatus(confirmed, 200);
      state = await h.state();
      assert.equal(state.organizations.find(item => item.id === 'webteam').status, 'ARCHIVED');
      assert(state.auditEvents.some(event => event.action === 'organization.archived'
        && event.details?.reason === 'web rpc archive'));
      const replay = await web.request('/api/organizations/webteam/archive/confirm', {
        method:'POST', headers:requestHeaders, body:JSON.stringify({token:pending.token})
      });
      await expectStatus(replay, 403);
      const archivedRemoval = await web.request(`/api/organizations/webteam/members/${memberId}`, {
        method:'DELETE', headers:requestHeaders,
        body:JSON.stringify({expectedRoles:['VIEWER'], reason:'archived removal'})
      });
      await expectStatus(archivedRemoval, 409);
      const archivedState = await h.state();
      const archivedMembership = archivedState.memberships.find(item =>
        item.organizationId === 'webteam' && item.playerId === memberId);
      assert.deepEqual([...archivedMembership.roles], ['VIEWER']);
      const archivedMutation = await web.request(`/api/organizations/webteam/members/${memberId}`, {
        method:'POST', headers:requestHeaders,
        body:JSON.stringify({roles:['REVIEWER'], expectedRoles:['VIEWER']})
      });
      await expectStatus(archivedMutation, 409);
    } finally {
      await h.command('deop PlayerOne');
    }
    h.record({organizationAdmin:{created:'webteam', archived:true,
      deniedNonOperatorCommand:deniedCommand.output.length}});
  });
  await h.check('tts-delivery-playback-and-subtitles', async () => {
    await h.command('tp PlayerOne 1.5 -60 2.5');
    await h.playerCommand(h.a, 'abs ownership place personal');
    await configureSpeaker(h,target,{...entry,reference:`lib:${rootId}/tts/${entry.id}`});
    const cached = join(dir,'abs_client_cache/audio',entry.contentHash+'.ogg');
    await assert.rejects(access(cached),{code:'ENOENT'});
    await h.command('setblock 0 -60 -1 minecraft:redstone_block');
    const sample = await h.wait(async () => {
      const snapshot = await observe(dir,h.wait,'audio');
      return playingSource(snapshot,target) && snapshot;
    }, 'generated audio reaches SoundEngine and OpenAL');
    const first = playingSource(sample,target);
    const progressed = await h.wait(async () => {
      const next = playingSource(await observe(dir,h.wait,'audio'),target);
      return next?.playbackId===first.playbackId && next.openAlBufferSeconds>first.openAlBufferSeconds && next;
    },'generated audio OpenAL offset advances');
    assert.equal(sample.subtitle,'音声観測テスト');
    assert(sample.subtitleTicks>0);
    assert.equal(await fileHash(cached),entry.contentHash);
    h.record({tts:'playing',first,progressed,subtitle:sample.subtitle,contentHash:entry.contentHash});
    const before = await observe(h.serverDir,h.wait,'audio',target);
    assert.equal(before.sessionHash,entry.contentHash);
    assert.equal(before.sessionTicks,entry.durationTicks);
    const update = await web.request(`/api/library/${rootId}/tts/${entry.id}`, {
      method:'PATCH', headers:requestHeaders,
      body:JSON.stringify({engineId:'voicevox',speakerId:'1',text:normalText,params:{speedScale:1.5}}),
    });
    assert.equal(update.status,200);
    const replacement = await update.json();
    assert.equal(replacement.id,entry.id);
    assert.notEqual(replacement.contentHash,entry.contentHash);
    assert.notEqual(replacement.durationTicks,entry.durationTicks);
    const after = await observe(h.serverDir,h.wait,'audio',target);
    assert(after.playing && after.remainingTicks>0);
    for (const key of ['content','startedAtNanos','sessionHash','sessionTicks']) assert.equal(after[key],before[key]);
    assert.equal(playingSource(await observe(dir,h.wait,'audio'),target)?.playbackId,first.playbackId);
    h.record({tts:'resynthesis during playback',before,after,nextHash:replacement.contentHash});
    await h.command('setblock 0 -60 -1 minecraft:air');
    await h.wait(async () => {
      const state = await observe(dir,h.wait,'audio');
      return state.sources.length===0 && state.subtitleTicks===0 && state.dynamicResources===0 &&
        state.streamingChannelsUsed===0 && state.clientTransfers===0;
    },'generated audio released');
  });
  return {providerRequests:provider.requests};
}
