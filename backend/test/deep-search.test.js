// The deep layer of search: asking for a meaning ("god photos") finds the files whose
// names, notes or folders carry that meaning ("krishna", "temple", "pelli", Telugu or
// Hindi included), while a real name match still comes first.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { relatedWords } from '../src/concepts.js';
import { search } from '../src/search.js';

const IST = 330;
const now = new Date('2026-12-22T04:30:00Z');

const folders = [
  { _id: 'god', name: 'Tirupati yatra', parentId: null },
  { _id: 'family', name: 'Family', parentId: null },
];
const make = (filename, kind, folderId, note = '') => ({
  _id: filename, filename, length: 1, uploadDate: new Date('2026-12-01T06:00:00Z'),
  metadata: { kind, folderId, note, takenAt: null },
});
const files = [
  make('god.png', 'image', null),
  make('krishna.jpg', 'image', null),
  make('IMG_temple_darshan.jpg', 'image', 'god'),
  make('note.txt', 'document', null, 'sunday pooja and prasad at home'),
  make('Ravi pelli.mp4', 'video', 'family'),
  make('beach.jpg', 'image', null, 'goa sunset with Ravi'),
  make('Invoice 2024.pdf', 'document', null),
];
const find = (heard) => {
  const { files: found, note, understood } = search({ heard: [heard], folders, files, now, tzMinutes: IST });
  return { names: found.map((file) => file.filename), note, understood };
};

test('a spoken word connects to every word in its concept group', () => {
  const god = relatedWords('god');
  for (const word of ['krishna', 'temple', 'puja', 'pooja', 'tirupati', 'bhakti', 'देवता', 'దేవుడు']) {
    assert.ok(god.includes(word.toLowerCase()) || god.includes(word), `god should connect to ${word}`);
  }
  assert.ok(!god.includes('beach'), 'unrelated words stay out');
  assert.ok(relatedWords('krishna').includes('god'), 'the connection works in both directions');
});

test('god photos finds god-related pictures the person saved, not just files named god', () => {
  const result = find('god photos');
  assert.deepEqual(result.names, ['god.png', 'krishna.jpg', 'IMG_temple_darshan.jpg']);
  assert.match(result.note, /Deep search also matched (krishna|temple)/);
  // A file that is really called "god" still comes first.
  assert.equal(result.names[0], 'god.png');
});

test('deep matches respect the file type that was asked for', () => {
  const photos = find('god photos');
  assert.ok(!photos.names.includes('Ravi pelli.mp4'), 'a video is not a photo');
  assert.ok(!photos.names.includes('note.txt'), 'a text file is not a photo');
  const documents = find('god documents');
  assert.deepEqual(documents.names, ['note.txt']); // "pooja and prasad" is written inside a note.
});

test('deep search reads Hindi and Telugu too', () => {
  assert.ok(find('దేవుడు ఫోటోలు').names.includes('krishna.jpg'), 'Telugu for god photos');
  assert.ok(find('देवी के फोटो दिखाओ').names.includes('krishna.jpg'), 'Hindi for goddess photos');
  assert.ok(find('wedding videos').names.includes('Ravi pelli.mp4'), 'pelli means wedding');
  assert.ok(find('పెళ్లి వీడియో').names.includes('Ravi pelli.mp4'), 'Telugu for wedding video');
});

test('deep matches rank below a direct name match and never add unrelated files', () => {
  const result = find('invoice documents');
  assert.deepEqual(result.names, ['Invoice 2024.pdf']);
  assert.equal(find('beach photos').names[0], 'beach.jpg');
  assert.equal(find('xyzzy photos').names.length, 0);
  // "ram" must not drag in "Ravi" or "ramesh": short synonyms only match exactly.
  const ram = find('ram photos');
  assert.ok(!ram.names.includes('beach.jpg'));
  assert.ok(!ram.names.includes('Ravi pelli.mp4'));
});
