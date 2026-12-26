import { createHash } from 'node:crypto';
import express, { Router } from 'express';
import { ObjectId } from 'mongodb';
import { isDuplicateKey, toId } from './db.js';
import { ApiError, badRequest, notFound } from './errors.js';
import { kindOf } from './kinds.js';
import { invalidateSearch } from './search.js';
import { invalidateFolderStats } from './folders.js';
import { presentFile, readFileName, readFolderId, readNote } from './store.js';

/**
 * Files travel in 4 MB pieces because Vercel rejects request bodies over 4.5 MB.
 * Each piece is stored as one GridFS chunk, exactly as the phone sent it.
 */
export const CHUNK_SIZE = 4 * 1024 * 1024;
const MAX_THUMB_BYTES = 400 * 1024;
const ABANDONED_AFTER_MS = 7 * 24 * 60 * 60 * 1000;

const chunkCount = (size) => Math.ceil(size / CHUNK_SIZE);
const positiveInt = (value) => (Number.isSafeInteger(value) && value > 0 ? value : null);

export const uploadRoutes = Router();

/** Starts an upload, or picks up an unfinished one for the same file and folder. */
uploadRoutes.post('/uploads', async (req, res) => {
  const { db, user, body } = req;
  const name = readFileName(body?.name);
  const mime = /^[\w.+-]+\/[\w.+-]+$/.test(body?.mime) ? body.mime.toLowerCase() : 'application/octet-stream';
  const size = body?.size;
  const sha256 = String(body?.sha256 ?? '').toLowerCase();
  if (!Number.isSafeInteger(size) || size < 0) throw badRequest('size must be the file size in bytes');
  if (!/^[0-9a-f]{64}$/.test(sha256)) throw badRequest('sha256 must be the SHA-256 of the file');
  const folderId = await readFolderId(req, body.folderId);

  const saved = await db.files.findOne({
    'metadata.userId': user._id, 'metadata.sha256': sha256, 'metadata.folderId': folderId, length: size,
  });
  if (saved) return res.json({ status: 'already_saved', file: presentFile(saved) });

  await removeAbandonedUploads(db, user._id);

  const unfinished = await db.uploads.findOneAndUpdate(
    { userId: user._id, sha256, size, folderId },
    { $set: { name, note: readNote(body.note), updatedAt: new Date() } },
  );
  if (unfinished) {
    const pieces = await db.chunks.find({ files_id: unfinished._id }, { projection: { _id: 0, n: 1 } }).toArray();
    return res.json({ status: 'resumed', id: unfinished._id, chunkSize: CHUNK_SIZE, received: pieces.map((p) => p.n) });
  }

  const takenAt = body.takenAt ? new Date(body.takenAt) : null;
  const upload = {
    _id: new ObjectId(),
    userId: user._id,
    folderId,
    name,
    mime,
    size,
    sha256,
    note: readNote(body.note),
    takenAt: takenAt && !Number.isNaN(takenAt.getTime()) ? takenAt : null,
    width: positiveInt(body.width),
    height: positiveInt(body.height),
    durationMs: positiveInt(body.durationMs),
    hasThumb: false,
    updatedAt: new Date(),
  };

  if (body.thumb) {
    const data = Buffer.from(String(body.thumb), 'base64');
    if (data.length > 0 && data.length <= MAX_THUMB_BYTES) {
      await db.thumbs.insertOne({ _id: upload._id, userId: user._id, data });
      upload.hasThumb = true;
    }
  }
  await db.uploads.insertOne(upload);
  res.status(201).json({ status: 'started', id: upload._id, chunkSize: CHUNK_SIZE, received: [] });
});

