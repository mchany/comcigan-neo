'use strict';
const {createHash, randomUUID} = require('node:crypto');
const {setTimeout: sleep} = require('node:timers/promises');
const {compareVersions, latestMetadata, tagSha} = require('./release.cjs');

const sourceRepo = 'mchany/comcigan-neo';
const releasesUrl = 'https://github.com/' + sourceRepo + '/releases';
const contentsUrl = 'https://api.github.com/repos/mchany/comcigan-neo-page/contents/index.html';
const siteUrl = 'https://comcigan-neo.pages.dev/';
const assetOrigins = new Set(['https://github.com', 'https://release-assets.githubusercontent.com', 'https://objects.githubusercontent.com']);
const shaPattern = /^[0-9a-f]{40}$/;
const digestPattern = /^[0-9a-f]{64}$/;
const versionPattern = '(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)';
const headingPattern = new RegExp('^컴시간neo (' + versionPattern + ') 다운로드$');
const fields = new Map([['hero-apk', 'a'], ['install-apk', 'a'], ['notes', 'a'], ['install-title', 'h2']]);
const releaseIdName = 'comcigan-release-id';

function releaseLinks(version) {
  const tag = 'v' + version;
  const name = 'comcigan-neo-' + version + '.apk';
  return {tag, name, apkUrl: releasesUrl + '/download/' + tag + '/' + name, notesUrl: releasesUrl + '/tag/' + tag};
}

function verifiedAsset(release, name, url) {
  const matches = release.assets.filter(asset => asset?.name === name);
  const asset = matches[0];
  if (matches.length !== 1 || !Number.isSafeInteger(asset.id) || asset.id < 1 || asset.state !== 'uploaded' ||
      !Number.isSafeInteger(asset.size) || asset.size < 1 || asset.browser_download_url !== url ||
      !/^sha256:[0-9a-f]{64}$/.test(asset.digest || '')) {
    throw new Error('공개 릴리즈 첨부 정보가 잘못되었습니다: ' + name);
  }
  return {id: asset.id, url, size: asset.size, digest: asset.digest.slice(7)};
}

async function releaseSnapshot(github, context) {
  const {latest, metadata} = await latestMetadata(github, context);
  const {version, source_sha: sourceSha, apk_sha256: apkSha256} = metadata;
  compareVersions(version, version);
  const {tag, name, apkUrl, notesUrl} = releaseLinks(version);
  if (!Number.isSafeInteger(latest.id) || latest.id < 1 || latest.draft !== false || latest.prerelease !== false ||
      !latest.published_at || latest.html_url !== notesUrl || !Array.isArray(latest.assets) ||
      metadata.apk_name !== name || !digestPattern.test(apkSha256 || '') || !shaPattern.test(sourceSha || '') ||
      await tagSha(github, context, tag) !== sourceSha) {
    throw new Error('공개 정식 릴리즈와 태그 또는 APK 메타데이터가 일치하지 않습니다.');
  }
  const checksumUrl = releasesUrl + '/download/' + tag + '/SHA256SUMS.txt';
  const apk = verifiedAsset(latest, name, apkUrl);
  const checksum = verifiedAsset(latest, 'SHA256SUMS.txt', checksumUrl);
  if (apk.id === checksum.id || apk.digest !== apkSha256 || checksum.size > 1024) {
    throw new Error('공개 APK 해시 또는 체크섬 첨부 정보가 일치하지 않습니다.');
  }
  return {id: latest.id, tag, version, name, apkUrl, notesUrl, sourceSha, apkSha256, assetSnapshot: {apk, checksum}};
}

