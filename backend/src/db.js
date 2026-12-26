import { MongoClient, ObjectId } from 'mongodb';
import { attachDatabasePool } from '@vercel/functions';
import { ApiError, badRequest } from './errors.js';

let connection; // Reused by every request that lands on the same function instance.

export function getDb() {
  connection ??= connect().catch((err) => {
    connection = undefined; // Let the next request try again.
    throw err;
  });
  return connection;
}

async function connect() {
  const uri = process.env.MONGODB_URI;
  if (!uri) {
    throw new ApiError(503, 'db_not_configured', 'MONGODB_URI is not set. Add it in Vercel > Settings > Environment Variables, then redeploy.');
  }

  const client = new MongoClient(uri, {
    appName: 'voicevault',
    maxPoolSize: 10,
    maxIdleTimeMS: 30_000,
    serverSelectionTimeoutMS: 8_000,
    promoteBuffers: true,
  });
  // The pool hooks only do work inside Vercel; outside it the library's own isVercelFunction()
  // check makes them a no-op, and the listener has hung local test databases. Keep them on Vercel.
  if (process.env.VERCEL_URL && process.env.VERCEL_REGION) attachDatabasePool(client); // Lets Vercel close idle connections before it suspends the function.

  try {
    await client.connect();
    const named = client.options.dbName;
    const db = client.db(process.env.MONGODB_DB || (named && named !== 'test' ? named : 'voicevault'));
    const collections = {
      client,
      users: db.collection('users'),
      folders: db.collection('folders'),
      uploads: db.collection('uploads'), // Unfinished uploads. Finished ones move to fs.files.
      files: db.collection('fs.files'), // Standard GridFS layout, so any MongoDB tool can read the files.
      chunks: db.collection('fs.chunks'),
      thumbs: db.collection('thumbs'),
      config: db.collection('config'),
      attempts: db.collection('loginAttempts'),
    };
    await createIndexes(collections);
    return collections;
  } catch (err) {
    await client.close().catch(() => {});
    throw err;
  }
}

async function createIndexes({ users, folders, uploads, files, chunks, attempts }) {
  await Promise.all([
    users.createIndex({ email: 1 }, { unique: true }),
    folders.createIndex({ userId: 1, parentId: 1, nameKey: 1 }, { unique: true }),
    uploads.createIndex({ userId: 1, sha256: 1 }),
    files.createIndex({ 'metadata.userId': 1, 'metadata.folderId': 1, uploadDate: -1 }),
    files.createIndex({ 'metadata.userId': 1, 'metadata.sha256': 1 }),
    chunks.createIndex({ files_id: 1, n: 1 }, { unique: true }),
    attempts.createIndex({ at: 1 }, { expireAfterSeconds: 15 * 60 }),
  ]);
}

export async function closeDb() {
  const open = connection;
  connection = undefined;
  await (await open?.catch(() => null))?.client.close();
}

export function toId(value, what = 'id') {
  if (typeof value !== 'string' || !/^[0-9a-f]{24}$/i.test(value)) throw badRequest(`Invalid ${what}`);
  return new ObjectId(value);
}

export const isDuplicateKey = (err) => err?.code === 11000;
