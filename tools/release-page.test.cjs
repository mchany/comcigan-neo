'use strict';
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const test = require('node:test');

const base = 'https://github.com/mchany/comcigan-neo/releases';
const site = 'https://comcigan-neo.pages.dev/';
const target = 'https://api.github.com/repos/mchany/comcigan-neo-page/contents/index.html';
const sourceSha = 'a'.repeat(40);
const blobSha = 'b'.repeat(40);
const commit = 'c'.repeat(40);
const context = {repo: {owner: 'mchany', repo: 'comcigan-neo'}, ref: 'refs/heads/main', sha: sourceSha};
const apk = Buffer.from('test APK bytes');
const digest = bytes => crypto.createHash('sha256').update(bytes).digest('hex');

function html(version = '1.1.7', id = 'bootstrap') {
  const apkUrl = base + '/download/v' + version + '/comcigan-neo-' + version + '.apk';
  return [
    '<!doctype html><html lang="ko"><head>',
    '<meta name="comcigan-release-id" content="' + id + '">',
    '<title>컴시간neo</title><script>const s = \'<a data-release-field="notes">\';</script></head>',
    '<body><a data-release-field="hero-apk" class="primary-action" href="' + apkUrl + '"><svg></svg>APK</a>',
    '<p>1.1.7에서 촬영한 화면</p><img src="./assets/screen.png" alt="1.1.7 앱 화면">',
    '<h2 id="install-title" data-release-field="install-title">컴시간neo ' + version + ' 다운로드</h2>',
    '<a href="' + apkUrl + '" data-release-field="install-apk">APK</a>',
    '<a class="text-action" data-release-field="notes" href="' + base + '/tag/v' + version + '">릴리즈 노트</a>',
    '</body></html>',
  ].join('\r\n') + '\r\n';
}

function fixture() {
  const app = require('./release-page.cjs');
  const tag = 'v1.1.8';
  const filename = 'comcigan-neo-1.1.8.apk';
  const apkUrl = base + '/download/' + tag + '/' + filename;
  const checksumUrl = base + '/download/' + tag + '/SHA256SUMS.txt';
  const assetHost = 'https://release-assets.githubusercontent.com/apk';
  const checksum = Buffer.from(digest(apk) + '  ' + filename + '\n');
  const metadata = {
    repository: 'mchany/comcigan-neo', version: '1.1.8', version_code: 25,
    apk_name: filename, apk_sha256: digest(apk), source_sha: sourceSha,
  };
  const latest = {
    id: 42, tag_name: tag, draft: false, prerelease: false, published_at: '2026-12-11T00:00:00Z',
    html_url: base + '/tag/' + tag,
    assets: [
      {id: 1, name: filename, state: 'uploaded', size: apk.length, digest: 'sha256:' + digest(apk), browser_download_url: apkUrl},
      {id: 2, name: 'SHA256SUMS.txt', state: 'uploaded', size: checksum.length, digest: 'sha256:' + digest(checksum), browser_download_url: checksumUrl},
    ],
  };
  const state = {
    page: html(), sha: blobSha, live: undefined, writes: [], outputs: {}, requests: [], latestCalls: 0,
    summary: '', sourceSha, failure: null, apkBytes: apk, checksumBytes: checksum, redirect: assetHost,
  };
  const github = {async request(route, args) {
    assert.equal(args.owner, 'mchany');
    assert.equal(args.repo, 'comcigan-neo');
    if (route.endsWith('/releases/latest')) {
      state.latestCalls++;
      state.onLatest?.();
      return {data: {...latest, body: '<!-- release-metadata:' + Buffer.from(JSON.stringify(metadata)).toString('base64') + ' -->'}};
    }
    assert.equal(route, 'GET /repos/{owner}/{repo}/git/ref/{ref}');
    assert.equal(args.ref, 'tags/' + tag);
    return {data: {object: {type: 'commit', sha: state.sourceSha}}};
  }};
  const fetchPublic = async (url, options) => {
    url = new URL(url);
    state.requests.push(url.href);
    assert.equal(new Headers(options.headers).has('authorization'), false);
    assert.ok(options.signal instanceof AbortSignal);
    if (url.href === apkUrl) return new Response(null, {status: 302, headers: {location: state.redirect}});
    if (url.href === assetHost) return new Response(state.apkBytes);
    if (url.href === checksumUrl) return new Response(state.checksumBytes);
    assert.equal(url.origin + url.pathname, site);
    assert.ok(url.search);
    const live = typeof state.live === 'function' ? state.live() : state.live;
    if (live instanceof Error) throw live;
    if (live instanceof Response) return live;
    return new Response(live ?? state.page, {headers: {'content-type': 'text/html; charset=utf-8'}});
  };
  const pageRequest = async (method, body) => {
    if (method === 'GET') {
      assert.equal(body, undefined);
      return {type: 'file', encoding: 'base64', sha: state.sha, content: Buffer.from(state.page).toString('base64')};
    }
    assert.equal(method, 'PUT');
    state.writes.push(body);
    assert.equal(body.branch, 'main');
    assert.equal(body.sha, state.sha);
    assert.equal(body.message, 'docs: sync landing page for v1.1.8');
    if (state.failure) return state.failure(body);
    state.page = Buffer.from(body.content, 'base64').toString();
    return {commit: {sha: commit}};
  };
  const core = {
    setOutput: (key, value) => { state.outputs[key] = value; },
    summary: {addRaw(value) { state.summary += value; return this; }, async write() {}},
  };
  const options = {github, context, fetchPublic, pageRequest, core, pollIntervalMs: 1, pollTimeoutMs: 25};
  return {app, options, state, latest, metadata};
}

