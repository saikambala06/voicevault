import assert from 'node:assert/strict';
import { test } from 'node:test';
import { search } from '../src/search.js';
import { soundKey, tokenize, toLatin, wordScore } from '../src/text.js';
import { understand } from '../src/voice-query.js';

const IST = 330;
// Tuesday 22 December 2026, 10:00 in India.
const now = new Date('2026-12-22T04:30:00Z');
const parse = (text) => understand(text, { now, tzMinutes: IST });
const summary = (text) => {
  const { types, date, words } = parse(text);
  return [types.map((type) => type.label).join('+') || '-', date?.label ?? '-', words.join(' ') || '-'].join(' | ');
};
const inIndia = (date) => new Date(date.getTime() + IST * 60_000).toISOString().slice(0, 16);

test('understands plain English requests', () => {
  const cases = {
    'Show me photos from last week': 'Photos | Last week | -',
    'find videos of the wedding from last month': 'Videos | Last month | wedding',
    'aadhaar card': '- | - | aadhaar card',
    'open my electricity bill pdf': 'PDFs | - | electricity bill',
    'photos and videos from Goa': 'Photos+Videos | - | goa',
    "pictures of my son's birthday": 'Photos | - | sons birthday',
    'word documents from 2024': 'Word documents | 2024 | -',
    'excel sheet for salary': 'Spreadsheets | - | salary',
    'power point presentation college': 'Presentations | - | college',
    'songs': 'Audio | - | -',
    'all my files': '- | - | -',
    'files from yesterday': '- | Yesterday | -',
    'photos taken in March': 'Photos | March 2026 | -',
    'photos from march last year': 'Photos | March 2025 | -',
    'videos from 5th December': 'Videos | 5 December 2026 | -',
    'videos from December 25': 'Videos | 25 December 2025 | -',
    'last 3 days photos': 'Photos | Last 3 days | -',
    'documents from two weeks ago': 'Documents | 2 weeks ago | -',
    'last couple of weeks videos': 'Videos | Last 2 weeks | -',
    'photos from may': 'Photos | May 2026 | -',
    'may I see the passport': '- | - | may passport',
    'image 2034': 'Photos | - | 2034',
  };
  for (const [spoken, expected] of Object.entries(cases)) assert.equal(summary(spoken), expected, spoken);
});

test('understands Telugu and Hindi requests', () => {
  const cases = {
    'నిన్న తీసిన ఫోటోలు చూపించు': 'Photos | Yesterday | -',
    'గత నెల వీడియోలు': 'Videos | Last month | -',
    'ఈ రోజు ఫోటోలు': 'Photos | Today | -',
    'पिछले हफ्ते की फोटो दिखाओ': 'Photos | Last week | -',
    'आज के वीडियो': 'Videos | Today | -',
    'मेरे दस्तावेज़ खोजो': 'Documents | - | -',
  };
  for (const [spoken, expected] of Object.entries(cases)) assert.equal(summary(spoken), expected, spoken);
});

test('date ranges follow the phone clock, not UTC', () => {
  const range = (text) => { const { from, to } = parse(text).date; return [inIndia(from), inIndia(to)]; };
  assert.deepEqual(range('today'), ['2026-12-22T00:00', '2026-12-23T00:00']);
  assert.deepEqual(range('yesterday'), ['2026-12-21T00:00', '2026-12-22T00:00']);
  assert.deepEqual(range('last week'), ['2026-12-14T00:00', '2026-12-21T00:00']);
  assert.deepEqual(range('last month'), ['2026-11-01T00:00', '2026-12-01T00:00']);
  assert.deepEqual(range('last 3 months'), ['2026-09-01T00:00', '2026-12-23T00:00']);
  assert.deepEqual(range('2024'), ['2024-01-01T00:00', '2025-01-01T00:00']);
  // 1 a.m. in India is still the previous day in UTC.
  const early = understand('today', { now: new Date('2026-12-21T19:30:00Z'), tzMinutes: IST }).date;
  assert.equal(inIndia(early.from), '2026-12-22T00:00');
});

test('splits file names the way people say them', () => {
  assert.deepEqual(tokenize('IMG_2034-goaTrip'), ['img', '2034', 'goa', 'trip']);
  assert.deepEqual(tokenize("Mom's Birthday(1)"), ['moms', 'birthday', '1']);
  assert.deepEqual(tokenize('రవి_పెళ్లి'), ['రవి', 'పెళ్లి']);
});

