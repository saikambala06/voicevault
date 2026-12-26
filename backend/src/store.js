import { toId } from './db.js';
import { badRequest, notFound } from './errors.js';

export function readFolderName(value) {
  const name = String(value ?? '').normalize('NFC').replace(/\s+/g, ' ').trim();
  if (!name) throw badRequest('Give the folder a name.');
  if (name.length > 100) throw badRequest('That folder name is too long.');
  if (/[\\/:*?"<>|\p{Cc}]/u.test(name) || /^\.+$/.test(name)) throw badRequest('Folder names cannot contain \\ / : * ? " < > |');
  return name;
}

/** null means "not inside a folder". Anything else must be a folder this user owns. */
export async function readFolderId(req, value) {
  if (value === null || value === undefined || value === '') return null;
  const _id = toId(value, 'folder');
  if (!(await req.db.folders.findOne({ _id, userId: req.user._id }, { projection: { _id: 1 } }))) {
    throw notFound('That folder no longer exists.');
  }
  return _id;
}

export function readFileName(value) {
  const name = String(value ?? '').normalize('NFC').replace(/[\\/\p{Cc}]/gu, '_').trim();
  if (!name || /^\.+$/.test(name)) throw badRequest('The file needs a name.');
  if (name.length > 255) throw badRequest('That file name is too long.');
  return name;
}

export function readNote(value) {
  return String(value ?? '').replace(/\s+/g, ' ').trim().slice(0, 500);
}

export function presentFile({ _id, filename, length, uploadDate, metadata }) {
  const { folderId, kind, mime, sha256, note, takenAt, width, height, durationMs, hasThumb } = metadata;
  return {
    id: _id, name: filename, size: length, savedAt: uploadDate,
    folderId, kind, mime, sha256, note, takenAt, width, height, durationMs, hasThumb,
  };
}

export async function deleteFiles(db, ids) {
  if (ids.length === 0) return;
  await db.files.deleteMany({ _id: { $in: ids } });
  await db.chunks.deleteMany({ files_id: { $in: ids } });
  await db.thumbs.deleteMany({ _id: { $in: ids } });
}
