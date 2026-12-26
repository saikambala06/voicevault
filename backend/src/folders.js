import { Router } from 'express';
import { isDuplicateKey, toId } from './db.js';
import { ApiError, badRequest, notFound } from './errors.js';
import { deleteFiles, readFolderId, readFolderName } from './store.js';
import { invalidateSearch } from './search.js';

const statsCache = new Map();
const STATS_TTL_MS = 2_000;

export function invalidateFolderStats(userId) {
  statsCache.delete(String(userId));
}

async function folderStats(db, userId) {
  const key = String(userId);
  const current = statsCache.get(key);
  if (current && current.expiresAt > Date.now()) return current.rows;
  const rows = await db.files.aggregate([
    { $match: { 'metadata.userId': userId } },
    { $group: { _id: '$metadata.folderId', count: { $sum: 1 }, bytes: { $sum: '$length' } } },
  ]).toArray();
  statsCache.delete(key);
  statsCache.set(key, { rows, expiresAt: Date.now() + STATS_TTL_MS });
  while (statsCache.size > 32) statsCache.delete(statsCache.keys().next().value);
  return rows;
}

const alreadyExists = (name) => new ApiError(409, 'folder_exists', `There is already a folder called "${name}" here.`);

const present = (folder, stats) => ({
  id: folder._id,
  name: folder.name,
  parentId: folder.parentId,
  fileCount: stats?.count ?? 0,
  bytes: stats?.bytes ?? 0,
});

export const folderRoutes = Router();

folderRoutes.get('/folders', async (req, res) => {
  const { db, user } = req;
  const [folders, stats] = await Promise.all([
    db.folders.find({ userId: user._id }).sort({ nameKey: 1 }).toArray(),
    folderStats(db, user._id),
  ]);
  const byFolder = new Map(stats.map((row) => [String(row._id), row]));
  res.json({ folders: folders.map((folder) => present(folder, byFolder.get(String(folder._id)))) });
});

folderRoutes.post('/folders', async (req, res) => {
  const name = readFolderName(req.body?.name);
  const parentId = await readFolderId(req, req.body?.parentId);
  const folder = { userId: req.user._id, parentId, name, nameKey: name.toLowerCase(), createdAt: new Date() };
  try {
    await req.db.folders.insertOne(folder);
    invalidateSearch(req.user._id);
  } catch (err) {
    if (isDuplicateKey(err)) throw alreadyExists(name);
    throw err;
  }
  res.status(201).json({ folder: present(folder) });
});

folderRoutes.patch('/folders/:id', async (req, res) => {
  const { db, user } = req;
  const _id = toId(req.params.id, 'folder');
  const changes = {};

  if (req.body?.name !== undefined) {
    changes.name = readFolderName(req.body.name);
    changes.nameKey = changes.name.toLowerCase();
  }
  if (req.body?.parentId !== undefined) {
    changes.parentId = await readFolderId(req, req.body.parentId);
    const inside = await withDescendants(db, user._id, _id);
    if (changes.parentId && inside.some((id) => id.equals(changes.parentId))) {
      throw badRequest('A folder cannot be moved inside itself.');
    }
  }
  if (Object.keys(changes).length === 0) throw badRequest('Nothing to change.');

  try {
    const folder = await db.folders.findOneAndUpdate({ _id, userId: user._id }, { $set: changes }, { returnDocument: 'after' });
    if (!folder) throw notFound('That folder no longer exists.');
    invalidateSearch(user._id);
    res.json({ folder: present(folder) });
  } catch (err) {
    if (isDuplicateKey(err)) throw alreadyExists(changes.name ?? 'that name');
    throw err;
  }
});

/** Deletes the folder, every folder inside it, and all of their files. */
folderRoutes.delete('/folders/:id', async (req, res) => {
  const { db, user } = req;
  const _id = toId(req.params.id, 'folder');
  if (!(await db.folders.findOne({ _id, userId: user._id }))) throw notFound('That folder no longer exists.');

  const folderIds = await withDescendants(db, user._id, _id);
  const files = await db.files
    .find({ 'metadata.userId': user._id, 'metadata.folderId': { $in: folderIds } }, { projection: { _id: 1 } })
    .toArray();

  await deleteFiles(db, files.map((file) => file._id));
  await db.folders.deleteMany({ _id: { $in: folderIds }, userId: user._id });
  invalidateSearch(user._id);
  invalidateFolderStats(user._id);
  res.json({ deletedFolders: folderIds.length, deletedFiles: files.length });
});

async function withDescendants(db, userId, rootId) {
  const all = await db.folders.find({ userId }, { projection: { parentId: 1 } }).toArray();
  const found = [rootId];
  for (let i = 0; i < found.length; i++) {
    for (const folder of all) if (folder.parentId?.equals(found[i])) found.push(folder._id);
  }
  return found;
}