test('reads Indian scripts and spelling variants by sound', () => {
  assert.equal(toLatin('రవి పెళ్లి'), 'ravi pelli');
  assert.equal(toLatin('राम'), 'raam');
  assert.equal(soundKey('aadhaar'), soundKey('adhar'));
  assert.equal(soundKey('Lakshmi'.toLowerCase()), soundKey('laxmi'));
  assert.equal(soundKey('లక్ష్మి'), soundKey('laxmi'));
  assert.equal(soundKey('reddy'), soundKey('reddi'));
  assert.ok(wordScore('రవి', 'ravi') >= 0.75);
  assert.ok(wordScore('kurnul', 'kurnool') >= 0.75);
  assert.equal(wordScore('cat', 'chat'), 0);
  assert.equal(wordScore('2024', '2025'), 0);
});

const folders = [
  { _id: 'photos', name: 'Photos', parentId: null },
  { _id: 'family', name: 'Family', parentId: null },
  { _id: 'goa', name: 'Goa', parentId: 'family' },
];
const make = (filename, kind, folderId, day, note = '') => ({
  _id: filename, filename, length: 1, uploadDate: new Date(`${day}T06:00:00Z`),
  metadata: { kind, folderId, note, takenAt: null },
});
const files = [
  make('IMG_20261215_101010.jpg', 'image', 'goa', '2026-12-15', 'beach sunset with Ravi'),
  make('Aadhaar_Card.pdf', 'document', null, '2026-02-10'),
  make('Ravi pelli.mp4', 'video', 'family', '2026-11-20'),
  make('Invoice 2024.pdf', 'document', null, '2026-06-01'),
  make('WhatsApp chat backup.txt', 'document', null, '2026-06-02'),
  make('IMG_20261221_090000.jpg', 'image', 'photos', '2026-12-21'),
].sort((a, b) => b.uploadDate - a.uploadDate);
const find = (...heard) => {
  const { files: found, note, folders: matched } = search({ heard, folders, files, now, tzMinutes: IST });
  return { names: found.map((file) => file.filename), note, folders: matched.map((folder) => folder.name) };
};

test('finds files by name, note, folder, type and date', () => {
  assert.deepEqual(find('adhar card').names, ['Aadhaar_Card.pdf']);
  assert.deepEqual(find('sunset photo').names, ['IMG_20261215_101010.jpg']);
  assert.deepEqual(find('photos from last week').names, ['IMG_20261215_101010.jpg']);
  assert.deepEqual(find('yesterday photos').names, ['IMG_20261221_090000.jpg']);
  assert.deepEqual(find('whats app chat').names, ['WhatsApp chat backup.txt']);
  assert.deepEqual(find('invoice 2024').names, ['Invoice 2024.pdf']);
  assert.deepEqual(find('రవి పెళ్లి వీడియో').names, ['Ravi pelli.mp4']);
  assert.deepEqual(find('all files').names.length, files.length);
});

test('finds folders, including files in the folders inside them', () => {
  assert.deepEqual(find('open family folder').folders, ['Family']);
  assert.deepEqual(find('family photos').names, ['IMG_20261215_101010.jpg']);
  assert.deepEqual(find('photos from goa').folders, ['Goa']);
});

test('uses the other ways the recogniser heard the sentence', () => {
  assert.deepEqual(find('hot her card', 'aadhar card').names, ['Aadhaar_Card.pdf']);
});

test('loosens one condition at a time and says so', () => {
  const noDate = find('ravi video from yesterday');
  assert.deepEqual(noDate.names, ['Ravi pelli.mp4']);
  assert.match(noDate.note, /any date/);
  const noType = find('aadhaar photo');
  // Deep search means the paper-word family can also surface: aadhaar connects to invoice.
  assert.deepEqual(noType.names, ['Aadhaar_Card.pdf', 'Invoice 2024.pdf']);
  assert.match(noType.note, /other files/);
  assert.match(noType.note, /Deep search also matched invoice/);
  assert.match(find('aadhaar renewal form').note, /closest/);
  assert.deepEqual(find('zebra').names, []);
  assert.deepEqual(find('videos from yesterday').names, []);
});