async function readPublicAsset(asset, fetchPublic, collect) {
  const signal = AbortSignal.timeout(30_000);
  let url = new URL(asset.url);
  for (let attempt = 0; attempt < 4; attempt++) {
    if (!assetOrigins.has(url.origin) || url.username || url.password) {
      throw new Error('공개 릴리즈 다운로드 리디렉션이 허용된 HTTPS 주소를 벗어났습니다.');
    }
    const response = await fetchPublic(url, {redirect: 'manual', signal});
    if ([301, 302, 303, 307, 308].includes(response.status)) {
      await response.body?.cancel();
      const location = response.headers.get('location');
      if (!location) throw new Error('공개 릴리즈 다운로드 리디렉션 주소가 없습니다.');
      url = new URL(location, url);
      continue;
    }
    if (response.status !== 200 || !response.body) {
      throw new Error('공개 릴리즈 다운로드 실패: HTTP ' + response.status);
    }
    const hash = createHash('sha256');
    const chunks = [];
    let size = 0;
    for await (const chunk of response.body) {
      size += chunk.byteLength;
      if (size > asset.size) throw new Error('공개 릴리즈 첨부의 크기가 다릅니다.');
      hash.update(chunk);
      if (collect) chunks.push(chunk);
    }
    if (size !== asset.size || hash.digest('hex') !== asset.digest) {
      throw new Error('공개 릴리즈 첨부의 크기 또는 SHA-256이 다릅니다.');
    }
    return collect ? Buffer.concat(chunks).toString('utf8') : undefined;
  }
  throw new Error('공개 릴리즈 다운로드 리디렉션 한도를 초과했습니다.');
}

async function verifyPublishedRelease({github, context, fetchPublic = fetch}) {
  const release = await releaseSnapshot(github, context);
  const {apk, checksum} = release.assetSnapshot;
  const [, checksumText] = await Promise.all([
    readPublicAsset(apk, fetchPublic, false),
    readPublicAsset(checksum, fetchPublic, true),
  ]);
  if (checksumText !== release.apkSha256 + '  ' + release.name + '\n') {
    throw new Error('공개 APK의 SHA256SUMS.txt 내용이 일치하지 않습니다.');
  }
  return release;
}

function htmlError(field) {
  return new Error('랜딩페이지 HTML의 릴리즈 필드를 확인할 수 없습니다: ' + field);
}

