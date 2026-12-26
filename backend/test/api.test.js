// Needs a MongoDB server: MONGODB_URI=mongodb://127.0.0.1:27017 npm test
import assert from 'node:assert/strict';
import { createHash, randomBytes } from 'node:crypto';
import { after, before, test } from 'node:test';
import { GridFSBucket } from 'mongodb';

process.env.MONGODB_URI ??= 'mongodb://127.0.0.1:27017';
process.env.MONGODB_DB = 'voicevault_test';
delete process.env.JWT_SECRET;

const { default: app } = await import('../src/index.js');
const { closeDb, getDb } = await import('../src/db.js');
const { CHUNK_SIZE } = await import('../src/uploads.js');

const sha256 = (data) => createHash('sha256').update(data).digest('hex');
let server;
let base;
let owner;

async function api(method, path, { token = owner, json, body, headers = {} } = {}) {
  const res = await fetch(`${base}/api${path}`, {
    method,
    headers: {
      ...(token && { Authorization: `Bearer ${token}` }),
      ...(json !== undefined && { 'Content-Type': 'application/json' }),
      ...(body !== undefined && { 'Content-Type': 'application/octet-stream' }),
      ...headers,
    },
    body: json !== undefined ? JSON.stringify(json) : body,
  });
  const raw = Buffer.from(await res.arrayBuffer());
  const isJson = res.headers.get('content-type')?.includes('application/json');
  return { status: res.status, headers: res.headers, raw, data: isJson ? JSON.parse(raw) : null };
}

const sendChunk = (id, n, data) => api('PUT', `/uploads/${id}/chunks/${n}`, { body: data, headers: { 'X-Chunk-SHA256': sha256(data) } });

async function upload(name, data, extra = {}) {
  const started = await api('POST', '/uploads', { json: { name, size: data.length, sha256: sha256(data), mime: 'application/octet-stream', ...extra } });
  if (started.data.status === 'already_saved') return started.data.file;
  for (let n = 0; n * CHUNK_SIZE < data.length; n++) {
    if (started.data.received.includes(n)) continue;
    const sent = await sendChunk(started.data.id, n, data.subarray(n * CHUNK_SIZE, (n + 1) * CHUNK_SIZE));
    assert.equal(sent.status, 204);
  }
  const done = await api('POST', `/uploads/${started.data.id}/complete`);
  assert.equal(done.status, 201, JSON.stringify(done.data));
  return done.data.file;
}

before(async () => {
  const db = await getDb();
  await db.client.db('voicevault_test').dropDatabase();
  await closeDb(); // Reconnect so the indexes are created again.
  server = app.listen(0);
  await new Promise((resolve) => server.once('listening', resolve));
  base = `http://127.0.0.1:${server.address().port}`;
});

after(async () => {
  server.close();
  await closeDb();
});

test('the first account owns the vault and sign-ups then close', async () => {
  assert.deepEqual((await api('GET', '/health', { token: null })).data, { app: 'voicevault', ready: true, hasOwner: false, signupsOpen: true });
  assert.equal((await api('GET', '/me', { token: null })).status, 401);

  const weak = await api('POST', '/auth/register', { token: null, json: { email: 'me@example.com', password: 'short' } });
  assert.equal(weak.status, 400);

  const first = await api('POST', '/auth/register', { token: null, json: { name: 'Asha', email: 'Me@Example.com', password: 'correct horse' } });
  assert.equal(first.status, 201);
  assert.equal(first.data.user.isOwner, true);
  owner = first.data.token;

  const second = await api('POST', '/auth/register', { token: null, json: { email: 'other@example.com', password: 'password1' } });
  assert.equal(second.status, 403);
  assert.equal(second.data.error.code, 'signups_closed');

  assert.deepEqual((await api('GET', '/folders')).data.folders.map((folder) => folder.name), ['Documents', 'Photos', 'Videos']);
});

test('signs in, and slows down password guessing', async () => {
  const good = await api('POST', '/auth/login', { token: null, json: { email: 'me@example.com', password: 'correct horse' } });
  assert.equal(good.status, 200);
  for (let i = 0; i < 10; i++) {
    assert.equal((await api('POST', '/auth/login', { token: null, json: { email: 'me@example.com', password: 'nope' } })).status, 401);
  }
  assert.equal((await api('POST', '/auth/login', { token: null, json: { email: 'me@example.com', password: 'correct horse' } })).status, 429);
  await (await getDb()).attempts.deleteMany({});
});

