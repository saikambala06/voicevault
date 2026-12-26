import { Router } from 'express';
import { badRequest } from './errors.js';
import { expandSearchQuery } from './ai-query.js';
import { relatedWords } from './concepts.js';
import { extensionOf } from './kinds.js';
import { presentFile } from './store.js';
import { tokenize, wordScore } from './text.js';
import { understand } from './voice-query.js';

const MAX_FILES_SEARCHED = 20_000;
const MAX_RESULTS = 200;

export const searchRoutes = Router();

/** ?q= may repeat: the phone sends every way the recogniser thinks it heard the sentence, best first. */
searchRoutes.get('/search', async (req, res) => {
  const { db, user } = req;
  const heard = [req.query.q ?? []].flat().map((text) => String(text).trim().slice(0, 200)).filter(Boolean).slice(0, 5);
  if (heard.length === 0) throw badRequest('Say or type something to search for.');
  const tz = parseInt(req.query.tz, 10);
  const tzMinutes = Math.abs(tz) <= 14 * 60 ? tz : 0;

  const folderQuery = db.folders.find({ userId: user._id }).project({ _id: 1, parentId: 1, name: 1 }).toArray();
  const [folders, index] = await Promise.all([folderQuery, readSearchIndex(db, user._id, folderQuery)]);
  const local = search({ heard, folders, files: [], preparedIndex: index, tzMinutes });
  let result = local;
  let aiAssisted = false;

  // Cloud AI is a fallback, not a dependency. It sees only the phrase and returns faithful
  // translations; matching itself stays local against the user's own file index.
  if (process.env.GEMINI_API_KEY && (local.files.length === 0 || local.loosened)) {
    const expansions = await expandSearchQuery(heard[0]);
    if (expansions.length) {
      const expanded = search({ heard: [...heard.slice(0, 3), ...expansions].slice(0, 5), folders, files: [], preparedIndex: index, tzMinutes });
      if (expanded.files.length > local.files.length || (local.loosened && !expanded.loosened)) {
        result = expanded;
        aiAssisted = true;
      }
    }
  }

  res.json({
    ...result,
    aiAssisted,
    related: result.related.slice(0, 8),
    folders: result.folders.map((folder) => folder._id),
    files: result.files.slice(0, MAX_RESULTS).map(presentFile),
  });
});

// Keep only a small per-process search cache. It avoids re-reading and re-tokenizing the same
// user's library on successive queries, while edits and new uploads become visible quickly.
const CACHE_TTL_MS = 3_000;
const CACHE_USERS = 32;
const searchCache = new Map();

/** Called by write routes in this function instance; the TTL also covers other serverless instances. */
export function invalidateSearch(userId) {
  searchCache.delete(String(userId));
}

async function readSearchIndex(db, userId, folderQuery) {
  const key = String(userId);
  const hit = searchCache.get(key);
  if (hit && hit.expiresAt > Date.now()) {
    searchCache.delete(key);
    searchCache.set(key, hit);
    return hit.index;
  }
  const [folders, files] = await Promise.all([
    folderQuery,
    db.files.find({ 'metadata.userId': userId })
      .project({ _id: 1, filename: 1, length: 1, uploadDate: 1, 'metadata.folderId': 1, 'metadata.kind': 1, 'metadata.mime': 1, 'metadata.sha256': 1, 'metadata.note': 1, 'metadata.takenAt': 1, 'metadata.width': 1, 'metadata.height': 1, 'metadata.durationMs': 1, 'metadata.hasThumb': 1 })
      .sort({ uploadDate: -1 }).limit(MAX_FILES_SEARCHED).toArray(),
  ]);
  const index = buildIndex(files, folders);
  searchCache.delete(key);
  searchCache.set(key, { index, expiresAt: Date.now() + CACHE_TTL_MS });
  while (searchCache.size > CACHE_USERS) searchCache.delete(searchCache.keys().next().value);
  return index;
}

export function search({ heard, folders, files, preparedIndex = null, now = new Date(), tzMinutes = 0 }) {
  const index = preparedIndex ?? buildIndex(files, folders);
  const queries = heard.map((text) => understand(text, { now, tzMinutes }));

  // Look for an exact answer first, then give up one condition at a time.
  for (const dropped of [null, 'date', 'type', 'words']) {
    let best = null;
    for (const query of queries) {
      const tried = run(index, query, dropped);
      if (tried.hits.length > 0 && (!best || tried.hits[0].score > best.hits[0].score + 0.05)) best = { query, hits: tried.hits, related: tried.related };
    }
    if (best) return answer(best.query, best.hits.map((hit) => hit.file), dropped, folders, best.related);
  }
  return answer(queries[0], [], null, folders, []);
}


function buildIndex(files, folders) {
  const folderNames = namesWithParents(folders);
  return files.map((file) => ({
    file,
    kind: file.metadata.kind,
    extension: extensionOf(file.filename),
    dates: [file.metadata.takenAt, file.uploadDate].filter(Boolean),
    fields: [
      { weight: 1, ...field(file.filename.replace(/\.[a-z0-9]{1,8}$/i, '')) },
      { weight: 1, ...field(file.metadata.note ?? '') },
      { weight: 0.9, ...field(folderNames.get(String(file.metadata.folderId)) ?? '') },
      { weight: 0.8, ...field(extensionOf(file.filename)) },
    ],
  }));
}

