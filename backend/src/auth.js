import { randomBytes, scrypt, timingSafeEqual } from 'node:crypto';
import { promisify } from 'node:util';
import { Router } from 'express';
import { SignJWT, jwtVerify } from 'jose';
import { ObjectId } from 'mongodb';
import { getDb, isDuplicateKey } from './db.js';
import { ApiError, badRequest } from './errors.js';

const derive = promisify(scrypt);
const COST = { N: 2 ** 15, r: 8, p: 1, maxmem: 64 * 1024 * 1024 };
const MAX_ATTEMPTS = 10;
const STARTER_FOLDERS = ['Photos', 'Videos', 'Documents'];
// Checked when the email is unknown, so both cases take the same time and reveal nothing.
const NO_PASSWORD = { salt: Buffer.alloc(16).toString('base64'), hash: Buffer.alloc(32).toString('base64') };

export async function hashPassword(password) {
  const salt = randomBytes(16);
  const hash = await derive(password, salt, 32, COST);
  return { salt: salt.toString('base64'), hash: hash.toString('base64') };
}

async function passwordMatches(password, stored) {
  const hash = await derive(password, Buffer.from(stored.salt, 'base64'), 32, COST);
  return timingSafeEqual(hash, Buffer.from(stored.hash, 'base64'));
}

async function signingKey(db) {
  db.jwtKey ??= (async () => {
    let secret = process.env.JWT_SECRET;
    if (!secret) {
      const doc = await db.config.findOneAndUpdate(
        { _id: 'jwt' },
        { $setOnInsert: { secret: randomBytes(32).toString('base64url') } },
        { upsert: true, returnDocument: 'after' },
      );
      secret = doc.secret;
    }
    return new TextEncoder().encode(secret);
  })().catch((err) => {
    db.jwtKey = undefined;
    throw err;
  });
  return db.jwtKey;
}

async function issueToken(db, user) {
  return new SignJWT({ v: user.tokenVersion })
    .setProtectedHeader({ alg: 'HS256' })
    .setIssuer('voicevault')
    .setSubject(user._id.toString())
    .setIssuedAt()
    .setExpirationTime('365d')
    .sign(await signingKey(db));
}

/** Express middleware: sets req.db and req.user, or answers 401. */
export async function requireUser(req, _res, next) {
  const db = await getDb();
  const token = req.get('authorization')?.match(/^Bearer (.+)$/)?.[1];
  const signedOut = new ApiError(401, 'signed_out', 'Please sign in again.');
  if (!token) throw signedOut;

  const claims = await jwtVerify(token, await signingKey(db), { issuer: 'voicevault', algorithms: ['HS256'] })
    .then((result) => result.payload)
    .catch(() => { throw signedOut; });

  const user = await db.users.findOne({ _id: new ObjectId(claims.sub) });
  if (!user || user.tokenVersion !== claims.v) throw signedOut;

  req.db = db;
  req.user = user;
  next();
}

function readCredentials(body) {
  const email = String(body?.email ?? '').trim().toLowerCase();
  const password = String(body?.password ?? '');
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 200) throw badRequest('Enter a valid email address.');
  return { email, password };
}

function checkNewPassword(password) {
  if (password.length < 8) throw badRequest('Use a password with at least 8 characters.');
  if (password.length > 200) throw badRequest('That password is too long.');
}

const publicUser = (user) => ({ id: user._id, name: user.name, email: user.email, isOwner: user.role === 'owner' });

/** What the app needs to know before anyone has signed in. */
export async function signupState(db) {
  const [owner, settings] = await Promise.all([
    db.config.findOne({ _id: 'owner' }),
    db.config.findOne({ _id: 'settings' }),
  ]);
  return { hasOwner: Boolean(owner), signupsOpen: !owner || settings?.signupsOpen === true };
}

export const authRoutes = Router();