test('keeps every byte of a large file', async () => {
  const video = randomBytes(CHUNK_SIZE * 2 + 1_234_567);
  const { data: { folders } } = await api('GET', '/folders');
  const videos = folders.find((folder) => folder.name === 'Videos');
  const file = await upload('Wedding.mp4', video, { mime: 'video/mp4', folderId: videos.id, durationMs: 61_000 });

  assert.equal(file.kind, 'video');
  assert.equal(file.size, video.length);

  const whole = await api('GET', `/files/${file.id}/content`);
  assert.equal(whole.status, 200);
  assert.equal(sha256(whole.raw), sha256(video));
  assert.equal(whole.headers.get('content-type'), 'video/mp4');

  // A range that crosses a piece boundary, the way a video player seeks.
  const from = CHUNK_SIZE - 1000;
  const to = CHUNK_SIZE + 2000;
  const part = await api('GET', `/files/${file.id}/content`, { headers: { Range: `bytes=${from}-${to}` } });
  assert.equal(part.status, 206);
  assert.equal(part.headers.get('content-range'), `bytes ${from}-${to}/${video.length}`);
  assert.ok(part.raw.equals(video.subarray(from, to + 1)));

  const tail = await api('GET', `/files/${file.id}/content`, { headers: { Range: 'bytes=-500' } });
  assert.ok(tail.raw.equals(video.subarray(-500)));
  const open = await api('GET', `/files/${file.id}/content`, { headers: { Range: `bytes=${video.length - 10}-` } });
  assert.ok(open.raw.equals(video.subarray(-10)));
  assert.equal((await api('GET', `/files/${file.id}/content`, { headers: { Range: `bytes=${video.length}-` } })).status, 416);

  // Any standard GridFS tool can read it too.
  const { client } = await getDb();
  const bucket = new GridFSBucket(client.db('voicevault_test'));
  const pieces = [];
  const { ObjectId } = await import('mongodb');
  for await (const piece of bucket.openDownloadStream(new ObjectId(file.id))) pieces.push(piece);
  assert.equal(sha256(Buffer.concat(pieces)), sha256(video));

  const again = await upload('Wedding copy.mp4', video, { folderId: videos.id });
  assert.equal(again.id, file.id, 'the same file in the same folder is stored once');
});

test('resumes after a dropped connection and rejects damaged pieces', async () => {
  const data = randomBytes(CHUNK_SIZE + 5000);
  const start = { name: 'trip.mov', size: data.length, sha256: sha256(data), mime: 'video/quicktime' };
  const { data: first } = await api('POST', '/uploads', { json: start });
  assert.equal(first.status, 'started');

  const damaged = await api('PUT', `/uploads/${first.id}/chunks/0`, {
    body: data.subarray(0, CHUNK_SIZE), headers: { 'X-Chunk-SHA256': sha256('something else') },
  });
  assert.equal(damaged.status, 422);
  assert.equal((await sendChunk(first.id, 0, data.subarray(0, 100))).status, 400);
  assert.equal((await sendChunk(first.id, 9, data.subarray(0, 100))).status, 400);
  const tooBig = await sendChunk(first.id, 0, randomBytes(CHUNK_SIZE + 1));
  assert.equal(tooBig.status, 413);

  assert.equal((await sendChunk(first.id, 0, data.subarray(0, CHUNK_SIZE))).status, 204);
  const early = await api('POST', `/uploads/${first.id}/complete`);
  assert.equal(early.status, 409);
  assert.match(early.data.error.message, /1 of 2/);

  const { data: resumed } = await api('POST', '/uploads', { json: start });
  assert.deepEqual([resumed.status, resumed.id, resumed.received], ['resumed', first.id, [0]]);
  await sendChunk(first.id, 1, data.subarray(CHUNK_SIZE));
  assert.equal((await api('POST', `/uploads/${first.id}/complete`)).status, 201);
  const repeat = await api('POST', `/uploads/${first.id}/complete`); // The phone never saw the first answer.
  assert.equal(repeat.status, 200);
  const back = await api('GET', `/files/${first.id}/content`);
  assert.equal(sha256(back.raw), start.sha256);
});

