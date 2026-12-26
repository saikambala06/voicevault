import { once } from 'node:events';
import { Router } from 'express';
import { toId } from './db.js';
import { ApiError, badRequest, notFound } from './errors.js';
import { kindOf } from './kinds.js';
import { invalidateSearch } from './search.js';
import { invalidateFolderStats } from './folders.js';
import { deleteFiles, presentFile, readFileName, readFolderId, readNote } from './store.js';

const KINDS = ['image', 'video', 'audio', 'document', 'other'];
const SORTS = {
  newest: { uploadDate: -1, _id: -1 },
  oldest: { uploadDate: 1, _id: 1 },
  name: { filename: 1, _id: 1 },
  largest: { length: -1, _id: -1 },
};

async function findFile(req) {
  const file = await req.db.files.findOne({ _id: toId(req.params.id, 'file'), 'metadata.userId': req.user._id });
  if (!file) throw notFound('That file no longer exists.');
  return file;
}

export const fileRoutes = Router();

fileRoutes.get('/files', async (req, res) => {
  const { folder, kind, sort = 'newest' } = req.query;
  const filter = { 'metadata.userId': req.user._id };
  if (folder !== undefined) filter['metadata.folderId'] = folder === 'none' ? null : toId(folder, 'folder');
  if (kind !== undefined) {
    if (!KINDS.includes(kind)) throw badRequest('Unknown kind');
    filter['metadata.kind'] = kind;
  }
  if (!SORTS[sort]) throw badRequest('Unknown sort');

  const limit = Math.min(Math.max(parseInt(req.query.limit, 10) || 100, 1), 200);
  const skip = Math.max(parseInt(req.query.skip, 10) || 0, 0);
  const cursor = req.db.files.find(filter).sort(SORTS[sort]).skip(skip).limit(limit + 1);
  if (sort === 'name') cursor.collation({ locale: 'en', numericOrdering: true, strength: 2 }); // file2 before file10
  const rows = await cursor.toArray();

  res.json({ files: rows.slice(0, limit).map(presentFile), hasMore: rows.length > limit });
});

fileRoutes.get('/files/:id', async (req, res) => {
  res.json({ file: presentFile(await findFile(req)) });
});

fileRoutes.patch('/files/:id', async (req, res) => {
  const file = await findFile(req);
  const changes = {};
  if (req.body?.name !== undefined) {
    changes.filename = readFileName(req.body.name);
    changes['metadata.kind'] = kindOf(file.metadata.mime, changes.filename);
  }
  if (req.body?.note !== undefined) changes['metadata.note'] = readNote(req.body.note);
  if (req.body?.folderId !== undefined) changes['metadata.folderId'] = await readFolderId(req, req.body.folderId);
  if (Object.keys(changes).length === 0) throw badRequest('Nothing to change.');

  const updated = await req.db.files.findOneAndUpdate({ _id: file._id }, { $set: changes }, { returnDocument: 'after' });
  if (!updated) throw notFound('That file no longer exists.');
  invalidateSearch(req.user._id);
  if (changes['metadata.folderId'] !== undefined) invalidateFolderStats(req.user._id);
  res.json({ file: presentFile(updated) });
});

/** Moves or deletes a selection of files in one request. */
fileRoutes.post('/files/bulk', async (req, res) => {
  const { db, user, body } = req;
  if (!Array.isArray(body?.ids) || body.ids.length === 0 || body.ids.length > 1000) throw badRequest('Choose between 1 and 1000 files.');
  const mine = { _id: { $in: body.ids.map((id) => toId(id, 'file')) }, 'metadata.userId': user._id };

  if (body.action === 'move') {
    const folderId = await readFolderId(req, body.folderId);
    const { matchedCount } = await db.files.updateMany(mine, { $set: { 'metadata.folderId': folderId } });
    invalidateSearch(user._id);
    invalidateFolderStats(user._id);
    return res.json({ count: matchedCount });
  }
  if (body.action === 'delete') {
    const owned = await db.files.find(mine, { projection: { _id: 1 } }).toArray();
    await deleteFiles(db, owned.map((file) => file._id));
    invalidateSearch(user._id);
    invalidateFolderStats(user._id);
    return res.json({ count: owned.length });
  }
  throw badRequest('Unknown action');
});

fileRoutes.delete('/files/:id', async (req, res) => {
  const file = await findFile(req);
  await deleteFiles(req.db, [file._id]);
  invalidateSearch(req.user._id);
  invalidateFolderStats(req.user._id);
  res.status(204).end();
});

fileRoutes.get('/files/:id/thumb', async (req, res) => {
  const thumb = await req.db.thumbs.findOne({ _id: toId(req.params.id, 'file'), userId: req.user._id });
  if (!thumb) throw notFound('No preview for this file.');
  res.set({ 'Content-Type': 'image/jpeg', 'Cache-Control': 'private, max-age=31536000, immutable' }).send(thumb.data);
});

/** The original bytes. Supports Range, which video seeking and resumed downloads rely on. */
fileRoutes.get('/files/:id/content', async (req, res) => {
  const { _id, length, chunkSize, filename, metadata } = await findFile(req);
  res.set({
    'Content-Type': metadata.mime,
    'Content-Disposition': `attachment; filename*=UTF-8''${encodeURIComponent(filename)}`,
    'Accept-Ranges': 'bytes',
    'Cache-Control': 'private, max-age=31536000, immutable',
    ETag: `"${metadata.sha256}"`,
    'X-Content-Type-Options': 'nosniff',
  });

  let start = 0;
  let end = length - 1;
  const range = req.get('range')?.match(/^bytes=(\d*)-(\d*)$/);
  if (range && (range[1] || range[2])) {
    if (range[1]) {
      start = Number(range[1]);
      if (range[2]) end = Math.min(Number(range[2]), length - 1);
    } else {
      start = Math.max(length - Number(range[2]), 0);
    }
    if (start > end || start >= length) {
      res.set('Content-Range', `bytes */${length}`);
      throw new ApiError(416, 'bad_range', 'That part of the file does not exist.');
    }
    res.status(206).set('Content-Range', `bytes ${start}-${end}/${length}`);
  }
  res.set('Content-Length', String(end - start + 1));
  if (length === 0) return res.end();

  let closed = false;
  res.on('close', () => { closed = true; });

  for (let n = Math.floor(start / chunkSize); n <= Math.floor(end / chunkSize) && !closed; n++) {
    const chunk = await req.db.chunks.findOne({ files_id: _id, n });
    if (!chunk) {
      if (!res.headersSent) throw new ApiError(500, 'missing_piece', 'Part of this file is missing from the database.');
      return res.destroy();
    }
    const from = Math.max(start - n * chunkSize, 0);
    const to = Math.min(end - n * chunkSize + 1, chunk.data.length);
    if (!res.write(chunk.data.subarray(from, to)) && !closed) {
      await Promise.race([once(res, 'drain'), once(res, 'close')]);
    }
  }
  res.end();
});