authRoutes.post('/auth/register', async (req, res) => {
  const db = await getDb();
  const { email, password } = readCredentials(req.body);
  checkNewPassword(password);
  const name = String(req.body?.name ?? '').trim().slice(0, 60) || email.split('@')[0];

  const user = { _id: new ObjectId(), name, email, role: 'member', tokenVersion: 1, createdAt: new Date() };

  // The first account owns the vault. The fixed _id makes sure only one request can win.
  const wonOwnership = await db.config
    .insertOne({ _id: 'owner', userId: user._id })
    .then(() => true)
    .catch((err) => { if (isDuplicateKey(err)) return false; throw err; });

  if (wonOwnership) user.role = 'owner';
  else if (!(await signupState(db)).signupsOpen) {
    throw new ApiError(403, 'signups_closed', 'New accounts are turned off. The vault owner can allow them in Settings.');
  }

  try {
    user.password = await hashPassword(password);
    await db.users.insertOne(user);
  } catch (err) {
    if (wonOwnership) await db.config.deleteOne({ _id: 'owner', userId: user._id });
    if (isDuplicateKey(err)) throw new ApiError(409, 'email_taken', 'An account with this email already exists. Sign in instead.');
    throw err;
  }

  await db.folders.insertMany(STARTER_FOLDERS.map((folder) => ({
    userId: user._id, parentId: null, name: folder, nameKey: folder.toLowerCase(), createdAt: new Date(),
  })));

  res.status(201).json({ token: await issueToken(db, user), user: publicUser(user) });
});

authRoutes.post('/auth/login', async (req, res) => {
  const db = await getDb();
  const { email, password } = readCredentials(req.body);

  if (await db.attempts.countDocuments({ email }) >= MAX_ATTEMPTS) {
    throw new ApiError(429, 'too_many_attempts', 'Too many wrong passwords. Wait 15 minutes and try again.');
  }

  const user = await db.users.findOne({ email });
  const matches = await passwordMatches(password, user?.password ?? NO_PASSWORD);
  if (!user || !matches) {
    await db.attempts.insertOne({ email, at: new Date() });
    throw new ApiError(401, 'wrong_login', 'Wrong email or password.');
  }

  await db.attempts.deleteMany({ email });
  res.json({ token: await issueToken(db, user), user: publicUser(user) });
});

authRoutes.get('/me', requireUser, async (req, res) => {
  const { db, user } = req;
  const [usage] = await db.files.aggregate([
    { $match: { 'metadata.userId': user._id } },
    { $group: { _id: null, bytes: { $sum: '$length' }, files: { $sum: 1 } } },
  ]).toArray();

  const limitMb = Number(process.env.STORAGE_LIMIT_MB);
  res.json({
    user: publicUser(user),
    usedBytes: usage?.bytes ?? 0,
    fileCount: usage?.files ?? 0,
    limitBytes: limitMb > 0 ? limitMb * 1024 * 1024 : null,
    signupsOpen: (await signupState(db)).signupsOpen,
  });
});

authRoutes.post('/auth/password', requireUser, async (req, res) => {
  const { db, user } = req;
  const next = String(req.body?.newPassword ?? '');
  checkNewPassword(next);
  if (!(await passwordMatches(String(req.body?.currentPassword ?? ''), user.password))) {
    throw new ApiError(403, 'wrong_password', 'Your current password is not right.');
  }
  // Raising the version signs out every other phone.
  const updated = await db.users.findOneAndUpdate(
    { _id: user._id },
    { $set: { password: await hashPassword(next) }, $inc: { tokenVersion: 1 } },
    { returnDocument: 'after' },
  );
  res.json({ token: await issueToken(db, updated), user: publicUser(updated) });
});

authRoutes.patch('/settings', requireUser, async (req, res) => {
  if (req.user.role !== 'owner') throw new ApiError(403, 'owner_only', 'Only the vault owner can change this.');
  if (typeof req.body?.signupsOpen !== 'boolean') throw badRequest('signupsOpen must be true or false');
  await req.db.config.updateOne({ _id: 'settings' }, { $set: { signupsOpen: req.body.signupsOpen } }, { upsert: true });
  res.json({ signupsOpen: req.body.signupsOpen });
});