test('updates only the four release fields and release ID', async () => {
  const {app, options, state} = fixture();
  await app.syncPage(options);
  assert.equal(state.page, html('1.1.8', '42'));
  assert.equal(state.writes.length, 1);
  assert.equal(state.outputs.page_commit, commit);
  assert.match(state.summary, /v1\.1\.8/);
  assert.match(state.summary, /comcigan-neo\.pages\.dev/);
});

test('initial sync stamps an existing version and subsequent sync does not write', async () => {
  const {app, options, state} = fixture();
  state.page = html('1.1.8');
  await app.syncPage(options);
  await app.syncPage(options);
  assert.equal(state.writes.length, 1);
  assert.equal(state.page, html('1.1.8', '42'));
  assert.ok(state.requests.filter(url => url.startsWith(site)).length >= 2);
});

const invalidHtml = [
  ['missing field', page => page.replace('class="text-action" data-release-field="notes"', 'class="text-action"')],
  ['duplicate field', page => page.replace('<body>', '<body><a href="broken" data-release-field="notes">x</a>')],
  ['duplicate href', page => page.replace('class="primary-action"', 'href="broken" class="primary-action"')],
  ['mixed versions', page => page.replace('/tag/v1.1.7', '/tag/v1.1.6')],
  ['invalid release ID marker', page => page.replace('content="bootstrap"', 'content="not-an-id"')],
  ['a marker inside an inert template', page => page.replace(/<a class="text-action".*?<\/a>/, '<template>$&</template>')],
  ['a marker inside a nested template', page => page.replace(/<a class="text-action".*?<\/a>/, '<template><template></template>$&</template>')],
  ['a marker inside a comment', page => page.replace(/<a class="text-action".*?<\/a>/, '<!-- $& -->')],
];
for (const [label, mutate] of invalidHtml) {
  test('does not write HTML with ' + label, async () => {
    const {app, options, state} = fixture();
    state.page = mutate(state.page);
    await assert.rejects(app.syncPage(options), /HTML/);
    assert.equal(state.writes.length, 0);
  });
}

const invalidRelease = [
  ['draft', x => { x.latest.draft = true; }],
  ['prerelease', x => { x.latest.prerelease = true; }],
  ['invalid release ID', x => { x.latest.id = 0; }],
  ['tag mismatch', x => { x.latest.tag_name = 'v1.1.9'; }],
  ['tag commit mismatch', x => { x.state.sourceSha = 'd'.repeat(40); }],
  ['APK name mismatch', x => { x.metadata.apk_name = 'wrong.apk'; }],
  ['missing checksum', x => { x.latest.assets.pop(); }],
  ['duplicate APK', x => { x.latest.assets.push({...x.latest.assets[0], id: 3}); }],
  ['asset still uploading', x => { x.latest.assets[0].state = 'new'; }],
  ['malformed asset URL', x => { x.latest.assets[0].browser_download_url = 'https://example.test/wrong.apk'; }],
  ['wrong public APK bytes', x => { x.state.apkBytes = Buffer.from('bad APK bytes!'); }],
  ['wrong public checksum', x => { x.state.checksumBytes = Buffer.from(x.state.checksumBytes.toString().replace(/^./, 'x')); }],
  ['checksum content inconsistent with verified APK', x => {
    x.state.checksumBytes = Buffer.from(x.state.checksumBytes.toString().replace('comcigan', 'otherapp'));
    x.latest.assets[1].digest = 'sha256:' + digest(x.state.checksumBytes);
  }],
  ['untrusted download redirect', x => { x.state.redirect = 'https://example.test/apk'; }],
];
for (const [label, mutate] of invalidRelease) {
  test('does not write for ' + label, async () => {
    const f = fixture();
    mutate(f);
    await assert.rejects(f.app.syncPage(f.options), /릴리즈|APK|첨부|다운로드|SHA-256/);
    assert.equal(f.state.writes.length, 0);
    assert.equal(f.state.requests.some(url => url.includes('example.test')), false);
  });
}