/** Receives one piece. Safe to repeat, so the phone can retry after a dropped connection. */
uploadRoutes.put(
  '/uploads/:id/chunks/:n',
  express.raw({ type: () => true, limit: CHUNK_SIZE }),
  async (req, res) => {
    const { db, user } = req;
    const _id = toId(req.params.id, 'upload');
    const upload = await db.uploads.findOne({ _id, userId: user._id }, { projection: { size: 1 } });
    if (!upload) throw notFound('This upload is no longer open. Start it again.');

    const n = Number(req.params.n);
    if (!Number.isInteger(n) || n < 0 || n >= chunkCount(upload.size)) throw badRequest('Unexpected piece number');

    const data = Buffer.isBuffer(req.body) ? req.body : Buffer.alloc(0);
    const expected = Math.min(CHUNK_SIZE, upload.size - n * CHUNK_SIZE);
    if (data.length !== expected) throw badRequest(`Piece ${n} should be ${expected} bytes but ${data.length} arrived`);
    if (createHash('sha256').update(data).digest('hex') !== req.get('x-chunk-sha256')?.toLowerCase()) {
      throw new ApiError(422, 'chunk_damaged', 'This piece was damaged on the way. Send it again.');
    }

    await db.chunks
      .replaceOne({ files_id: _id, n }, { files_id: _id, n, data }, { upsert: true })
      .catch((err) => { if (!isDuplicateKey(err)) throw err; }); // The same piece arrived twice at once.
    await db.uploads.updateOne({ _id }, { $set: { updatedAt: new Date() } });
    res.status(204).end();
  },
);

/** Checks that every piece arrived, then makes the file visible. Safe to repeat. */
uploadRoutes.post('/uploads/:id/complete', async (req, res) => {
  const { db, user } = req;
  const _id = toId(req.params.id, 'upload');
  const upload = await db.uploads.findOne({ _id, userId: user._id });
  if (!upload) {
    const done = await db.files.findOne({ _id, 'metadata.userId': user._id });
    if (!done) throw notFound('This upload is no longer open. Start it again.');
    return res.json({ file: presentFile(done) });
  }

  const received = await db.chunks.countDocuments({ files_id: _id });
  const expected = chunkCount(upload.size);
  if (received !== expected) {
    throw new ApiError(409, 'incomplete', `Only ${received} of ${expected} pieces arrived.`);
  }

  const { name, mime, size, sha256, note, takenAt, width, height, durationMs, hasThumb } = upload;
  // If the folder was deleted while the file was uploading, keep the file outside any folder.
  const folder = upload.folderId && await db.folders.findOne({ _id: upload.folderId }, { projection: { _id: 1 } });
  const folderId = folder?._id ?? null;
  const file = {
    _id,
    length: size,
    chunkSize: CHUNK_SIZE,
    uploadDate: new Date(),
    filename: name,
    metadata: { userId: user._id, folderId, kind: kindOf(mime, name), mime, sha256, note, takenAt, width, height, durationMs, hasThumb },
  };
  await db.files.insertOne(file).catch((err) => { if (!isDuplicateKey(err)) throw err; });
  await db.uploads.deleteOne({ _id });
  invalidateSearch(user._id);
  invalidateFolderStats(user._id);
  res.status(201).json({ file: presentFile(file) });
});

uploadRoutes.delete('/uploads/:id', async (req, res) => {
  const _id = toId(req.params.id, 'upload');
  const { deletedCount } = await req.db.uploads.deleteOne({ _id, userId: req.user._id });
  if (deletedCount) await removePieces(req.db, [_id]);
  res.status(204).end();
});

async function removeAbandonedUploads(db, userId) {
  const old = await db.uploads
    .find({ userId, updatedAt: { $lt: new Date(Date.now() - ABANDONED_AFTER_MS) } }, { projection: { _id: 1 } })
    .limit(20)
    .toArray();
  if (old.length === 0) return;
  const ids = old.map((upload) => upload._id);
  await db.uploads.deleteMany({ _id: { $in: ids } });
  await removePieces(db, ids);
}

async function removePieces(db, ids) {
  await db.chunks.deleteMany({ files_id: { $in: ids } });
  await db.thumbs.deleteMany({ _id: { $in: ids } });
}