function openingAttributes(tag) {
  const attributes = new Map();
  const text = tag[4];
  const offset = tag.indices[4][0];
  const pattern = /([^\s"'<>/=]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>]+)))?/gd;
  for (const attribute of text.matchAll(pattern)) {
    const name = attribute[1].toLowerCase();
    const group = [2, 3, 4].find(index => attribute.indices[index]);
    const range = group && attribute.indices[group].map(index => index + offset);
    if (attributes.has(name)) attributes.set(name, null);
    else attributes.set(name, {value: attribute[group], range});
  }
  return attributes;
}

/** Finds the managed values in the static template without serializing or rewriting other HTML. */
function pageFields(html) {
  const slots = new Map();
  // Skip comments and raw text before tracking template boundaries and managed elements.
  const pattern = /<!--[\s\S]*?(?:-->|$)|<(script|style|textarea|title|noscript)\b(?:[^<>"']|"[^"]*"|'[^']*')*>(?:[\s\S]*?<\/\1\s*>|[\s\S]*$)|<(\/?)([a-z][\w:-]*)(\s(?:[^<>"']|"[^"]*"|'[^']*')*|\/?)>/gid;
  let templateDepth = 0;

  function add(field, token) {
    if (slots.has(field) || !token?.range) throw htmlError(field);
    slots.set(field, token);
  }

  for (const tag of html.matchAll(pattern)) {
    const element = tag[3]?.toLowerCase();
    if (element === 'template') {
      templateDepth = tag[2] ? Math.max(0, templateDepth - 1) : templateDepth + 1;
      continue;
    }
    if (!element || tag[2] || templateDepth || !/data-release-field|comcigan-release-id/i.test(tag[4])) continue;
    const attrs = openingAttributes(tag);
    if (attrs.has('data-release-field')) {
      const field = attrs.get('data-release-field')?.value;
      if (fields.get(field) !== element) throw htmlError('data-release-field');
      if (field === 'install-title') {
        const start = tag.index + tag[0].length;
        const title = /^[^<]*(?=<\/h2\s*>)/i.exec(html.slice(start));
        if (!title) throw htmlError(field);
        add(field, {value: title[0], range: [start, start + title[0].length]});
      } else {
        add(field, attrs.get('href'));
      }
    }
    if (element === 'meta' && attrs.has('name')) {
      const name = attrs.get('name');
      if (!name) throw htmlError(releaseIdName);
      if (name.value === releaseIdName) add(releaseIdName, attrs.get('content'));
    }
  }

  for (const field of [...fields.keys(), releaseIdName]) {
    if (!slots.has(field)) throw htmlError(field);
  }
  return slots;
}

function pageVersion(slots) {
  const version = headingPattern.exec(slots.get('install-title').value)?.[1];
  if (!version) throw htmlError('install-title');
  const {apkUrl, notesUrl} = releaseLinks(version);
  if (slots.get('hero-apk').value !== apkUrl || slots.get('install-apk').value !== apkUrl ||
      slots.get('notes').value !== notesUrl) throw htmlError('다운로드 버전 불일치');
  const id = slots.get(releaseIdName).value;
  if (id !== 'bootstrap' && (!/^[1-9][0-9]*$/.test(id) || !Number.isSafeInteger(Number(id)))) {
    throw htmlError(releaseIdName);
  }
  return {version, id};
}

function renderPage(html, release) {
  const slots = pageFields(html);
  const {version} = pageVersion(slots);
  if (compareVersions(release.version, version) < 0) throw new Error('랜딩페이지에 이미 더 높은 버전이 반영되어 있습니다.');
  const values = {
    'hero-apk': release.apkUrl, 'install-apk': release.apkUrl, notes: release.notesUrl,
    'install-title': '컴시간neo ' + release.version + ' 다운로드', [releaseIdName]: String(release.id),
  };
  const edits = [...slots].sort((left, right) => right[1].range[0] - left[1].range[0]);
  for (const [field, {range: [start, end]}] of edits) {
    html = html.slice(0, start) + values[field] + html.slice(end);
  }
  return html;
}

function createPageRequest(token, fetchApi = fetch) {
  if (!token) throw new Error('랜딩페이지 저장소 GitHub App 토큰이 없습니다.');
  return async (method, body) => {
    const url = method === 'GET' ? contentsUrl + '?ref=main' : contentsUrl;
    let response;
    try {
      response = await fetchApi(url, {
        method, redirect: 'error', signal: AbortSignal.timeout(20_000),
        headers: {
          accept: 'application/vnd.github+json', authorization: 'Bearer ' + token,
          'content-type': 'application/json', 'user-agent': 'comcigan-neo-release-page',
        },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
    } catch {
      throw new Error('랜딩페이지 GitHub API 네트워크 요청에 실패했습니다.');
    }
    if (!response.ok) {
      await response.body?.cancel();
      throw Object.assign(new Error('랜딩페이지 GitHub API 요청 실패: HTTP ' + response.status), {status: response.status});
    }
    return response.json();
  };
}

async function assertStillLatest(github, context, release) {
  const latest = await releaseSnapshot(github, context);
  if (JSON.stringify(latest) !== JSON.stringify(release)) {
    throw new Error('최신 공개 릴리즈가 변경되었습니다. 페이지 동기화를 다시 실행하세요.');
  }
}

async function updatePage({github, context, pageRequest, release}) {
  for (let attempt = 0; attempt < 3; attempt++) {
    const file = await pageRequest('GET');
    if (file.type !== 'file' || file.encoding !== 'base64' || !shaPattern.test(file.sha || '') ||
        typeof file.content !== 'string') throw new Error('랜딩페이지 index.html 파일 정보가 잘못되었습니다.');
    const content = file.content.replace(/\r?\n/g, '');
    const bytes = Buffer.from(content, 'base64');
    if (bytes.toString('base64') !== content) throw new Error('랜딩페이지 index.html의 Base64가 잘못되었습니다.');
    const original = new TextDecoder('utf-8', {fatal: true, ignoreBOM: true}).decode(bytes);
    const updated = renderPage(original, release);
    await assertStillLatest(github, context, release);
    if (updated === original) return null;

    try {
      const result = await pageRequest('PUT', {
        branch: 'main', sha: file.sha, message: 'docs: sync landing page for ' + release.tag,
        content: Buffer.from(updated, 'utf8').toString('base64'),
      });
      if (!shaPattern.test(result?.commit?.sha || '')) throw new Error('랜딩페이지 커밋 응답이 잘못되었습니다.');
      return result.commit.sha;
    } catch (error) {
      if (error.status !== 409) throw error;
    }
  }
  throw new Error('랜딩페이지 main이 계속 변경되어 동기화하지 못했습니다.');
}

async function verifyLivePage(release, fetchPublic, interval, timeout) {
  const deadline = Date.now() + timeout;
  let reason = '운영 응답이 아직 갱신되지 않았습니다.';
  while (Date.now() < deadline) {
    const url = new URL(siteUrl);
    url.searchParams.set('release-check', randomUUID());
    try {
      const response = await fetchPublic(url, {
        redirect: 'error', headers: {'cache-control': 'no-cache'},
        signal: AbortSignal.timeout(Math.max(1, Math.min(10_000, deadline - Date.now()))),
      });
      const type = response.headers.get('content-type')?.split(';')[0].trim().toLowerCase();
      if (response.status === 200 && type === 'text/html') {
        const {id, version} = pageVersion(pageFields(await response.text()));
        if (id === String(release.id) && version === release.version) return;
        reason = '운영 응답의 릴리즈 값이 아직 일치하지 않습니다.';
      } else {
        await response.body?.cancel();
        reason = response.status === 200 ? '운영 응답의 Content-Type이 text/html이 아닙니다.' : '운영 응답 HTTP ' + response.status;
      }
    } catch {
      reason = '운영 페이지 조회 또는 HTML 검증에 실패했습니다.';
    }
    const remaining = deadline - Date.now();
    if (remaining > 0) await sleep(Math.min(interval, remaining));
  }
  throw new Error('Cloudflare 운영 반영을 확인하지 못했습니다. ' + reason);
}

async function syncPage({github, context, pageRequest, core, fetchPublic = fetch, pollIntervalMs = 15_000, pollTimeoutMs = 300_000}) {
  if (context.ref !== 'refs/heads/main' || context.repo?.owner + '/' + context.repo?.repo !== sourceRepo) {
    throw new Error('공식 저장소 main에서만 랜딩페이지를 동기화할 수 있습니다.');
  }

  let release;
  let commit;
  let status = '공개 릴리즈 검증 실패';
  try {
    release = await verifyPublishedRelease({github, context, fetchPublic});
    status = '저장소 반영 실패';
    commit = await updatePage({github, context, pageRequest, release});
    if (commit) core.setOutput('page_commit', commit);
    status = '운영 반영 확인 실패';
    await verifyLivePage(release, fetchPublic, pollIntervalMs, pollTimeoutMs);
    await assertStillLatest(github, context, release);
    core.setOutput('page_status', 'synced');
    status = '운영 반영 확인';
  } finally {
    const change = commit === undefined ? '확인 실패' : commit === null ? '변경 없음' : commit;
    await core.summary.addRaw([
      '### 랜딩페이지 동기화', '',
      '- 릴리즈 ' + (release?.tag ?? '확인 실패'),
      '- 페이지 저장소 ' + change,
      '- 운영 URL ' + siteUrl,
      '- 결과 ' + status,
      '',
    ].join('\n')).write();
  }
}

module.exports = {createPageRequest, renderPage, syncPage, verifyPublishedRelease};