test('retry after a content conflict preserves the concurrent edit', async () => {
  const {app, options, state} = fixture();
  const extra = '<p>동시 변경</p>';
  state.failure = () => {
    state.page = state.page.replace('</body>', extra + '</body>');
    state.sha = 'd'.repeat(40);
    state.failure = null;
    throw Object.assign(new Error('conflict'), {status: 409});
  };
  await app.syncPage(options);
  assert.equal(state.writes.length, 2);
  assert.equal(state.page, html('1.1.8', '42').replace('</body>', extra + '</body>'));
});

for (const [status, attempts] of [[409, 3], [403, 1], [422, 1]]) {
  test('bounds writes after HTTP ' + status, async () => {
    const {app, options, state} = fixture();
    state.failure = () => { throw Object.assign(new Error('request rejected'), {status}); };
    await assert.rejects(app.syncPage(options));
    assert.equal(state.writes.length, attempts);
  });
}

test('never moves a newer page back to an older version', async () => {
  const {app, options, state} = fixture();
  state.page = html('1.1.10', '43');
  await assert.rejects(app.syncPage(options), /이미|이전|낮은/);
  assert.equal(state.writes.length, 0);
});

for (const changeAt of [2, 3]) {
  test('does not report success when latest release changes on refresh ' + changeAt, async () => {
    const {app, options, state, latest} = fixture();
    state.onLatest = () => { if (state.latestCalls === changeAt) latest.id = 99; };
    await assert.rejects(app.syncPage(options), /최신.*변경/);
    assert.equal(state.writes.length, changeAt === 2 ? 0 : 1);
    assert.notEqual(state.outputs.page_status, 'synced');
  });
}

test('recovers a lost success response without committing twice', async () => {
  const {app, options, state} = fixture();
  state.failure = body => {
    state.page = Buffer.from(body.content, 'base64').toString();
    state.failure = null;
    throw new Error('lost response');
  };
  await assert.rejects(app.syncPage(options));
  await app.syncPage(options);
  assert.equal(state.writes.length, 1);
  assert.equal(state.page, html('1.1.8', '42'));
});

test('polls through a timeout and stale CDN HTML until live links match', async () => {
  const {app, options, state} = fixture();
  const snapshots = [new DOMException('timeout', 'TimeoutError'), html()];
  state.live = () => snapshots.shift() ?? state.page;
  await app.syncPage({...options, pollTimeoutMs: 250});
  const checks = state.requests.filter(url => url.startsWith(site));
  assert.equal(checks.length, 3);
  assert.equal(new Set(checks).size, 3);
});

test('a correct marker without correct links never counts as deployment success', async () => {
  const {app, options, state} = fixture();
  state.live = html('1.1.8', '42').replace('/tag/v1.1.8', '/tag/v1.1.7');
  await assert.rejects(app.syncPage(options), /운영/);
  assert.equal(state.writes.length, 1);
  assert.match(state.summary, new RegExp(commit));
  assert.notEqual(state.outputs.page_status, 'synced');
});

test('HTTP 200 with raw HTML served as plain text never counts as deployment success', async () => {
  const {app, options, state} = fixture();
  state.live = () => new Response(state.page, {headers: {'content-type': 'text/plain'}});
  await assert.rejects(app.syncPage(options), /운영/);
  assert.notEqual(state.outputs.page_status, 'synced');
});

test('only the official main context can contact the target', async () => {
  const {app, options, state} = fixture();
  for (const invalid of [{...context, ref: 'refs/heads/dev'}, {...context, repo: {owner: 'fork', repo: 'comcigan-neo'}}]) {
    await assert.rejects(app.syncPage({...options, context: invalid}), /main|공식/);
  }
  assert.equal(state.latestCalls, 0);
  assert.equal(state.writes.length, 0);
});

test('target adapter uses a fixed API path and does not follow redirects with the App token', async () => {
  const {createPageRequest} = require('./release-page.cjs');
  const request = createPageRequest('app-token', async (url, options) => {
    assert.equal(String(url), target + '?ref=main');
    assert.equal(options.redirect, 'error');
    assert.equal(new Headers(options.headers).get('authorization'), 'Bearer app-token');
    return Response.json({type: 'file'});
  });
  assert.deepEqual(await request('GET'), {type: 'file'});
});