test('cancelling removes everything already sent', async () => {
  const data = randomBytes(2000);
  const { data: started } = await api('POST', '/uploads', { json: { name: 'x.bin', size: 2000, sha256: sha256(data), thumb: randomBytes(50).toString('base64') } });
  await sendChunk(started.id, 0, data);
  assert.equal((await api('DELETE', `/uploads/${started.id}`)).status, 204);
  const db = await getDb();
  const { ObjectId } = await import('mongodb');
  assert.equal(await db.chunks.countDocuments({ files_id: new ObjectId(started.id) }), 0);
  assert.equal(await db.thumbs.countDocuments({ _id: new ObjectId(started.id) }), 0);
});

test('handles empty files, odd names and previews', async () => {
  const empty = await upload('empty.txt', Buffer.alloc(0), { mime: 'text/plain' });
  assert.equal(empty.size, 0);
  assert.equal((await api('GET', `/files/${empty.id}/content`)).raw.length, 0);

  const name = 'కర్నూలు ఫోటో "1".jpg';
  const thumb = randomBytes(900);
  const photo = await upload(name, randomBytes(3000), { mime: 'image/jpeg', thumb: thumb.toString('base64'), takenAt: '2025-03-04T05:06:07Z', note: '  fort   visit ' });
  assert.equal(photo.name, name);
  assert.equal(photo.note, 'fort visit');
  assert.equal(photo.takenAt, '2025-03-04T05:06:07.000Z');
  assert.ok((await api('GET', `/files/${photo.id}/thumb`)).raw.equals(thumb));
  assert.equal((await api('GET', `/files/${photo.id}/content`)).status, 200);

  const slashes = await upload('../../etc/passwd', randomBytes(10));
  assert.equal(slashes.name, '.._.._etc_passwd');
});

test('organises folders', async () => {
  const trips = (await api('POST', '/folders', { json: { name: ' Trips ' } })).data.folder;
  assert.equal(trips.name, 'Trips');
  assert.equal((await api('POST', '/folders', { json: { name: 'trips' } })).status, 409);
  assert.equal((await api('POST', '/folders', { json: { name: 'a/b' } })).status, 400);
  const goa = (await api('POST', '/folders', { json: { name: 'Goa', parentId: trips.id } })).data.folder;
  assert.equal((await api('PATCH', `/folders/${trips.id}`, { json: { parentId: goa.id } })).status, 400, 'no loops');
  assert.equal((await api('PATCH', `/folders/${goa.id}`, { json: { name: 'Goa 2026' } })).data.folder.name, 'Goa 2026');

  const one = await upload('beach.jpg', randomBytes(500), { mime: 'image/jpeg', folderId: goa.id });
  const two = await upload('list.txt', randomBytes(500), { mime: 'text/plain' });
  assert.deepEqual((await api('POST', '/files/bulk', { json: { ids: [two.id], action: 'move', folderId: goa.id } })).data, { count: 1 });
  assert.equal((await api('GET', `/files?folder=${goa.id}`)).data.files.length, 2);
  assert.deepEqual((await api('GET', `/files?folder=${goa.id}&kind=image`)).data.files.map((file) => file.id), [one.id]);

  const found = (await api('GET', '/search?q=beach%20photo%20in%20goa&tz=330')).data;
  assert.deepEqual(found.files.map((file) => file.id), [one.id]);
  assert.deepEqual(found.understood, ['Photos', '“beach goa”']);

  const renamed = await api('PATCH', `/files/${one.id}`, { json: { name: 'sunset.jpg', note: 'with Ravi' } });
  assert.equal(renamed.data.file.name, 'sunset.jpg');
  assert.deepEqual((await api('GET', '/search?q=ravi')).data.files.map((file) => file.id), [one.id]);

  const gone = await api('DELETE', `/folders/${trips.id}`);
  assert.deepEqual(gone.data, { deletedFolders: 2, deletedFiles: 2 });
  assert.equal((await api('GET', `/files/${one.id}`)).status, 404);
});

test('a file outlives its folder if the folder is deleted mid-upload', async () => {
  const temp = (await api('POST', '/folders', { json: { name: 'Temp' } })).data.folder;
  const data = randomBytes(100);
  const { data: started } = await api('POST', '/uploads', { json: { name: 'late.bin', size: 100, sha256: sha256(data), folderId: temp.id } });
  await sendChunk(started.id, 0, data);
  await api('DELETE', `/folders/${temp.id}`);
  const done = await api('POST', `/uploads/${started.id}/complete`);
  assert.equal(done.data.file.folderId, null);
});