/** Deep search: how much a synonym of the spoken word is worth, compared to the word itself. */
const RELATED_WEIGHT = 0.62;

function run(index, query, dropped) {
  const { date, types, words } = query;
  if (dropped === 'date' && !(date && words.length)) return { hits: [], related: [] };
  if (dropped === 'type' && !(types.length && words.length)) return { hits: [], related: [] };
  if (dropped === 'words' && words.length < 2) return { hits: [], related: [] };
  const synonyms = words.map((word) => relatedWords(word));

  const hits = [];
  for (const entry of index) {
    if (dropped !== 'type' && types.length && !types.some((type) => isType(entry, type))) continue;
    if (dropped !== 'date' && date && !isFrom(entry, date)) continue;
    let usedRelated = null;
    const scores = words.map((_, i) => {
      let best = bestScore(entry, words, i);
      for (const synonym of synonyms[i]) {
        const deep = synonymScore(entry, synonym) * RELATED_WEIGHT;
        if (deep > best) { best = deep; (usedRelated ??= []).push(synonym); }
      }
      return best;
    });
    const matched = scores.filter((score) => score > 0).length;
    if (dropped === 'words' ? matched === 0 : matched < words.length) continue;
    hits.push({ file: entry.file, score: words.length ? scores.reduce((sum, score) => sum + score, 0) / words.length : 1, related: usedRelated ?? [] });
  }
  hits.sort((a, b) => b.score - a.score); // Stable, so equal scores stay newest first.
  // Sound-alike matches only help when nothing matches properly; deep concept matches stay.
  const shown = hits.length && hits[0].score >= 0.85 ? hits.filter((hit) => hit.score >= RELATED_WEIGHT - 0.01) : hits;
  const relatedUsed = new Set();
  for (const hit of shown) for (const synonym of hit.related) relatedUsed.add(synonym);
  return { hits: shown, related: [...relatedUsed].slice(0, 8) };
}

const isType = (entry, type) => (type.kind ? entry.kind === type.kind : type.extensions.includes(entry.extension));

/** Taken or saved in that period, or carrying the date in its name ("Invoice 2024", "March bill"). */
function isFrom(entry, date) {
  if (entry.dates.some((when) => when >= date.from && when < date.to)) return true;
  return date.words.length > 0 && date.words.every((word) => /\d{4}|\p{L}{3,}/u.test(word)
    && entry.fields.slice(0, 2).some(({ tokens }) => tokens.includes(word)));
}

function bestScore(entry, words, i) {
  const word = words[i];
  let best = 0;
  for (const { weight, tokens, joined } of entry.fields) {
    for (const token of tokens) best = Math.max(best, wordScore(word, token) * weight);
    // "whats app" for "WhatsApp", and "whatsapp" for "Whats App".
    if (word.length >= 4 && joined.includes(word)) best = Math.max(best, 0.75 * weight);
    for (const pair of [words[i - 1] && words[i - 1] + word, words[i + 1] && word + words[i + 1]]) {
      if (pair?.length >= 4 && tokens.some((token) => token.startsWith(pair))) best = Math.max(best, 0.9 * weight);
    }
  }
  return best;
}

/** How well a concept synonym fits this file's name, note or folder. Short synonyms must match exactly, so "ram" never drags in "ramesh". */
function synonymScore(entry, synonym) {
  let best = 0;
  for (const { weight, tokens, joined } of entry.fields) {
    for (const token of tokens) {
      const score = wordScore(synonym, token);
      if (score > 0 && (synonym.length >= 5 || score === 1)) best = Math.max(best, score * weight);
    }
    if (synonym.length >= 4 && joined.includes(synonym)) best = Math.max(best, 0.75 * weight);
  }
  return best;
}

function field(text) {
  const tokens = tokenize(text);
  return { tokens: [...new Set(tokens)], joined: tokens.join('') };
}

/** Files in "Goa" inside "Trips" can be found by saying either name. */
function namesWithParents(folders) {
  const byId = new Map(folders.map((folder) => [String(folder._id), folder]));
  return new Map(folders.map((folder) => {
    const names = [];
    for (let at = folder; at && names.length < 20; at = byId.get(String(at.parentId))) names.unshift(at.name);
    return [String(folder._id), names.join(' ')];
  }));
}

function answer(query, files, dropped, folders, related = []) {
  const { date, types, words } = query;
  const typeNames = types.map((type) => type.label).join(' and ');
  const understood = [...types.map((type) => type.label), date?.label, words.length && `“${words.join(' ')}”`].filter(Boolean);

  let note = null;
  if (dropped === 'date') note = `Nothing from ${date.label.toLowerCase()}, so these are from any date.`;
  if (dropped === 'type') note = `No ${typeNames.toLowerCase()} matched, so these are other files.`;
  if (dropped === 'words') note = 'No exact match. These are the closest files.';
  if (related.length) {
    const deep = `Deep search also matched ${related.slice(0, 6).join(', ')}.`;
    note = note ? `${note} ${deep}` : deep;
  }

  const spokenNames = words.length ? words : query.folderWords;
  const matchingFolders = folders.filter((folder) => {
    const tokens = tokenize(folder.name);
    return tokens.length > 0 && tokens.every((token) => spokenNames.some((word) => wordScore(word, token) >= 0.75));
  });
  return { understood, note, loosened: dropped !== null, related, folders: matchingFolders, files };
}
