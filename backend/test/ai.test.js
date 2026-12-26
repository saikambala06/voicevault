import test from 'node:test';
import assert from 'node:assert/strict';
import { expandSearchQuery } from '../src/ai-query.js';

test('AI deep expansion sends the query only and returns bounded variants', async () => {
  let sent;
  const variants = await expandSearchQuery('తెలుగు voice note', {
    apiKey: 'test-key',
    fetcher: async (url, options) => {
      sent = { url, headers: options.headers, body: JSON.parse(options.body) };
      return { ok: true, json: async () => ({ candidates: [{ content: { parts: [{ text: '{"queries":["Telugu voice note","Telugu voice message","voice recording","Telugu audio","unrelated fifth"]}' }] } }] }) };
    },
  });
  assert.deepEqual(variants, ['Telugu voice note', 'Telugu voice message', 'voice recording', 'Telugu audio']);
  assert.equal(sent.headers['x-goog-api-key'], 'test-key');
  assert.match(sent.url, /gemini-2\.5-flash/);
  assert.match(JSON.stringify(sent.body), /తెలుగు voice note/);
  // The model is told to add related everyday words, but never shown the person's files.
  assert.match(JSON.stringify(sent.body), /related phrases/i);
  assert.doesNotMatch(JSON.stringify(sent.body), /"files"|"folders"|"metadata"|sha256/i);
});

test('AI deep expansion asks for the words a file would realistically be named with', async () => {
  let sent;
  await expandSearchQuery('god photos', {
    apiKey: 'test-key',
    fetcher: async (url, options) => {
      sent = JSON.parse(options.body);
      return { ok: true, json: async () => ({ candidates: [{ content: { parts: [{ text: '{"queries":["god photos","krishna temple","puja darshan"]}' }] } }] }) };
    },
  });
  assert.match(sent.system_instruction.parts[0].text, /god photos/);
  assert.match(sent.system_instruction.parts[0].text, /krishna temple/);
  assert.equal(sent.generationConfig.maxOutputTokens, 200);
});

test('AI fallback is optional and fails open', async () => {
  assert.deepEqual(await expandSearchQuery('bonjour', { apiKey: '' }), []);
  assert.deepEqual(await expandSearchQuery('bonjour', { apiKey: 'test', fetcher: async () => ({ ok: false }) }), []);
  assert.deepEqual(await expandSearchQuery('bonjour', { apiKey: 'test', fetcher: async () => { throw new Error('offline'); } }), []);
});