test('other people cannot see or touch your files', async () => {
  assert.equal((await api('PATCH', '/settings', { json: { signupsOpen: true } })).status, 200);
  const guest = (await api('POST', '/auth/register', { token: null, json: { email: 'guest@example.com', password: 'password1' } })).data;
  assert.equal(guest.user.isOwner, false);
  const token = guest.token;

  const mine = await upload('private.pdf', randomBytes(100), { mime: 'application/pdf', thumb: randomBytes(10).toString('base64') });
  for (const [method, path, json] of [
    ['GET', `/files/${mine.id}`], ['GET', `/files/${mine.id}/content`], ['GET', `/files/${mine.id}/thumb`],
    ['PATCH', `/files/${mine.id}`, { name: 'x' }], ['DELETE', `/files/${mine.id}`],
  ]) assert.equal((await api(method, path, { token, json })).status, 404, `${method} ${path}`);
  assert.deepEqual((await api('POST', '/files/bulk', { token, json: { ids: [mine.id], action: 'delete' } })).data, { count: 0 });
  assert.equal((await api('GET', '/search?q=private', { token })).data.files.length, 0);
  assert.equal((await api('PATCH', '/settings', { token, json: { signupsOpen: true } })).status, 403);
  assert.equal((await api('GET', `/files/${mine.id}`)).status, 200);
});

test('changing the password signs out other phones', async () => {
  const wrong = await api('POST', '/auth/password', { json: { currentPassword: 'nope', newPassword: 'new password 1' } });
  assert.equal(wrong.status, 403);
  const old = owner;
  const changed = await api('POST', '/auth/password', { json: { currentPassword: 'correct horse', newPassword: 'new password 1' } });
  owner = changed.data.token;
  assert.equal((await api('GET', '/me', { token: old })).status, 401);
  const me = (await api('GET', '/me')).data;
  assert.equal(me.user.name, 'Asha');
  assert.ok(me.fileCount > 0 && me.usedBytes > 0);
});

test('uses the optional Gemini translator only when local search has no match', async (t) => {
  const originalFetch = globalThis.fetch;
  const originalKey = process.env.GEMINI_API_KEY;
  process.env.GEMINI_API_KEY = 'test-key';
  let externalRequest;
  globalThis.fetch = async (input, init) => {
    if (String(input).includes('generativelanguage.googleapis.com')) {
      externalRequest = { url: String(input), headers: init.headers, body: JSON.parse(init.body) };
      return { ok: true, json: async () => ({ candidates: [{ content: { parts: [{ text: '{"queries":["beach photo"]}' }] } }] }) };
    }
    return originalFetch(input, init);
  };
  t.after(() => {
    globalThis.fetch = originalFetch;
    if (originalKey === undefined) delete process.env.GEMINI_API_KEY;
    else process.env.GEMINI_API_KEY = originalKey;
  });

  const beach = await upload('beach.jpg', randomBytes(48), { mime: 'image/jpeg' });
  const result = await api('GET', '/search?q=playa');
  assert.equal(result.data.aiAssisted, true);
  assert.deepEqual(result.data.files.map((file) => file.id), [beach.id]);
  assert.equal(externalRequest.headers['x-goog-api-key'], 'test-key');
  assert.match(JSON.stringify(externalRequest.body), /playa/);
  assert.doesNotMatch(JSON.stringify(externalRequest.body), /beach\.jpg|sha256|folderId/i);
});

test('pages through long lists', async () => {
  const folder = (await api('POST', '/folders', { json: { name: 'Many' } })).data.folder;
  for (let i = 1; i <= 12; i++) await upload(`file${i}.txt`, randomBytes(20), { folderId: folder.id });
  const first = (await api('GET', `/files?folder=${folder.id}&sort=name&limit=5`)).data;
  assert.equal(first.hasMore, true);
  assert.deepEqual(first.files.map((file) => file.name), ['file1.txt', 'file2.txt', 'file3.txt', 'file4.txt', 'file5.txt']);
  const last = (await api('GET', `/files?folder=${folder.id}&sort=name&limit=5&skip=10`)).data;
  assert.deepEqual([last.files.length, last.hasMore], [2, false]);
});
