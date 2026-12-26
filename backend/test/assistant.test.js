import test from 'node:test';
import assert from 'node:assert/strict';
import { interpretCommand, localIntent } from '../src/assistant.js';

test('the local assistant routes common app commands safely', () => {
  assert.equal(localIntent('open settings').action, 'settings');
  assert.equal(localIntent('show my transfers').action, 'transfers');
  assert.deepEqual(localIntent('create folder Family'), { action: 'create_folder', query: '', folderName: 'Family', newName: '' });
  assert.deepEqual(localIntent('open folder Trips'), { action: 'open_folder', query: '', folderName: 'Trips', newName: '' });
  assert.deepEqual(localIntent('delete folder Old Photos'), { action: 'delete_folder', query: '', folderName: 'Old Photos', newName: '' });
  assert.deepEqual(localIntent('find wedding photos'), { action: 'search', query: 'wedding photos', folderName: '', newName: '' });
  assert.equal(localIntent('delete beach photos').action, 'delete_files');
  assert.equal(localIntent('upload a photo').action, 'add_files');
});

test('the local assistant renames folders and files when asked', () => {
  assert.deepEqual(localIntent('rename folder Trips to Travel 2027'), { action: 'rename_folder', query: '', folderName: 'Trips', newName: 'Travel 2027' });
  assert.deepEqual(localIntent('change name of folder Trips to Travel'), { action: 'rename_folder', query: '', folderName: 'Trips', newName: 'Travel' });
  assert.deepEqual(localIntent('rename the file beach.jpg to sunset.jpg'), { action: 'rename_file', query: 'beach.jpg', folderName: '', newName: 'sunset.jpg' });
  assert.equal(localIntent('rename beach.jpg to sunset.jpg').action, 'rename_file');
});

test('the local assistant understands folder commands said in Hindi or Telugu', () => {
  assert.equal(localIntent('folder God Photos banao').action, 'create_folder');
  assert.equal(localIntent('folder God Photos banao').folderName, 'God Photos');
  assert.equal(localIntent('God Photos naam ka folder banao').folderName, 'God Photos');
  assert.equal(localIntent('Family folder kholo').action, 'open_folder');
  assert.equal(localIntent('Family folder kholo').folderName, 'Family');
  assert.equal(localIntent('folder Old Stuff hatao').action, 'delete_folder');
  assert.equal(localIntent('folder Old Stuff hatao').folderName, 'Old Stuff');
});

test('Gemini returns only a validated allow-listed action', async () => {
  let sent;
  const result = await interpretCommand('open my family folder', {
    apiKey: 'test-key',
    fetcher: async (url, options) => {
      sent = { url, headers: options.headers, body: JSON.parse(options.body) };
      return { ok: true, json: async () => ({ candidates: [{ content: { parts: [{ text: '{"action":"open_folder","query":"","folderName":"Family","newName":""}' }] } }] }) };
    },
  });
  assert.deepEqual(result, { action: 'open_folder', query: '', folderName: 'Family', newName: '' });
  assert.equal(sent.headers['x-goog-api-key'], 'test-key');
  assert.match(JSON.stringify(sent.body), /open my family folder/);
  assert.match(JSON.stringify(sent.body), /newName/);
});

test('assistant falls back to local intent on absent key or failed service', async () => {
  assert.deepEqual(await interpretCommand('open settings', { apiKey: '' }), { action: 'settings', query: '', folderName: '', newName: '' });
  assert.deepEqual(await interpretCommand('open settings', { apiKey: 'bad', fetcher: async () => ({ ok: false }) }), { action: 'settings', query: '', folderName: '', newName: '' });
});
